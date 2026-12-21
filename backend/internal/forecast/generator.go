// Package forecast produces the morning message for a user and date.
// Used by the nightly scheduler (pre-generation) and by GET /morning (on demand),
// so a user whose night run failed or who had no data at 04:10 still gets a forecast.
package forecast

import (
	"context"
	"errors"
	"log/slog"
	"os"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"

	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/analytics"
	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/clock"
	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/llm"
	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/prompts"
	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/repo"
	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/signals"
)

var (
	// ErrNoData: nothing collected for the days before `date` yet.
	ErrNoData = errors.New("no data for forecast")
	// ErrBudget: the daily LLM call cap is reached.
	ErrBudget = errors.New("daily llm budget reached")
	// ErrUnsafeOutput: the model answered with a link or a phone number.
	ErrUnsafeOutput = errors.New("unsafe llm output")
)

// Links, messenger handles and phone numbers never belong in a forecast.
var unsafeOutput = regexp.MustCompile(`(?i)(https?://|www\.|t\.me/|@[a-z0-9_]{4,}|\.(ru|com|net|org|рф)\b|\+?\d[\d\s()-]{8,}\d)`)

// SafeOutput reports whether a model answer can be shown to the user.
func SafeOutput(s string) bool { return !unsafeOutput.MatchString(s) }

const (
	// How many past forecasts the model is shown so it does not repeat itself.
	recentForecasts = 5
	historyDays     = 7
	llmTimeout      = 25 * time.Second
	// After a failed LLM call the day is retried, not written off: up to 3 attempts, 30 min apart.
	maxAttempts = 3
	retryAfter  = 30 * time.Minute
)

type Generator struct {
	db        *pgxpool.Pool
	daily     *repo.DailyRepo
	checkin   *repo.CheckInRepo
	morning   *repo.MorningRepo
	questions *repo.ContextQuestionRepo
	users     *repo.UserRepo
	reviews   *repo.ReviewRepo
	explore   *repo.ExploreRepo
	chat      *repo.ChatRepo
	llm       *llm.Client
	callLog   *analytics.Logger
	prompts   *prompts.Store
	dailyCap  int

	locks sync.Map // userID → *sync.Mutex: one generation per user at a time
}

func NewGenerator(db *pgxpool.Pool, daily *repo.DailyRepo, checkin *repo.CheckInRepo,
	morning *repo.MorningRepo, llmClient *llm.Client, callLog *analytics.Logger, store *prompts.Store) *Generator {
	dailyCap, err := strconv.Atoi(os.Getenv("LLM_DAILY_CAP"))
	if err != nil || dailyCap <= 0 {
		dailyCap = 5000
	}
	return &Generator{db: db, chat: repo.NewChatRepo(db), users: repo.NewUserRepo(db), reviews: repo.NewReviewRepo(db), explore: repo.NewExploreRepo(db), daily: daily, checkin: checkin, morning: morning, questions: repo.NewContextQuestionRepo(db), llm: llmClient, callLog: callLog, prompts: store, dailyCap: dailyCap}
}

// reuseExisting reports whether an existing row for the day is returned as is instead of
// generating again. The retryAfter pause protects against on-demand requests hammering a
// failing LLM; the scheduler paces its own retries (a pause of a couple of minutes), so for
// scheduled calls only the attempt limit applies — otherwise its retry passes land inside the
// 30-minute window, do nothing and still count as done.
func reuseExisting(msg *repo.MorningMessage, trigger analytics.Trigger, now time.Time) bool {
	if msg.Message != "" || msg.Attempts >= maxAttempts {
		return true
	}
	return trigger != analytics.TriggerScheduled && now.Sub(msg.LastAttemptAt) < retryAfter
}

// Ensure returns the message for (user, date), generating it if missing.
// The forecast for `date` is built from the days before it (yesterday and earlier).
func (g *Generator) Ensure(ctx context.Context, userID string, date time.Time, trigger analytics.Trigger) (*repo.MorningMessage, error) {
	mu, _ := g.locks.LoadOrStore(userID, &sync.Mutex{})
	mu.(*sync.Mutex).Lock()
	defer mu.(*sync.Mutex).Unlock()

	msg, err := g.morning.ForDate(ctx, userID, date)
	if err != nil {
		return nil, err
	}
	if msg != nil {
		// A real message, or a failed attempt that may not be retried yet: return as is
		// (an empty message reads as "not ready" upstream).
		if reuseExisting(msg, trigger, time.Now()) {
			return msg, nil
		}
	}

	days, err := g.daily.LastN(ctx, userID, historyDays, date.AddDate(0, 0, -1))
	if err != nil {
		return nil, err
	}
	if len(days) == 0 {
		return nil, ErrNoData
	}

	if ok, err := g.withinBudget(ctx); err != nil {
		return nil, err
	} else if !ok {
		slog.Warn("forecast: daily LLM cap reached", "cap", g.dailyCap, "user", userID)
		return nil, ErrBudget
	}

	last, err := g.checkin.Latest(ctx, userID)
	if err != nil && !errors.Is(err, pgx.ErrNoRows) {
		return nil, err
	}

	system, promptVersion := g.prompts.Active(ctx, prompts.MorningSystem)
	delivered, err := g.morning.HasDelivered(ctx, userID)
	if err != nil {
		return nil, err
	}
	profile, err := g.users.Profile(ctx, userID)
	if err != nil {
		return nil, err
	}

	// The last few forecasts go in so the model can avoid repeating itself — «шаблонность» was
	// the most common complaint, and with the same signals and prompt the wording converged
	// within a week. A failure here is not worth losing the forecast over: without the block
	// the model simply writes as it did before.
	var recent []string
	if history, err := g.morning.History(ctx, userID, recentForecasts); err != nil {
		slog.Warn("forecast: recent history unavailable", "user", userID, "err", err)
	} else {
		for _, m := range history {
			if m.Message != "" {
				recent = append(recent, m.Message)
			}
		}
	}

	lctx, cancel := context.WithTimeout(ctx, llmTimeout)
	defer cancel()
	start := time.Now()
	result, err := g.llm.GenerateMorning(lctx, system, llm.MorningInput{
		Days: days, Last: last, First: !delivered, Profile: profile,
		Signals: signals.ForLastDay(days, WorkApps(profile), llm.AppLabel),
		Recent:  recent,
		Tone:    llm.ToneFromProfile(profile["tone"]),
		Memory:  g.chatMemoryContext(ctx, userID),
	})
	if err == nil && !SafeOutput(result.Message) {
		// A tampered prompt or a model slip must not put links/phones in front of users
		slog.Error("forecast: unsafe model output rejected", "user", userID, "prompt_version", promptVersion)
		err = ErrUnsafeOutput
	}

	event := analytics.CallEvent{
		UserID:      userID,
		Timestamp:   start,
		SessionID:   analytics.SessionFrom(ctx),
		CallType:    analytics.CallTypeLLM,
		Component:   analytics.ComponentLLMMorning,
		Trigger:     trigger,
		UserVisible: true,
		Result:      "ok",
		LatencyMs:   time.Since(start).Milliseconds(),
	}
	if err != nil {
		code := "llm_error"
		switch {
		case errors.Is(err, context.DeadlineExceeded):
			code = "timeout"
		case errors.Is(err, ErrUnsafeOutput):
			code = "unsafe_output"
		}
		event.Result, event.ErrorCode = "error", &code
		g.callLog.Log(ctx, event)
		// Empty placeholder counts the attempt; the next one is allowed after retryAfter.
		if ferr := g.morning.RecordFailure(ctx, userID, date); ferr != nil {
			slog.Warn("forecast: record failure", "err", ferr)
		}
		return nil, err
	}
	g.callLog.Log(ctx, event)

	msg = &repo.MorningMessage{
		UserID:           userID,
		Date:             date,
		Message:          result.Message,
		PromptTokens:     result.PromptTokens,
		CompletionTokens: result.CompletionTokens,
		LatencyMs:        result.LatencyMs,
		Model:            result.Model,
		PromptVersion:    promptVersion,
	}
	if err := g.morning.Insert(ctx, msg); err != nil {
		return nil, err
	}
	return msg, nil
}

// Explain returns what stood out on the day before `date` — the same list the model got.
func (g *Generator) Explain(ctx context.Context, userID string, date time.Time) ([]signals.Signal, error) {
	days, err := g.daily.LastN(ctx, userID, historyDays, date.AddDate(0, 0, -1))
	if err != nil || len(days) == 0 {
		return nil, err
	}
	profile, err := g.users.Profile(ctx, userID)
	if err != nil {
		return nil, err
	}
	return signals.ForLastDay(days, WorkApps(profile), llm.AppLabel), nil
}

// WorkApps parses the comma-separated work_apps answer.
func WorkApps(profile map[string]string) map[string]bool {
	out := map[string]bool{}
	for _, p := range strings.Split(profile["work_apps"], ",") {
		if p = strings.TrimSpace(p); p != "" {
			out[p] = true
		}
	}
	return out
}

// withinBudget counts today's generated messages (product time zone) against LLM_DAILY_CAP.
// It reads morning_messages, written synchronously, not the async call_log — so a burst of
// requests can't slip past the cap before the log catches up.
func (g *Generator) withinBudget(ctx context.Context) (bool, error) {
	now := clock.Now()
	dayStart := time.Date(now.Year(), now.Month(), now.Day(), 0, 0, 0, 0, clock.Location())
	var n int
	err := g.db.QueryRow(ctx, `
		SELECT (SELECT count(*) FROM morning_messages WHERE created_at >= $1)
		     + (SELECT count(*) FROM reviews WHERE created_at >= $1)
		     + (SELECT count(*) FROM explore_answers WHERE created_at >= $1)
		     + (SELECT count(*) FROM chat_model_usage WHERE created_at >= $1)
	`, dayStart).Scan(&n)
	return n < g.dailyCap, err
}
