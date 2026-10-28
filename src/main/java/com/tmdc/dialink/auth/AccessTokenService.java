package com.tmdc.dialink.auth;

import com.tmdc.dialink.common.Ids;
import com.tmdc.dialink.user.User;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** Short-lived JWT access tokens (spec 6): sub, role, iat, exp, jti, plus iss/aud. */
@Service
public class AccessTokenService {

    public static final Duration TTL = Duration.ofMinutes(15);

    private final JwtEncoder encoder;
    private final JwtSettings settings;
    private final Clock clock;

    public AccessTokenService(JwtEncoder encoder, JwtSettings settings, Clock clock) {
        this.encoder = encoder;
        this.settings = settings;
        this.clock = clock;
    }

    public String issue(User user) {
        Instant now = clock.instant();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(settings.issuer())
                .audience(List.of(JwtSettings.AUDIENCE))
                .subject(user.getId().toString())
                .claim(JwtSettings.ROLE_CLAIM, user.getRole().name())
                .claim(JwtSettings.TOKEN_VERSION_CLAIM, user.getTokenVersion())
                .issuedAt(now)
                .expiresAt(now.plus(TTL))
                .id(Ids.newId().toString())
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }
}
