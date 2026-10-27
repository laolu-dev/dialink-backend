-- Row-level security on appointments, and provider read access to their patients' profiles
-- (spec 7, OPEN_QUESTIONS #17 and #21). Same caller context as V5: the transaction-local
-- settings dialink.user_id and dialink.role, set by RowSecurityTransactionManager. Missing
-- context fails closed. The schema owner (migrations) bypasses RLS.
--
-- Constraints are not subject to RLS: the no_provider_overlap exclusion constraint still
-- sees every appointment, so a patient cannot book over a slot held by someone they cannot see.

ALTER TABLE appointments ENABLE ROW LEVEL SECURITY;

-- Its patient, its provider (through their provider profile) or an admin.
CREATE POLICY appointments_participants_read ON appointments FOR SELECT
  USING (
    current_setting('dialink.role', true) = 'ADMIN'
    OR patient_id = nullif(current_setting('dialink.user_id', true), '')::uuid
    OR EXISTS (SELECT 1 FROM provider_profiles p
               WHERE p.id = appointments.provider_id
                 AND p.user_id = nullif(current_setting('dialink.user_id', true), '')::uuid)
  );

-- Status changes and soft deletes. Also governs SELECT ... FOR UPDATE.
CREATE POLICY appointments_participants_update ON appointments FOR UPDATE
  USING (
    current_setting('dialink.role', true) = 'ADMIN'
    OR patient_id = nullif(current_setting('dialink.user_id', true), '')::uuid
    OR EXISTS (SELECT 1 FROM provider_profiles p
               WHERE p.id = appointments.provider_id
                 AND p.user_id = nullif(current_setting('dialink.user_id', true), '')::uuid)
  )
  WITH CHECK (
    current_setting('dialink.role', true) = 'ADMIN'
    OR patient_id = nullif(current_setting('dialink.user_id', true), '')::uuid
    OR EXISTS (SELECT 1 FROM provider_profiles p
               WHERE p.id = appointments.provider_id
                 AND p.user_id = nullif(current_setting('dialink.user_id', true), '')::uuid)
  );

-- Booking: a patient for themselves, or an admin. Providers never insert.
CREATE POLICY appointments_book ON appointments FOR INSERT
  WITH CHECK (
    current_setting('dialink.role', true) = 'ADMIN'
    OR (current_setting('dialink.role', true) = 'PATIENT'
        AND patient_id = nullif(current_setting('dialink.user_id', true), '')::uuid)
  );

-- Read-only, alongside V5's owner-or-admin policy (permissive policies are OR-ed): a provider
-- sees the profile of a patient with a not-cancelled, not-deleted appointment with them. The
-- subquery is itself filtered by the appointments policies above, which give the same answer.
CREATE POLICY patient_profiles_treating_provider_read ON patient_profiles FOR SELECT
  USING (
    current_setting('dialink.role', true) = 'PROVIDER'
    AND EXISTS (SELECT 1 FROM appointments a
                JOIN provider_profiles p ON p.id = a.provider_id
                WHERE a.patient_id = patient_profiles.user_id
                  AND p.user_id = nullif(current_setting('dialink.user_id', true), '')::uuid
                  AND a.deleted_at IS NULL
                  AND a.status <> 'CANCELLED')
  );
