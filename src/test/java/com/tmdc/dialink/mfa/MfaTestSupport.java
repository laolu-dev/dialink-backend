package com.tmdc.dialink.mfa;

import java.time.Instant;

/** What an authenticator app would show, for tests in other packages. */
public final class MfaTestSupport {

    private MfaTestSupport() {
    }

    public static String codeNow(String base32Secret) {
        return Totp.code(base32Secret, Instant.now());
    }

    /** The next step's code: valid now (drift window) but not yet used, for a second sign-in in the same 30 seconds. */
    public static String codeNextStep(String base32Secret) {
        return Totp.code(base32Secret, Instant.now().plusSeconds(Totp.PERIOD_SECONDS));
    }
}
