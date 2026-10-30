package com.tmdc.dialink.ops;

import com.tmdc.dialink.crypto.KeyProvider;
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
 * rate-limit counters and expired MFA challenges. Safe to run on
 * every instance at once: each run is one idempotent DELETE per table.
 * Also drives PHI re-encryption during a key rotation (also safe on several instances).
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

    public MaintenanceJobs(IdempotencyService idempotency, RateLimiter rateLimiter, MfaService mfa,
                           PhiReencryption phiReencryption, KeyProvider keys) {
        this.idempotency = idempotency;
        this.rateLimiter = rateLimiter;
        this.mfa = mfa;
        this.phiReencryption = phiReencryption;
        this.keys = keys;
    }

    @Scheduled(initialDelayString = "PT15M", fixedDelayString = "PT1H")
    public void purgeExpired() {
        int keys = idempotency.purgeExpired();
        int counters = rateLimiter.purgeExpired();
        int challenges = mfa.purgeExpired();
        log.info("Purged {} expired idempotency keys, {} rate-limit counters and {} MFA challenges", keys, counters, challenges);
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
