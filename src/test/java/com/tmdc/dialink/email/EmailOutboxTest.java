package com.tmdc.dialink.email;

import com.tmdc.dialink.support.IntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/** Queued email is sent after commit, retried with back-off, and never sent twice. */
class EmailOutboxTest extends IntegrationTestBase {

    @MockitoBean
    MailTransport transport;

    @Autowired
    EmailOutbox outbox;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    JdbcTemplate jdbc;

    private String recipient;

    @BeforeEach
    void setUp() {
        reset(transport);
        recipient = "outbox-" + UUID.randomUUID() + "@example.com";
    }

    @Test
    void sentRightAfterCommitAndOnlyOnce() {
        queue();

        verify(transport, timeout(5000)).send(argThat(m -> m.to().equals(recipient)));
        await().atMost(Duration.ofSeconds(5)).until(() -> sentAt() != null);
        outbox.sendDue();
        verify(transport, times(1)).send(argThat(m -> m.to().equals(recipient)));
    }

    @Test
    void nothingIsQueuedWhenTheTransactionRollsBack() {
        transactions.executeWithoutResult(status -> {
            outbox.queue(new EmailMessage(recipient, "Rolled back", "body"));
            status.setRollbackOnly();
        });

        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE recipient = ?", Integer.class, recipient))
                .isZero();
    }

    @Test
    void aFailedSendIsRetriedLaterAndAbandonedAfterTheLastAttempt() {
        doThrow(new IllegalStateException("smtp down")).when(transport).send(argThat(m -> m.to().equals(recipient)));
        queue();
        await().atMost(Duration.ofSeconds(5)).until(() -> attempts() == 1);
        assertThat(sentAt()).isNull();

        // Not due again until the back-off has passed.
        outbox.sendDue();
        assertThat(attempts()).isEqualTo(1);

        for (int attempt = 2; attempt <= EmailOutbox.MAX_ATTEMPTS; attempt++) {
            jdbc.update("UPDATE email_outbox SET send_after = now() - interval '1 hour' WHERE recipient = ?", recipient);
            outbox.sendDue();
        }
        assertThat(attempts()).isEqualTo(EmailOutbox.MAX_ATTEMPTS);
        assertThat(jdbc.queryForObject("SELECT failed_at IS NOT NULL FROM email_outbox WHERE recipient = ?",
                Boolean.class, recipient)).isTrue();

        doNothing().when(transport).send(argThat(m -> m.to().equals(recipient)));
        jdbc.update("UPDATE email_outbox SET send_after = now() - interval '1 hour' WHERE recipient = ?", recipient);
        outbox.sendDue();
        assertThat(sentAt()).as("abandoned emails stay abandoned").isNull();
    }

    @Test
    void aRecoveredProviderSendsTheRetry() {
        doThrow(new IllegalStateException("smtp down")).when(transport).send(argThat(m -> m.to().equals(recipient)));
        queue();
        await().atMost(Duration.ofSeconds(5)).until(() -> attempts() == 1);

        doNothing().when(transport).send(argThat(m -> m.to().equals(recipient)));
        jdbc.update("UPDATE email_outbox SET send_after = now() - interval '1 hour' WHERE recipient = ?", recipient);
        outbox.sendDue();

        assertThat(sentAt()).isNotNull();
    }

    private void queue() {
        transactions.executeWithoutResult(status -> outbox.queue(new EmailMessage(recipient, "Hello", "A body")));
    }

    private Object sentAt() {
        return jdbc.queryForObject("SELECT sent_at FROM email_outbox WHERE recipient = ?", Object.class, recipient);
    }

    private int attempts() {
        return jdbc.queryForObject("SELECT attempts FROM email_outbox WHERE recipient = ?", Integer.class, recipient);
    }
}
