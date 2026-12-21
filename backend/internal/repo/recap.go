package repo

import (
	"context"
	"time"
)

type RecapDay struct {
	Date      time.Time
	ScreenMin *int
	Unlocks   *int
	SleepMin  *int
	Steps     *int
	DayFeel   *string
}

// RecapDays reads only the inputs for the year cards. App names, profile answers
// and free-form check-in notes are deliberately outside this query.
func (r *DailyRepo) RecapDays(ctx context.Context, userID string, from, until time.Time) ([]RecapDay, error) {
	rows, err := r.db.Query(ctx, `
		WITH usage AS (
			SELECT date, screen_min, unlocks, sleep_min, steps FROM daily_data
			WHERE user_id = $1 AND date >= $2 AND date < $3
		), marks AS (
			SELECT date, day_feel FROM checkins
			WHERE user_id = $1 AND date >= $2 AND date < $3
		)
		SELECT date, screen_min, unlocks, sleep_min, steps, day_feel
		FROM usage FULL JOIN marks USING (date)
		ORDER BY date
	`, userID, from, until)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var days []RecapDay
	for rows.Next() {
		var day RecapDay
		if err := rows.Scan(&day.Date, &day.ScreenMin, &day.Unlocks, &day.SleepMin, &day.Steps, &day.DayFeel); err != nil {
			return nil, err
		}
		days = append(days, day)
	}
	return days, rows.Err()
}
