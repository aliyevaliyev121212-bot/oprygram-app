-- FocusGram: отдельная роль ADMIN с ограниченными полномочиями.
-- OWNER проверяется по users.role и не зависит от этой таблицы.

CREATE TABLE IF NOT EXISTS admin_permissions (
    user_id          BIGINT PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    can_ban          BOOLEAN NOT NULL DEFAULT FALSE,
    can_unban        BOOLEAN NOT NULL DEFAULT FALSE,
    can_grant_stars  BOOLEAN NOT NULL DEFAULT FALSE,
    can_grant_gift   BOOLEAN NOT NULL DEFAULT FALSE,
    updated_by       BIGINT REFERENCES users (id),
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);
