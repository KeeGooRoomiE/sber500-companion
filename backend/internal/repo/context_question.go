package repo

import (
	"context"
	"errors"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

type QuestionFacts struct {
	ThroughHour  int `json:"through_hour"`
	ScreenMin    int `json:"screen_min"`
	UsualScreen  int `json:"usual_screen_min"`
	Unlocks      int `json:"unlocks"`
	UsualUnlocks int `json:"usual_unlocks"`
}

type ContextQuestion struct {
	ID        int64
	Date      time.Time
	Text      string
	Facts     QuestionFacts
	ExpiresAt time.Time
	Answer    *string
}

type ContextQuestionRepo struct{ db *pgxpool.Pool }

func NewContextQuestionRepo(db *pgxpool.Pool) *ContextQuestionRepo {
	return &ContextQuestionRepo{db: db}
}

func (r *ContextQuestionRepo) Insert(ctx context.Context, user string, q ContextQuestion, pushAllowed bool) error {
	_, err := r.db.Exec(ctx, `
		INSERT INTO context_questions (user_id, date, text, facts, expires_at, push_allowed)
		SELECT $1, $2::date, $3, $4, $5, $6
		WHERE NOT EXISTS (SELECT 1 FROM checkins WHERE user_id = $1 AND date = $2::date)
		ON CONFLICT (user_id, date) DO NOTHING
	`, user, q.Date, q.Text, q.Facts, q.ExpiresAt, pushAllowed)
	return err
}

func (r *ContextQuestionRepo) Active(ctx context.Context, user string) (*ContextQuestion, error) {
	return scanContextQuestion(r.db.QueryRow(ctx, `
		SELECT q.id, q.date, q.text, q.facts, q.expires_at, q.answer
		FROM context_questions q
		WHERE q.user_id = $1 AND q.answer IS NULL AND q.expires_at > NOW()
		  AND NOT EXISTS (SELECT 1 FROM checkins c WHERE c.user_id = q.user_id AND c.date = q.date)
		ORDER BY q.date DESC LIMIT 1
	`, user))
}

func (r *ContextQuestionRepo) ByID(ctx context.Context, user string, id int64) (*ContextQuestion, error) {
	return scanContextQuestion(r.db.QueryRow(ctx, `
		SELECT id, date, text, facts,
		       CASE WHEN EXISTS (SELECT 1 FROM checkins c WHERE c.user_id = q.user_id AND c.date = q.date)
		            THEN LEAST(q.expires_at, NOW()) ELSE q.expires_at END, answer
		FROM context_questions q WHERE user_id = $1 AND id = $2
	`, user, id))
}

func (r *ContextQuestionRepo) AnswerForDate(ctx context.Context, user string, date time.Time) (*ContextQuestion, error) {
	return scanContextQuestion(r.db.QueryRow(ctx, `
		SELECT id, date, text, facts, expires_at, answer
		FROM context_questions WHERE user_id = $1 AND date = $2 AND answer IS NOT NULL
	`, user, date))
}

func scanContextQuestion(row pgx.Row) (*ContextQuestion, error) {
	q := &ContextQuestion{}
	err := row.Scan(&q.ID, &q.Date, &q.Text, &q.Facts, &q.ExpiresAt, &q.Answer)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, nil
	}
	return q, err
}

// Only the first answer wins. The request ID makes a lost response safe to retry.
func (r *ContextQuestionRepo) Answer(ctx context.Context, user string, id int64, requestID, text string) (bool, error) {
	var stored string
	err := r.db.QueryRow(ctx, `
		UPDATE context_questions q
		SET answer = COALESCE(q.answer, $4), answer_request_id = COALESCE(q.answer_request_id, $3)
		WHERE q.user_id = $1 AND q.id = $2
		  AND (q.answer_request_id = $3 OR (q.answer IS NULL AND q.expires_at > NOW()
		       AND NOT EXISTS (SELECT 1 FROM checkins c WHERE c.user_id = q.user_id AND c.date = q.date)))
		RETURNING answer_request_id
	`, user, id, requestID, text).Scan(&stored)
	if errors.Is(err, pgx.ErrNoRows) {
		return false, nil
	}
	return stored == requestID, err
}

// Claim before dispatch so two processes cannot send the same question. A provider timeout is
// ambiguous, so attempts are never replayed; the pending question remains available in Home.
func (r *ContextQuestionRepo) ClaimPush(ctx context.Context) (PushTarget, int64, time.Time, error) {
	var target PushTarget
	var id int64
	var expires time.Time
	err := r.db.QueryRow(ctx, `
		WITH pending AS (
			SELECT q.id, u.push_token FROM context_questions q JOIN users u ON u.id = q.user_id
			WHERE q.push_allowed AND q.push_claimed_at IS NULL AND q.answer IS NULL AND q.expires_at > NOW()
			  AND u.push_token IS NOT NULL AND u.push_provider = 'rustore'
			  AND NOT EXISTS (SELECT 1 FROM checkins c WHERE c.user_id = q.user_id AND c.date = q.date)
			ORDER BY q.expires_at, q.id LIMIT 1 FOR UPDATE OF q SKIP LOCKED
		)
		UPDATE context_questions q SET push_claimed_at = NOW()
		FROM pending WHERE q.id = pending.id
		RETURNING q.user_id, pending.push_token, q.id, q.expires_at
	`).Scan(&target.UserID, &target.Token, &id, &expires)
	if errors.Is(err, pgx.ErrNoRows) {
		err = nil
	}
	return target, id, expires, err
}
