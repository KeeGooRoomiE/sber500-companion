package forecast

import (
	"context"
	"fmt"
	"time"

	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/repo"
	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/signals"
)

const lateStartSignal = "late_start"

func (g *Generator) ObserveMorning(ctx context.Context, msg *repo.MorningMessage, local time.Time, firstUnlock *string) error {
	if msg.Observation != nil || local.Hour() >= 12 || firstUnlock == nil {
		return nil
	}
	first, err := time.Parse("15:04", *firstUnlock)
	if err != nil || first.Hour()*60+first.Minute() > local.Hour()*60+local.Minute() {
		return nil
	}
	history, err := g.daily.LastN(ctx, msg.UserID, historyDays, msg.Date.AddDate(0, 0, -1))
	if err != nil {
		return err
	}
	day := &repo.DailyData{Date: msg.Date, FirstUnlock: firstUnlock}
	usual, _, samples := signals.LateStart(day, history)
	if samples < 3 {
		return nil
	}
	saved, err := g.morning.SaveObservation(ctx, msg.UserID, msg.Date, repo.MorningObservation{
		Signal: lateStartSignal, Timezone: local.Location().String(),
		FirstUnlock: *firstUnlock, UsualUnlock: usual,
	})
	if err == nil {
		msg.Observation = saved
	}
	return err
}

func MorningReminderText(msg *repo.MorningMessage) string {
	if msg.Observation == nil || msg.Observation.Signal != lateStartSignal {
		return msg.Message
	}
	return msg.Message + "\n\n" + morningObservationText(msg.Observation)
}

func morningObservationText(observation *repo.MorningObservation) string {
	return fmt.Sprintf("Сегодня первая разблокировка в %s. Обычно около %s.", observation.FirstUnlock, observation.UsualUnlock)
}

func (g *Generator) ContinueEvening(ctx context.Context, userID string, date, local time.Time, firstUnlock *string, hourlyScreen []int) (text string, skip bool, err error) {
	checkins, err := g.checkin.Range(ctx, userID, date, date)
	if err != nil {
		return "", false, err
	}
	if checkins[date.Format(time.DateOnly)] != nil {
		return "", true, nil
	}

	msg, err := g.morning.ForDate(ctx, userID, date)
	if err != nil || msg == nil {
		return "", false, err
	}
	if !matchesMorning(msg.Observation, local, firstUnlock) {
		return "", false, nil
	}
	history, err := g.daily.LastN(ctx, userID, historyDays, date.AddDate(0, 0, -1))
	if err != nil {
		return "", false, err
	}
	day := &repo.DailyData{Date: date, HourlyScreen: hourlyScreen}
	comparison := eveningComparison(day, history, local.Hour())
	if comparison == nil {
		return "", false, nil
	}
	if msg.Continuation == nil {
		msg.Continuation, err = g.morning.SaveContinuation(ctx, userID, date, *comparison)
		if err != nil {
			return "", false, err
		}
	}
	return fmt.Sprintf("Утром ты разблокировал телефон позже обычного. К %02d:00 экранное время близко к твоей норме.", msg.Continuation.ThroughHour), false, nil
}

func matchesMorning(observation *repo.MorningObservation, local time.Time, firstUnlock *string) bool {
	return observation != nil && observation.Signal == lateStartSignal && local.Hour() >= 16 &&
		observation.Timezone == local.Location().String() && firstUnlock != nil && observation.FirstUnlock == *firstUnlock
}

func eveningComparison(day *repo.DailyData, history []*repo.DailyData, hour int) *repo.EveningContinuation {
	minutes, usual, ok := signals.ScreenAtHour(day, history, hour)
	tolerance := max(15, usual/5)
	if !ok || minutes < usual-tolerance || minutes > usual+tolerance {
		return nil
	}
	return &repo.EveningContinuation{ThroughHour: hour, ScreenMin: minutes, UsualMin: usual}
}

func eveningReviewContext(msg *repo.MorningMessage) string {
	if msg == nil || msg.Observation == nil || msg.Continuation == nil {
		return ""
	}
	fact := msg.Continuation
	return fmt.Sprintf("Утреннее наблюдение: %s Вечерняя сверка по завершённым часам: к %02d:00 экранное время составило %d мин при обычных %d мин к тому же часу. Это наблюдение об использовании телефона. Первая разблокировка не указывает время пробуждения.\n",
		morningObservationText(msg.Observation), fact.ThroughHour, fact.ScreenMin, fact.UsualMin)
}
