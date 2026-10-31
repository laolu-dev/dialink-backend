package com.tmdc.dialink.auth;

import com.tmdc.dialink.mfa.MfaService;
import com.tmdc.dialink.mfa.MfaStep;

import com.tmdc.dialink.auth.AuthDtos.LoginRequest;
import com.tmdc.dialink.auth.AuthDtos.SignupRequest;
import com.tmdc.dialink.auth.AuthProblems.InvalidCredentialsException;
import com.tmdc.dialink.auth.AuthProblems.InvalidRefreshTokenException;
import com.tmdc.dialink.user.EmailVerificationService;
import com.tmdc.dialink.user.InviteService;
import com.tmdc.dialink.user.NewAccount;
import com.tmdc.dialink.user.Role;
import com.tmdc.dialink.user.User;
import com.tmdc.dialink.user.UserAccounts;
import com.tmdc.dialink.user.UserRepository;
import com.tmdc.dialink.user.UserStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-17T10:00:00Z");

    private final UserRepository users = mock(UserRepository.class);
    private final UserAccounts accounts = mock(UserAccounts.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final AccessTokenService accessTokens = mock(AccessTokenService.class);
    private final RefreshTokenService refreshTokens = mock(RefreshTokenService.class);
    private final InviteService invites = mock(InviteService.class);
    private final MfaService mfa = mock(MfaService.class);
    private final EmailVerificationService verification = mock(EmailVerificationService.class);
    private AuthService service;

    @BeforeEach
    void setUp() {
        when(encoder.encode(anyString())).thenReturn("$argon2id$dummy");
        service = new AuthService(users, accounts, encoder, accessTokens, refreshTokens, invites, mfa, verification,
                null, null, java.time.Clock.systemUTC());
    }

    @Test
    void signupAlwaysCreatesAPatientAndSendsAVerificationLink() {
        User created = User.newPatient(new NewAccount("a@example.com", "Test", "User", null, Role.PATIENT), "$argon2id$x", NOW);
        when(accounts.signUp(any(), any())).thenReturn(created);

        assertThat(service.signup(new SignupRequest("a@example.com", "long-enough-password", "Ada", "Obi", null))
                .emailVerified()).isFalse();

        verify(accounts).signUp(new NewAccount("a@example.com", "Ada", "Obi", null, Role.PATIENT), "long-enough-password");
        verify(verification).send(created);
    }

    @Test
    void invitedAccountWithoutPasswordCostsTheSameAsAWrongPassword() {
        User invited = mock(User.class);
        when(invited.getPasswordHash()).thenReturn(null);
        when(users.findActiveByEmail("new@example.com")).thenReturn(Optional.of(invited));
        when(encoder.matches(any(), any())).thenReturn(true);

        assertThatThrownBy(() -> service.login(new LoginRequest("new@example.com", "whatever-password"), null))
                .isInstanceOf(InvalidCredentialsException.class);
        verify(encoder).matches("whatever-password", "$argon2id$dummy");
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
        User user = User.newPatient(new NewAccount("a@example.com", "Test", "User", null, Role.PATIENT), "$argon2id$real", NOW);
        when(users.findActiveByEmail("a@example.com")).thenReturn(Optional.of(user));
        when(encoder.matches("bad-password-1", "$argon2id$real")).thenReturn(false);

        assertThatThrownBy(() -> service.login(new LoginRequest("a@example.com", "bad-password-1"), null))
                .isInstanceOf(InvalidCredentialsException.class);
        verify(refreshTokens, never()).issue(any(), any());
    }

    @Test
    void inactiveAccountWithCorrectPasswordIsStillInvalidCredentials() {
        User user = User.newPatient(new NewAccount("a@example.com", "Test", "User", null, Role.PATIENT), "$argon2id$real", NOW);
        ReflectionTestUtils.setField(user, "status", UserStatus.SUSPENDED);
        when(users.findActiveByEmail("a@example.com")).thenReturn(Optional.of(user));
        when(encoder.matches("right-password", "$argon2id$real")).thenReturn(true);

        assertThatThrownBy(() -> service.login(new LoginRequest("a@example.com", "right-password"), null))
                .isInstanceOf(InvalidCredentialsException.class);
        verify(accessTokens, never()).issue(any());
    }

    @Test
    void providersAndAdminsGetAnMfaChallengeAndNoTokensAfterTheRightPassword() {
        for (Role role : new Role[]{Role.PROVIDER, Role.ADMIN}) {
            User user = User.newPatient(new NewAccount(role + "@example.com", "Test", "User", null, Role.PATIENT), "$argon2id$real", NOW);
            ReflectionTestUtils.setField(user, "role", role);
            when(users.findActiveByEmail(role.name().toLowerCase() + "@example.com")).thenReturn(Optional.of(user));
            when(encoder.matches("right-password", "$argon2id$real")).thenReturn(true);
            when(mfa.challenge(user)).thenReturn(new MfaService.Challenge(MfaStep.VERIFY, "challenge", NOW.plusSeconds(600)));

            AuthService.LoginOutcome outcome = service.login(new LoginRequest(role + "@example.com", "right-password"), null);

            assertThat(outcome.tokens()).isNull();
            assertThat(outcome.mfa().mfaRequired()).isEqualTo(MfaStep.VERIFY);
        }
        verify(accessTokens, never()).issue(any());
        verify(refreshTokens, never()).issue(any(), any());
    }

    @Test
    void patientsGetTokensWithoutMfa() {
        User user = User.newPatient(new NewAccount("p@example.com", "Test", "User", null, Role.PATIENT), "$argon2id$real", NOW);
        when(users.findActiveByEmail("p@example.com")).thenReturn(Optional.of(user));
        when(encoder.matches("right-password", "$argon2id$real")).thenReturn(true);
        when(accessTokens.issue(user)).thenReturn("access");

        assertThat(service.login(new LoginRequest("p@example.com", "right-password"), null).tokens().accessToken())
                .isEqualTo("access");
        verify(mfa, never()).challenge(any());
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
