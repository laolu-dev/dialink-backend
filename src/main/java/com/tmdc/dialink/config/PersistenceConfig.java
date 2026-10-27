package com.tmdc.dialink.config;

import com.tmdc.dialink.security.RowSecurityTransactionManager;
import jakarta.persistence.EntityManagerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration(proxyBeanMethods = false)
public class PersistenceConfig {

    /** Replaces Boot's default JpaTransactionManager so every transaction carries the RLS caller context. */
    @Bean
    PlatformTransactionManager transactionManager(EntityManagerFactory entityManagerFactory) {
        return new RowSecurityTransactionManager(entityManagerFactory);
    }
}
