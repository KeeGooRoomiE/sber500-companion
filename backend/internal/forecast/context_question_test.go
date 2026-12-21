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

func TestNeedsScreenContext(t *testing.T) {
	facts := repo.QuestionFacts{ScreenMin: 130, UsualScreen: 100, Unlocks: 9, UsualUnlocks: 12}
	if !needsScreenContext(facts) {
		t.Fatal("covered divergence should prompt a question")
	}
	facts.Unlocks = 12
	if needsScreenContext(facts) {
		t.Fatal("higher screen time alone should not prompt a question")
	}
	facts = repo.QuestionFacts{ScreenMin: 129, UsualScreen: 100, Unlocks: 9, UsualUnlocks: 12}
	if needsScreenContext(facts) {
		t.Fatal("a small deviation should not prompt a question")
	}
}

func TestContextQuestionOnDatabase(t *testing.T) {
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
	now := time.Now().UTC()
	local := now.In(time.FixedZone("test", (14-now.Hour())*3600))
	date := time.Date(local.Year(), local.Month(), local.Day(), 0, 0, 0, 0, time.UTC)
	user := fmt.Sprintf("context-question-test-%d", now.UnixNano())
	_, err = db.Exec(ctx, "INSERT INTO users (id, push_provider, push_token) VALUES ($1, 'rustore', 'test-push-token')", user)
	require(err)
	daily, checkins, mornings := repo.NewDailyRepo(db), repo.NewCheckInRepo(db), repo.NewMorningRepo(db)
	g := NewGenerator(db, daily, checkins, mornings, nil, nil, nil)
	hours := func(at9, at10 int) []int {
		values := make([]int, 24)
		values[9], values[10] = at9, at10
		return values
	}
	last := "21:45"
	today := &repo.DailyData{UserID: user, Date: date, HourlyScreen: hours(60, 55), HourlyUnlocks: hours(2, 4)}
	for daysAgo := 1; daysAgo <= 5; daysAgo++ {
		require(daily.Upsert(ctx, &repo.DailyData{
			UserID: user, Date: date.AddDate(0, 0, -daysAgo), LastUnlock: &last,
			HourlyScreen: hours(35, 40), HourlyUnlocks: hours(6, 6),
		}))
	}
	questions := repo.NewContextQuestionRepo(db)
	require(g.ConsiderContextQuestion(ctx, today, local.Add(-2*time.Hour), local, true))
	q, err := questions.Active(ctx, user)
	require(err)
	if q != nil {
		t.Fatal("a snapshot outside the daytime window created a question")
	}
	require(g.ConsiderContextQuestion(ctx, today, local, local, true))
	require(g.ConsiderContextQuestion(ctx, today, local, local, true))
	q, err = questions.Active(ctx, user)
	require(err)
	if q == nil || q.Facts.ScreenMin != 115 || q.Facts.UsualScreen != 75 || q.Facts.ThroughHour != 14 {
		t.Fatalf("question with covered facts was not saved: %+v", q)
	}
	target, id, expiry, err := questions.ClaimPush(ctx)
	require(err)
	if target.UserID != user || id != q.ID || !expiry.After(now) {
		t.Fatalf("wrong pending push: user %q, id %d, expiry %v", target.UserID, id, expiry)
	}
	_, duplicate, _, err := questions.ClaimPush(ctx)
	require(err)
	if duplicate != 0 {
		t.Fatal("repeated snapshot or claim created a second push")
	}
	other, err := questions.ByID(ctx, "another-user", q.ID)
	require(err)
	if other != nil {
		t.Fatal("question is visible to another account")
	}
	accepted, err := questions.Answer(ctx, "another-user", q.ID, "other-account", "чужой ответ")
	require(err)
	if accepted {
		t.Fatal("answer from another account was accepted")
	}
	for _, request := range []struct {
		id, answer string
		want       bool
	}{
		{"request-1", "Долго читал книгу", true},
		{"request-1", "Долго читал книгу", true},
		{"request-2", "Ответ с другого устройства", false},
	} {
		got, err := questions.Answer(ctx, user, q.ID, request.id, request.answer)
		require(err)
		if got != request.want {
			t.Fatalf("answer accepted = %v, want %v", got, request.want)
		}
	}
	q, err = questions.AnswerForDate(ctx, user, date)
	require(err)
	if !strings.Contains(contextAnswerForReview(q), "Долго читал книгу") {
		t.Fatalf("first answer missing from the day review context: %+v", q)
	}
	pending, err := questions.Active(ctx, user)
	require(err)
	if pending != nil {
		t.Fatal("the answered question remained active")
	}
}
