package com.tmdc.dialink.idempotency;

import com.tmdc.dialink.common.ProblemException;
import com.tmdc.dialink.crypto.KeyProvider;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * {@code Idempotency-Key} handling (spec 8): the same user, key and request get the stored
 * response; the same key with a different request is 422; keys expire after 24 hours.
 * <p>
 * Runs inside the caller's transaction. {@link #claim} takes a transaction-scoped advisory
 * lock on (user, key), so a retry that arrives while the first attempt is still running
 * waits for it and then replays its result instead of racing it. If the first attempt
 * fails, nothing is stored and the retry runs normally.
 * <p>
 * The request hash is an HMAC, not a bare SHA-256, because requests may contain PHI (an
 * appointment reason) and a plain hash of a short text can be confirmed by guessing.
 */
@Service
public class IdempotencyService {

    public static final String HEADER = "Idempotency-Key";
    public static final Duration TTL = Duration.ofHours(24);

    private static final Pattern VALID_KEY = Pattern.compile("[\\x21-\\x7E]{1,128}");
    private static final byte[] HASH_KEY_LABEL = "dialink idempotency request hash v1".getBytes(StandardCharsets.UTF_8);

    private final IdempotencyRecordRepository records;
    private final KeyProvider keys;
    private final Clock clock;

    @PersistenceContext
    private EntityManager em;

    public IdempotencyService(IdempotencyRecordRepository records, KeyProvider keys, Clock clock) {
        this.records = records;
        this.keys = keys;
        this.clock = clock;
    }

    /** A stored outcome: the HTTP status and the PHI-free body the caller saved. */
    public record Stored(int status, String body) {
    }

    /**
     * Locks (user, key) for the rest of the transaction and returns the stored outcome of an
     * earlier identical request, if any. Throws 400 for a malformed key and 422 if the key was
     * used for a different request. A record hashed under a key that has since been rotated
     * still matches, so a retry that spans a rotation replays instead of failing.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Stored> claim(UUID userId, String key, String canonicalRequest) {
        if (!VALID_KEY.matcher(key).matches()) {
            throw ProblemException.badRequest("invalid-idempotency-key", "Invalid Idempotency-Key",
                    "Idempotency-Key must be 1 to 128 printable ASCII characters without spaces.");
        }
        em.createNativeQuery("select cast(pg_advisory_xact_lock(hashtextextended(?1, 0)) as text)")
                .setParameter(1, userId + ":" + key)
                .getSingleResult();
        Instant now = clock.instant();
        records.deleteExpired(userId, now.minus(TTL));
        return records.findById(new IdempotencyRecord.Key(userId, key)).map(record -> {
            if (!matchesAnyKey(record.getRequestHash(), canonicalRequest)) {
                throw ProblemException.unprocessable("idempotency-key-reused", "Idempotency-Key reused",
                        "This Idempotency-Key was already used for a different request.");
            }
            return new Stored(record.getResponseStatus(), record.getResponseBody());
        });
    }

    /** Stores the outcome of a request that {@link #claim} let through. {@code body} must be JSON without PHI. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void complete(UUID userId, String key, String canonicalRequest, int status, String body) {
        String requestHash = requestHash(keys.currentVersion(), canonicalRequest);
        records.save(IdempotencyRecord.of(userId, key, requestHash, status, body, clock.instant()));
    }

    /** Deletes every key older than {@link #TTL}, including those of users who never send another keyed request. */
    @Transactional
    public int purgeExpired() {
        return records.deleteAllExpired(clock.instant().minus(TTL));
    }

    boolean matchesAnyKey(String storedHash, String canonicalRequest) {
        byte[] stored = storedHash.getBytes(StandardCharsets.US_ASCII);
        for (int version : keys.versions()) {
            byte[] candidate = requestHash(version, canonicalRequest).getBytes(StandardCharsets.US_ASCII);
            if (MessageDigest.isEqual(stored, candidate)) {
                return true;
            }
        }
        return false;
    }

    /** Keyed fingerprint of a canonical request under one PHI key version, as 64 hex characters. */
    String requestHash(int version, String canonicalRequest) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(hashKey(version), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(canonicalRequest.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Request hashing failed", e);
        }
    }

    /** A key used only for request hashes, derived from a PHI key (never the PHI key itself). */
    private byte[] hashKey(int version) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(keys.key(version).getEncoded(), "HmacSHA256"));
        return mac.doFinal(HASH_KEY_LABEL);
    }
}
