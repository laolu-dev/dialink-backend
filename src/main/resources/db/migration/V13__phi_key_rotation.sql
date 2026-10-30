-- PHI key rotation (OPEN_QUESTIONS #4). The re-encryption job (PhiReencryptionJob) runs
-- outside any request, so RLS would hide every row from it. It sets dialink.role = 'SYSTEM'
-- for its own transactions only, and these policies let that role read and rewrite rows
-- of the two RLS tables. Permissive policies are OR-ed with the existing ones; no access
-- token can carry SYSTEM (roles come from users.role, which is limited to
-- PATIENT/PROVIDER/ADMIN), so callers gain nothing from this.

CREATE POLICY patient_profiles_system_read ON patient_profiles FOR SELECT
  USING (current_setting('dialink.role', true) = 'SYSTEM');

CREATE POLICY patient_profiles_system_update ON patient_profiles FOR UPDATE
  USING (current_setting('dialink.role', true) = 'SYSTEM')
  WITH CHECK (current_setting('dialink.role', true) = 'SYSTEM');

CREATE POLICY appointments_system_read ON appointments FOR SELECT
  USING (current_setting('dialink.role', true) = 'SYSTEM');

CREATE POLICY appointments_system_update ON appointments FOR UPDATE
  USING (current_setting('dialink.role', true) = 'SYSTEM')
  WITH CHECK (current_setting('dialink.role', true) = 'SYSTEM');

-- Re-encrypting a value does not change what it says, so it must not look like an edit:
-- writes made as SYSTEM keep the row's updated_at.
CREATE OR REPLACE FUNCTION set_updated_at() RETURNS trigger AS $$
BEGIN
  IF current_setting('dialink.role', true) = 'SYSTEM' THEN
    NEW.updated_at := OLD.updated_at;
  ELSE
    NEW.updated_at := now();
  END IF;
  RETURN NEW;
END; $$ LANGUAGE plpgsql;
