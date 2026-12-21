package api

import (
	"testing"
	"time"
)

func TestReminderSnapshotUsesFreshLocalDay(t *testing.T) {
	now := time.Date(2026, 12, 20, 17, 1, 0, 0, time.UTC)
	snapshot := reminderSnapshot{Timezone: "Asia/Novokuznetsk", CapturedAt: now.Add(-time.Second)}
	local, ok := snapshot.localTime(now)
	if !ok || localCalendarDate(local).Format(time.DateOnly) != "2026-12-21" || local.Hour() != 0 {
		t.Fatalf("local capture = %v, accepted = %v", local, ok)
	}
	snapshot.CapturedAt = now.Add(-90 * time.Second)
	if _, ok := snapshot.localTime(now); ok {
		t.Fatal("fresh snapshot from the previous local day must be skipped")
	}
	snapshot.CapturedAt = now.Add(-3 * time.Minute)
	if _, ok := snapshot.localTime(now); ok {
		t.Fatal("stale snapshot must be skipped")
	}
}
