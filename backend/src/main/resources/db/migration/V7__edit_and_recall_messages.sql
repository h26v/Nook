-- Recalling removes a message for everyone: its content is erased and only the fact that it was sent remains.
ALTER TABLE messages ADD COLUMN edited_at BIGINT;
ALTER TABLE messages ADD COLUMN recalled_at BIGINT;

-- Messages someone deleted for themselves only.
CREATE TABLE hidden_messages (
    user_id    UUID   NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    message_id BIGINT NOT NULL REFERENCES messages (id) ON DELETE CASCADE,
    PRIMARY KEY (user_id, message_id)
);
