package api

import (
	"context"
	"fmt"
	"slices"
	"strconv"
	"strings"
	"time"

	"github.com/KeeGooRoomiE/sber500-companion/backend/internal/repo"
)

const yearRecapID = "year-recap-2026"
const minRecapMetricDays = 7

func recapWindow(now time.Time, version string, schedule StorySchedule) (time.Time, time.Time, bool) {
	if !schedule.Enabled || !supportsRecap(version) {
		return time.Time{}, time.Time{}, false
	}
	start, err := time.Parse(time.RFC3339, schedule.StartsAt)
	if err != nil {
		return time.Time{}, time.Time{}, false
	}
	end, err := time.Parse(time.RFC3339, schedule.EndsAt)
	return start, end, err == nil && !now.Before(start) && now.Before(end)
}

func supportsRecap(version string) bool {
	parts := strings.Split(strings.TrimSuffix(strings.TrimSpace(version), "-a9"), ".")
	if len(parts) != 3 {
		return false
	}
	var value [3]int
	for i, part := range parts {
		n, err := strconv.Atoi(part)
		if err != nil || n < 0 {
			return false
		}
		value[i] = n
	}
	return value[0] > 1 || (value[0] == 1 && value[1] >= 2)
}

func (h *Handler) yearRecap(ctx context.Context, userID string, now time.Time, version string, schedule StorySchedule) (*storyDetail, error) {
	start, end, open := recapWindow(now, version, schedule)
	if !open || userID == "" {
		return nil, nil
	}
	yearStart := time.Date(2026, 1, 1, 0, 0, 0, 0, time.UTC)
	y, m, d := start.In(time.FixedZone("MSK", 3*3600)).Date()
	cutoff := time.Date(y, m, d, 0, 0, 0, 0, time.UTC)
	if yearEnd := yearStart.AddDate(1, 0, 0); cutoff.After(yearEnd) {
		cutoff = yearEnd
	}
	days, err := h.daily.RecapDays(ctx, userID, yearStart, cutoff)
	if err != nil {
		return nil, err
	}
	minDays := schedule.MinObservedDays
	if minDays <= 0 {
		minDays = 21
	}
	cards := buildRecapCards(days, max(minDays, minRecapMetricDays))
	if len(cards) == 0 {
		return nil, nil
	}
	return &storyDetail{
		storyCover: storyCover{
			ID: yearRecapID, Title: "Итоги года", Cover: "recap", Version: "2026",
			ValidForMS: end.Sub(now).Milliseconds(),
		},
		Cards: cards, Exportable: true,
	}, nil
}

type recapSample struct {
	date  time.Time
	value int
}

func buildRecapCards(days []repo.RecapDay, minDays int) []storyCard {
	var first, last time.Time
	var screen, sleep, steps []recapSample
	checkIns := map[string]int{}
	observed := 0
	for _, day := range days {
		hasScreen := day.ScreenMin != nil && *day.ScreenMin >= 0 && *day.ScreenMin <= 1440 &&
			(*day.ScreenMin > 0 || (day.Unlocks != nil && *day.Unlocks > 0))
		hasSleep := day.SleepMin != nil && *day.SleepMin > 0 && *day.SleepMin <= 1440
		hasSteps := day.Steps != nil && *day.Steps > 0
		feel := ""
		if day.DayFeel != nil {
			feel = strings.ToLower(*day.DayFeel)
		}
		hasMark := feel == "ok" || feel == "meh" || feel == "hard"
		if !(hasScreen || hasSleep || hasSteps || hasMark) {
			continue
		}
		if observed == 0 {
			first = day.Date
		}
		last = day.Date
		observed++
		if hasScreen {
			screen = append(screen, recapSample{day.Date, *day.ScreenMin})
		}
		if hasSleep {
			sleep = append(sleep, recapSample{day.Date, *day.SleepMin})
		}
		if hasSteps {
			steps = append(steps, recapSample{day.Date, *day.Steps})
		}
		if hasMark {
			checkIns[feel]++
		}
	}
	if observed < minDays || !last.After(first.AddDate(0, 0, 40)) {
		return nil
	}
	period := recapPeriod(first, last)
	cards := []storyCard{{
		Title: "Твой год с Companion", Theme: "cover", Metric: strconv.Itoa(observed),
		Body: "Дни, за которые есть данные об использовании телефона, сне, движении или оценки дня.", Where: period,
	}}
	if len(screen) >= minRecapMetricDays {
		cards = append(cards, storyCard{
			Title: "Твоё экранное время", Theme: "screen", Metric: recapDuration(sampleMedian(screen)),
			Body: "Медиана экранного времени за день.", Where: recapCoverage(screen),
		})
		if trend := recapScreenTrend(screen); trend != nil {
			cards = append(cards, *trend)
		} else if split := recapScreenWeekend(screen); split != nil {
			cards = append(cards, *split)
		}
	}
	if len(sleep) >= minRecapMetricDays && len(sleep) >= len(steps) {
		cards = append(cards, storyCard{
			Title: "Твой типичный сон", Theme: "sleep", Metric: recapDuration(sampleMedian(sleep)),
			Body: "Медиана по записанным ночам.", Where: recapCoverage(sleep),
		})
	} else if len(steps) >= minRecapMetricDays {
		cards = append(cards, storyCard{
			Title: "Твоё движение", Theme: "walk", Metric: fmt.Sprintf("%d шагов", sampleMedian(steps)),
			Body: "Медиана по дням с записанными шагами.", Where: recapCoverage(steps),
		})
	}
	if n := checkIns["ok"] + checkIns["meh"] + checkIns["hard"]; n >= 3 {
		cards = append(cards, storyCard{
			Title: "Вечерние отметки", Theme: "checkin", Metric: strconv.Itoa(n), Body: "Дни, которые ты оценил.",
			Facts: []storyFact{
				{"Отлично", strconv.Itoa(checkIns["ok"])},
				{"Нормально", strconv.Itoa(checkIns["meh"])},
				{"Тяжело", strconv.Itoa(checkIns["hard"])},
			},
		})
	}
	if len(cards) < 3 {
		return nil
	}
	return append(cards, storyCard{
		Title: "Твой год в карточках", Theme: "cover",
		Body: "Сохрани или отправь одну карточку либо весь набор.", Where: period,
	})
}

func recapScreenTrend(screen []recapSample) *storyCard {
	first, last := screen[0].date, screen[len(screen)-1].date
	earlyUntil, lateFrom := first.AddDate(0, 0, 14), last.AddDate(0, 0, -13)
	if lateFrom.Before(earlyUntil) {
		return nil
	}
	var early, late [7][]int
	for _, sample := range screen {
		weekday := sample.date.Weekday()
		switch {
		case sample.date.Before(earlyUntil):
			early[weekday] = append(early[weekday], sample.value)
		case !sample.date.Before(lateFrom):
			late[weekday] = append(late[weekday], sample.value)
		}
	}
	var a, b []int
	for i := range early {
		count := min(len(early[i]), len(late[i]))
		a = append(a, early[i][:count]...)
		b = append(b, late[i][len(late[i])-count:]...)
	}
	if len(a) < minRecapMetricDays {
		return nil
	}
	return &storyCard{
		Title: "Как менялось экранное время", Theme: "morning",
		Body: fmt.Sprintf("Сравнили по %d дней с одинаковой долей будней и выходных.", len(a)),
		Facts: []storyFact{
			{recapPeriod(first, earlyUntil.AddDate(0, 0, -1)), recapDuration(intMedian(a))},
			{recapPeriod(lateFrom, last), recapDuration(intMedian(b))},
		},
	}
}

func recapScreenWeekend(screen []recapSample) *storyCard {
	var weekdays, weekends []int
	for _, sample := range screen {
		if sample.date.Weekday() == time.Saturday || sample.date.Weekday() == time.Sunday {
			weekends = append(weekends, sample.value)
		} else {
			weekdays = append(weekdays, sample.value)
		}
	}
	if len(weekdays) < minRecapMetricDays || len(weekends) < 4 {
		return nil
	}
	return &storyCard{
		Title: "Будни и выходные", Theme: "morning", Body: "Медиана экранного времени по будням и выходным.",
		Facts: []storyFact{
			{fmt.Sprintf("Будни · %d дн.", len(weekdays)), recapDuration(intMedian(weekdays))},
			{fmt.Sprintf("Выходные · %d дн.", len(weekends)), recapDuration(intMedian(weekends))},
		}, Where: recapPeriod(screen[0].date, screen[len(screen)-1].date),
	}
}

func sampleMedian(samples []recapSample) int {
	values := make([]int, 0, len(samples))
	for _, sample := range samples {
		values = append(values, sample.value)
	}
	return intMedian(values)
}

func intMedian(values []int) int {
	slices.Sort(values)
	return (values[(len(values)-1)/2] + values[len(values)/2] + 1) / 2
}

func recapDuration(minutes int) string {
	if minutes < 60 {
		return fmt.Sprintf("%d мин", minutes)
	}
	return fmt.Sprintf("%d ч %02d мин", minutes/60, minutes%60)
}

func recapPeriod(first, last time.Time) string {
	return first.Format("02.01") + " — " + last.Format("02.01.2006")
}

func recapCoverage(samples []recapSample) string {
	return fmt.Sprintf("%s · %d дн.", recapPeriod(samples[0].date, samples[len(samples)-1].date), len(samples))
}
