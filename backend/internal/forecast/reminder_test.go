package forecast

import (
	"strings"
	"testing"
	"time"

	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/repo"
)

func TestEveningComparisonUsesOnlyCoveredHours(t *testing.T) {
	date := time.Date(2026, 12, 21, 0, 0, 0, 0, time.UTC)
	late, early := "21:45", "16:00"
	hourly := func(completed, partial int) []int {
		hours := make([]int, 24)
		hours[8], hours[17], hours[20] = completed, 60, partial
		return hours
	}
	var history []*repo.DailyData
	for daysAgo := 1; daysAgo <= 3; daysAgo++ {
		history = append(history, &repo.DailyData{
			Date: date.AddDate(0, 0, -daysAgo), LastUnlock: &late, HourlyScreen: hourly(40, 50),
		})
	}
	history = append(history, &repo.DailyData{
		Date: date.AddDate(0, 0, -4), LastUnlock: &early, HourlyScreen: hourly(5, 0),
	})
	day := &repo.DailyData{Date: date, HourlyScreen: hourly(41, 5)}
	got := eveningComparison(day, history, 20)
	if got == nil || got.ScreenMin != 101 || got.UsualMin != 100 || got.ThroughHour != 20 {
		t.Fatalf("comparison at 20:00 = %+v, want 101 vs 100", got)
	}
	if got := eveningComparison(day, history[1:], 20); got != nil {
		t.Fatalf("comparison on two covered days = %+v, want fallback", got)
	}
	day.HourlyScreen = hourly(10, 5)
	if got := eveningComparison(day, history, 20); got != nil {
		t.Fatalf("comparison outside the normal range = %+v, want fallback", got)
	}
}

func TestEveningContinuationIsAboutTheSameMorningFact(t *testing.T) {
	first, other := "09:05", "08:40"
	zone := time.FixedZone("Asia/Novokuznetsk", 7*3600)
	local := time.Date(2026, 12, 20, 20, 30, 0, 0, zone)
	observation := &repo.MorningObservation{
		Signal: lateStartSignal, Timezone: zone.String(), FirstUnlock: first, UsualUnlock: "07:40",
	}
	if !matchesMorning(observation, local, &first) ||
		matchesMorning(observation, local, &other) ||
		matchesMorning(observation, local.UTC(), &first) ||
		matchesMorning(observation, local, nil) {
		t.Fatal("continuation must match the measured first unlock and its time zone")
	}
	msg := &repo.MorningMessage{Message: "Прогноз", Observation: observation}
	if !strings.Contains(MorningReminderText(msg), "09:05") || eveningReviewContext(msg) != "" {
		t.Fatal("morning text should show the observation before the evening comparison")
	}
	msg.Continuation = &repo.EveningContinuation{ThroughHour: 20, ScreenMin: 101, UsualMin: 100}
	if text := eveningReviewContext(msg); !strings.Contains(text, "к 20:00") || !strings.Contains(text, "101 мин") {
		t.Fatalf("review context is missing the evening comparison: %q", text)
	}
}
