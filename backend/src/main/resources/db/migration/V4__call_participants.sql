-- Who took part in a group call, so the history can tell joined, declined and missed apart for each member.
-- One-to-one calls have no rows here; their history comes from call_logs alone.
CREATE TABLE call_participants (
    call_id   VARCHAR(64) NOT NULL REFERENCES call_logs (id) ON DELETE CASCADE,
    user_id   UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    declined  BOOLEAN     NOT NULL DEFAULT FALSE,
    -- First time in and last time out; both NULL for someone who only declined.
    joined_at BIGINT,
    left_at   BIGINT,
    PRIMARY KEY (call_id, user_id)
);
