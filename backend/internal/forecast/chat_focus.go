package forecast

import "time"

type chatFocus string

const (
	focusToday  chatFocus = "today"
	focusWeek   chatFocus = "week"
	focusHabits chatFocus = "habits"
)

func preparedChatFocus(text string) chatFocus {
	switch chatWords(text) {
	case "что у меня происходило сегодня":
		return focusToday
	case "что можешь рассказать за неделю":
		return focusWeek
	case "какие привычки у меня видишь":
		return focusHabits
	default:
		return ""
	}
}

func (focus chatFocus) window(today time.Time, text string) (from, until time.Time) {
	switch focus {
	case focusToday:
		return today, today
	case focusWeek:
		return today.AddDate(0, 0, -6), today
	case focusHabits:
		return today.AddDate(0, 0, -30), today.AddDate(0, 0, -1)
	default:
		until = today
		if s := explicitDate.FindString(text); s != "" {
			if date, err := time.Parse(time.DateOnly, s); err == nil && !date.After(today) {
				until = date
			}
		}
		return until.AddDate(0, 0, -29), until
	}
}
