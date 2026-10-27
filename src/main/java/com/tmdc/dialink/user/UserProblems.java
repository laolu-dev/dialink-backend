package com.tmdc.dialink.user;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

import java.net.URI;

public final class UserProblems {

    private UserProblems() {
    }

    public static final class EmailAlreadyRegisteredException extends ErrorResponseException {
        public EmailAlreadyRegisteredException() {
            super(HttpStatus.CONFLICT, problem(), null);
        }

        private static ProblemDetail problem() {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                    "An account with this email already exists.");
            problem.setType(URI.create("urn:dialink:problem:email-already-registered"));
            problem.setTitle("Email already registered");
            return problem;
        }
    }
}
