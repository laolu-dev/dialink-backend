package com.tmdc.dialink.security;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.Session;
import org.springframework.orm.jpa.EntityManagerFactoryUtils;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.TransactionDefinition;

import java.sql.PreparedStatement;

/**
 * Tells PostgreSQL who the caller is at the start of every transaction, for the row-level
 * security policies (V5). The settings are transaction-local ({@code set_config(..., true)}),
 * so they never outlive the transaction or leak to the next borrower of a pooled
 * connection, which also makes them safe behind Neon's transaction-mode pooler.
 * Outside a request (no access token) both are empty and protected rows stay hidden.
 */
public class RowSecurityTransactionManager extends JpaTransactionManager {

    static final String SET_CONTEXT =
            "select set_config('dialink.user_id', ?, true), set_config('dialink.role', ?, true)";

    public RowSecurityTransactionManager(EntityManagerFactory emf) {
        super(emf);
    }

    @Override
    protected void doBegin(Object transaction, TransactionDefinition definition) {
        super.doBegin(transaction, definition);
        String userId = "";
        String role = "";
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken token) {
            CurrentUser caller = CurrentUser.from(token.getToken());
            userId = caller.id().toString();
            role = caller.role().name();
        }
        String finalUserId = userId;
        String finalRole = role;
        EntityManager em = EntityManagerFactoryUtils.getTransactionalEntityManager(obtainEntityManagerFactory());
        em.unwrap(Session.class).doWork(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(SET_CONTEXT)) {
                statement.setString(1, finalUserId);
                statement.setString(2, finalRole);
                statement.execute();
            }
        });
    }
}
