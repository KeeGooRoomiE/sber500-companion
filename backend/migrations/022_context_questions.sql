CREATE TABLE context_questions (
    id BIGSERIAL PRIMARY KEY,
    user_id TEXT NOT NULL REFERENCES users(id),
    date DATE NOT NULL,
    text TEXT NOT NULL,
    facts JSONB NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    push_allowed BOOLEAN NOT NULL DEFAULT FALSE,
    push_claimed_at TIMESTAMPTZ,
    answer TEXT,
    answer_request_id TEXT,
    UNIQUE (user_id, date)
);

CREATE INDEX context_questions_pending_push
    ON context_questions (expires_at, id)
    WHERE push_allowed AND push_claimed_at IS NULL AND answer IS NULL;

ALTER TABLE reviews ADD COLUMN context_answer_id BIGINT NOT NULL DEFAULT 0;
