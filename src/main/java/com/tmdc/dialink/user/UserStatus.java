package com.tmdc.dialink.user;

public enum UserStatus {
    ACTIVE, SUSPENDED, DEACTIVATED,
    /** Created by an admin; no password until the invite is accepted. Cannot sign in. */
    INVITED
}
