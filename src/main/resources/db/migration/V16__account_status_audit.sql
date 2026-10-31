-- Admins suspend, reactivate and deactivate accounts. Every change is recorded here, in the
-- same transaction, with who did it and from where. Append-only like appointment_audit_log.

-- An invite that is withdrawn (deactivated) never got a password; DEACTIVATED is final, so
-- it never needs one.
ALTER TABLE users DROP CONSTRAINT users_password_unless_invited;
ALTER TABLE users ADD CONSTRAINT users_password_unless_invited
  CHECK (password_hash IS NOT NULL OR status IN ('INVITED','DEACTIVATED'));

CREATE TABLE account_status_audit_log (
  id          uuid PRIMARY KEY,
  user_id     uuid NOT NULL REFERENCES users(id),
  old_status  varchar(16) NOT NULL,
  new_status  varchar(16) NOT NULL,
  changed_by  uuid NOT NULL REFERENCES users(id),
  changed_at  timestamptz NOT NULL DEFAULT now(),
  request_id  varchar(64),
  ip_address  inet
);
CREATE INDEX ix_account_status_audit_user ON account_status_audit_log(user_id);
CREATE INDEX ix_account_status_audit_changed_by ON account_status_audit_log(changed_by);

CREATE FUNCTION forbid_append_only_mutation() RETURNS trigger AS $$
BEGIN
  RAISE EXCEPTION '% is append-only', TG_TABLE_NAME;
END; $$ LANGUAGE plpgsql;

CREATE TRIGGER trg_account_status_audit_no_update_delete
  BEFORE UPDATE OR DELETE ON account_status_audit_log
  FOR EACH ROW EXECUTE FUNCTION forbid_append_only_mutation();

CREATE TRIGGER trg_account_status_audit_no_truncate
  BEFORE TRUNCATE ON account_status_audit_log
  FOR EACH STATEMENT EXECUTE FUNCTION forbid_append_only_mutation();

DO $$
DECLARE
  app text := '${app_db_role}';
BEGIN
  IF app = '' OR app = current_user THEN
    RAISE NOTICE 'No separate application role configured; skipping grants.';
    RETURN;
  END IF;
  EXECUTE format('GRANT SELECT, INSERT ON account_status_audit_log TO %I', app);
END $$;
