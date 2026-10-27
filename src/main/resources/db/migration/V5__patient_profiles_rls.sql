-- Row-level security on patient_profiles (spec 7, defence in depth behind the service checks).
-- The app sets two transaction-local settings at the start of every transaction
-- (RowSecurityTransactionManager): dialink.user_id and dialink.role, from the caller's
-- access token. Without them no row is visible or writable: missing context fails closed.
-- Only the app role is subject to this; the schema owner (migrations) bypasses RLS.
ALTER TABLE patient_profiles ENABLE ROW LEVEL SECURITY;

CREATE POLICY patient_profiles_owner_or_admin ON patient_profiles
  USING (
    current_setting('dialink.role', true) = 'ADMIN'
    OR user_id = nullif(current_setting('dialink.user_id', true), '')::uuid
  )
  WITH CHECK (
    current_setting('dialink.role', true) = 'ADMIN'
    OR user_id = nullif(current_setting('dialink.user_id', true), '')::uuid
  );
