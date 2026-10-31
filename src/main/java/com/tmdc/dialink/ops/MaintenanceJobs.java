package com.tmdc.dialink.ops;

import com.tmdc.dialink.appointment.AppointmentReminders;
import com.tmdc.dialink.crypto.KeyProvider;
import com.tmdc.dialink.email.EmailOutbox;
import com.tmdc.dialink.user.AccountTokens;
import com.tmdc.dialink.crypto.PhiReencryption;
import com.tmdc.dialink.idempotency.IdempotencyService;
import com.tmdc.dialink.mfa.MfaService;
import com.tmdc.dialink.ratelimit.RateLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Hourly cleanup of short-lived operational rows (OPEN_QUESTIONS #26): idempotency keys,
 * rate-limit counters, expired MFA challenges and account links, and sent emails. Safe to
 * run on every instance at once: each run is one idempotent DELETE per table.
 * Also drives PHI re-encryption during a key rotation, appointment reminders and email
 * retries (all safe on several instances). Jobs only run while an instance is up, so prod needs the
 * keep-warm ping (OPEN_QUESTIONS #11) for email retries to be timely.
 */
@Configuration
@EnableScheduling
public class MaintenanceJobs {

    private static final Logger log = LoggerFactory.getLogger(MaintenanceJobs.class);

    private final IdempotencyService idempotency;
    private final RateLimiter rateLimiter;
    private final MfaService mfa;
    private final PhiReencryption phiReencryption;
    private final KeyProvider keys;
    private final AccountTokens accountTokens;
    private final EmailOutbox emailOutbox;
    private final AppointmentReminders reminders;

    public MaintenanceJobs(IdempotencyService idempotency, RateLimiter rateLimiter, MfaService mfa,
                           PhiReencryption phiReencryption, KeyProvider keys, AccountTokens accountTokens,
                           EmailOutbox emailOutbox, AppointmentReminders reminders) {
        this.idempotency = idempotency;
        this.rateLimiter = rateLimiter;
        this.mfa = mfa;
        this.phiReencryption = phiReencryption;
        this.keys = keys;
        this.accountTokens = accountTokens;
        this.emailOutbox = emailOutbox;
        this.reminders = reminders;
    }

    @Scheduled(initialDelayString = "PT15M", fixedDelayString = "PT1H")
    public void purgeExpired() {
        int keys = idempotency.purgeExpired();
        int counters = rateLimiter.purgeExpired();
        int challenges = mfa.purgeExpired();
        int links = accountTokens.purgeExpired();
        int emails = emailOutbox.purgeFinished();
        log.info("Purged {} expired idempotency keys, {} rate-limit counters, {} MFA challenges, {} account links and {} sent emails",
                keys, counters, challenges, links, emails);
    }

    /** Day-before reminders for confirmed appointments; each is sent once across all instances. */
    @Scheduled(initialDelayString = "PT2M", fixedDelayString = "PT5M")
    public void sendAppointmentReminders() {
        int queued = reminders.sendDue();
        if (queued > 0) {
            log.info("Queued {} appointment reminders", queued);
        }
    }

    /** Emails are sent right after commit; this retries failures and anything a stopped instance left behind. */
    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT1M")
    public void sendQueuedEmail() {
        int sent = emailOutbox.sendDue();
        if (sent > 0) {
            log.info("Sent {} queued emails", sent);
        }
    }

    /**
     * Moves PHI written with a retired key to the current one (docs/SECURITY.md, key rotation).
     * Does nothing unless PHI_PREVIOUS_KEYS is set. "0 left on retired keys" means the retired
     * keys can be removed.
     */
    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT10M")
    public void reencryptPhi() {
        phiReencryption.run().ifPresent(result -> log.info(
                "PHI re-encryption: {} values moved to key version {}, {} left on retired keys, {} failed",
                result.reencrypted(), keys.currentVersion(), result.remaining(), result.failed()));
    }
}
