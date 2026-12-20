package api

import (
	"net/http"
	"time"

	"github.com/go-chi/chi/v5"
	"github.com/go-chi/httprate"
	"github.com/jackc/pgx/v5/pgxpool"

	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/analytics"
	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/forecast"
	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/repo"
)

// maxBody caps request bodies: a daily snapshot is ~2 KB, 64 KB is plenty.
const maxBody = 64 << 10

type Deps struct {
	DB         *pgxpool.Pool
	CallLog    *analytics.Logger
	Generator  *forecast.Generator
	DevUserIDs []string
}

func Mount(r chi.Router, d Deps) {
	users := repo.NewUserRepo(d.DB)
	h := &Handler{
		users:     users,
		daily:     repo.NewDailyRepo(d.DB),
		checkin:   repo.NewCheckInRepo(d.DB),
		morning:   repo.NewMorningRepo(d.DB),
		questions: repo.NewContextQuestionRepo(d.DB),
		activity:  repo.NewActivityRepo(d.DB),
		feedback:  repo.NewFeedbackRepo(d.DB),
		generator: d.Generator,
		callLog:   d.CallLog,
	}

	r.Route("/api/v1", func(r chi.Router) {
		r.Use(limitBody)
		r.Use(sessionID)
		// Coarse per-IP ceiling (100 rps). Generous on purpose: Russian mobile carriers put many
		// subscribers behind one CGNAT address, and a stress test runs from a single machine.
		// LLM spend is capped elsewhere (one message per user per day + LLM_DAILY_CAP).
		r.Use(httprate.Limit(6000, time.Minute, httprate.WithKeyFuncs(httprate.KeyByRealIP), httprate.WithLimitHandler(rateLimited)))

		// Public, aggregate-only numbers for web/metrics.html (no auth, CORS enabled).
		metricsH := NewMetrics(d.DB, d.DevUserIDs)
		// Newest APK version for the in-app «Меня можно обновить» (public, cached 5 min).
		r.Get("/version", Version)
		// Remote values for reminders, silence threshold, update offer, flags (public, cached 5 min).
		r.Get("/config", Config)

		r.Method(http.MethodGet, "/metrics", metricsH)
		r.Method(http.MethodOptions, "/metrics", metricsH)
		behaviourH := NewUserBehaviour(d.DB, d.DevUserIDs)
		r.Method(http.MethodGet, "/user-behaviour", behaviourH)
		r.Method(http.MethodOptions, "/user-behaviour", behaviourH)
		// Daily numbers for the programme's collector: Bearer token, aggregates only, 30 rpm per IP
		// (their spec asks for at least 10).
		r.With(httprate.Limit(30, time.Minute, httprate.WithKeyFuncs(httprate.KeyByRealIP), httprate.WithLimitHandler(rateLimited))).
			Method(http.MethodGet, "/metrics/daily", NewDailyMetrics(d.DB, d.DevUserIDs))
		// shields.io endpoint badge for the README («Скачать vX · N пользователей»).
		r.Get("/badge/download", metricsH.Badge)

		// Public raw call_log as CSV (no auth, CORS) — transparency/anti-fraud: rebuilt every
		// 20 min, dev/mock/admin excluded so it matches the aggregate /metrics.
		exportH := NewExport(d.DB, d.DevUserIDs)
		r.Method(http.MethodGet, "/export/call_log.csv", exportH)
		r.Method(http.MethodOptions, "/export/call_log.csv", exportH)

		// New device identity: a phone registers once; 60/h per IP leaves room for CGNAT, throttles bots.
		r.With(httprate.Limit(60, time.Hour, httprate.WithKeyFuncs(httprate.KeyByRealIP), httprate.WithLimitHandler(rateLimited))).
			Post("/register", h.Register)

		r.Group(func(r chi.Router) {
			r.Use(AuthMiddleware(users))
			// Per-user limit: the app makes a handful of calls a day; 300/min only stops runaway clients.
			r.Use(httprate.Limit(300, time.Minute, httprate.WithKeyFuncs(func(r *http.Request) (string, error) {
				return userIDFrom(r), nil
			}), httprate.WithLimitHandler(rateLimited)))
			r.Post("/data/passive", h.PassiveData)
			r.Post("/checkin", h.Checkin)
			r.Get("/morning", h.MorningMessage)
			r.Post("/morning", h.MorningReminder)
			r.Post("/reminder/evening", h.EveningReminder)
			r.Get("/context-question", h.ActiveContextQuestion)
			r.Get("/context-question/{id}", h.ContextQuestion)
			r.Post("/context-question/{id}/answer", h.AnswerContextQuestion)
			r.Post("/ping", h.Ping)
			r.Put("/push-token", h.PutPushToken)
			r.Put("/profile", h.PutProfile)
			r.Get("/profile", h.GetProfile)
			r.Get("/history", h.History)
			r.Get("/stories", h.ListStories)
			r.Get("/stories/{id}", h.GetStory)
			r.Post("/review/day", h.DayReview)
			r.Post("/review/week", h.WeekReview)
			r.Post("/followup", h.Followup)
			r.Post("/chat", h.Chat)
			r.Post("/insight", h.Insight)
			r.Get("/explore", h.ExploreState)
			r.Post("/explore", h.ExploreAsk)
			r.Post("/feedback", h.Feedback)
			r.Post("/event", h.Event)
		})
	})
}

func limitBody(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		r.Body = http.MaxBytesReader(w, r.Body, maxBody)
		next.ServeHTTP(w, r)
	})
}

// sessionID puts the app's X-Session-Id (one per process launch) on the request context, so
// every call_log row written while serving the request carries it. Anti-fraud wants to tell
// «one launch made ten calls» from «ten launches made one each».
func sessionID(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if id := cleanSessionID(r.Header.Get("X-Session-Id")); id != "" {
			r = r.WithContext(analytics.WithSession(r.Context(), id))
		}
		next.ServeHTTP(w, r)
	})
}
