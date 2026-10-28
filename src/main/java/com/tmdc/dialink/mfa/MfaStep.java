package com.tmdc.dialink.mfa;

/** What a provider or admin must do after a correct password: set up an authenticator, or enter its code. */
public enum MfaStep {
    ENROLL, VERIFY
}
