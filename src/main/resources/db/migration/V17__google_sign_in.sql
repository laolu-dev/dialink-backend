-- Google sign-in for patients: links a Google account (its stable subject id, never the
-- email, which can change) to a Dialink account. Additive for the running release.

-- A patient who signed up with Google has no password until they choose one (forgot
-- password). Providers and admins always have one.
ALTER TABLE users DROP CONSTRAINT users_password_unless_invited;
ALTER TABLE users ADD CONSTRAINT users_password_unless_invited
  CHECK (password_hash IS NOT NULL OR status IN ('INVITED','DEACTIVATED') OR role = 'PATIENT');

CREATE TABLE user_identities (
  id            uuid PRIMARY KEY,
  user_id       uuid NOT NULL REFERENCES users(id),
  provider      varchar(16) NOT NULL CHECK (provider IN ('GOOGLE')),
  subject       varchar(255) NOT NULL,
  created_at    timestamptz NOT NULL,
  last_used_at  timestamptz NOT NULL,
  CONSTRAINT ux_user_identities_subject UNIQUE (provider, subject),
  CONSTRAINT ux_user_identities_user UNIQUE (user_id, provider)
);

DO $$
DECLARE
  app text := '${app_db_role}';
BEGIN
  IF app = '' OR app = current_user THEN
    RAISE NOTICE 'No separate application role configured; skipping grants.';
    RETURN;
  END IF;
  EXECUTE format('GRANT SELECT, INSERT, UPDATE ON user_identities TO %I', app);
END $$;
