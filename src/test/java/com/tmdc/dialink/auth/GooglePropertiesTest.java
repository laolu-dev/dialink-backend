package com.tmdc.dialink.auth;

import com.tmdc.dialink.common.ProblemException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GooglePropertiesTest {

    private static final String JWKS = "https://www.googleapis.com/oauth2/v3/certs";

    @Test
    void blankClientIdsAreIgnored() {
        assertThat(new GoogleProperties(List.of(" a ", "", "  "), JWKS).clientIds()).containsExactly("a");
        assertThat(new GoogleProperties(List.of(""), JWKS).enabled()).isFalse();
    }

    @Test
    void withNoClientIdsGoogleSignInIsOff() {
        GoogleIdTokens tokens = new GoogleIdTokens(new GoogleProperties(List.of(), JWKS));

        assertThatThrownBy(() -> tokens.verify("anything"))
                .isInstanceOfSatisfying(ProblemException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }
}
