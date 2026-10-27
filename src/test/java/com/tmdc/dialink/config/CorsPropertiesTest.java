package com.tmdc.dialink.config;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CorsPropertiesTest {

    @Test
    void exactHttpsOriginsAndLocalhostAreAccepted() {
        assertThat(new CorsProperties(List.of(" https://admin.dialink.example ", "http://localhost:3000", "")).allowedOrigins())
                .containsExactly("https://admin.dialink.example", "http://localhost:3000");
    }

    @Test
    void wildcardsPlainHttpAndPathsAreRejectedAtStartup() {
        for (String bad : new String[]{"*", "https://*.vercel.app", "http://admin.dialink.example",
                "https://admin.dialink.example/", "https://admin.dialink.example/app", "admin.dialink.example",
                "https://user@admin.dialink.example"}) {
            assertThatThrownBy(() -> new CorsProperties(List.of(bad))).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
