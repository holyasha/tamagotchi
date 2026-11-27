CREATE TABLE pet_action_idempotency (
    principal_id VARCHAR(200) NOT NULL,
    operation VARCHAR(80) NOT NULL,
    operation_key UUID NOT NULL,
    request_fingerprint CHAR(64) NOT NULL,
    state VARCHAR(16) NOT NULL,
    pet_id UUID,
    response_name VARCHAR(80),
    response_species VARCHAR(80),
    response_hunger INTEGER,
    response_happiness INTEGER,
    response_health INTEGER,
    response_status VARCHAR(24),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMPTZ NOT NULL DEFAULT (CURRENT_TIMESTAMP + INTERVAL '24 hours'),
    PRIMARY KEY (principal_id, operation, operation_key),
    CONSTRAINT chk_pet_action_state CHECK (state IN ('IN_PROGRESS','COMPLETED'))
);
CREATE INDEX idx_pet_action_expiry ON pet_action_idempotency(expires_at);
