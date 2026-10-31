-- Appointment reminders: when the patient was reminded of a confirmed appointment, so each
-- appointment is reminded once even with several instances running the job. Additive.
ALTER TABLE appointments ADD COLUMN reminder_sent_at timestamptz;

-- The reminder job looks for confirmed, unreminded appointments starting soon.
CREATE INDEX ix_appointments_reminder_due ON appointments(start_time)
  WHERE status = 'CONFIRMED' AND reminder_sent_at IS NULL AND deleted_at IS NULL;
