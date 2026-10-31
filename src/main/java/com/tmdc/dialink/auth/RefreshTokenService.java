package com.tmdc.dialink.auth;

import com.tmdc.dialink.auth.AuthProblems.InvalidRefreshTokenException;
import com.tmdc.dialink.common.OpaqueTokens;
import com.tmdc.dialink.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Opaque refresh tokens: 256 random bits, base64url, stored only as a SHA-256 hash.
 * Rotated on every use; presenting an already-rotated token revokes every session of
 * that user (reuse detection, spec 6).
 */
@Service
public class RefreshTokenService {

    public static final Duration TTL = Duration.ofDays(14);

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenService.class);

    private final RefreshTokenRepository repository;
    private final UserRepository users;
    private final Clock clock;

    public RefreshTokenService(RefreshTokenRepository repository, UserRepository users, Clock clock) {
        this.repository = repository;
        this.users = users;
        this.clock = clock;
    }

    public record Rotation(UUID userId, String refreshToken) {
        @Override
        public String toString() {
            return "Rotation[userId=" + userId + ", refreshToken=***]";
        }
    }

    @Transactional
    public String issue(UUID userId, String deviceInfo) {
        Instant now = clock.instant();
        String raw = newRawToken();
        repository.save(RefreshToken.create(userId, hash(raw), now.plus(TTL), deviceInfo, now));
        return raw;
    }

    /**
     * Exchanges a refresh token for a new one. The revocations performed on reuse must
     * persist even though the caller gets an error, hence {@code noRollbackFor}.
     */
    @Transactional(noRollbackFor = InvalidRefreshTokenException.class)
    public Rotation rotate(String raw, String deviceInfo) {
        Instant now = clock.instant();
        RefreshToken current = repository.findForUpdateByHash(hash(raw))
                .orElseThrow(InvalidRefreshTokenException::new);

        // Only a token that was already rotated proves a copy is in someone else's hands. One
        // revoked by signing out, a password change or an MFA reset is simply dead: ending every
        // session for it would sign the person out of the session they just started.
        if (current.isRevoked() && current.getReplacedBy() == null) {
            throw new InvalidRefreshTokenException();
        }
        if (current.isRevoked()) {
            int revoked = endAllSessions(current.getUserId(), now);
            log.warn("Refresh token reuse detected; revoked {} active session(s) for user {}",
                    revoked, current.getUserId());
            throw new InvalidRefreshTokenException();
        }
        if (current.isExpiredAt(now)) {
            current.revoke(now);
            throw new InvalidRefreshTokenException();
        }

        String nextRaw = newRawToken();
        RefreshToken next = repository.save(
                RefreshToken.create(current.getUserId(), hash(nextRaw), now.plus(TTL), deviceInfo, now));
        current.replaceWith(next.getId(), now);
        return new Rotation(current.getUserId(), nextRaw);
    }

    /** Revokes one token. Unknown or already-revoked tokens are ignored (idempotent logout). */
    @Transactional
    public void revoke(String raw) {
        repository.findForUpdateByHash(hash(raw)).ifPresent(token -> token.revoke(clock.instant()));
    }

    /** Every refresh token of the user, and every access token issued so far (AccountStillValid). */
    @Transactional
    public int revokeAll(UUID userId) {
        return endAllSessions(userId, clock.instant());
    }

    private int endAllSessions(UUID userId, Instant now) {
        users.endSessions(userId);
        return repository.revokeAllForUser(userId, now);
    }

    private String newRawToken() {
        return OpaqueTokens.newToken();
    }

    static String hash(String raw) {
        return OpaqueTokens.hash(raw);
    }
}
