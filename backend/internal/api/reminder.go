package api

import (
	"encoding/json"
	"log/slog"
	"net/http"
	"time"

	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/analytics"
	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/clock"
)

type reminderSnapshot struct {
	CapturedAt   time.Time `json:"captured_at"`
	Timezone     string    `json:"timezone"`
	FirstUnlock  *string   `json:"first_unlock"`
	HourlyScreen []int     `json:"hourly_screen"`
}

func (snapshot reminderSnapshot) localTime(now time.Time) (time.Time, bool) {
	age := now.Sub(snapshot.CapturedAt)
	if age > 2*time.Minute || age < -30*time.Second || snapshot.Timezone == "" || len(snapshot.Timezone) > 64 || snapshot.Timezone == "Local" {
		return time.Time{}, false
	}
	zone, err := time.LoadLocation(snapshot.Timezone)
	if err != nil {
		return time.Time{}, false
	}
	local, current := snapshot.CapturedAt.In(zone), now.In(zone)
	if local.Format(time.DateOnly) != current.Format(time.DateOnly) || (local.After(current) && local.Hour() != current.Hour()) {
		return time.Time{}, false
	}
	return local, true
}

func localCalendarDate(local time.Time) time.Time {
	y, m, d := local.Date()
	return time.Date(y, m, d, 0, 0, 0, 0, time.UTC)
}

func (h *Handler) MorningReminder(w http.ResponseWriter, r *http.Request) {
	var snapshot reminderSnapshot
	if err := json.NewDecoder(r.Body).Decode(&snapshot); err != nil {
		writeError(w, http.StatusBadRequest, "invalid json")
		return
	}
	today, local := clock.Today(), time.Time{}
	if fresh, ok := snapshot.localTime(time.Now()); ok {
		today, local = localCalendarDate(fresh), fresh
	}
	trigger := analytics.TriggerUserAction
	if r.URL.Query().Get("background") == "true" {
		trigger = analytics.TriggerScheduled
	}
	h.serveMorning(w, r, today, trigger, local, snapshot.FirstUnlock)
}

type eveningReminderResponse struct {
	Text string `json:"text,omitempty"`
	Skip bool   `json:"skip,omitempty"`
}

func (h *Handler) EveningReminder(w http.ResponseWriter, r *http.Request) {
	var snapshot reminderSnapshot
	if err := json.NewDecoder(r.Body).Decode(&snapshot); err != nil {
		writeError(w, http.StatusBadRequest, "invalid json")
		return
	}
	out := eveningReminderResponse{}
	if local, ok := snapshot.localTime(time.Now()); ok && len(snapshot.HourlyScreen) == 24 {
		start := time.Now()
		user := userIDFrom(r)
		text, skip, err := h.generator.ContinueEvening(r.Context(), user, localCalendarDate(local), local, snapshot.FirstUnlock, snapshot.HourlyScreen)
		result := "ok"
		if err != nil {
			result = "error"
			slog.Warn("evening continuation failed", "err", err)
		} else {
			out.Text, out.Skip = text, skip
		}
		h.callLog.Log(r.Context(), analytics.CallEvent{
			UserID: user, Timestamp: start, CallType: analytics.CallTypeTool,
			Component: analytics.ComponentUsageStats, Trigger: analytics.TriggerScheduled,
			UserVisible: false, Result: result, LatencyMs: time.Since(start).Milliseconds(),
		})
	}
	writeJSON(w, http.StatusOK, out)
}
