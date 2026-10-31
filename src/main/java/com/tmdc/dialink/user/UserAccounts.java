package com.tmdc.dialink.user;

import com.tmdc.dialink.user.UserProblems.EmailAlreadyRegisteredException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Locale;

/**
 * Single place that creates login accounts, so public signup (patients only), admin
 * invites (any role) and the bootstrap share email normalisation and duplicate handling.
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

    /** An active account with a password and a trusted address: the first-admin bootstrap. */
    @Transactional
    public User create(NewAccount account, String rawPassword) {
        NewAccount normalized = normalize(account);
        return save(User.create(normalized, passwordEncoder.encode(rawPassword), clock.instant()));
    }

    /** Public signup: always a patient, whose address must still be verified (EmailVerificationService). */
    @Transactional
    public User signUp(NewAccount account, String rawPassword) {
        NewAccount normalized = normalize(account);
        return save(User.newPatient(normalized, passwordEncoder.encode(rawPassword), clock.instant()));
    }

    /** Google sign-in by someone with no account: always a patient, no password, address verified by Google. */
    @Transactional
    public User signUpWithGoogle(NewAccount account) {
        NewAccount normalized = normalize(account);
        return save(User.googlePatient(new NewAccount(normalized.email(), limit(normalized.firstName()),
                limit(normalized.lastName()), null, Role.PATIENT), clock.instant()));
    }

    /** An account with no password yet, for an admin invite. See {@link InviteService}. */
    @Transactional
    public User createInvited(NewAccount account) {
        return save(User.invited(normalize(account), clock.instant()));
    }

    private NewAccount normalize(NewAccount account) {
        String email = normalizeEmail(account.email());
        if (users.existsActiveByEmail(email)) {
            throw new EmailAlreadyRegisteredException();
        }
        return new NewAccount(email, trim(account.firstName()), trim(account.lastName()), account.phone(), account.role());
    }

    private User save(User user) {
        try {
            return users.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            // Lost a race with a concurrent registration for the same email (ux_users_email).
            throw new EmailAlreadyRegisteredException();
        }
    }

    private static String trim(String value) {
        return value == null ? null : value.strip();
    }

    /** Names from another provider can be longer than ours (100). */
    private static String limit(String name) {
        return name == null || name.length() <= 100 ? name : name.substring(0, 100);
    }

    public static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
