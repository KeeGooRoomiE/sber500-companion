package api

import (
	"context"
	"encoding/json"
	"fmt"
	"os"
	"strings"
	"testing"
	"time"

	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/repo"
	"github.com/jackc/pgx/v5/pgxpool"
)

func TestYearRecapWindow(t *testing.T) {
	schedule := StorySchedule{
		Enabled: true, StartsAt: "2026-12-25T00:00:00+03:00", EndsAt: "2027-01-11T00:00:00+03:00",
	}
	start, _ := time.Parse(time.RFC3339, schedule.StartsAt)
	end, _ := time.Parse(time.RFC3339, schedule.EndsAt)
	for _, tt := range []struct {
		now     time.Time
		version string
		show    bool
	}{
		{start.Add(-time.Second), "1.2.0", false},
		{start, "1.1.3", false},
		{start, "1.2.0", true},
		{start, "1.2.0-a9", true},
		{end.Add(-time.Second), "1.2.1", true},
		{end, "1.2.1", false},
	} {
		_, _, show := recapWindow(tt.now, tt.version, schedule)
		if show != tt.show {
			t.Errorf("visibility at %v for %s = %v, want %v", tt.now, tt.version, show, tt.show)
		}
	}
}

func TestRecapUsesCoveredDaysAndComparablePeriods(t *testing.T) {
	days := recapFixture()
	cards := buildRecapCards(days, 21)
	if len(cards) != 6 || cards[0].Metric != "24" || cards[1].Metric != "2 ч 30 мин" ||
		cards[2].Facts[0].Value != "1 ч 40 мин" || cards[2].Facts[1].Value != "3 ч 20 мин" ||
		cards[3].Theme != "sleep" || cards[4].Metric != "3" {
		t.Fatalf("unexpected recap cards: %+v", cards)
	}
	if cards := buildRecapCards(days, 25); len(cards) != 0 {
		t.Fatalf("a sparse recap was shown: %+v", cards)
	}
	card := recapScreenTrend([]recapSample{
		{time.Date(2026, 10, 4, 0, 0, 0, 0, time.UTC), 70},
		{time.Date(2026, 11, 6, 0, 0, 0, 0, time.UTC), 300},
	})
	if card != nil {
		t.Fatalf("unmatched dates produced a comparison: %+v", card)
	}
}

func recapFixture() []repo.RecapDay {
	first := time.Date(2026, 10, 1, 0, 0, 0, 0, time.UTC)
	early, late, sleep, zero := 100, 200, 425, 0
	feel := "ok"
	var rows []repo.RecapDay
	for i := range 24 {
		value := &early
		if i >= 12 {
			value = &late
		}
		day := first.AddDate(0, 0, i*2)
		row := repo.RecapDay{Date: day, ScreenMin: value, SleepMin: &sleep}
		if i < 3 {
			row.DayFeel = &feel
		}
		rows = append(rows, row, repo.RecapDay{Date: day.AddDate(0, 0, 1), ScreenMin: &zero})
	}
	return rows
}

func TestYearRecapScopedDataOnDatabase(t *testing.T) {
	url := os.Getenv("TEST_DATABASE_URL")
	if url == "" {
		t.Skip("TEST_DATABASE_URL not set")
	}
	ctx := context.Background()
	db, err := pgxpool.New(ctx, url)
	if err != nil {
		t.Fatal(err)
	}
	defer db.Close()
	suffix := time.Now().UnixNano()
	user, other := fmt.Sprintf("recap-user-%d", suffix), fmt.Sprintf("recap-other-%d", suffix)
	if _, err := db.Exec(ctx, "INSERT INTO users (id) VALUES ($1), ($2)", user, other); err != nil {
		t.Fatal(err)
	}
	daily, checkins := repo.NewDailyRepo(db), repo.NewCheckInRepo(db)
	for _, row := range recapFixture() {
		if err := daily.Upsert(ctx, &repo.DailyData{
			UserID: user, Date: row.Date, ScreenMin: row.ScreenMin, SleepMin: row.SleepMin,
		}); err != nil {
			t.Fatal(err)
		}
		if row.DayFeel != nil {
			note := "confidential-note"
			if err := checkins.Upsert(ctx, &repo.CheckIn{UserID: user, Date: row.Date, DayFeel: *row.DayFeel, NoteText: &note}); err != nil {
				t.Fatal(err)
			}
		}
	}
	afterStart := time.Date(2026, 12, 25, 0, 0, 0, 0, time.UTC)
	minutes := 600
	if err := daily.Upsert(ctx, &repo.DailyData{UserID: user, Date: afterStart, ScreenMin: &minutes}); err != nil {
		t.Fatal(err)
	}
	schedule := StorySchedule{Enabled: true, StartsAt: "2026-12-25T00:00:00+03:00", EndsAt: "2027-01-11T00:00:00+03:00"}
	now := time.Date(2026, 12, 26, 10, 0, 0, 0, time.UTC)
	h := &Handler{daily: daily}
	own, err := h.yearRecap(ctx, user, now, "1.2.0", schedule)
	if err != nil || own == nil || !own.Exportable || len(own.Cards) != 6 || own.Cards[0].Metric != "24" {
		t.Fatalf("expected personal recap: %+v err=%v", own, err)
	}
	encoded, err := json.Marshal(own)
	if err != nil || strings.Contains(string(encoded), "confidential-note") || strings.Contains(string(encoded), user) {
		t.Fatalf("private fields appeared in the export contract: err=%v", err)
	}
	hidden, err := h.yearRecap(ctx, other, now, "1.2.0", schedule)
	if err != nil || hidden != nil {
		t.Fatalf("another account received someone else's recap: %+v err=%v", hidden, err)
	}
}
