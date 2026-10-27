package com.tmdc.dialink.user;

import com.tmdc.dialink.user.InviteService.IssuedInvite;

/**
 * Gets an invite link to the person. Implementations must never put health information in
 * a message: only who invited them, to what, and the link.
 */
public interface InviteDelivery {

    /** @return true if the link was sent (so the API must not return it), false if the admin has to pass it on. */
    boolean deliver(User user, IssuedInvite invite);
}
