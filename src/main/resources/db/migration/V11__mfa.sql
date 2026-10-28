-- TOTP multi-factor authentication, required for PROVIDER and ADMIN accounts (spec 6,
-- OPEN_QUESTIONS #16, decided 2026-10-28).

-- One authenticator per user. The secret is AES-256-GCM encrypted by the app like PHI
-- (key version byte || nonce || ciphertext || tag). Unconfirmed until the first valid code.
-- last_used_step stops a code from being used twice.
CREATE TABLE mfa_credentials (
  user_id        uuid PRIMARY KEY REFERENCES users(id),
  secret         bytea NOT NULL,
  confirmed_at   timestamptz,
  last_used_step bigint,
  created_at     timestamptz NOT NULL DEFAULT now(),
  updated_at     timestamptz NOT NULL DEFAULT now()
);
CREATE TRIGGER trg_mfa_credentials_updated_at BEFORE UPDATE ON mfa_credentials
  FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- Single-use recovery codes (80 random bits each); only their SHA-256 is stored.
CREATE TABLE mfa_recovery_codes (
  id         uuid PRIMARY KEY,
  user_id    uuid NOT NULL REFERENCES users(id),
  code_hash  char(64) NOT NULL UNIQUE,
  used_at    timestamptz,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_mfa_recovery_codes_user ON mfa_recovery_codes(user_id);

-- The step between a correct password and a correct code. The opaque token is only
-- stored hashed; single use, short-lived, and burned after too many wrong codes.
CREATE TABLE mfa_challenges (
  id         uuid PRIMARY KEY,
  user_id    uuid NOT NULL REFERENCES users(id),
  token_hash char(64) NOT NULL UNIQUE,
  purpose    varchar(8) NOT NULL CHECK (purpose IN ('ENROLL','VERIFY')),
  attempts   int NOT NULL DEFAULT 0,
  expires_at timestamptz NOT NULL,
  used_at    timestamptz,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_mfa_challenges_user ON mfa_challenges(user_id);
CREATE INDEX ix_mfa_challenges_expires_at ON mfa_challenges(expires_at);

-- MFA is now required for providers and admins: end their existing sessions once so each
-- one enrols at the next sign-in. (Access tokens already issued expire within 15 minutes.)
UPDATE refresh_tokens SET revoked = true
WHERE NOT revoked AND user_id IN (SELECT id FROM users WHERE role IN ('PROVIDER','ADMIN'));

DO $$
DECLARE
  app text := '${app_db_role}';
BEGIN
  IF app = '' OR app = current_user THEN
    RAISE NOTICE 'No separate application role configured; skipping grants.';
    RETURN;
  END IF;
  EXECUTE format('GRANT SELECT, INSERT, UPDATE, DELETE ON mfa_credentials, mfa_recovery_codes, mfa_challenges TO %I', app);
END $$;
