-- Fixed-window request counters for rate limiting (spec 11). Kept in the database, not in
-- memory, so the limit holds across every running app instance. The key is a SHA-256 of
-- "<limit>|<subject>" (subject: client IP or lower-cased email), never the raw value.
-- Rows are purged a day after their window starts (MaintenanceJobs).
CREATE TABLE rate_limit_counters (
  key_hash     char(64) PRIMARY KEY,
  window_start timestamptz NOT NULL,
  hits         int NOT NULL CHECK (hits > 0)
);
CREATE INDEX ix_rate_limit_counters_window_start ON rate_limit_counters(window_start);

DO $$
DECLARE
  app text := '${app_db_role}';
BEGIN
  IF app = '' OR app = current_user THEN
    RAISE NOTICE 'No separate application role configured; skipping grants.';
    RETURN;
  END IF;
  EXECUTE format('GRANT SELECT, INSERT, UPDATE, DELETE ON rate_limit_counters TO %I', app);
END $$;
