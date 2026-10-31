package com.tmdc.dialink.user;

import com.tmdc.dialink.common.ProblemException;
import com.tmdc.dialink.common.ResourceNotFoundException;
import com.tmdc.dialink.email.EmailMessage;
import com.tmdc.dialink.email.EmailOutbox;
import com.tmdc.dialink.security.CurrentUser;
import com.tmdc.dialink.user.AccountToken.Purpose;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;

/**
 * Proves a patient owns their address before they can book (OPEN_QUESTIONS #22). Signup
 * sends the link; the patient may sign in and browse meanwhile, and ask for a new link.
 */
@Service
public class EmailVerificationService {

    public static final Duration TTL = Duration.ofHours(48);
    static final String PATH = "verify-email";

    private final AccountTokens tokens;
    private final AccountLinks links;
    private final EmailOutbox outbox;
    private final UserRepository users;
    private final Clock clock;

    public EmailVerificationService(AccountTokens tokens, AccountLinks links, EmailOutbox outbox, UserRepository users,
                                    Clock clock) {
        this.tokens = tokens;
        this.links = links;
        this.outbox = outbox;
        this.users = users;
        this.clock = clock;
    }

    /** Queues a new link; earlier links stop working. */
    @Transactional
    public void send(User user) {
        String token = tokens.issue(user, Purpose.VERIFY_EMAIL, TTL);
        outbox.queue(new EmailMessage(user.getEmail(), "Confirm your email address for Dialink",
                EmailMessage.greeting(user.getFirstName())
                        + "Welcome to Dialink. " + links.instruction(user.getRole(), PATH, token, "confirm your email address")
                        + "\n\nIt works once and expires in 48 hours. You can browse providers now; you can book "
                        + "an appointment once your address is confirmed.\n\n"
                        + "If you did not create a Dialink account, ignore this email.\n"));
    }

    /** One generic error for unknown, expired, revoked and used links. */
    @Transactional
    public void verify(String token) {
        User user = tokens.consume(token, Purpose.VERIFY_EMAIL).orElseThrow(EmailVerificationService::invalid);
        user.markEmailVerified(clock.instant());
    }

    /** For the signed-in user whose link expired or got lost. */
    @Transactional
    public void resend(CurrentUser caller) {
        User user = users.findByIdAndDeletedAtIsNull(caller.id()).orElseThrow(ResourceNotFoundException::new);
        if (user.isEmailVerified()) {
            throw ProblemException.conflict("email-already-verified", "Email already verified",
                    "This email address is already confirmed.");
        }
        send(user);
    }

    private static ProblemException invalid() {
        return ProblemException.badRequest("invalid-verification-link", "Invalid link",
                "This link is invalid or has expired. Sign in and ask for a new one.");
    }
}
