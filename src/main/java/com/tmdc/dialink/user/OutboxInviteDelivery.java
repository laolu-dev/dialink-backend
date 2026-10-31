package com.tmdc.dialink.user;

import com.tmdc.dialink.email.EmailMessage;
import com.tmdc.dialink.email.EmailOutbox;
import com.tmdc.dialink.email.EmailProperties;
import com.tmdc.dialink.user.InviteService.IssuedInvite;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * Emails the invite link when a provider actually delivers mail ({@code EMAIL_PROVIDER=smtp}).
 * Otherwise nothing is sent and the link is returned to the admin who created the account,
 * to pass on themselves.
 */
@Component
class OutboxInviteDelivery implements InviteDelivery {

    private final EmailProperties email;
    private final EmailOutbox outbox;

    OutboxInviteDelivery(EmailProperties email, EmailOutbox outbox) {
        this.email = email;
        this.outbox = outbox;
    }

    @Override
    public boolean deliver(User user, IssuedInvite invite) {
        if (!email.delivers() || invite.acceptUrl() == null) {
            return false;
        }
        outbox.queue(new EmailMessage(user.getEmail(), "You have been invited to Dialink",
                EmailMessage.greeting(user.getFirstName())
                        + "An administrator has created a Dialink " + user.getRole().name().toLowerCase(Locale.ROOT)
                        + " account for you. Open this link to choose your password:\n\n" + invite.acceptUrl()
                        + "\n\nIt works once and expires in 72 hours. If you were not expecting this, ignore this email.\n"));
        return true;
    }
}
