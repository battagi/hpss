CREATE TABLE roles (
  role_name VARCHAR(24) PRIMARY KEY,
  description VARCHAR(200) NOT NULL
);
CREATE TABLE accounts (
  id VARCHAR(36) PRIMARY KEY,
  email VARCHAR(254) NOT NULL UNIQUE,
  full_name VARCHAR(100) NOT NULL,
  password_hash VARCHAR(100) NOT NULL,
  account_status VARCHAR(24) DEFAULT 'PENDING' NOT NULL,
  email_verified INTEGER DEFAULT 0 NOT NULL,
  failed_attempts INTEGER DEFAULT 0 NOT NULL,
  locked_until TIMESTAMP,
  created_at TIMESTAMP NOT NULL,
  updated_at TIMESTAMP NOT NULL,
  CONSTRAINT ck_account_status CHECK (account_status IN ('PENDING', 'ACTIVE', 'REJECTED', 'DISABLED')),
  CONSTRAINT ck_email_verified CHECK (email_verified IN (0,1))
);
CREATE TABLE account_roles (
  account_id VARCHAR(36) PRIMARY KEY REFERENCES accounts(id),
  role_name VARCHAR(24) NOT NULL REFERENCES roles(role_name)
);
CREATE TABLE api_catalog (
  id VARCHAR(36) PRIMARY KEY,
  api_name VARCHAR(100) NOT NULL UNIQUE,
  description VARCHAR(500),
  enabled INTEGER DEFAULT 1 NOT NULL,
  created_at TIMESTAMP NOT NULL,
  CONSTRAINT ck_api_enabled CHECK (enabled IN (0,1))
);
CREATE TABLE api_versions (
  id VARCHAR(36) PRIMARY KEY,
  api_id VARCHAR(36) NOT NULL REFERENCES api_catalog(id),
  version_label VARCHAR(40) NOT NULL,
  upstream_url VARCHAR(1000) NOT NULL,
  enabled INTEGER DEFAULT 1 NOT NULL,
  CONSTRAINT uq_api_version UNIQUE (api_id,version_label),
  CONSTRAINT ck_version_enabled CHECK (enabled IN (0,1))
);
CREATE TABLE api_keys (
  id VARCHAR(36) PRIMARY KEY,
  owner_id VARCHAR(36) NOT NULL REFERENCES accounts(id),
  key_label VARCHAR(100) NOT NULL,
  key_hash VARCHAR(64) NOT NULL UNIQUE,
  key_prefix VARCHAR(16) NOT NULL,
  expires_at TIMESTAMP,
  revoked_at TIMESTAMP,
  created_at TIMESTAMP NOT NULL
);
CREATE TABLE key_permissions (
  key_id VARCHAR(36) NOT NULL REFERENCES api_keys(id),
  api_version_id VARCHAR(36) NOT NULL REFERENCES api_versions(id),
  PRIMARY KEY (key_id,api_version_id)
);
CREATE TABLE usage_policies (
  id VARCHAR(36) PRIMARY KEY,
  api_version_id VARCHAR(36) NOT NULL REFERENCES api_versions(id),
  policy_name VARCHAR(100) NOT NULL,
  algorithm VARCHAR(32) NOT NULL,
  request_limit INTEGER NOT NULL,
  window_seconds INTEGER NOT NULL,
  CONSTRAINT ck_policy_algorithm CHECK (algorithm IN ('FIXED_WINDOW','SLIDING_WINDOW_LOG','TOKEN_BUCKET','LEAKY_BUCKET')),
  CONSTRAINT ck_policy_limit CHECK (request_limit > 0 AND window_seconds > 0)
);
CREATE TABLE access_rules (
  id VARCHAR(36) PRIMARY KEY,
  api_version_id VARCHAR(36) NOT NULL REFERENCES api_versions(id),
  rule_type VARCHAR(8) NOT NULL,
  subject_type VARCHAR(16) NOT NULL,
  subject_value VARCHAR(254) NOT NULL,
  CONSTRAINT ck_rule_type CHECK (rule_type IN ('ALLOW','BLOCK')),
  CONSTRAINT ck_subject_type CHECK (subject_type IN ('USER','IP','ROLE'))
);
CREATE TABLE request_events (
  event_id VARCHAR(36) PRIMARY KEY,
  occurred_at TIMESTAMP NOT NULL,
  caller_id VARCHAR(36),
  api_version_id VARCHAR(36) REFERENCES api_versions(id),
  http_method VARCHAR(8) NOT NULL,
  http_status INTEGER NOT NULL,
  duration_ms INTEGER NOT NULL,
  rejection_reason VARCHAR(64),
  CONSTRAINT ck_event_status CHECK (http_status BETWEEN 100 AND 599),
  CONSTRAINT ck_event_duration CHECK (duration_ms >= 0)
);
CREATE INDEX idx_accounts_status ON accounts(account_status,created_at);
CREATE INDEX idx_accounts_verified ON accounts(email_verified);
CREATE INDEX idx_keys_owner ON api_keys(owner_id);
CREATE INDEX idx_events_api_time ON request_events(api_version_id,occurred_at);
CREATE INDEX idx_events_status_time ON request_events(http_status,occurred_at);
