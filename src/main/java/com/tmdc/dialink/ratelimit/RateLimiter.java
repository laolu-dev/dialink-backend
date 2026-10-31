package com.tmdc.dialink.ratelimit;

import com.tmdc.dialink.common.OpaqueTokens;
import com.tmdc.dialink.common.ProblemException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

/**
 * Fixed-window rate limits shared by all app instances through {@code rate_limit_counters}.
 * One atomic upsert per check counts the request and returns the count, so concurrent
 * requests cannot both slip under the limit. Each check runs in its own transaction: a
 * failed login rolls back, but its attempt must still count.
 */
@Service
public class RateLimiter {

    /** A limited action and what it is counted per. */
    public enum Limit {
        LOGIN_ACCOUNT, LOGIN_IP, SIGNUP_IP, REFRESH_IP, ACCEPT_INVITE_IP, MFA_IP, VERIFY_EMAIL_IP,
        /** Emails anyone can trigger to one address (verification and reset links). */
        EMAIL_LINK_ACCOUNT, FORGOT_PASSWORD_IP, RESET_PASSWORD_IP,
        /** Guesses at the current password while signed in. */
        CHANGE_PASSWORD_ACCOUNT
    }

    private static final String COUNT = """
            INSERT INTO rate_limit_counters AS c (key_hash, window_start, hits) VALUES (?, ?, 1)
            ON CONFLICT (key_hash) DO UPDATE SET
              hits = CASE WHEN c.window_start <= ? THEN 1 ELSE c.hits + 1 END,
              window_start = CASE WHEN c.window_start <= ? THEN EXCLUDED.window_start ELSE c.window_start END
            RETURNING hits, window_start""";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate ownTransaction;
    private final RateLimitProperties properties;
    private final Clock clock;

    public RateLimiter(JdbcTemplate jdbc, PlatformTransactionManager transactions, RateLimitProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.ownTransaction = new TransactionTemplate(transactions);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.properties = properties;
        this.clock = clock;
    }

    /** Counts one request for {@code subject} (an IP or an email) and throws 429 if it is over the limit. */
    public void check(Limit limit, String subject) {
        String key = OpaqueTokens.hash(limit + "|" + (subject == null ? "" : subject.trim().toLowerCase(Locale.ROOT)));
        Instant now = clock.instant();
        Timestamp expired = Timestamp.from(now.minus(properties.window()));
        Counter counter = ownTransaction.execute(status -> jdbc.queryForObject(COUNT,
                (rs, n) -> new Counter(rs.getInt(1), rs.getTimestamp(2).toInstant()),
                key, Timestamp.from(now), expired, expired));
        if (counter.hits() > allowed(limit)) {
            long retryAfter = Math.max(1, Duration.between(now, counter.windowStart().plus(properties.window())).toSeconds() + 1);
            throw tooManyRequests(retryAfter);
        }
    }

    /** Deletes counters whose window ended long ago. */
    public int purgeExpired() {
        return ownTransaction.execute(status -> jdbc.update("DELETE FROM rate_limit_counters WHERE window_start < ?",
                Timestamp.from(clock.instant().minus(Duration.ofDays(1)))));
    }

    private int allowed(Limit limit) {
        return switch (limit) {
            case LOGIN_ACCOUNT -> properties.loginPerAccount();
            case LOGIN_IP -> properties.loginPerIp();
            case SIGNUP_IP -> properties.signupPerIp();
            case REFRESH_IP -> properties.refreshPerIp();
            case ACCEPT_INVITE_IP -> properties.acceptInvitePerIp();
            case MFA_IP -> properties.mfaPerIp();
            case VERIFY_EMAIL_IP -> properties.verifyEmailPerIp();
            case EMAIL_LINK_ACCOUNT -> properties.emailLinkPerAccount();
            case FORGOT_PASSWORD_IP -> properties.forgotPasswordPerIp();
            case RESET_PASSWORD_IP -> properties.resetPasswordPerIp();
            case CHANGE_PASSWORD_ACCOUNT -> properties.changePasswordPerAccount();
        };
    }

    private static ProblemException tooManyRequests(long retryAfterSeconds) {
        ProblemException problem = new ProblemException(HttpStatus.TOO_MANY_REQUESTS, "rate-limited", "Too many requests",
                "Too many attempts. Try again in " + retryAfterSeconds + " seconds.");
        problem.getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(retryAfterSeconds));
        return problem;
    }

    private record Counter(int hits, Instant windowStart) {
    }
}
