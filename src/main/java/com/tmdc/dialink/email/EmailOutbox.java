package com.tmdc.dialink.email;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Transactional outbox for email. {@link #queue} writes the message in the caller's
 * transaction, so an email exists exactly when the change it reports was committed. It is
 * sent right after commit on a background thread, and {@link #sendDue} (every minute, see
 * MaintenanceJobs) retries anything that failed or was left behind by a stopped instance.
 * Each send locks its row with SKIP LOCKED, so instances never send one email twice.
 */
@Service
public class EmailOutbox {

    private static final Logger log = LoggerFactory.getLogger(EmailOutbox.class);

    static final int MAX_ATTEMPTS = 8;
    private static final int BATCH = 20;

    private final OutboxEmailRepository outbox;
    private final MailTransport transport;
    private final TaskExecutor executor;
    private final TransactionTemplate ownTransaction;
    private final Clock clock;

    public EmailOutbox(OutboxEmailRepository outbox, MailTransport transport,
                       @Qualifier("applicationTaskExecutor") TaskExecutor executor,
                       PlatformTransactionManager transactions, Clock clock) {
        this.outbox = outbox;
        this.transport = transport;
        this.executor = executor;
        this.ownTransaction = new TransactionTemplate(transactions);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
    }

    /** Queues the message in the current transaction; it is sent once that transaction commits. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void queue(EmailMessage message) {
        UUID id = outbox.save(OutboxEmail.queue(message, clock.instant())).getId();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                executor.execute(() -> sendOne(id));
            }
        });
    }

    /** Sends everything due; returns how many went out. */
    public int sendDue() {
        int sent = 0;
        List<UUID> due;
        do {
            due = ownTransaction.execute(status -> outbox.lockDue(clock.instant(), BATCH).stream()
                    .map(email -> attempt(email) ? email.getId() : null)
                    .toList());
            sent += (int) due.stream().filter(java.util.Objects::nonNull).count();
        } while (due.size() == BATCH);
        return sent;
    }

    /** Deletes sent emails after a day and abandoned ones after a week. */
    @Transactional
    public int purgeFinished() {
        Instant now = clock.instant();
        return outbox.deleteFinishedBefore(now.minus(Duration.ofDays(1)), now.minus(Duration.ofDays(7)));
    }

    void sendOne(UUID id) {
        try {
            ownTransaction.executeWithoutResult(status -> outbox.lockUnsent(id).forEach(this::attempt));
        } catch (RuntimeException e) {
            // The row stays due; the next sweep retries it.
            log.warn("Sending email {} failed ({}); it will be retried", id, e.getClass().getSimpleName());
        }
    }

    /** One try inside the locking transaction. Never logs the address or the body. */
    private boolean attempt(OutboxEmail email) {
        Instant now = clock.instant();
        try {
            transport.send(email.message());
            email.markSent(now);
            return true;
        } catch (RuntimeException e) {
            email.markFailed(now, MAX_ATTEMPTS);
            if (email.getFailedAt() != null) {
                log.error("Email {} abandoned after {} attempts ({})", email.getId(), email.getAttempts(),
                        e.getClass().getSimpleName());
            } else {
                log.warn("Email {} failed (attempt {}, {}); retrying from {}", email.getId(), email.getAttempts(),
                        e.getClass().getSimpleName(), email.getSendAfter());
            }
            return false;
        }
    }
}
