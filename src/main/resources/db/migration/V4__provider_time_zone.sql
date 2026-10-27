-- Schedule windows (provider_schedules.start_time/end_time) are local times of day.
-- Booking needs the provider's IANA time zone to place a timestamptz slot in them.
-- Additive with a default, so it is safe to apply while the previous release runs.
ALTER TABLE provider_profiles
  ADD COLUMN time_zone varchar(64) NOT NULL DEFAULT 'UTC';

COMMENT ON COLUMN provider_profiles.time_zone IS 'IANA zone id, e.g. Africa/Lagos; validated by the application';
