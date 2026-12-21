-- Refresh-токены с ротацией. Сам токен не хранится, только его SHA-256.
-- Семейство — это цепочка токенов одного входа по паролю: каждая ротация добавляет строку с тем же family_id.
CREATE TABLE refresh_tokens (
    id                UUID        PRIMARY KEY,
    token_hash        VARCHAR(64) NOT NULL,
    family_id         UUID        NOT NULL,
    user_id           UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    previous_id       UUID        REFERENCES refresh_tokens (id) ON DELETE SET NULL,
    created_at        TIMESTAMPTZ NOT NULL,
    expires_at        TIMESTAMPTZ NOT NULL,
    family_expires_at TIMESTAMPTZ NOT NULL,           -- предельный срок цепочки, одинаковый у всего семейства
    used_at           TIMESTAMPTZ,                    -- токен обменян на следующий
    revoked_at        TIMESTAMPTZ,                    -- токен отозван
    CONSTRAINT uq_refresh_tokens_hash     UNIQUE (token_hash),
    CONSTRAINT chk_refresh_tokens_hash    CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_refresh_tokens_expiry  CHECK (expires_at > created_at AND expires_at <= family_expires_at)
);
CREATE INDEX idx_refresh_tokens_family   ON refresh_tokens (family_id);
CREATE INDEX idx_refresh_tokens_user     ON refresh_tokens (user_id);
CREATE INDEX idx_refresh_tokens_expires  ON refresh_tokens (expires_at);
CREATE INDEX idx_refresh_tokens_previous ON refresh_tokens (previous_id) WHERE previous_id IS NOT NULL;
