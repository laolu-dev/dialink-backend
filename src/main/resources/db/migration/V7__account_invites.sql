-- Invitations replace admin-chosen passwords for accounts an admin creates.
-- An INVITED account has no password and cannot sign in until the person accepts the
-- invite and chooses one. Additive for the running release, which always sets a password.

ALTER TABLE users DROP CONSTRAINT users_status_check;
ALTER TABLE users ADD CONSTRAINT users_status_check
  CHECK (status IN ('ACTIVE','SUSPENDED','DEACTIVATED','INVITED'));

ALTER TABLE users ALTER COLUMN password_hash DROP NOT NULL;
ALTER TABLE users ADD CONSTRAINT users_password_unless_invited
  CHECK (password_hash IS NOT NULL OR status = 'INVITED');

CREATE TABLE account_invites (
  id          uuid PRIMARY KEY,
  user_id     uuid NOT NULL REFERENCES users(id),
  token_hash  char(64) NOT NULL UNIQUE,   -- SHA-256 hex of the raw token; the token is never stored
  expires_at  timestamptz NOT NULL,
  used_at     timestamptz,
  revoked_at  timestamptz,
  created_by  uuid NOT NULL REFERENCES users(id),
  created_at  timestamptz NOT NULL DEFAULT now(),
  CHECK (used_at IS NULL OR revoked_at IS NULL)
);
CREATE INDEX ix_account_invites_user ON account_invites(user_id);
CREATE INDEX ix_account_invites_created_by ON account_invites(created_by);

-- Same rule as V3: the app role gets only what it needs. Invites are kept as a record
-- of who invited whom, so no DELETE.
DO $$
DECLARE
  app text := '${app_db_role}';
BEGIN
  IF app = '' OR app = current_user THEN
    RAISE NOTICE 'No separate application role configured; skipping grants.';
    RETURN;
  END IF;
  EXECUTE format('GRANT SELECT, INSERT, UPDATE ON account_invites TO %I', app);
END $$;
