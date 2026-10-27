package com.tmdc.dialink.common;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

import java.net.URI;

/**
 * 404 for a resource that does not exist <em>or</em> that the caller may not see.
 * The two cases are deliberately indistinguishable so ids cannot be probed (spec 7).
 */
public class ResourceNotFoundException extends ErrorResponseException {

    public ResourceNotFoundException() {
        super(HttpStatus.NOT_FOUND, problem(), null);
    }

    private static ProblemDetail problem() {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "The requested resource was not found.");
        problem.setType(URI.create("urn:dialink:problem:not-found"));
        problem.setTitle("Not found");
        return problem;
    }
}
