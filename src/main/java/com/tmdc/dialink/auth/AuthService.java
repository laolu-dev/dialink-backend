package com.tmdc.dialink.auth;

import com.tmdc.dialink.auth.AuthDtos.LoginRequest;
import com.tmdc.dialink.auth.AuthDtos.MfaChallengeResponse;
import com.tmdc.dialink.auth.AuthDtos.MfaEnrollmentResponse;
import com.tmdc.dialink.auth.AuthDtos.SignupRequest;
import com.tmdc.dialink.auth.AuthDtos.TokenResponse;
import com.tmdc.dialink.auth.AuthDtos.UserResponse;
import com.tmdc.dialink.auth.AuthProblems.InvalidCredentialsException;
import com.tmdc.dialink.auth.AuthProblems.InvalidRefreshTokenException;
import com.tmdc.dialink.mfa.InvalidMfaException;
import com.tmdc.dialink.mfa.MfaService;
import com.tmdc.dialink.mfa.Totp;
import com.tmdc.dialink.user.EmailVerificationService;
import com.tmdc.dialink.user.InviteService;
import com.tmdc.dialink.user.NewAccount;
import com.tmdc.dialink.user.Role;
import com.tmdc.dialink.user.User;
import com.tmdc.dialink.user.UserAccounts;
import com.tmdc.dialink.user.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

@Service
public class AuthService {

    private final UserRepository users;
    private final UserAccounts accounts;
    private final PasswordEncoder passwordEncoder;
    private final AccessTokenService accessTokens;
    private final RefreshTokenService refreshTokens;
    private final InviteService invites;
    private final MfaService mfa;
    private final EmailVerificationService verification;

    /**
     * Hash compared against when the email is unknown, so unknown-email and wrong-password
     * logins cost the same Argon2 work and cannot be told apart by timing.
     */
    private final String dummyHash;

    public AuthService(UserRepository users, UserAccounts accounts, PasswordEncoder passwordEncoder,
                       AccessTokenService accessTokens, RefreshTokenService refreshTokens, InviteService invites,
                       MfaService mfa, EmailVerificationService verification) {
        this.users = users;
        this.accounts = accounts;
        this.passwordEncoder = passwordEncoder;
        this.accessTokens = accessTokens;
        this.refreshTokens = refreshTokens;
        this.invites = invites;
        this.mfa = mfa;
        this.verification = verification;
        byte[] random = new byte[24];
        new SecureRandom().nextBytes(random);
        this.dummyHash = passwordEncoder.encode(Base64.getEncoder().encodeToString(random));
    }

    /** Public signup only ever creates patients (spec 6), and emails them a link to confirm their address. */
    @Transactional
    public UserResponse signup(SignupRequest request) {
        User user = accounts.signUp(new NewAccount(request.email(), request.firstName(), request.lastName(),
                request.phone(), Role.PATIENT), request.password());
        verification.send(user);
        return new UserResponse(user.getId(), user.getEmail(), user.getFirstName(), user.getLastName(),
                user.getRole(), user.isEmailVerified(), user.getCreatedAt());
    }

    /** Tokens for a patient, or the next MFA step for a provider or admin. Exactly one is set. */
    public record LoginOutcome(TokenResponse tokens, MfaChallengeResponse mfa) {
        @Override
        public String toString() {
            return "LoginOutcome[***]";
        }
    }

    @Transactional
    public LoginOutcome login(LoginRequest request, String deviceInfo) {
        Optional<User> candidate = users.findActiveByEmail(UserAccounts.normalizeEmail(request.email()));
        if (candidate.isEmpty()) {
            passwordEncoder.matches(request.password(), dummyHash);
            throw new InvalidCredentialsException();
        }
        User user = candidate.get();
        // Check the password before the account state so suspended and invited accounts are
        // not distinguishable (by response or timing) from wrong passwords. Invited accounts
        // have no hash yet; compare against the dummy so they cost the same Argon2 work.
        String hash = user.getPasswordHash() != null ? user.getPasswordHash() : dummyHash;
        boolean passwordMatches = passwordEncoder.matches(request.password(), hash) && user.getPasswordHash() != null;
        if (!passwordMatches || !user.canAuthenticate()) {
            throw new InvalidCredentialsException();
        }
        if (user.requiresMfa()) {
            // No tokens until the second factor: only now is it revealed that one is needed.
            MfaService.Challenge challenge = mfa.challenge(user);
            return new LoginOutcome(null, new MfaChallengeResponse(challenge.step(), challenge.token(),
                    MfaService.CHALLENGE_TTL.toSeconds()));
        }
        return new LoginOutcome(issue(user, deviceInfo), null);
    }

    @Transactional(noRollbackFor = InvalidMfaException.class)
    public MfaEnrollmentResponse startMfaEnrollment(String mfaToken) {
        MfaService.Enrollment enrollment = mfa.startEnrollment(mfaToken);
        return new MfaEnrollmentResponse(enrollment.secret(), enrollment.otpauthUri(), enrollment.issuer(),
                enrollment.accountName(), Totp.DIGITS, Totp.PERIOD_SECONDS);
    }

    @Transactional(noRollbackFor = InvalidMfaException.class)
    public TokenResponse confirmMfaEnrollment(String mfaToken, String code, String deviceInfo) {
        MfaService.Passed passed = mfa.confirmEnrollment(mfaToken, code);
        return issue(passed.user(), deviceInfo).withRecovery(passed.newRecoveryCodes(), null);
    }

    @Transactional(noRollbackFor = InvalidMfaException.class)
    public TokenResponse verifyMfa(String mfaToken, String code, String recoveryCode, String deviceInfo) {
        MfaService.Passed passed = mfa.verify(mfaToken, code, recoveryCode);
        return issue(passed.user(), deviceInfo).withRecovery(null, passed.recoveryCodesRemaining());
    }

    private TokenResponse issue(User user, String deviceInfo) {
        return TokenResponse.bearer(accessTokens.issue(user), refreshTokens.issue(user.getId(), deviceInfo));
    }

    /** Sets the invited person's own password; they then sign in normally. */
    @Transactional
    public void acceptInvite(String token, String password) {
        invites.accept(token, password);
    }

    @Transactional(noRollbackFor = InvalidRefreshTokenException.class)
    public TokenResponse refresh(String refreshToken, String deviceInfo) {
        RefreshTokenService.Rotation rotation = refreshTokens.rotate(refreshToken, deviceInfo);
        User user = users.findById(rotation.userId())
                .filter(User::canAuthenticate)
                .orElseThrow(() -> {
                    refreshTokens.revokeAll(rotation.userId());
                    return new InvalidRefreshTokenException();
                });
        return TokenResponse.bearer(accessTokens.issue(user), rotation.refreshToken());
    }

    @Transactional
    public void logout(String refreshToken) {
        refreshTokens.revoke(refreshToken);
    }

    @Transactional
    public void logoutAll(UUID userId) {
        refreshTokens.revokeAll(userId);
    }
}
