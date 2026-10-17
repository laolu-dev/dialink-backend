package com.tmdc.dialink.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration
public class EnvironmentConfig {

    private static final Logger log = LoggerFactory.getLogger(EnvironmentConfig.class);

    @Bean
    DeploymentEnvironment deploymentEnvironment(Environment environment) {
        DeploymentEnvironment current = DeploymentEnvironment.from(environment);
        log.info("Running as deployment environment {}", current);
        return current;
    }
}
