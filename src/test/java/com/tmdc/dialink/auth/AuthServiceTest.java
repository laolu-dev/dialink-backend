package com.tmdc.dialink.auth;

import com.tmdc.dialink.auth.AuthDtos.LoginRequest;
import com.tmdc.dialink.auth.AuthDtos.SignupRequest;
import com.tmdc.dialink.auth.AuthProblems.EmailAlreadyRegisteredException;
import com.tmdc.dialink.auth.AuthProblems.InvalidCredentialsException;
import com.tmdc.dialink.auth.AuthProblems.InvalidRefreshTokenException;
import com.tmdc.dialink.user.User;
import com.tmdc.dialink.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-17T10:00:00Z");

    private final UserRepository users = mock(UserRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final AccessTokenService accessTokens = mock(AccessTokenService.class);
    private final RefreshTokenService refreshTokens = mock(RefreshTokenService.class);
    private AuthService service;

    @BeforeEach
    void setUp() {
        when(encoder.encode(anyString())).thenReturn("$argon2id$dummy");
        service = new AuthService(users, encoder, accessTokens, refreshTokens, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void unknownEmailStillRunsAPasswordCheckAgainstTheDummyHash() {
        when(users.findActiveByEmail("ghost@example.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.login(new LoginRequest("Ghost@Example.com ", "whatever-password"), null))
                .isInstanceOf(InvalidCredentialsException.class);
        verify(encoder).matches("whatever-password", "$argon2id$dummy");
    }

    @Test
    void wrongPasswordIsInvalidCredentials() {
        User user = User.newPatient("a@example.com", null, "$argon2id$real", NOW);
        when(users.findActiveByEmail("a@example.com")).thenReturn(Optional.of(user));
        when(encoder.matches("bad-password-1", "$argon2id$real")).thenReturn(false);

        assertThatThrownBy(() -> service.login(new LoginRequest("a@example.com", "bad-password-1"), null))
                .isInstanceOf(InvalidCredentialsException.class);
        verify(refreshTokens, never()).issue(any(), any());
    }

    @Test
    void inactiveAccountWithCorrectPasswordIsStillInvalidCredentials() {
        User user = User.newPatient("a@example.com", null, "$argon2id$real", NOW);
        ReflectionTestUtils.setField(user, "status", com.tmdc.dialink.user.UserStatus.SUSPENDED);
        when(users.findActiveByEmail("a@example.com")).thenReturn(Optional.of(user));
        when(encoder.matches("right-password", "$argon2id$real")).thenReturn(true);

        assertThatThrownBy(() -> service.login(new LoginRequest("a@example.com", "right-password"), null))
                .isInstanceOf(InvalidCredentialsException.class);
        verify(accessTokens, never()).issue(any());
    }

    @Test
    void signupNormalisesEmailAndAlwaysCreatesAPatient() {
        when(users.existsActiveByEmail("new@example.com")).thenReturn(false);

        var response = service.signup(new SignupRequest("  New@Example.COM", "long-enough-password", null));

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(users).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getEmail()).isEqualTo("new@example.com");
        assertThat(saved.getValue().getRole()).isEqualTo(com.tmdc.dialink.user.Role.PATIENT);
        assertThat(saved.getValue().getPasswordHash()).isEqualTo("$argon2id$dummy");
        assertThat(response.email()).isEqualTo("new@example.com");
    }

    @Test
    void concurrentDuplicateSignupMapsToConflict() {
        when(users.existsActiveByEmail(anyString())).thenReturn(false);
        when(users.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("ux_users_email"));

        assertThatThrownBy(() -> service.signup(new SignupRequest("a@example.com", "long-enough-password", null)))
                .isInstanceOf(EmailAlreadyRegisteredException.class);
    }

    @Test
    void refreshForADeactivatedUserRevokesTheirSessions() {
        UUID userId = UUID.randomUUID();
        when(refreshTokens.rotate("raw", null)).thenReturn(new RefreshTokenService.Rotation(userId, "next"));
        when(users.findById(userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.refresh("raw", null)).isInstanceOf(InvalidRefreshTokenException.class);
        verify(refreshTokens).revokeAll(eq(userId));
    }
}
