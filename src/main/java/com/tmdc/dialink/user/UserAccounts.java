package com.tmdc.dialink.user;

import com.tmdc.dialink.user.UserProblems.EmailAlreadyRegisteredException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Locale;

/**
 * Single place that creates login accounts, so public signup (patients only) and the
 * admin endpoint (any role) share email normalisation, hashing and duplicate handling.
 */
@Service
public class UserAccounts {

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;

    public UserAccounts(UserRepository users, PasswordEncoder passwordEncoder, Clock clock) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
    }

    @Transactional
    public User create(String email, String phone, String rawPassword, Role role) {
        String normalized = normalizeEmail(email);
        if (users.existsActiveByEmail(normalized)) {
            throw new EmailAlreadyRegisteredException();
        }
        User user = User.create(normalized, phone, passwordEncoder.encode(rawPassword), role, clock.instant());
        try {
            return users.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            // Lost a race with a concurrent registration for the same email (ux_users_email).
            throw new EmailAlreadyRegisteredException();
        }
    }

    public static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
