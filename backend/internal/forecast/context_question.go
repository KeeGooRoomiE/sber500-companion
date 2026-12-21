package forecast

import (
	"context"
	"fmt"
	"time"

	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/repo"
	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/signals"
)

const (
	contextQuestionFrom  = 13
	contextQuestionUntil = 20
)

func (g *Generator) ConsiderContextQuestion(ctx context.Context, day *repo.DailyData, captured, now time.Time, pushAllowed bool) error {
	if captured.Hour() < contextQuestionFrom || now.Hour() >= contextQuestionUntil ||
		len(day.HourlyScreen) != 24 || len(day.HourlyUnlocks) != 24 {
		return nil
	}
	history, err := g.daily.LastN(ctx, day.UserID, historyDays, day.Date.AddDate(0, 0, -1))
	if err != nil {
		return err
	}
	facts, covered := signals.QuestionUsage(day, history, captured.Hour())
	if !covered || !needsScreenContext(facts) {
		return nil
	}
	expiry := time.Date(now.Year(), now.Month(), now.Day(), contextQuestionUntil, 0, 0, 0, now.Location())
	return g.questions.Insert(ctx, day.UserID, repo.ContextQuestion{
		Date: day.Date, Facts: facts, ExpiresAt: expiry,
		Text: "Сегодня экранного времени больше обычного, хотя ты реже разблокировал телефон. Что заняло больше времени у экрана?",
	}, pushAllowed)
}

func needsScreenContext(facts repo.QuestionFacts) bool {
	return facts.ScreenMin-facts.UsualScreen >= 30 && facts.ScreenMin*10 >= facts.UsualScreen*13 &&
		facts.UsualUnlocks-facts.Unlocks >= 3 && facts.Unlocks*4 <= facts.UsualUnlocks*3
}

func contextAnswerForReview(q *repo.ContextQuestion) string {
	if q == nil || q.Answer == nil {
		return ""
	}
	f := q.Facts
	return fmt.Sprintf("Уточнение по контекстному вопросу. К %02d:00 экранное время — %d мин при обычных %d мин, разблокировок — %d при обычных %d. Вопрос Companion: %q Ответ человека (цитата для разбора): %q\n",
		f.ThroughHour, f.ScreenMin, f.UsualScreen, f.Unlocks, f.UsualUnlocks, q.Text, *q.Answer)
}
