package com.tmdc.dialink.appointment;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Emails each patient a reminder the day before a confirmed appointment (run every few
 * minutes by MaintenanceJobs). Runs outside any request, so each batch is its own
 * transaction as {@code dialink.role = 'SYSTEM'} (V13), which may read and update
 * appointments past RLS without touching updated_at. SKIP LOCKED and reminder_sent_at make
 * it safe on several instances at once: every appointment is reminded once.
 */
@Service
public class AppointmentReminders {

    /** How long before the start the reminder goes out. */
    public static final Duration AHEAD = Duration.ofHours(24);
    private static final int BATCH = 50;
    private static final String SYSTEM_CONTEXT = "select set_config('dialink.role', 'SYSTEM', true)";

    private final AppointmentRepository appointments;
    private final AppointmentNotifier notifier;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public AppointmentReminders(AppointmentRepository appointments, AppointmentNotifier notifier, JdbcTemplate jdbc,
                                PlatformTransactionManager transactions, Clock clock) {
        this.appointments = appointments;
        this.notifier = notifier;
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    /** @return how many reminders were queued. */
    public int sendDue() {
        int sent = 0;
        int batch;
        do {
            batch = transaction.execute(status -> {
                jdbc.queryForObject(SYSTEM_CONTEXT, String.class);
                Instant now = clock.instant();
                List<Appointment> due = appointments.lockDueReminders(now, now.plus(AHEAD), BATCH);
                for (Appointment appointment : due) {
                    notifier.reminder(appointment);
                    appointment.markReminded(now);
                }
                return due.size();
            });
            sent += batch;
        } while (batch == BATCH);
        return sent;
    }
}
