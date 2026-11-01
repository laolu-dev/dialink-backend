package com.tmdc.dialink.auth;

import com.tmdc.dialink.common.ProblemException;
import com.tmdc.dialink.common.ResourceNotFoundException;
import com.tmdc.dialink.email.EmailMessage;
import com.tmdc.dialink.email.EmailOutbox;
import com.tmdc.dialink.security.CurrentUser;
import com.tmdc.dialink.user.UserIdentity;
import com.tmdc.dialink.user.UserIdentityRepository;
import com.tmdc.dialink.user.User;
import com.tmdc.dialink.user.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Unlinking Google from the signed-in account (OPEN_QUESTIONS #37). Linking happens at Google
 * sign-in ({@link AuthService#googleSignIn}). The account must keep a way to sign in, so an
 * account without a password cannot unlink until it sets one.
 */
@Service
public class GoogleLinks {

    private final UserRepository users;
    private final UserIdentityRepository identities;
    private final EmailOutbox outbox;

    public GoogleLinks(UserRepository users, UserIdentityRepository identities, EmailOutbox outbox) {
        this.users = users;
        this.identities = identities;
        this.outbox = outbox;
    }

    @Transactional
    public void unlink(CurrentUser caller) {
        User user = users.findByIdAndDeletedAtIsNull(caller.id()).orElseThrow(ResourceNotFoundException::new);
        UserIdentity link = identities.findByUserIdAndProvider(user.getId(), UserIdentity.Provider.GOOGLE)
                .orElseThrow(() -> ProblemException.conflict("google-not-linked", "Google is not linked",
                        "No Google account is linked to this account."));
        if (user.getPasswordHash() == null) {
            throw ProblemException.conflict("password-required", "Set a password first",
                    "This account signs in only with Google. Set a password (forgot password) before unlinking Google, "
                            + "or you could not sign in again.");
        }
        identities.delete(link);
        outbox.queue(new EmailMessage(user.getEmail(), "Google sign-in was removed from your Dialink account",
                EmailMessage.greeting(user.getFirstName())
                        + "Google sign-in was just removed from your Dialink account. Sign in with your email and "
                        + "password from now on.\n\nIf this was not you, reset your password at once from the sign-in "
                        + "screen and contact Dialink support.\n"));
    }
}
