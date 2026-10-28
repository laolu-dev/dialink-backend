package com.tmdc.dialink.ops;

import com.tmdc.dialink.idempotency.IdempotencyService;
import com.tmdc.dialink.ratelimit.RateLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Hourly cleanup of short-lived operational rows (OPEN_QUESTIONS #26). Safe to run on
 * every instance at once: each run is one idempotent DELETE per table.
 */
@Configuration
@EnableScheduling
public class MaintenanceJobs {

    private static final Logger log = LoggerFactory.getLogger(MaintenanceJobs.class);

    private final IdempotencyService idempotency;
    private final RateLimiter rateLimiter;

    public MaintenanceJobs(IdempotencyService idempotency, RateLimiter rateLimiter) {
        this.idempotency = idempotency;
        this.rateLimiter = rateLimiter;
    }

    @Scheduled(initialDelayString = "PT15M", fixedDelayString = "PT1H")
    public void purgeExpired() {
        int keys = idempotency.purgeExpired();
        int counters = rateLimiter.purgeExpired();
        log.info("Purged {} expired idempotency keys and {} rate-limit counters", keys, counters);
    }
}
