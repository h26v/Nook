-- Until now contacts were one-directional, like a phone book, and nobody had to agree. From here on they are
-- friendships: always one row in each direction, made when the other person accepts a request.
CREATE TABLE friend_requests (
    from_id     UUID    NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    to_id       UUID    NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    -- The sender found this person by phone number, so they may keep seeing it (see contacts.knows_phone).
    knows_phone BOOLEAN NOT NULL DEFAULT FALSE,
    created_at  BIGINT  NOT NULL,
    PRIMARY KEY (from_id, to_id),
    CHECK (from_id <> to_id)
);
CREATE INDEX friend_requests_to_idx ON friend_requests (to_id);

-- People who have both written in their direct chat are friends already, even if only one had added the other.
INSERT INTO contacts (owner_id, contact_id, created_at, knows_phone)
SELECT c.contact_id, c.owner_id, c.created_at, FALSE
FROM contacts c
JOIN conversations d ON d.direct_key IN (c.owner_id || ':' || c.contact_id, c.contact_id || ':' || c.owner_id)
WHERE EXISTS (SELECT 1 FROM messages m WHERE m.conversation_id = d.id AND m.sender_id = c.owner_id)
  AND EXISTS (SELECT 1 FROM messages m WHERE m.conversation_id = d.id AND m.sender_id = c.contact_id)
ON CONFLICT DO NOTHING;

-- Everyone else who was added by one side only gets asked.
INSERT INTO friend_requests (from_id, to_id, knows_phone, created_at)
SELECT c.owner_id, c.contact_id, c.knows_phone, c.created_at
FROM contacts c
WHERE NOT EXISTS (SELECT 1 FROM contacts r WHERE r.owner_id = c.contact_id AND r.contact_id = c.owner_id);

DELETE FROM contacts c USING friend_requests r WHERE r.from_id = c.owner_id AND r.to_id = c.contact_id;
