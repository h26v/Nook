-- Initial schema for the Nook chat back end.
-- Times are stored as epoch milliseconds (BIGINT) to match the API contract.

CREATE TABLE users (
    id            UUID PRIMARY KEY,
    name          VARCHAR(80)  NOT NULL,
    -- E.164, normalized with the same rules as the Android app (PhoneNumbers.kt).
    phone         VARCHAR(16)  NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    bio           VARCHAR(160) NOT NULL DEFAULT '',
    avatar_url    TEXT,
    created_at    BIGINT       NOT NULL
);

-- One row per "owner added contact" edge. Contacts are one-directional, like a phone book.
CREATE TABLE contacts (
    owner_id   UUID   NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    contact_id UUID   NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    created_at BIGINT NOT NULL,
    PRIMARY KEY (owner_id, contact_id),
    CHECK (owner_id <> contact_id)
);

CREATE TABLE conversations (
    id         UUID PRIMARY KEY,
    is_group   BOOLEAN     NOT NULL,
    title      VARCHAR(48) NOT NULL DEFAULT '',
    -- For direct chats only: "<smaller user id>:<larger user id>", so opening a direct chat is idempotent.
    direct_key VARCHAR(80) UNIQUE,
    created_by UUID        NOT NULL REFERENCES users (id),
    created_at BIGINT      NOT NULL,
    CHECK (is_group OR direct_key IS NOT NULL)
);

CREATE TABLE conversation_members (
    conversation_id UUID    NOT NULL REFERENCES conversations (id) ON DELETE CASCADE,
    user_id         UUID    NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    -- Pinning is a per-member preference.
    pinned          BOOLEAN NOT NULL DEFAULT FALSE,
    joined_at       BIGINT  NOT NULL,
    PRIMARY KEY (conversation_id, user_id)
);
CREATE INDEX conversation_members_user_idx ON conversation_members (user_id);

CREATE TABLE messages (
    id              BIGSERIAL PRIMARY KEY,
    -- Generated on the device so an optimistic message can be matched with the stored copy.
    client_id       VARCHAR(64) NOT NULL,
    conversation_id UUID        NOT NULL REFERENCES conversations (id) ON DELETE CASCADE,
    sender_id       UUID        NOT NULL REFERENCES users (id),
    sent_at         BIGINT      NOT NULL,
    type            VARCHAR(8)  NOT NULL CHECK (type IN ('text', 'photo', 'file', 'voice')),
    text            TEXT,
    -- Attachment fields, used depending on type.
    attachment_url  TEXT,
    file_name       VARCHAR(255),
    size_bytes      BIGINT,
    width           INT,
    height          INT,
    seconds         INT,
    UNIQUE (sender_id, client_id)
);
CREATE INDEX messages_conversation_idx ON messages (conversation_id, id);

-- Read pointer per member: everything up to and including up_to_message_id has been read.
CREATE TABLE message_reads (
    conversation_id   UUID   NOT NULL REFERENCES conversations (id) ON DELETE CASCADE,
    user_id           UUID   NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    up_to_message_id  BIGINT NOT NULL,
    read_at           BIGINT NOT NULL,
    PRIMARY KEY (conversation_id, user_id)
);

CREATE TABLE call_logs (
    id              VARCHAR(64) PRIMARY KEY,
    conversation_id UUID    NOT NULL REFERENCES conversations (id) ON DELETE CASCADE,
    caller_id       UUID    NOT NULL REFERENCES users (id),
    video           BOOLEAN NOT NULL,
    started_at      BIGINT  NOT NULL,
    answered_at     BIGINT,
    ended_at        BIGINT
);
CREATE INDEX call_logs_conversation_idx ON call_logs (conversation_id);
