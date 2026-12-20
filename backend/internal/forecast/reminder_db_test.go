package forecast

import (
	"context"
	"fmt"
	"os"
	"strings"
	"testing"
	"time"

	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/repo"
	"github.com/jackc/pgx/v5/pgxpool"
)

func TestEveningContinuationOnDatabase(t *testing.T) {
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
	require := func(err error) {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
	}

	user := fmt.Sprintf("evening-continuation-test-%d", time.Now().UnixNano())
	_, err = db.Exec(ctx, "INSERT INTO users (id) VALUES ($1)", user)
	require(err)
	daily, checkins, mornings := repo.NewDailyRepo(db), repo.NewCheckInRepo(db), repo.NewMorningRepo(db)
	generator := NewGenerator(db, daily, checkins, mornings, nil, nil, nil)
	date := time.Date(2026, 12, 21, 0, 0, 0, 0, time.UTC)
	zone := time.FixedZone("Asia/Novokuznetsk", 7*3600)
	usualFirst, last := "07:40", "21:45"
	hourly := make([]int, 24)
	hourly[9], hourly[18] = 45, 50
	for daysAgo := 1; daysAgo <= 5; daysAgo++ {
		require(daily.Upsert(ctx, &repo.DailyData{
			UserID: user, Date: date.AddDate(0, 0, -daysAgo), FirstUnlock: &usualFirst,
			LastUnlock: &last, HourlyScreen: hourly,
		}))
	}
	require(mornings.Insert(ctx, &repo.MorningMessage{UserID: user, Date: date, Message: "Прогноз"}))
	msg, err := mornings.ForDate(ctx, user, date)
	require(err)
	if msg == nil || msg.Observation != nil {
		t.Fatalf("new forecast = %+v, want forecast with no morning observation", msg)
	}
	first := "09:10"
	require(generator.ObserveMorning(ctx, msg, time.Date(2026, 12, 21, 9, 15, 0, 0, zone), &first))
	if !strings.Contains(MorningReminderText(msg), "09:10") {
		t.Fatal("morning forecast is missing the persisted observation")
	}
	evening := time.Date(2026, 12, 21, 20, 30, 0, 0, zone)
	text, skip, err := generator.ContinueEvening(ctx, user, date, evening, &first, hourly)
	require(err)
	if skip || !strings.Contains(text, "к твоей норме") {
		t.Fatalf("evening response = %q, skip = %v", text, skip)
	}
	msg, err = mornings.ForDate(ctx, user, date)
	require(err)
	if msg == nil || msg.Continuation == nil || msg.Continuation.ScreenMin != 95 {
		t.Fatalf("stored evening comparison missing or incorrect: %+v", msg)
	}

	mark := &repo.CheckIn{UserID: user, Date: date, DayFeel: "ok"}
	require(checkins.Upsert(ctx, mark))
	note := "Семейная встреча"
	mark.NoteText = &note
	require(checkins.Upsert(ctx, mark))
	saved, err := checkins.Range(ctx, user, date, date)
	require(err)
	mark = saved[date.Format(time.DateOnly)]
	if mark == nil || mark.Revision != 2 {
		t.Fatalf("check-in revision after adding the note = %+v", mark)
	}
	text, skip, err = generator.ContinueEvening(ctx, user, date, evening, &first, hourly)
	require(err)
	if !skip || text != "" {
		t.Fatalf("after check-in: evening response = %q, skip = %v", text, skip)
	}
	reviews := repo.NewReviewRepo(db)
	require(reviews.Save(ctx, &repo.Review{
		UserID: user, Date: date, Kind: "day", Text: "Разбор",
		CheckInRevision: mark.Revision, EveningContinuationUsed: true,
	}))
	review, err := reviews.Get(ctx, user, "day", date)
	require(err)
	if review == nil || !review.EveningContinuationUsed || review.CheckInRevision != 2 {
		t.Fatalf("review cache inputs = %+v", review)
	}
}
