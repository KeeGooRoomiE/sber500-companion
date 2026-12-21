package repo

import (
	"context"
	"time"
)

type MorningObservation struct {
	Signal      string `json:"signal"`
	Timezone    string `json:"timezone"`
	FirstUnlock string `json:"first_unlock"`
	UsualUnlock string `json:"usual_unlock"`
}

type EveningContinuation struct {
	ThroughHour int `json:"through_hour"`
	ScreenMin   int `json:"screen_min"`
	UsualMin    int `json:"usual_min"`
}

// Keep the first published comparison so retries and the day review refer to the same fact.
func (r *MorningRepo) SaveObservation(ctx context.Context, userID string, date time.Time, observation MorningObservation) (*MorningObservation, error) {
	var saved MorningObservation
	err := r.db.QueryRow(ctx, `
		UPDATE morning_messages
		SET morning_observation = COALESCE(morning_observation, $3::jsonb)
		WHERE user_id = $1 AND date = $2 AND message <> ''
		RETURNING morning_observation
	`, userID, date, observation).Scan(&saved)
	return &saved, err
}

func (r *MorningRepo) SaveContinuation(ctx context.Context, userID string, date time.Time, continuation EveningContinuation) (*EveningContinuation, error) {
	var saved EveningContinuation
	err := r.db.QueryRow(ctx, `
		UPDATE morning_messages
		SET evening_continuation = COALESCE(evening_continuation, $3::jsonb)
		WHERE user_id = $1 AND date = $2 AND morning_observation IS NOT NULL
		RETURNING evening_continuation
	`, userID, date, continuation).Scan(&saved)
	return &saved, err
}
