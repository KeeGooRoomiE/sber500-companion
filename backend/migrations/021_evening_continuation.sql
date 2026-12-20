ALTER TABLE morning_messages
    ADD COLUMN morning_observation JSONB,
    ADD COLUMN evening_continuation JSONB;

ALTER TABLE reviews ADD COLUMN evening_continuation_used BOOLEAN NOT NULL DEFAULT FALSE;
