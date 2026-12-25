CREATE TABLE auth_sessions (
  id VARCHAR(36) PRIMARY KEY,
  account_id VARCHAR(36) NOT NULL REFERENCES accounts(id),
  access_id VARCHAR(36) NOT NULL UNIQUE,
  refresh_hash VARCHAR(64) NOT NULL UNIQUE,
  expires_at TIMESTAMP NOT NULL,
  revoked INTEGER DEFAULT 0 NOT NULL,
  created_at TIMESTAMP NOT NULL,
  CONSTRAINT ck_session_revoked CHECK (revoked IN (0,1))
);
CREATE TABLE action_tokens (
  id VARCHAR(36) PRIMARY KEY,
  account_id VARCHAR(36) NOT NULL REFERENCES accounts(id),
  token_hash VARCHAR(64) NOT NULL UNIQUE,
  purpose VARCHAR(16) NOT NULL,
  expires_at TIMESTAMP NOT NULL,
  consumed_at TIMESTAMP,
  created_at TIMESTAMP NOT NULL,
  CONSTRAINT ck_token_purpose CHECK (purpose IN ('VERIFY_EMAIL','RESET_PASSWORD'))
);
CREATE TABLE audit_events (
  id VARCHAR(36) PRIMARY KEY,
  actor_id VARCHAR(36),
  action_name VARCHAR(40) NOT NULL,
  target_type VARCHAR(24) NOT NULL,
  target_id VARCHAR(36) NOT NULL,
  change_summary VARCHAR(500),
  occurred_at TIMESTAMP NOT NULL
);
CREATE INDEX idx_sessions_account ON auth_sessions(account_id,revoked);
CREATE INDEX idx_sessions_expiry ON auth_sessions(expires_at);
CREATE INDEX idx_tokens_account ON action_tokens(account_id,purpose);
CREATE INDEX idx_tokens_expiry ON action_tokens(expires_at);
CREATE INDEX idx_audit_target ON audit_events(target_id,occurred_at);
CREATE INDEX idx_audit_actor ON audit_events(actor_id,occurred_at);
