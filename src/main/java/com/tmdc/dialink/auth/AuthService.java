package com.tmdc.dialink.auth;

import com.tmdc.dialink.auth.AuthDtos.LoginRequest;
import com.tmdc.dialink.auth.AuthDtos.SignupRequest;
import com.tmdc.dialink.auth.AuthDtos.TokenResponse;
import com.tmdc.dialink.auth.AuthDtos.UserResponse;
import com.tmdc.dialink.auth.AuthProblems.InvalidCredentialsException;
import com.tmdc.dialink.auth.AuthProblems.InvalidRefreshTokenException;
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

    /**
     * Hash compared against when the email is unknown, so unknown-email and wrong-password
     * logins cost the same Argon2 work and cannot be told apart by timing.
     */
    private final String dummyHash;

    public AuthService(UserRepository users, UserAccounts accounts, PasswordEncoder passwordEncoder,
                       AccessTokenService accessTokens, RefreshTokenService refreshTokens) {
        this.users = users;
        this.accounts = accounts;
        this.passwordEncoder = passwordEncoder;
        this.accessTokens = accessTokens;
        this.refreshTokens = refreshTokens;
        byte[] random = new byte[24];
        new SecureRandom().nextBytes(random);
        this.dummyHash = passwordEncoder.encode(Base64.getEncoder().encodeToString(random));
    }

    /** Public signup only ever creates patients (spec 6). */
    @Transactional
    public UserResponse signup(SignupRequest request) {
        User user = accounts.create(request.email(), request.phone(), request.password(), Role.PATIENT);
        return new UserResponse(user.getId(), user.getEmail(), user.getRole(), user.getCreatedAt());
    }

    @Transactional
    public TokenResponse login(LoginRequest request, String deviceInfo) {
        Optional<User> candidate = users.findActiveByEmail(UserAccounts.normalizeEmail(request.email()));
        if (candidate.isEmpty()) {
            passwordEncoder.matches(request.password(), dummyHash);
            throw new InvalidCredentialsException();
        }
        User user = candidate.get();
        // Check the password before the account state so suspended accounts are not
        // distinguishable (by response or timing) from wrong passwords.
        boolean passwordMatches = passwordEncoder.matches(request.password(), user.getPasswordHash());
        if (!passwordMatches || !user.canAuthenticate()) {
            throw new InvalidCredentialsException();
        }
        return TokenResponse.bearer(accessTokens.issue(user), refreshTokens.issue(user.getId(), deviceInfo));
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
