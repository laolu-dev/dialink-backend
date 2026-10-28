package com.tmdc.dialink.mfa;

import com.tmdc.dialink.common.ProblemException;
import org.springframework.http.HttpStatus;

/**
 * A wrong code or an unusable challenge. Transactions do not roll back for it, so the failed
 * attempt is still counted against the challenge.
 */
public class InvalidMfaException extends ProblemException {

    private InvalidMfaException(String type, String title, String detail) {
        super(HttpStatus.UNAUTHORIZED, type, title, detail);
    }

    static InvalidMfaException wrongCode() {
        return new InvalidMfaException("invalid-mfa-code", "Invalid code",
                "The code is not valid. Check the time on your phone, and use each code once.");
    }

    static InvalidMfaException challengeGone() {
        return new InvalidMfaException("mfa-challenge-expired", "Sign in again",
                "This sign-in step has expired, was already used, or had too many wrong codes. Sign in again.");
    }
}
