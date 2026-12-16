package api

import (
	"context"
	"crypto/subtle"
	"errors"
	"log/slog"
	"net/http"
	"os"
	"strings"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"

	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/clock"
	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/mock"
)

// Daily product metrics for the programme's collector (their spec «ежедневная выгрузка
// продуктовых метрик»): GET /api/v1/metrics/daily?date_from=…&date_to=…, Bearer token.
//
// Aggregates only, one record per calendar day in Moscow time, zeros for a quiet day.
//
// How each number is counted — the same rules as the public /metrics page, so the two can
// never disagree. Where this differs from the spec's wording it is stated at connection:
//   - dau: people with a row in user_activity that day — the app was opened or an action was
//     taken (check-in, forecast read, review, question). Background uploads do not count.
//   - llm_requests: competition event count under the existing collector field name.
//     Includes eligible LLM calls, saved check-ins, notification opens and successful
//     fetches of prepared morning forecasts, plus chat redirects resolved without a model.
//   - tool_requests: 0. The spec counts tool/function calls made by an agent; this product
//     has no function calling at all — the prompt is assembled in Go and the model returns
//     text. The spec covers this case: «если инструментов нет, передаётся 0». What we log as
//     call_type = 'tool' is the app talking to its own backend (usage upload, reading the
//     prepared forecast, saving a check-in), which the spec excludes by name.
//   - total_users / new_users: users by registration date.
//   - new_active_users: people on the Moscow date of their first logged core action.
//   - new_ai_dau / new_ai_users: users who initiated a chat, follow-up, Explore or weekly
//     review call. First use looks across all history.
//   - new_llm_requests: deduplicated chat requests and successful follow-up, Explore,
//     weekly review, morning forecast, insight and day review calls. Successful scheduled
//     personal morning forecasts and midday insights also count.
//   - retained_dN: users registered on this date and active on exactly date + N.
//     The value is null until the activity date closes.
//
// Everywhere: dev users (DEV_USER_IDS, debug builds), mock personas and the operator's own
// 'admin' rows are out.
const (
	dailyMaxRangeDays = 90
	dailyMinTokenLen  = 32
	dailyDateLayout   = "2006-01-02"
)

type DailyMetricsResponse struct {
	StartupID   string        `json:"startup_id"`
	Timezone    string        `json:"timezone"`
	GeneratedAt string        `json:"generated_at"`
	Data        []DailyRecord `json:"data"`
}

type DailyRecord struct {
	Date           string `json:"date"`
	DAU            int    `json:"dau"`
	LLMRequests    int    `json:"llm_requests"`
	ToolRequests   int    `json:"tool_requests"`
	TotalUsers     int    `json:"total_users"`
	NewUsers       int    `json:"new_users"`
	NewActiveUsers int    `json:"new_active_users"`
	NewAIDAU       int    `json:"new_ai_dau"`
	NewAIUsers     int    `json:"new_ai_users"`
	NewLLMRequests int    `json:"new_llm_requests"`
	RetainedD1     *int   `json:"retained_d1"`
	RetainedD3     *int   `json:"retained_d3"`
	RetainedD7     *int   `json:"retained_d7"`
	RetainedD14    *int   `json:"retained_d14"`
	IsFinal        bool   `json:"is_final"`
}

type DailyMetrics struct {
	db        *pgxpool.Pool
	devIDs    []string
	token     string
	startupID string
}

// NewDailyMetrics reads METRICS_DAILY_TOKEN (a token for this method alone, read-only by
// construction: the handler only selects) and METRICS_STARTUP_ID. A missing or short token
// leaves the method closed: every request gets 401.
func NewDailyMetrics(db *pgxpool.Pool, devIDs []string) *DailyMetrics {
	token := strings.TrimSpace(os.Getenv("METRICS_DAILY_TOKEN"))
	if token != "" && len(token) < dailyMinTokenLen {
		slog.Warn("METRICS_DAILY_TOKEN is shorter than 32 characters, /metrics/daily stays closed")
		token = ""
	}
	id := strings.TrimSpace(os.Getenv("METRICS_STARTUP_ID"))
	if id == "" {
		id = "29754" // the participant id in the programme
	}
	return &DailyMetrics{db: db, devIDs: devIDs, token: token, startupID: id}
}

func (m *DailyMetrics) authorized(r *http.Request) bool {
	if m.token == "" {
		return false
	}
	got, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
	if !ok {
		return false
	}
	return subtle.ConstantTimeCompare([]byte(strings.TrimSpace(got)), []byte(m.token)) == 1
}

// parseDailyRange validates the two dates: both required, YYYY-MM-DD, from ≤ to, at most 90 days.
func parseDailyRange(from, to string) (time.Time, time.Time, error) {
	if from == "" || to == "" {
		return time.Time{}, time.Time{}, errors.New("date_from and date_to are required (YYYY-MM-DD)")
	}
	f, err := time.Parse(dailyDateLayout, from)
	if err != nil {
		return time.Time{}, time.Time{}, errors.New("date_from must be YYYY-MM-DD")
	}
	t, err := time.Parse(dailyDateLayout, to)
	if err != nil {
		return time.Time{}, time.Time{}, errors.New("date_to must be YYYY-MM-DD")
	}
	if t.Before(f) {
		return time.Time{}, time.Time{}, errors.New("date_to is earlier than date_from")
	}
	if days := int(t.Sub(f).Hours()/24) + 1; days > dailyMaxRangeDays {
		return time.Time{}, time.Time{}, errors.New("the range is longer than 90 days")
	}
	return f, t, nil
}

func (m *DailyMetrics) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	if !m.authorized(r) {
		w.Header().Set("WWW-Authenticate", "Bearer")
		writeError(w, http.StatusUnauthorized, "missing or invalid token")
		return
	}
	from, to, err := parseDailyRange(r.URL.Query().Get("date_from"), r.URL.Query().Get("date_to"))
	if err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 8*time.Second)
	defer cancel()
	now := clock.Now()
	data, err := m.compute(ctx, from, to, clock.DateOf(now))
	if err != nil {
		slog.Error("metrics daily failed", "err", err)
		writeError(w, http.StatusInternalServerError, "internal error")
		return
	}
	w.Header().Set("Cache-Control", "no-store")
	writeJSON(w, http.StatusOK, DailyMetricsResponse{
		StartupID:   m.startupID,
		Timezone:    clock.Location().String(),
		GeneratedAt: now.Format(time.RFC3339),
		Data:        data,
	})
}

// scoredEventSQL operates on scoped event s left-joined to distinct fetched user/day pairs f. A row that
// qualifies through more than one branch is still counted once. Successful generation
// is a proxy for a personalized notification, since presentation is not logged.
const scoredEventSQL = `(
    s.call_type = 'llm' AND (
        s.trigger <> 'scheduled'
        OR (s.component IN ('llm_morning', 'llm_insight') AND s.result = 'ok')
        OR f.user_id IS NOT NULL
    )
) OR (
    s.call_type = 'tool' AND s.trigger = 'user_action' AND (
        s.component = 'notification_opened'
        OR (s.component IN ('checkin', 'morning_api', 'chat_redirect') AND s.result = 'ok')
    )
)`

func (m *DailyMetrics) compute(ctx context.Context, from, to, today time.Time) ([]DailyRecord, error) {
	tz := clock.Location().String()

	// Exclude operator, DEV_USER_IDS, debug-build users and mock personas from all metrics.
	excluded := append([]string{"admin"}, m.devIDs...)
	var more []string
	if err := m.db.QueryRow(ctx,
		`SELECT coalesce(array_agg(id), '{}') FROM users WHERE id LIKE $1 OR is_dev`,
		mock.Prefix+"%").Scan(&more); err != nil {
		return nil, err
	}
	excluded = append(excluded, more...)

	// Days are calendar days in the product zone (Moscow): a call at 23:30 UTC belongs to the
	// next Moscow day. First activity also looks before the requested range.
	rows, err := m.db.Query(ctx, `
		WITH days AS (
		    SELECT d::date AS day FROM generate_series($2::date, $3::date, interval '1 day') d
		), scoped AS (
		    SELECT user_id, call_type, component, trigger, result, user_visible,
		           (ts AT TIME ZONE $4)::date AS day
		    FROM call_log
		    WHERE ts >= ($2::date::timestamp AT TIME ZONE $4)
		      AND ts <  (($3::date + 1)::timestamp AT TIME ZONE $4)
		      AND NOT (user_id = ANY($1))
		      AND (call_type = 'llm' OR (call_type = 'tool'
		           AND component IN ('morning_api', 'checkin', 'notification_opened', 'chat_redirect')))
		), fetched AS (
		    -- (person, day) pairs where the prepared forecast was actually collected
		    SELECT DISTINCT user_id, day FROM scoped
		    WHERE call_type = 'tool' AND component = 'morning_api'
		), calls AS (
		    SELECT s.day,
		           count(*) FILTER (WHERE `+scoredEventSQL+`) AS requests,
		           count(*) FILTER (WHERE s.call_type = 'llm' AND s.result = 'ok' AND (
		               (s.trigger = 'user_action' AND s.user_visible
		                    AND s.component IN ('llm_morning', 'llm_insight', 'llm_day_review'))
		               OR (s.trigger = 'scheduled' AND s.component IN ('llm_morning', 'llm_insight'))
		           )) AS extra_ai_requests
		    FROM scoped s
		    LEFT JOIN fetched f ON f.user_id = s.user_id AND f.day = s.day
		    GROUP BY s.day
		), active AS (
		    SELECT date AS day, count(*) AS dau
		    FROM user_activity
		    WHERE date BETWEEN $2::date AND $3::date AND NOT (user_id = ANY($1))
		    GROUP BY 1
		), first_action AS (
		    SELECT user_id, (min(ts) AT TIME ZONE $4)::date AS day
		    FROM call_log
		    WHERE ts < (($3::date + 1)::timestamp AT TIME ZONE $4)
		      AND NOT (user_id = ANY($1))
		      AND result = 'ok'
		      AND (
		          (call_type = 'tool' AND trigger = 'user_action' AND component IN ('checkin', 'chat_redirect'))
		          OR (call_type = 'llm' AND trigger = 'user_action' AND component IN ('llm_chat', 'llm_explore'))
		          OR (call_type = 'llm' AND trigger = 'followup' AND component = 'llm_followup')
		      )
		    GROUP BY user_id
		), new_active AS (
		    SELECT day, count(*) AS n FROM first_action
		    WHERE day BETWEEN $2::date AND $3::date
		    GROUP BY day
		), ai_actions AS (
		    SELECT u.user_id, (min(u.created_at) AT TIME ZONE $4)::date AS day
		    FROM chat_model_usage u
		    JOIN chat_requests r USING (user_id, request_id)
		    WHERE u.created_at < (($3::date + 1)::timestamp AT TIME ZONE $4)
		      AND NOT (u.user_id = ANY($1))
		      AND r.source IN ('typed', 'pill', 'starter')
		    GROUP BY u.user_id, u.request_id
		    UNION ALL
		    SELECT user_id, (ts AT TIME ZONE $4)::date AS day
		    FROM call_log
		    WHERE ts < (($3::date + 1)::timestamp AT TIME ZONE $4)
		      AND NOT (user_id = ANY($1))
		      AND call_type = 'llm' AND user_visible AND result = 'ok'
		      AND (
		          (trigger = 'user_action' AND component IN ('llm_explore', 'llm_weekly'))
		          OR (trigger = 'followup' AND component = 'llm_followup')
		      )
		), ai_daily AS (
		    SELECT day, count(DISTINCT user_id) AS dau, count(*) AS requests
		    FROM ai_actions
		    WHERE day BETWEEN $2::date AND $3::date
		    GROUP BY day
		), ai_first AS (
		    SELECT min(day) AS day FROM ai_actions GROUP BY user_id
		), ai_new AS (
		    SELECT day, count(*) AS n FROM ai_first
		    WHERE day BETWEEN $2::date AND $3::date
		    GROUP BY day
		), registered AS (
		    SELECT id, (created_at AT TIME ZONE $4)::date AS day
		    FROM users WHERE NOT (id = ANY($1))
		), reg AS (
		    SELECT day, count(*) AS n FROM registered
		    GROUP BY 1
		), retention AS (
		    SELECT r.day,
		           count(*) FILTER (WHERE a.date = r.day + 1)  AS d1,
		           count(*) FILTER (WHERE a.date = r.day + 3)  AS d3,
		           count(*) FILTER (WHERE a.date = r.day + 7)  AS d7,
		           count(*) FILTER (WHERE a.date = r.day + 14) AS d14
		    FROM registered r
		    JOIN user_activity a ON a.user_id = r.id
		      AND a.date IN (r.day + 1, r.day + 3, r.day + 7, r.day + 14)
		      AND a.date < $5::date
		    WHERE r.day BETWEEN $2::date AND $3::date
		    GROUP BY r.day
		)
		SELECT days.day,
		       coalesce(active.dau, 0),
		       coalesce(calls.requests, 0),
		       0,
		       (SELECT coalesce(sum(reg.n), 0)::bigint FROM reg WHERE reg.day <= days.day),
		       coalesce((SELECT reg.n FROM reg WHERE reg.day = days.day), 0),
		       coalesce(new_active.n, 0),
		       coalesce(ai_daily.dau, 0),
		       coalesce(ai_new.n, 0),
		       coalesce(ai_daily.requests, 0) + coalesce(calls.extra_ai_requests, 0),
		       CASE WHEN days.day + 1  < $5::date THEN coalesce(retention.d1, 0)  END,
		       CASE WHEN days.day + 3  < $5::date THEN coalesce(retention.d3, 0)  END,
		       CASE WHEN days.day + 7  < $5::date THEN coalesce(retention.d7, 0)  END,
		       CASE WHEN days.day + 14 < $5::date THEN coalesce(retention.d14, 0) END
		FROM days
		LEFT JOIN calls  ON calls.day  = days.day
		LEFT JOIN active ON active.day = days.day
		LEFT JOIN new_active ON new_active.day = days.day
		LEFT JOIN ai_daily ON ai_daily.day = days.day
		LEFT JOIN ai_new ON ai_new.day = days.day
		LEFT JOIN retention ON retention.day = days.day
		ORDER BY days.day`, excluded, from, to, tz, today)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	out := []DailyRecord{}
	for rows.Next() {
		var day time.Time
		var rec DailyRecord
		if err := rows.Scan(&day, &rec.DAU, &rec.LLMRequests, &rec.ToolRequests, &rec.TotalUsers, &rec.NewUsers,
			&rec.NewActiveUsers, &rec.NewAIDAU, &rec.NewAIUsers, &rec.NewLLMRequests,
			&rec.RetainedD1, &rec.RetainedD3, &rec.RetainedD7, &rec.RetainedD14); err != nil {
			return nil, err
		}
		rec.Date = day.Format(dailyDateLayout)
		// A day is closed once the Moscow calendar has moved past it.
		rec.IsFinal = day.Before(today)
		out = append(out, rec)
	}
	return out, rows.Err()
}
