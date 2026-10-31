package com.tmdc.dialink.auth;

import com.tmdc.dialink.auth.AuthDtos.TokenResponse;
import com.tmdc.dialink.common.ProblemException;
import com.tmdc.dialink.common.ResourceNotFoundException;
import com.tmdc.dialink.email.EmailMessage;
import com.tmdc.dialink.email.EmailOutbox;
import com.tmdc.dialink.security.CurrentUser;
import com.tmdc.dialink.user.AccountLinks;
import com.tmdc.dialink.user.AccountToken.Purpose;
import com.tmdc.dialink.user.AccountTokens;
import com.tmdc.dialink.user.User;
import com.tmdc.dialink.user.UserAccounts;
import com.tmdc.dialink.user.UserRepository;
import jakarta.persistence.EntityManager;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Forgotten and changed passwords. Every new password ends all of the account's sessions,
 * and the person is told by email, so a takeover cannot go unnoticed.
 */
@Service
public class PasswordService {

    public static final Duration RESET_TTL = Duration.ofMinutes(30);
    static final String RESET_PATH = "reset-password";

    private final UserRepository users;
    private final AccountTokens tokens;
    private final AccountLinks links;
    private final EmailOutbox outbox;
    private final PasswordEncoder passwordEncoder;
    private final RefreshTokenService refreshTokens;
    private final AccessTokenService accessTokens;
    private final EntityManager entityManager;
    private final Clock clock;

    public PasswordService(UserRepository users, AccountTokens tokens, AccountLinks links, EmailOutbox outbox,
                           PasswordEncoder passwordEncoder, RefreshTokenService refreshTokens,
                           AccessTokenService accessTokens, EntityManager entityManager, Clock clock) {
        this.users = users;
        this.tokens = tokens;
        this.links = links;
        this.outbox = outbox;
        this.passwordEncoder = passwordEncoder;
        this.refreshTokens = refreshTokens;
        this.accessTokens = accessTokens;
        this.entityManager = entityManager;
        this.clock = clock;
    }

    /**
     * Emails a reset link if the address belongs to an active account. The caller always
     * answers the same way, so the response never reveals whether an account exists.
     */
    @Transactional
    public void requestReset(String email) {
        users.findActiveByEmail(UserAccounts.normalizeEmail(email))
                .filter(User::canAuthenticate)
                .ifPresent(user -> {
                    String token = tokens.issue(user, Purpose.RESET_PASSWORD, RESET_TTL);
                    outbox.queue(new EmailMessage(user.getEmail(), "Reset your Dialink password",
                            EmailMessage.greeting(user.getFirstName())
                                    + "Someone asked to reset the password of your Dialink account. "
                                    + links.instruction(user.getRole(), RESET_PATH, token, "choose a new password")
                                    + "\n\nIt works once and expires in 30 minutes. If you did not ask for this, ignore "
                                    + "this email: your password stays the same.\n"));
                });
    }

    /** One generic error for unknown, expired, revoked and used links. */
    @Transactional
    public void reset(String token, String newPassword) {
        User user = tokens.consume(token, Purpose.RESET_PASSWORD)
                .filter(User::canAuthenticate)
                .orElseThrow(() -> ProblemException.badRequest("invalid-reset-link", "Invalid link",
                        "This password reset link is invalid or has expired. Ask for a new one."));
        Instant now = clock.instant();
        user.changePassword(passwordEncoder.encode(newPassword), now);
        // The link reached this inbox, which is as good as a verification link.
        user.markEmailVerified(now);
        refreshTokens.revokeAll(user.getId());
        notifyChanged(user);
    }

    /**
     * For the signed-in user, who must give the current password. Every session ends,
     * including this one, which gets a new token pair (the access token carries the new
     * token version).
     */
    @Transactional
    public TokenResponse change(CurrentUser caller, String currentPassword, String newPassword, String deviceInfo) {
        User user = users.findByIdAndDeletedAtIsNull(caller.id()).orElseThrow(ResourceNotFoundException::new);
        if (user.getPasswordHash() == null || !passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw ProblemException.badRequest("wrong-password", "Wrong password", "The current password is not correct.");
        }
        user.changePassword(passwordEncoder.encode(newPassword), clock.instant());
        // Flushes the new hash, then bumps the token version in the database; re-read the
        // account so the new access token carries that version.
        refreshTokens.revokeAll(user.getId());
        User renewed = users.findByIdAndDeletedAtIsNull(user.getId()).orElseThrow(ResourceNotFoundException::new);
        entityManager.refresh(renewed);
        notifyChanged(renewed);
        return TokenResponse.bearer(accessTokens.issue(renewed), refreshTokens.issue(renewed.getId(), deviceInfo));
    }

    private void notifyChanged(User user) {
        outbox.queue(new EmailMessage(user.getEmail(), "Your Dialink password was changed",
                EmailMessage.greeting(user.getFirstName())
                        + "The password of your Dialink account was just changed, and you were signed out on "
                        + "every device.\n\nIf this was not you, reset your password at once from the sign-in "
                        + "screen and contact Dialink support.\n"));
    }
}
