package com.tmdc.dialink.auth;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

import java.net.URI;

/** RFC 7807 errors raised by the authentication flow; rendered by GlobalExceptionHandler. */
public final class AuthProblems {

    private AuthProblems() {
    }

    /** Same response for unknown email, wrong password and inactive accounts. */
    public static final class InvalidCredentialsException extends ErrorResponseException {
        public InvalidCredentialsException() {
            super(HttpStatus.UNAUTHORIZED, problem(HttpStatus.UNAUTHORIZED, "invalid-credentials",
                    "Invalid credentials", "Invalid email or password."), null);
        }
    }

    /** Unknown, expired, revoked or reused refresh token: deliberately indistinguishable. */
    public static final class InvalidRefreshTokenException extends ErrorResponseException {
        public InvalidRefreshTokenException() {
            super(HttpStatus.UNAUTHORIZED, problem(HttpStatus.UNAUTHORIZED, "invalid-refresh-token",
                    "Invalid refresh token", "The refresh token is invalid or expired. Sign in again."), null);
        }
    }

    /** A Google ID token that is malformed, expired, not Google's, or for another app. */
    public static final class InvalidGoogleTokenException extends ErrorResponseException {
        public InvalidGoogleTokenException() {
            super(HttpStatus.UNAUTHORIZED, problem(HttpStatus.UNAUTHORIZED, "invalid-google-token",
                    "Invalid Google sign-in", "Google sign-in failed. Try again."), null);
        }
    }

    private static ProblemDetail problem(HttpStatus status, String slug, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create("urn:dialink:problem:" + slug));
        problem.setTitle(title);
        return problem;
    }
}
