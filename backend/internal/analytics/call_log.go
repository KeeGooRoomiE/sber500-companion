package analytics

import (
	"context"
	"encoding/json"
	"log/slog"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"
)

type CallType string
type Component string
type Trigger string

const (
	CallTypeLLM        CallType = "llm"
	CallTypeTool       CallType = "tool"
	CallTypeBackground CallType = "background"

	ComponentLLMMorning         Component = "llm_morning"
	ComponentLLMCheckin         Component = "llm_checkin"
	ComponentLLMWeekly          Component = "llm_weekly"
	ComponentLLMDay             Component = "llm_day_review"
	ComponentLLMExplore         Component = "llm_explore"
	ComponentLLMFollowup        Component = "llm_followup"
	ComponentLLMInsight         Component = "llm_insight"
	ComponentLLMChat            Component = "llm_chat"
	ComponentUsageStats         Component = "usagestats"
	ComponentHealthConn         Component = "health_connect"
	ComponentCalendar           Component = "calendar"
	ComponentCheckin            Component = "checkin"
	ComponentMorningAPI         Component = "morning_api"
	ComponentScenarioCompleted  Component = "scenario_completed"
	ComponentNotificationOpened Component = "notification_opened"
	ComponentChatRedirect       Component = "chat_redirect"
	// ComponentPush is a server-sent notification (RuStore Push), logged per recipient.
	ComponentPush Component = "push"

	TriggerUserAction Trigger = "user_action"
	TriggerScheduled  Trigger = "scheduled"
	TriggerFollowup   Trigger = "followup"
	// TriggerAdmin marks operator work (prompt evaluation runs, maintenance markers). Such rows
	// are not use of the product and must never read as «a person asked the model».
	TriggerAdmin Trigger = "admin"
)

type sessionKey struct{}

// WithSession tags every call logged under ctx with a session id. Background work uses it
// (`sched:<date>:<slot>`); request handlers leave it empty.
func WithSession(ctx context.Context, id string) context.Context {
	return context.WithValue(ctx, sessionKey{}, id)
}

// SessionFrom returns the id set by WithSession, or "".
func SessionFrom(ctx context.Context) string {
	id, _ := ctx.Value(sessionKey{}).(string)
	return id
}

type CallEvent struct {
	UserID      string    `json:"user_id"`
	Timestamp   time.Time `json:"timestamp"`
	SessionID   string    `json:"session_id"`
	CallType    CallType  `json:"call_type"`
	Component   Component `json:"component"`
	Trigger     Trigger   `json:"trigger"`
	UserVisible bool      `json:"user_visible"`
	Result      string    `json:"result"`
	ErrorCode   *string   `json:"error_code"`
	LatencyMs   int64     `json:"latency_ms"`
}

type Logger struct {
	db         *pgxpool.Pool
	devUserIDs map[string]bool
}

func NewLogger(db *pgxpool.Pool, devUserIDs []string) *Logger {
	m := make(map[string]bool, len(devUserIDs))
	for _, id := range devUserIDs {
		m[id] = true
	}
	return &Logger{db: db, devUserIDs: m}
}

// Log writes the event asynchronously. The request context is cancelled as soon as the
// handler returns, so the write runs detached from it (WithoutCancel) with its own timeout —
// otherwise most inserts would fail with "context canceled" and the anti-fraud log would have holes.
func (l *Logger) Log(ctx context.Context, e CallEvent) {
	if l.devUserIDs[e.UserID] {
		return
	}
	if e.SessionID == "" {
		e.SessionID = SessionFrom(ctx)
	}
	go func() {
		wctx, cancel := context.WithTimeout(context.WithoutCancel(ctx), 5*time.Second)
		defer cancel()
		if err := l.persist(wctx, e); err != nil {
			b, _ := json.Marshal(e)
			slog.Error("call_log persist failed", "err", err, "event", string(b))
		}
	}()
}

func (l *Logger) persist(ctx context.Context, e CallEvent) error {
	_, err := l.db.Exec(ctx, `
		INSERT INTO call_log
			(user_id, ts, session_id, call_type, component, trigger, user_visible, result, error_code, latency_ms)
		VALUES ($1,$2,NULLIF($3,''),$4,$5,$6,$7,$8,$9,$10)`,
		e.UserID, e.Timestamp, e.SessionID,
		string(e.CallType), string(e.Component), string(e.Trigger),
		e.UserVisible, e.Result, e.ErrorCode, e.LatencyMs,
	)
	return err
}
