CREATE TABLE IF NOT EXISTS login_attempts (
    username_key varchar(64) PRIMARY KEY,
    failed_count integer NOT NULL,
    locked_until timestamp(6),
    last_failure_at timestamp(6) NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_login_attempts_last_failure ON login_attempts (last_failure_at);
