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

    public static final class EmailAlreadyRegisteredException extends ErrorResponseException {
        public EmailAlreadyRegisteredException() {
            super(HttpStatus.CONFLICT, problem(HttpStatus.CONFLICT, "email-already-registered",
                    "Email already registered", "An account with this email already exists."), null);
        }
    }

    private static ProblemDetail problem(HttpStatus status, String slug, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create("urn:dialink:problem:" + slug));
        problem.setTitle(title);
        return problem;
    }
}
