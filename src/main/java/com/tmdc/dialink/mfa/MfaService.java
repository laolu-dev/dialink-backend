package com.tmdc.dialink.mfa;

import com.tmdc.dialink.auth.RefreshTokenService;
import com.tmdc.dialink.common.OpaqueTokens;
import com.tmdc.dialink.common.ProblemException;
import com.tmdc.dialink.common.ResourceNotFoundException;
import com.tmdc.dialink.security.CurrentUser;
import com.tmdc.dialink.user.User;
import com.tmdc.dialink.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * TOTP multi-factor authentication, required for providers and admins (spec 6,
 * OPEN_QUESTIONS #16). A correct password yields a short-lived challenge; the challenge and
 * a valid code yield tokens. First-time users enrol an authenticator on the way and receive
 * recovery codes, shown once. Secrets are encrypted at rest; challenge tokens and recovery
 * codes are stored as SHA-256 hashes; nothing secret is logged.
 */
@Service
public class MfaService {

    public static final Duration CHALLENGE_TTL = Duration.ofMinutes(10);
    public static final int RECOVERY_CODES = 10;

    private static final Logger log = LoggerFactory.getLogger(MfaService.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final MfaCredentialRepository credentials;
    private final MfaRecoveryCodeRepository recoveryCodes;
    private final MfaChallengeRepository challenges;
    private final UserRepository users;
    private final RefreshTokenService refreshTokens;
    private final String issuer;
    private final Clock clock;

    public MfaService(MfaCredentialRepository credentials, MfaRecoveryCodeRepository recoveryCodes,
                      MfaChallengeRepository challenges, UserRepository users, RefreshTokenService refreshTokens,
                      @Value("${dialink.mfa.issuer:Dialink}") String issuer, Clock clock) {
        this.credentials = credentials;
        this.recoveryCodes = recoveryCodes;
        this.challenges = challenges;
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.issuer = issuer;
        this.clock = clock;
    }

    public record Challenge(MfaStep step, String token, Instant expiresAt) {
        @Override
        public String toString() {
            return "Challenge[step=" + step + ", ***]";
        }
    }

    public record Enrollment(String secret, String otpauthUri, String issuer, String accountName) {
        @Override
        public String toString() {
            return "Enrollment[***]";
        }
    }

    /** The user who passed MFA, plus new recovery codes (enrolment) or how many are left (recovery code used). */
    public record Passed(User user, List<String> newRecoveryCodes, Integer recoveryCodesRemaining) {
        @Override
        public String toString() {
            return "Passed[userId=" + user.getId() + ", ***]";
        }
    }

    /** After a correct password: a new challenge, closing any earlier open one for this user. */
    @Transactional
    public Challenge challenge(User user) {
        Instant now = clock.instant();
        challenges.closeOpen(user.getId(), now);
        MfaStep step = credentials.isEnrolled(user.getId()) ? MfaStep.VERIFY : MfaStep.ENROLL;
        String token = OpaqueTokens.newToken();
        Instant expiresAt = now.plus(CHALLENGE_TTL);
        challenges.save(MfaChallenge.issue(user.getId(), OpaqueTokens.hash(token), step, expiresAt, now));
        return new Challenge(step, token, expiresAt);
    }

    /** Creates (or replaces, if never confirmed) the user's authenticator secret, to show as a QR code. */
    @Transactional(noRollbackFor = InvalidMfaException.class)
    public Enrollment startEnrollment(String token) {
        Instant now = clock.instant();
        MfaChallenge challenge = open(token, MfaStep.ENROLL, now);
        User user = user(challenge);
        String secret = Totp.newSecret();
        MfaCredential credential = credentials.findForUpdate(user.getId()).orElse(null);
        if (credential == null) {
            credentials.save(MfaCredential.pending(user.getId(), secret, now));
        } else if (credential.isConfirmed()) {
            throw InvalidMfaException.challengeGone();
        } else {
            credential.restart(secret, now);
        }
        String label = issuer + ":" + user.getEmail();
        String uri = "otpauth://totp/" + encode(label) + "?secret=" + secret + "&issuer=" + encode(issuer)
                + "&algorithm=SHA1&digits=" + Totp.DIGITS + "&period=" + Totp.PERIOD_SECONDS;
        return new Enrollment(secret, uri, issuer, user.getEmail());
    }

    /** The first valid code from the new authenticator finishes enrolment and creates recovery codes. */
    @Transactional(noRollbackFor = InvalidMfaException.class)
    public Passed confirmEnrollment(String token, String code) {
        Instant now = clock.instant();
        MfaChallenge challenge = open(token, MfaStep.ENROLL, now);
        User user = user(challenge);
        MfaCredential credential = credentials.findForUpdate(user.getId())
                .filter(c -> !c.isConfirmed())
                .orElseThrow(InvalidMfaException::challengeGone);
        long step = check(challenge, credential, code, now);
        credential.used(step, now);
        challenge.use(now);
        user.markMfaEnabled(true, now);
        List<String> codes = replaceRecoveryCodes(user.getId(), now);
        log.info("MFA enrolled for user {}", user.getId());
        return new Passed(user, codes, null);
    }

    /** A code from the authenticator, or one unused recovery code. */
    @Transactional(noRollbackFor = InvalidMfaException.class)
    public Passed verify(String token, String code, String recoveryCode) {
        Instant now = clock.instant();
        MfaChallenge challenge = open(token, MfaStep.VERIFY, now);
        User user = user(challenge);
        if (recoveryCode != null) {
            MfaRecoveryCode unused = recoveryCodes.findUnusedForUpdate(user.getId(), recoveryHash(recoveryCode))
                    .orElseThrow(() -> {
                        challenge.failedAttempt();
                        return InvalidMfaException.wrongCode();
                    });
            unused.use(now);
            challenge.use(now);
            log.info("MFA recovery code used by user {}", user.getId());
            return new Passed(user, null, (int) recoveryCodes.countByUserIdAndUsedAtIsNull(user.getId()));
        }
        MfaCredential credential = credentials.findForUpdate(user.getId())
                .filter(MfaCredential::isConfirmed)
                .orElseThrow(InvalidMfaException::challengeGone);
        credential.used(check(challenge, credential, code, now), now);
        challenge.use(now);
        return new Passed(user, null, null);
    }

    /** New recovery codes for a signed-in provider or admin, replacing all old ones; needs a current code. */
    @Transactional(noRollbackFor = InvalidMfaException.class)
    public List<String> regenerateRecoveryCodes(CurrentUser caller, String code) {
        Instant now = clock.instant();
        MfaCredential credential = credentials.findForUpdate(caller.id())
                .filter(MfaCredential::isConfirmed)
                .orElseThrow(() -> ProblemException.conflict("mfa-not-enrolled", "MFA not set up",
                        "Set up an authenticator before creating recovery codes."));
        OptionalLong step = Totp.verify(credential.getSecret(), code, now, credential.getLastUsedStep());
        if (step.isEmpty()) {
            throw InvalidMfaException.wrongCode();
        }
        credential.used(step.getAsLong(), now);
        return replaceRecoveryCodes(caller.id(), now);
    }

    /**
     * An admin clears another user's MFA (lost phone): the authenticator and recovery codes are
     * deleted and every session ends, so the user enrols again at the next sign-in. Admins
     * cannot reset their own, or one admin's stolen password and session would be enough.
     */
    @Transactional
    public void reset(CurrentUser admin, UUID userId) {
        if (admin.id().equals(userId)) {
            throw new AccessDeniedException("Admins cannot reset their own MFA");
        }
        User user = users.findByIdAndDeletedAtIsNull(userId)
                .filter(User::requiresMfa)
                .orElseThrow(ResourceNotFoundException::new);
        Instant now = clock.instant();
        credentials.findForUpdate(userId).ifPresent(credentials::delete);
        recoveryCodes.deleteAllForUser(userId);
        challenges.closeOpen(userId, now);
        user.markMfaEnabled(false, now);
        refreshTokens.revokeAll(userId);
        log.warn("MFA reset for user {} by admin {}", userId, admin.id());
    }

    @Transactional
    public int purgeExpired() {
        return challenges.deleteExpiredBefore(clock.instant().minus(Duration.ofDays(1)));
    }

    private MfaChallenge open(String token, MfaStep step, Instant now) {
        return challenges.findForUpdateByTokenHash(OpaqueTokens.hash(token))
                .filter(c -> c.getPurpose() == step && c.isOpen(now))
                .orElseThrow(InvalidMfaException::challengeGone);
    }

    private User user(MfaChallenge challenge) {
        return users.findById(challenge.getUserId())
                .filter(u -> u.canAuthenticate() && u.requiresMfa())
                .orElseThrow(InvalidMfaException::challengeGone);
    }

    private static long check(MfaChallenge challenge, MfaCredential credential, String code, Instant now) {
        OptionalLong step = Totp.verify(credential.getSecret(), code, now, credential.getLastUsedStep());
        if (step.isEmpty()) {
            challenge.failedAttempt();
            throw InvalidMfaException.wrongCode();
        }
        return step.getAsLong();
    }

    private List<String> replaceRecoveryCodes(UUID userId, Instant now) {
        recoveryCodes.deleteAllForUser(userId);
        List<String> codes = new ArrayList<>();
        for (int i = 0; i < RECOVERY_CODES; i++) {
            byte[] random = new byte[10];
            RANDOM.nextBytes(random);
            String raw = Totp.base32(random);
            codes.add(String.join("-", raw.substring(0, 4), raw.substring(4, 8), raw.substring(8, 12), raw.substring(12)));
            recoveryCodes.save(MfaRecoveryCode.of(userId, recoveryHash(raw), now));
        }
        return codes;
    }

    /** Recovery codes are matched without dashes, spaces or case, so they can be typed loosely. */
    static String recoveryHash(String code) {
        return OpaqueTokens.hash(code.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
