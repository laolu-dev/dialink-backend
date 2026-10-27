package com.tmdc.dialink.user;

import com.tmdc.dialink.user.InviteService.IssuedInvite;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Until an email provider is configured ({@code dialink.email.provider}; Amazon SES is
 * planned, OPEN_QUESTIONS #22), nothing is sent: the invite link is returned to the admin
 * who created it, to pass on themselves.
 */
@Component
@ConditionalOnProperty(name = "dialink.email.provider", havingValue = "none", matchIfMissing = true)
class ManualInviteDelivery implements InviteDelivery {

    @Override
    public boolean deliver(User user, IssuedInvite invite) {
        return false;
    }
}
