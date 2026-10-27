-- Booking limits and rescheduling (OPEN_QUESTIONS #28).

-- A patient cannot be in two places at once: no overlapping active appointments for one
-- patient, even with different providers. Same shape as no_provider_overlap (V2).
ALTER TABLE appointments ADD CONSTRAINT no_patient_overlap EXCLUDE USING gist (
  patient_id WITH =,
  tstzrange(start_time, end_time) WITH &&
) WHERE (status IN ('REQUESTED','CONFIRMED') AND deleted_at IS NULL);

-- A rescheduled appointment points at the one it replaced (which is CANCELLED).
ALTER TABLE appointments ADD COLUMN rescheduled_from uuid REFERENCES appointments(id);
CREATE INDEX ix_appointments_rescheduled_from ON appointments(rescheduled_from);

-- When a provider is busy, for the free-slots endpoint. RLS hides other patients'
-- appointments from a patient, so this runs as its owner (SECURITY DEFINER) and returns
-- only start and end times of active appointments: never who, why or which appointment.
CREATE FUNCTION provider_busy_ranges(p_provider uuid, p_from timestamptz, p_to timestamptz)
RETURNS TABLE (start_time timestamptz, end_time timestamptz)
LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = pg_catalog, public AS $$
BEGIN
  IF p_to <= p_from OR p_to - p_from > interval '32 days' THEN
    RAISE EXCEPTION 'provider_busy_ranges: range must be positive and at most 32 days';
  END IF;
  RETURN QUERY
    SELECT a.start_time, a.end_time FROM appointments a
    WHERE a.provider_id = p_provider
      AND a.status IN ('REQUESTED','CONFIRMED') AND a.deleted_at IS NULL
      AND a.start_time < p_to AND a.end_time > p_from
    ORDER BY a.start_time;
END $$;
REVOKE ALL ON FUNCTION provider_busy_ranges(uuid, timestamptz, timestamptz) FROM PUBLIC;

DO $$
DECLARE
  app text := '${app_db_role}';
BEGIN
  IF app = '' OR app = current_user THEN
    RAISE NOTICE 'No separate application role configured; skipping grants.';
    RETURN;
  END IF;
  EXECUTE format('GRANT EXECUTE ON FUNCTION provider_busy_ranges(uuid, timestamptz, timestamptz) TO %I', app);
END $$;
