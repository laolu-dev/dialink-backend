-- Appointments with a database-level double-booking guarantee, and an
-- append-only audit trail of status transitions.

CREATE TABLE appointments (
  id          uuid PRIMARY KEY,
  patient_id  uuid NOT NULL REFERENCES users(id),
  provider_id uuid NOT NULL REFERENCES provider_profiles(id),
  start_time  timestamptz NOT NULL,
  end_time    timestamptz NOT NULL,
  status      varchar(16) NOT NULL DEFAULT 'REQUESTED'
              CHECK (status IN ('REQUESTED','CONFIRMED','CANCELLED','COMPLETED','NO_SHOW')),
  reason      bytea,
  created_at  timestamptz NOT NULL DEFAULT now(),
  updated_at  timestamptz NOT NULL DEFAULT now(),
  deleted_at  timestamptz,
  CHECK (end_time > start_time),
  -- No two active appointments for one provider may overlap. Half-open ranges,
  -- so back-to-back slots (10:00-10:30, 10:30-11:00) are allowed.
  CONSTRAINT no_provider_overlap EXCLUDE USING gist (
    provider_id WITH =,
    tstzrange(start_time, end_time) WITH &&
  ) WHERE (status IN ('REQUESTED','CONFIRMED') AND deleted_at IS NULL)
);
COMMENT ON COLUMN appointments.reason IS 'PHI: AES-256-GCM, key version byte || nonce || ciphertext || tag';
CREATE INDEX ix_appointments_patient ON appointments(patient_id);
CREATE INDEX ix_appointments_provider_start ON appointments(provider_id, start_time);
CREATE TRIGGER trg_appointments_updated_at BEFORE UPDATE ON appointments
  FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TABLE appointment_audit_log (
  id             uuid PRIMARY KEY,
  appointment_id uuid NOT NULL REFERENCES appointments(id),
  old_status     varchar(16),
  new_status     varchar(16) NOT NULL,
  changed_by     uuid NOT NULL REFERENCES users(id),
  changed_at     timestamptz NOT NULL DEFAULT now(),
  request_id     varchar(64),
  ip_address     inet
);
CREATE INDEX ix_audit_appointment ON appointment_audit_log(appointment_id);
CREATE INDEX ix_audit_changed_by ON appointment_audit_log(changed_by);

CREATE FUNCTION forbid_audit_mutation() RETURNS trigger AS $$
BEGIN
  RAISE EXCEPTION 'appointment_audit_log is append-only';
END; $$ LANGUAGE plpgsql;

CREATE TRIGGER trg_audit_no_update_delete
  BEFORE UPDATE OR DELETE ON appointment_audit_log
  FOR EACH ROW EXECUTE FUNCTION forbid_audit_mutation();

CREATE TRIGGER trg_audit_no_truncate
  BEFORE TRUNCATE ON appointment_audit_log
  FOR EACH STATEMENT EXECUTE FUNCTION forbid_audit_mutation();
