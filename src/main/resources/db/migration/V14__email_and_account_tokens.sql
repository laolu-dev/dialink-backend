-- Email (OPEN_QUESTIONS #22): verified addresses, single-use account links and an outbox.
-- Additive for the running release.

-- Patients prove they own their address before they can book. Accounts that existed before
-- verification (dev test data; prod has none) count as verified.
ALTER TABLE users ADD COLUMN email_verified_at timestamptz;
UPDATE users SET email_verified_at = created_at WHERE status <> 'INVITED';

-- Links sent by email: verify an address, reset a password. Only the SHA-256 hash of the
-- token is stored; single use, short-lived, and issuing a new one revokes the old.
CREATE TABLE account_tokens (
  id          uuid PRIMARY KEY,
  user_id     uuid NOT NULL REFERENCES users(id),
  purpose     varchar(16) NOT NULL CHECK (purpose IN ('VERIFY_EMAIL','RESET_PASSWORD')),
  token_hash  char(64) NOT NULL UNIQUE,
  expires_at  timestamptz NOT NULL,
  used_at     timestamptz,
  revoked_at  timestamptz,
  created_at  timestamptz NOT NULL DEFAULT now(),
  CHECK (used_at IS NULL OR revoked_at IS NULL)
);
CREATE INDEX ix_account_tokens_user ON account_tokens(user_id);
CREATE INDEX ix_account_tokens_expires_at ON account_tokens(expires_at);

-- Emails are written here in the same transaction as the change they report, then sent
-- after commit and retried until they go out. The body can hold a reset link, so it is
-- encrypted like PHI; rows are deleted a day after sending.
CREATE TABLE email_outbox (
  id          uuid PRIMARY KEY,
  recipient   varchar(320) NOT NULL,
  subject     varchar(200) NOT NULL,
  body        bytea NOT NULL,
  attempts    int NOT NULL DEFAULT 0,
  send_after  timestamptz NOT NULL,
  sent_at     timestamptz,
  failed_at   timestamptz,
  created_at  timestamptz NOT NULL DEFAULT now(),
  CHECK (sent_at IS NULL OR failed_at IS NULL)
);
COMMENT ON COLUMN email_outbox.body IS 'AES-256-GCM, key version byte || nonce || ciphertext || tag';
CREATE INDEX ix_email_outbox_due ON email_outbox(send_after) WHERE sent_at IS NULL AND failed_at IS NULL;

DO $$
DECLARE
  app text := '${app_db_role}';
BEGIN
  IF app = '' OR app = current_user THEN
    RAISE NOTICE 'No separate application role configured; skipping grants.';
    RETURN;
  END IF;
  EXECUTE format('GRANT SELECT, INSERT, UPDATE, DELETE ON account_tokens, email_outbox TO %I', app);
END $$;
