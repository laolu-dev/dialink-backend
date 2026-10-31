package com.tmdc.dialink.user;

import com.tmdc.dialink.common.OpaqueTokens;
import com.tmdc.dialink.user.AccountToken.Purpose;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Single-use tokens for links sent by email. Issuing a token revokes the user's earlier
 * open ones of the same purpose, so only the newest email works.
 */
@Service
public class AccountTokens {

    private final AccountTokenRepository tokens;
    private final UserRepository users;
    private final Clock clock;

    public AccountTokens(AccountTokenRepository tokens, UserRepository users, Clock clock) {
        this.tokens = tokens;
        this.users = users;
        this.clock = clock;
    }

    /** @return the raw token; it exists only here and in the email. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String issue(User user, Purpose purpose, Duration ttl) {
        Instant now = clock.instant();
        tokens.revokeOpen(user.getId(), purpose, now);
        String token = OpaqueTokens.newToken();
        tokens.save(AccountToken.create(user.getId(), purpose, OpaqueTokens.hash(token), now.plus(ttl), now));
        return token;
    }

    /**
     * Uses the token once and returns its account, or empty for an unknown, expired, revoked
     * or used token, or an account that is gone. The token is spent either way once found.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<User> consume(String token, Purpose purpose) {
        Instant now = clock.instant();
        return tokens.findForUpdate(OpaqueTokens.hash(token), purpose)
                .filter(t -> t.isUsableAt(now))
                .flatMap(t -> {
                    t.markUsed(now);
                    return users.findByIdAndDeletedAtIsNull(t.getUserId());
                });
    }

    @Transactional
    public int purgeExpired() {
        return tokens.deleteExpiredBefore(clock.instant().minus(Duration.ofDays(1)));
    }
}
