-- FocusGram V6: Группы, каналы и восстановление доступа (резервный recovery-ключ и сброс через Telegram ID).

ALTER TABLE users
    ADD COLUMN IF NOT EXISTS recovery_key_hash VARCHAR(64);

ALTER TABLE auth_codes
    ALTER COLUMN virtual_number TYPE VARCHAR(32);

ALTER TABLE auth_codes
    DROP CONSTRAINT IF EXISTS auth_codes_purpose_check;

ALTER TABLE auth_codes
    ADD CONSTRAINT auth_codes_purpose_check CHECK (purpose IN ('REGISTER', 'LOGIN', 'RESET_PASSWORD'));

CREATE TABLE rooms (
    id              BIGSERIAL    PRIMARY KEY,
    kind            VARCHAR(16)  NOT NULL CHECK (kind IN ('GROUP', 'CHANNEL')),
    title           VARCHAR(128) NOT NULL,
    username        VARCHAR(32)  UNIQUE,
    description     VARCHAR(500) NOT NULL DEFAULT '',
    avatar_file     VARCHAR(64)  REFERENCES stored_files (name),
    owner_id        BIGINT       NOT NULL REFERENCES users (id),
    is_public       BOOLEAN      NOT NULL DEFAULT TRUE,
    last_message_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_rooms_kind_last ON rooms (kind, last_message_at DESC);

CREATE TABLE room_members (
    room_id          BIGINT      NOT NULL REFERENCES rooms (id) ON DELETE CASCADE,
    user_id          BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    role             VARCHAR(16) NOT NULL DEFAULT 'MEMBER' CHECK (role IN ('OWNER', 'ADMIN', 'MEMBER')),
    last_read_msg_id BIGINT      NOT NULL DEFAULT 0,
    joined_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (room_id, user_id)
);
CREATE INDEX idx_room_members_user ON room_members (user_id, room_id);

CREATE TABLE room_messages (
    id              BIGSERIAL    PRIMARY KEY,
    room_id         BIGINT       NOT NULL REFERENCES rooms (id) ON DELETE CASCADE,
    sender_id       BIGINT       NOT NULL REFERENCES users (id),
    client_msg_id   VARCHAR(64),
    body            TEXT         NOT NULL DEFAULT '',
    attachment_file VARCHAR(64)  REFERENCES stored_files (name),
    attachment_type VARCHAR(16)  NOT NULL DEFAULT 'NONE' CHECK (attachment_type IN ('NONE', 'PHOTO', 'VIDEO', 'DOCUMENT', 'GIFT')),
    attachment_name VARCHAR(255),
    attachment_size BIGINT,
    gift_item_id    BIGINT       REFERENCES gift_items (id),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_room_messages_room ON room_messages (room_id, id DESC);
CREATE UNIQUE INDEX uq_room_messages_client_id ON room_messages (sender_id, client_msg_id) WHERE client_msg_id IS NOT NULL;

ALTER TABLE media_access
    ADD COLUMN IF NOT EXISTS room_id BIGINT REFERENCES rooms (id) ON DELETE CASCADE;
