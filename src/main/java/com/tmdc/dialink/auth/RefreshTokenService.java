package com.tmdc.dialink.auth;

import com.tmdc.dialink.auth.AuthProblems.InvalidRefreshTokenException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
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
    private static final int TOKEN_BYTES = 32;

    private final RefreshTokenRepository repository;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public RefreshTokenService(RefreshTokenRepository repository, Clock clock) {
        this.repository = repository;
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

        if (current.isRevoked()) {
            int revoked = repository.revokeAllForUser(current.getUserId(), now);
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

    @Transactional
    public int revokeAll(UUID userId) {
        return repository.revokeAllForUser(userId, clock.instant());
    }

    private String newRawToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String hash(String raw) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
