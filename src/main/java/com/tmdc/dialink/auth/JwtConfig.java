package com.tmdc.dialink.auth;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.tmdc.dialink.config.DeploymentEnvironment;
import com.tmdc.dialink.config.SecurityProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.List;

@Configuration
public class JwtConfig {

    /** Allowed clock skew when checking exp/iat/nbf (spec 6: at most 30 seconds). */
    static final Duration CLOCK_SKEW = Duration.ofSeconds(30);

    private static final int MIN_KEY_BYTES = 32;
    private static final List<String> REQUIRED_CLAIMS = List.of(
            JwtClaimNames.SUB, JwtClaimNames.EXP, JwtClaimNames.IAT, JwtClaimNames.JTI, JwtSettings.ROLE_CLAIM,
            JwtSettings.TOKEN_VERSION_CLAIM);

    @Bean
    JwtSettings jwtSettings(DeploymentEnvironment environment) {
        return JwtSettings.forEnvironment(environment);
    }

    @Bean
    SecretKey jwtSigningKey(SecurityProperties properties) {
        byte[] key;
        try {
            key = Base64.getDecoder().decode(properties.jwtSecret().trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("JWT_SECRET must be base64 (generate with: openssl rand -base64 64)");
        }
        if (key.length < MIN_KEY_BYTES) {
            throw new IllegalStateException("JWT_SECRET must decode to at least " + MIN_KEY_BYTES + " bytes");
        }
        return new SecretKeySpec(key, "HmacSHA256");
    }

    @Bean
    JwtEncoder jwtEncoder(SecretKey jwtSigningKey) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(jwtSigningKey));
    }

    @Bean
    JwtDecoder jwtDecoder(SecretKey jwtSigningKey, JwtSettings settings, Clock clock, JdbcTemplate jdbc) {
        // Only HS256 is accepted; "alg: none" and algorithm-confusion tokens are rejected.
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(jwtSigningKey)
                .macAlgorithm(MacAlgorithm.HS256)
                .build();

        JwtTimestampValidator timestamps = new JwtTimestampValidator(CLOCK_SKEW);
        timestamps.setClock(clock);
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                requiredClaims(),
                timestamps,
                new JwtIssuerValidator(settings.issuer()),
                audience(),
                // Last, so the database is only read for tokens that are otherwise valid.
                new AccountStillValid(jdbc)));
        return decoder;
    }

    /** Maps the {@code role} claim to a single {@code ROLE_*} authority; principal name is the user id. */
    @Bean
    Converter<Jwt, AbstractAuthenticationToken> jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName(JwtSettings.ROLE_CLAIM);
        authorities.setAuthorityPrefix("ROLE_");
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        converter.setPrincipalClaimName(JwtClaimNames.SUB);
        return converter;
    }

    private static OAuth2TokenValidator<Jwt> requiredClaims() {
        return jwt -> REQUIRED_CLAIMS.stream().allMatch(jwt::hasClaim)
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Missing required claim", null));
    }

    private static OAuth2TokenValidator<Jwt> audience() {
        return jwt -> jwt.getAudience() != null && jwt.getAudience().contains(JwtSettings.AUDIENCE)
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Invalid audience", null));
    }
}
