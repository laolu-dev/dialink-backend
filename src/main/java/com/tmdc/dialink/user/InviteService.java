package com.tmdc.dialink.user;

import com.tmdc.dialink.common.OpaqueTokens;
import com.tmdc.dialink.common.ProblemException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Invitations for accounts an admin creates: the admin never chooses or sees the password
 * (OPEN_QUESTIONS #14). A link is single use, expires after 72 hours, and issuing a new
 * one revokes the old. The link carries the token in the URL fragment, which browsers do
 * not send to servers, so it stays out of web server and proxy logs.
 */
@Service
public class InviteService {

    public static final Duration TTL = Duration.ofHours(72);

    private final AccountInviteRepository invites;
    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;
    private final String webBaseUrl;

    public InviteService(AccountInviteRepository invites, UserRepository users, PasswordEncoder passwordEncoder,
                         Clock clock, @Value("${dialink.web.base-url:}") String webBaseUrl) {
        this.invites = invites;
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
        this.webBaseUrl = webBaseUrl.endsWith("/") ? webBaseUrl.substring(0, webBaseUrl.length() - 1) : webBaseUrl;
    }

    /** The raw token exists only here and in the link given to the person. */
    public record IssuedInvite(String token, URI acceptUrl, Instant expiresAt) {
        @Override
        public String toString() {
            return "IssuedInvite[expiresAt=" + expiresAt + ", ***]";
        }
    }

    @Transactional
    public IssuedInvite issue(User user, UUID issuedBy) {
        if (!user.isInvited()) {
            throw ProblemException.conflict("not-invited", "Account is not awaiting an invite",
                    "This account already has a password.");
        }
        Instant now = clock.instant();
        invites.revokeOpenInvites(user.getId(), now);
        String token = OpaqueTokens.newToken();
        Instant expiresAt = now.plus(TTL);
        invites.save(AccountInvite.create(user.getId(), OpaqueTokens.hash(token), expiresAt, issuedBy, now));
        URI url = StringUtils.hasText(webBaseUrl) ? URI.create(webBaseUrl + "/accept-invite#token=" + token) : null;
        return new IssuedInvite(token, url, expiresAt);
    }

    /** One generic error for unknown, expired, revoked and used links. */
    @Transactional
    public void accept(String token, String rawPassword) {
        Instant now = clock.instant();
        AccountInvite invite = invites.findForUpdateByTokenHash(OpaqueTokens.hash(token))
                .filter(i -> i.isUsableAt(now))
                .orElseThrow(InviteService::invalid);
        User user = users.findByIdAndDeletedAtIsNull(invite.getUserId())
                .filter(User::isInvited)
                .orElseThrow(InviteService::invalid);
        user.activate(passwordEncoder.encode(rawPassword), now);
        invite.markUsed(now);
    }

    private static ProblemException invalid() {
        return ProblemException.badRequest("invalid-invite", "Invalid invite",
                "This invite link is invalid or has expired. Ask an administrator for a new one.");
    }
}
