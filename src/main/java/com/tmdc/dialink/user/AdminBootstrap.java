package com.tmdc.dialink.user;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * Creates the very first ADMIN, since only an admin can create admins. Runs only when
 * {@code BOOTSTRAP_ADMIN_EMAIL} is set, and does nothing if any admin already exists.
 * The password comes from {@code BOOTSTRAP_ADMIN_PASSWORD}. Never set these on a
 * deployed environment; see docs/DEPLOYMENT.md for the one-off local procedure.
 */
@Component
public class AdminBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);
    private static final int MIN_PASSWORD = 12;

    private final UserRepository users;
    private final UserAccounts accounts;
    private final Environment environment;

    public AdminBootstrap(UserRepository users, UserAccounts accounts, Environment environment) {
        this.users = users;
        this.accounts = accounts;
        this.environment = environment;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        // application.yml maps the env vars with empty defaults, so "unset" arrives as blank.
        String email = environment.getProperty("dialink.bootstrap.admin-email", "");
        if (!StringUtils.hasText(email)) {
            return;
        }
        if (users.existsByRoleAndDeletedAtIsNull(Role.ADMIN)) {
            log.info("Admin bootstrap skipped: an admin account already exists");
            return;
        }
        String password = environment.getProperty("dialink.bootstrap.admin-password", "");
        if (password.length() < MIN_PASSWORD) {
            throw new IllegalStateException(
                    "BOOTSTRAP_ADMIN_PASSWORD must be at least " + MIN_PASSWORD + " characters");
        }
        String firstName = environment.getProperty("dialink.bootstrap.admin-first-name", "");
        String lastName = environment.getProperty("dialink.bootstrap.admin-last-name", "");
        if (!StringUtils.hasText(firstName) || !StringUtils.hasText(lastName)) {
            throw new IllegalStateException("BOOTSTRAP_ADMIN_FIRST_NAME and BOOTSTRAP_ADMIN_LAST_NAME are required");
        }
        User admin = accounts.create(new NewAccount(email, firstName, lastName, null, Role.ADMIN), password);
        log.warn("Bootstrapped first ADMIN account {}. Unset BOOTSTRAP_ADMIN_EMAIL and BOOTSTRAP_ADMIN_PASSWORD now.",
                admin.getId());
    }
}
