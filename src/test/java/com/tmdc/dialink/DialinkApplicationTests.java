package com.tmdc.dialink;

import com.tmdc.dialink.support.IntegrationTestBase;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;

import static org.assertj.core.api.Assertions.assertThat;

class DialinkApplicationTests extends IntegrationTestBase {

    @Autowired
    Flyway flyway;

    @Autowired
    Environment environment;

    @Test
    void bootsAgainstPostgres16WithFlywayAndSchemaValidation() {
        assertThat(flyway.info()).isNotNull();
        assertThat(environment.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
        assertThat(environment.getProperty("spring.jpa.open-in-view")).isEqualTo("false");
    }
}
