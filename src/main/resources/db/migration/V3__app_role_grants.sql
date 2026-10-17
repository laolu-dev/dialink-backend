-- Least-privilege grants for the application's runtime role (spec 5.2).
-- Migrations run as the schema owner; the app connects as ${app_db_role}.
-- Skipped when no separate app role is configured (local dev with one user).
-- Every later migration that adds a table must grant on it explicitly.
DO $$
DECLARE
  app text := '${app_db_role}';
BEGIN
  IF app = '' OR app = current_user THEN
    RAISE NOTICE 'No separate application role configured; skipping grants.';
    RETURN;
  END IF;

  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = app) THEN
    RAISE EXCEPTION 'Application role % does not exist', app;
  END IF;
  IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = app AND (rolsuper OR rolbypassrls)) THEN
    RAISE EXCEPTION 'Application role % must not be a superuser or bypass RLS', app;
  END IF;

  EXECUTE format('GRANT USAGE ON SCHEMA public TO %I', app);

  -- Users and appointments are soft-deleted only: no DELETE.
  EXECUTE format('GRANT SELECT, INSERT, UPDATE ON users, patient_profiles, provider_profiles, appointments TO %I', app);

  -- Operational tables the app legitimately prunes.
  EXECUTE format('GRANT SELECT, INSERT, UPDATE, DELETE ON provider_schedules, refresh_tokens, idempotency_keys TO %I', app);

  -- Audit trail is append-only for the app.
  EXECUTE format('GRANT SELECT, INSERT ON appointment_audit_log TO %I', app);
END $$;
