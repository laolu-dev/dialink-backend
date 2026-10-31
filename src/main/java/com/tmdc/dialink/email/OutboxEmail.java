package com.tmdc.dialink.email;

import com.tmdc.dialink.common.Ids;
import com.tmdc.dialink.crypto.EncryptedStringConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** One queued email. The body is encrypted (it may hold a reset link). No toString. */
@Entity
@Table(name = "email_outbox")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class OutboxEmail {

    @Id
    private UUID id;

    @Column(nullable = false, length = 320, updatable = false)
    private String recipient;

    @Column(nullable = false, length = 200, updatable = false)
    private String subject;

    @Convert(converter = EncryptedStringConverter.class)
    @Column(nullable = false)
    private String body;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "send_after", nullable = false)
    private Instant sendAfter;

    @Column(name = "sent_at")
    private Instant sentAt;

    @Column(name = "failed_at")
    private Instant failedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    static OutboxEmail queue(EmailMessage message, Instant now) {
        OutboxEmail email = new OutboxEmail();
        email.id = Ids.newId();
        email.recipient = message.to();
        email.subject = message.subject();
        email.body = message.body();
        email.sendAfter = now;
        email.createdAt = now;
        return email;
    }

    EmailMessage message() {
        return new EmailMessage(recipient, subject, body);
    }

    void markSent(Instant now) {
        sentAt = now;
    }

    /** Backs off 1, 4, 9 ... minutes; gives up after {@code maxAttempts}. */
    void markFailed(Instant now, int maxAttempts) {
        attempts++;
        if (attempts >= maxAttempts) {
            failedAt = now;
        } else {
            sendAfter = now.plus(Duration.ofMinutes((long) attempts * attempts));
        }
    }
}
