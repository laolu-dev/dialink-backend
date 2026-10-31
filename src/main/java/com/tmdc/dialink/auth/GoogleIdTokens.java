package com.tmdc.dialink.auth;

import com.tmdc.dialink.auth.AuthProblems.InvalidGoogleTokenException;
import com.tmdc.dialink.common.ProblemException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.Set;

/**
 * Checks a Google ID token from the mobile app: signed by Google (keys from its JWKS, cached),
 * issued by Google, for one of our client IDs, and not expired. Deliberately not a
 * JwtDecoder bean, which would compete with the decoder for our own access tokens.
 */
@Component
public class GoogleIdTokens {

    private static final Set<String> ISSUERS = Set.of("accounts.google.com", "https://accounts.google.com");
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    /** What Dialink uses from the token. {@code subject} is Google's stable account id. */
    public record GoogleIdentity(String subject, String email, boolean emailVerified, String givenName,
                                 String familyName) {
        @Override
        public String toString() {
            return "GoogleIdentity[***]";
        }
    }

    private final GoogleProperties properties;
    private final NimbusJwtDecoder decoder;

    @Autowired
    public GoogleIdTokens(GoogleProperties properties) {
        this(properties, NimbusJwtDecoder.withJwkSetUri(properties.jwkSetUri()).restOperations(restTemplate()).build());
    }

    /** For tests, with a decoder that trusts a local key instead of Google's. */
    GoogleIdTokens(GoogleProperties properties, NimbusJwtDecoder decoder) {
        this.properties = properties;
        this.decoder = decoder;
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefault(),
                check("iss", jwt -> ISSUERS.contains(jwt.getClaimAsString("iss"))),
                check("aud", jwt -> jwt.getAudience() != null
                        && jwt.getAudience().stream().anyMatch(properties.clientIds()::contains)),
                check("sub", jwt -> jwt.getSubject() != null && !jwt.getSubject().isBlank())));
    }

    public GoogleIdentity verify(String idToken) {
        if (!properties.enabled()) {
            throw new ProblemException(HttpStatus.NOT_FOUND, "google-sign-in-disabled", "Google sign-in is off",
                    "Google sign-in is not available. Sign in with your email and password.");
        }
        Jwt jwt;
        try {
            jwt = decoder.decode(idToken);
        } catch (JwtException e) {
            throw new InvalidGoogleTokenException();
        }
        Object verified = jwt.getClaims().get("email_verified");
        return new GoogleIdentity(jwt.getSubject(), jwt.getClaimAsString("email"),
                Boolean.TRUE.equals(verified) || "true".equals(verified),
                jwt.getClaimAsString("given_name"), jwt.getClaimAsString("family_name"));
    }

    private static OAuth2TokenValidator<Jwt> check(String claim, java.util.function.Predicate<Jwt> test) {
        OAuth2Error error = new OAuth2Error("invalid_token", "Bad " + claim + " claim", null);
        return jwt -> test.test(jwt) ? OAuth2TokenValidatorResult.success() : OAuth2TokenValidatorResult.failure(error);
    }

    private static RestTemplate restTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(TIMEOUT);
        factory.setReadTimeout(TIMEOUT);
        return new RestTemplate(factory);
    }
}
