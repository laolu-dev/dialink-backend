package com.tmdc.dialink.user;

import com.tmdc.dialink.user.UserProblems.EmailAlreadyRegisteredException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserAccountsTest {

    private final UserRepository users = mock(UserRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final UserAccounts accounts = new UserAccounts(users, encoder,
            Clock.fixed(Instant.parse("2026-10-27T10:00:00Z"), ZoneOffset.UTC));

    @Test
    void normalisesEmailHashesPasswordAndKeepsTheRole() {
        when(encoder.encode("long-enough-password")).thenReturn("$argon2id$hash");
        when(users.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        User user = accounts.create(new NewAccount("  Dr.Ada@Example.COM ", "Test", "User", null, Role.PROVIDER), "long-enough-password");

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(users).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getEmail()).isEqualTo("dr.ada@example.com");
        assertThat(saved.getValue().getRole()).isEqualTo(Role.PROVIDER);
        assertThat(saved.getValue().getPasswordHash()).isEqualTo("$argon2id$hash");
        assertThat(user.getId().version()).isEqualTo(7);
    }

    @Test
    void existingEmailIsAConflict() {
        when(users.existsActiveByEmail("a@example.com")).thenReturn(true);

        assertThatThrownBy(() -> accounts.create(new NewAccount("A@example.com", "Test", "User", null, Role.PATIENT), "long-enough-password"))
                .isInstanceOf(EmailAlreadyRegisteredException.class);
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void concurrentDuplicateMapsToConflict() {
        when(encoder.encode(anyString())).thenReturn("$argon2id$hash");
        when(users.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("ux_users_email"));

        assertThatThrownBy(() -> accounts.create(new NewAccount("a@example.com", "Test", "User", null, Role.PATIENT), "long-enough-password"))
                .isInstanceOf(EmailAlreadyRegisteredException.class);
    }
}
