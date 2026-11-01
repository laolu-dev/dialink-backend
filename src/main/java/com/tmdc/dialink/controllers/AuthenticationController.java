package com.tmdc.dialink.controllers;

import com.tmdc.dialink.auth.AuthDtos.AcceptInviteRequest;
import com.tmdc.dialink.auth.AuthDtos.ChangePasswordRequest;
import com.tmdc.dialink.auth.AuthDtos.ForgotPasswordRequest;
import com.tmdc.dialink.auth.AuthDtos.GoogleSignInRequest;
import com.tmdc.dialink.auth.AuthDtos.ResetPasswordRequest;
import com.tmdc.dialink.auth.AuthDtos.LoginRequest;
import com.tmdc.dialink.auth.AuthDtos.MfaChallengeResponse;
import com.tmdc.dialink.auth.AuthDtos.MfaCodeRequest;
import com.tmdc.dialink.auth.AuthDtos.MfaConfirmRequest;
import com.tmdc.dialink.auth.AuthDtos.MfaEnrollRequest;
import com.tmdc.dialink.auth.AuthDtos.MfaEnrollmentResponse;
import com.tmdc.dialink.auth.AuthDtos.MfaVerifyRequest;
import com.tmdc.dialink.auth.AuthDtos.RecoveryCodesResponse;
import com.tmdc.dialink.auth.AuthDtos.RefreshRequest;
import com.tmdc.dialink.auth.AuthDtos.SignupRequest;
import com.tmdc.dialink.auth.AuthDtos.TokenResponse;
import com.tmdc.dialink.auth.AuthDtos.UserResponse;
import com.tmdc.dialink.auth.AuthDtos.VerifyEmailRequest;
import com.tmdc.dialink.auth.AuthProblems.InvalidRefreshTokenException;
import com.tmdc.dialink.auth.AuthService;
import com.tmdc.dialink.auth.AuthService.GoogleOutcome;
import com.tmdc.dialink.auth.AuthService.LoginOutcome;
import com.tmdc.dialink.auth.GoogleLinks;
import com.tmdc.dialink.auth.PasswordService;
import com.tmdc.dialink.mfa.MfaService;
import com.tmdc.dialink.security.CurrentUser;
import com.tmdc.dialink.auth.RefreshCookie;
import com.tmdc.dialink.ratelimit.RateLimiter;
import com.tmdc.dialink.ratelimit.RateLimiter.Limit;
import com.tmdc.dialink.user.EmailVerificationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.Optional;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Authentication")
public class AuthenticationController {

    private static final int MAX_DEVICE_INFO = 255;
    private static final String RATE_LIMITED = "Too many attempts; retry after the number of seconds in the Retry-After header";

    private final AuthService authService;
    private final RateLimiter rateLimiter;
    private final MfaService mfaService;
    private final EmailVerificationService verification;
    private final PasswordService passwords;
    private final GoogleLinks googleLinks;

    public AuthenticationController(AuthService authService, RateLimiter rateLimiter, MfaService mfaService,
                                    EmailVerificationService verification, PasswordService passwords,
                                    GoogleLinks googleLinks) {
        this.authService = authService;
        this.rateLimiter = rateLimiter;
        this.mfaService = mfaService;
        this.verification = verification;
        this.passwords = passwords;
        this.googleLinks = googleLinks;
    }

    @PostMapping("/signup")
    @Operation(summary = "Register a patient account", description = "Public. Always creates a PATIENT; provider and admin accounts are created by an admin. Emails a link to confirm the address (POST /auth/verify-email); the patient can sign in and browse at once, and book once it is confirmed.")
    @ApiResponse(responseCode = "201", description = "Account created")
    @ApiResponse(responseCode = "400", description = "Validation failed", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "Email already registered", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", description = RATE_LIMITED, content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<UserResponse> signup(@Valid @RequestBody SignupRequest request, HttpServletRequest servletRequest) {
        rateLimiter.check(Limit.SIGNUP_IP, servletRequest.getRemoteAddr());
        UserResponse user = authService.signup(request);
        return ResponseEntity.created(URI.create("/api/v1/users/" + user.id())).body(user);
    }

    @PostMapping("/verify-email")
    @Operation(summary = "Confirm an email address", description = "Public; the token from the link emailed at signup is the credential. Single use, valid 48 hours. Patients can book once their address is confirmed.")
    @ApiResponse(responseCode = "204", description = "Address confirmed")
    @ApiResponse(responseCode = "400", description = "Invalid, expired or already used link", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", description = RATE_LIMITED, content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> verifyEmail(@Valid @RequestBody VerifyEmailRequest request, HttpServletRequest servletRequest) {
        rateLimiter.check(Limit.VERIFY_EMAIL_IP, servletRequest.getRemoteAddr());
        verification.verify(request.token());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/verify-email/resend")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Email a new confirmation link", description = "For the signed-in user whose address is not confirmed yet. Earlier links stop working.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "204", description = "A new link was queued")
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "The address is already confirmed", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", description = RATE_LIMITED, content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> resendVerification(@AuthenticationPrincipal Jwt jwt) {
        CurrentUser caller = CurrentUser.from(jwt);
        rateLimiter.check(Limit.EMAIL_LINK_ACCOUNT, caller.id().toString());
        verification.resend(caller);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/forgot-password")
    @Operation(summary = "Email a password reset link", description = "Public. Always 202, whether or not the address belongs to an account, so accounts cannot be discovered. The link is single use and valid 30 minutes; only the newest one works.")
    @ApiResponse(responseCode = "202", description = "If the address belongs to an active account, a link was emailed")
    @ApiResponse(responseCode = "429", description = RATE_LIMITED, content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request, HttpServletRequest servletRequest) {
        rateLimiter.check(Limit.FORGOT_PASSWORD_IP, servletRequest.getRemoteAddr());
        rateLimiter.check(Limit.EMAIL_LINK_ACCOUNT, request.email());
        passwords.requestReset(request.email());
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/reset-password")
    @Operation(summary = "Choose a new password with a reset link", description = "Public; the token from the reset email is the credential. Ends every session of the account and emails a notice. Providers and admins still need their authenticator at the next sign-in.")
    @ApiResponse(responseCode = "204", description = "Password changed; sign in again")
    @ApiResponse(responseCode = "400", description = "Invalid, expired or used link, or the password does not meet the policy", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", description = RATE_LIMITED, content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest request, HttpServletRequest servletRequest) {
        rateLimiter.check(Limit.RESET_PASSWORD_IP, servletRequest.getRemoteAddr());
        passwords.reset(request.token(), request.password());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/change-password")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Change your password", description = "Needs the current password. Ends every session, including this one, and returns a new token pair for this device (web clients, X-Dialink-Client: web, get the refresh cookie). Emails a notice.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @Parameter(name = RefreshCookie.CLIENT_HEADER, in = ParameterIn.HEADER, description = "\"web\" for browser clients", required = false)
    @ApiResponse(responseCode = "200", description = "Password changed; new tokens for this device")
    @ApiResponse(responseCode = "400", description = "Wrong current password, or the new one does not meet the policy", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", description = RATE_LIMITED, content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<TokenResponse> changePassword(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ChangePasswordRequest request,
                                                        @RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String userAgent,
                                                        @RequestHeader(value = RefreshCookie.CLIENT_HEADER, required = false) String client) {
        CurrentUser caller = CurrentUser.from(jwt);
        rateLimiter.check(Limit.CHANGE_PASSWORD_ACCOUNT, caller.id().toString());
        return tokens(passwords.change(caller, request.currentPassword(), request.newPassword(), deviceInfo(userAgent)),
                RefreshCookie.isWebClient(client));
    }

    @PostMapping("/accept-invite")
    @Operation(summary = "Accept an invite and choose a password", description = "Public; the invite token is the credential. Single use. The account can sign in afterwards.")
    @ApiResponse(responseCode = "204", description = "Password set; the account is active")
    @ApiResponse(responseCode = "400", description = "Validation failed, or the invite is invalid, used, revoked or expired", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", description = RATE_LIMITED, content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> acceptInvite(@Valid @RequestBody AcceptInviteRequest request, HttpServletRequest servletRequest) {
        rateLimiter.check(Limit.ACCEPT_INVITE_IP, servletRequest.getRemoteAddr());
        authService.acceptInvite(request.token(), request.password());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/login")
    @Operation(summary = "Sign in and receive an access token (15 min) and refresh token (14 days)",
            description = "Public. Web clients send X-Dialink-Client: web and receive the refresh token as an HttpOnly cookie instead of in the body.")
    @Parameter(name = RefreshCookie.CLIENT_HEADER, in = ParameterIn.HEADER, description = "\"web\" for browser clients", required = false)
    @ApiResponse(responseCode = "200", description = "Patients: signed in (TokenResponse). Providers and admins: the next MFA step (MfaChallengeResponse), no tokens yet",
            content = @Content(mediaType = "application/json", schema = @Schema(oneOf = {TokenResponse.class, MfaChallengeResponse.class})))
    @ApiResponse(responseCode = "401", description = "Invalid email or password", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", description = RATE_LIMITED, content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest request,
                                               @RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String userAgent,
                                               @RequestHeader(value = RefreshCookie.CLIENT_HEADER, required = false) String client,
                                               HttpServletRequest servletRequest) {
        // Both count every attempt, before the password is checked, so guessing is slowed either way.
        rateLimiter.check(Limit.LOGIN_IP, servletRequest.getRemoteAddr());
        rateLimiter.check(Limit.LOGIN_ACCOUNT, request.email());
        LoginOutcome outcome = authService.login(request, deviceInfo(userAgent));
        if (outcome.mfa() != null) {
            return ResponseEntity.ok(outcome.mfa());
        }
        return tokens(outcome.tokens(), RefreshCookie.isWebClient(client));
    }

    @PostMapping("/google")
    @Operation(summary = "Sign in with Google (patients)",
            description = "Public. The mobile app signs in with Google and sends the ID token it gets. A Google account signed in before opens the same Dialink account. Otherwise, if Google has verified the address and it belongs to a patient account, Google is linked to that account; if no account has it, a patient account is created, with the address confirmed and no password (forgot-password sets one). Providers and admins sign in with their password and authenticator instead.")
    @Parameter(name = RefreshCookie.CLIENT_HEADER, in = ParameterIn.HEADER, description = "\"web\" for browser clients", required = false)
    @ApiResponse(responseCode = "200", description = "Signed in to an existing account")
    @ApiResponse(responseCode = "201", description = "A new patient account was created and signed in")
    @ApiResponse(responseCode = "401", description = "The ID token is invalid, expired or for another app (invalid-google-token), the account is not active, or Google has not verified the address (google-email-not-verified)", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = "The address belongs to a provider or admin (google-sign-in-patients-only)", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "Google sign-in is not configured (google-sign-in-disabled)", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "The account is already linked to a different Google account (google-account-conflict)", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", description = RATE_LIMITED, content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<TokenResponse> google(@Valid @RequestBody GoogleSignInRequest request,
                                                @RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String userAgent,
                                                @RequestHeader(value = RefreshCookie.CLIENT_HEADER, required = false) String client,
                                                HttpServletRequest servletRequest) {
        rateLimiter.check(Limit.LOGIN_IP, servletRequest.getRemoteAddr());
        GoogleOutcome outcome = authService.googleSignIn(request.idToken(), deviceInfo(userAgent));
        return tokens(outcome.tokens(), RefreshCookie.isWebClient(client), outcome.created() ? HttpStatus.CREATED : HttpStatus.OK);
    }

    @DeleteMapping("/google")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Unlink Google from your account",
            description = "Signed in. Google sign-in stops opening this account, and a notice is emailed. Refused while the account has no password, so it cannot be locked out: set one with forgot-password first. Signing in with Google again later links it again if the Google address matches.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "204", description = "Unlinked")
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "No Google account is linked (google-not-linked), or the account has no password (password-required)", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> unlinkGoogle(@AuthenticationPrincipal Jwt jwt) {
        googleLinks.unlink(CurrentUser.from(jwt));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/mfa/enroll")
    @Operation(summary = "Start setting up an authenticator (providers and admins)",
            description = "Public; the mfaToken from login (mfaRequired: ENROLL) is the credential. Returns a new secret to show as a QR code. Calling it again replaces a secret that was never confirmed.")
    @ApiResponse(responseCode = "200", description = "Secret and otpauth URI")
    @ApiResponse(responseCode = "401", description = "The MFA step expired or was used; sign in again", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", description = RATE_LIMITED, content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public MfaEnrollmentResponse enrollMfa(@Valid @RequestBody MfaEnrollRequest request, HttpServletRequest servletRequest) {
        rateLimiter.check(Limit.MFA_IP, servletRequest.getRemoteAddr());
        return authService.startMfaEnrollment(request.mfaToken());
    }

    @PostMapping("/mfa/confirm")
    @Operation(summary = "Finish setting up the authenticator and sign in",
            description = "Public; the mfaToken from login is the credential. The first valid code confirms the authenticator. The response carries the tokens and 10 recovery codes, shown only this once. Web clients (X-Dialink-Client: web) get the refresh token as a cookie.")
    @Parameter(name = RefreshCookie.CLIENT_HEADER, in = ParameterIn.HEADER, description = "\"web\" for browser clients", required = false)
    @ApiResponse(responseCode = "200", description = "Signed in, with recoveryCodes")
    @ApiResponse(responseCode = "400", description = "Validation failed", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = "Wrong code (invalid-mfa-code), or the step expired, was used or had 5 wrong codes (mfa-challenge-expired)", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", description = RATE_LIMITED, content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<TokenResponse> confirmMfa(@Valid @RequestBody MfaConfirmRequest request,
                                                    @RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String userAgent,
                                                    @RequestHeader(value = RefreshCookie.CLIENT_HEADER, required = false) String client,
                                                    HttpServletRequest servletRequest) {
        rateLimiter.check(Limit.MFA_IP, servletRequest.getRemoteAddr());
        return tokens(authService.confirmMfaEnrollment(request.mfaToken(), request.code(), deviceInfo(userAgent)),
                RefreshCookie.isWebClient(client));
    }

    @PostMapping("/mfa/verify")
    @Operation(summary = "Enter the authenticator code (or a recovery code) and sign in",
            description = "Public; the mfaToken from login (mfaRequired: VERIFY) is the credential. Each code works once; 5 wrong codes end the step. A recovery code works once and the response says how many are left.")
    @Parameter(name = RefreshCookie.CLIENT_HEADER, in = ParameterIn.HEADER, description = "\"web\" for browser clients", required = false)
    @ApiResponse(responseCode = "200", description = "Signed in")
    @ApiResponse(responseCode = "400", description = "Validation failed", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = "Wrong code (invalid-mfa-code), or the step expired, was used or had 5 wrong codes (mfa-challenge-expired)", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", description = RATE_LIMITED, content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<TokenResponse> verifyMfa(@Valid @RequestBody MfaVerifyRequest request,
                                                   @RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String userAgent,
                                                   @RequestHeader(value = RefreshCookie.CLIENT_HEADER, required = false) String client,
                                                   HttpServletRequest servletRequest) {
        rateLimiter.check(Limit.MFA_IP, servletRequest.getRemoteAddr());
        String recoveryCode = request.recoveryCode() == null || request.recoveryCode().isBlank() ? null : request.recoveryCode();
        return tokens(authService.verifyMfa(request.mfaToken(), request.code(), recoveryCode, deviceInfo(userAgent)),
                RefreshCookie.isWebClient(client));
    }

    @PostMapping("/mfa/recovery-codes")
    @PreAuthorize("hasAnyRole('PROVIDER','ADMIN')")
    @Operation(summary = "Replace your recovery codes", description = "Signed-in providers and admins. Needs a current authenticator code. All old codes stop working.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "10 new recovery codes, shown only this once")
    @ApiResponse(responseCode = "401", description = "Missing token, or wrong code", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = "Patients", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public RecoveryCodesResponse regenerateRecoveryCodes(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody MfaCodeRequest request) {
        return new RecoveryCodesResponse(mfaService.regenerateRecoveryCodes(CurrentUser.from(jwt), request.code()));
    }

    @PostMapping("/refresh")
    @Operation(summary = "Exchange a refresh token for a new token pair",
            description = "Public. The presented refresh token is revoked (rotation). Re-using a rotated token revokes all of the user's sessions. Web clients (X-Dialink-Client: web) may omit the body; their refresh cookie is used and replaced.")
    @Parameter(name = RefreshCookie.CLIENT_HEADER, in = ParameterIn.HEADER, description = "\"web\" for browser clients", required = false)
    @ApiResponse(responseCode = "200", description = "New token pair")
    @ApiResponse(responseCode = "401", description = "Refresh token missing, invalid, expired, revoked or reused", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", description = RATE_LIMITED, content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<TokenResponse> refresh(@Valid @RequestBody(required = false) RefreshRequest request,
                                                 @RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String userAgent,
                                                 @RequestHeader(value = RefreshCookie.CLIENT_HEADER, required = false) String client,
                                                 HttpServletRequest servletRequest) {
        rateLimiter.check(Limit.REFRESH_IP, servletRequest.getRemoteAddr());
        boolean web = RefreshCookie.isWebClient(client);
        String token = presentedToken(request, web, servletRequest)
                .orElseThrow(InvalidRefreshTokenException::new);
        return tokens(authService.refresh(token, deviceInfo(userAgent)), web);
    }

    @PostMapping("/logout")
    @Operation(summary = "Revoke the given refresh token",
            description = "Public; possession of the refresh token is the credential. Idempotent. Web clients may omit the body; their refresh cookie is revoked and cleared.")
    @Parameter(name = RefreshCookie.CLIENT_HEADER, in = ParameterIn.HEADER, description = "\"web\" for browser clients", required = false)
    @ApiResponse(responseCode = "204", description = "Revoked (or already invalid)")
    public ResponseEntity<Void> logout(@Valid @RequestBody(required = false) RefreshRequest request,
                                       @RequestHeader(value = RefreshCookie.CLIENT_HEADER, required = false) String client,
                                       HttpServletRequest servletRequest) {
        boolean web = RefreshCookie.isWebClient(client);
        presentedToken(request, web, servletRequest).ifPresent(authService::logout);
        ResponseEntity.HeadersBuilder<?> response = ResponseEntity.noContent();
        if (web) {
            response.header(HttpHeaders.SET_COOKIE, RefreshCookie.clear().toString());
        }
        return response.build();
    }

    @PostMapping("/logout-all")
    @Operation(summary = "Revoke every refresh token of the signed-in user", security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "204", description = "All sessions revoked")
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> logoutAll(@AuthenticationPrincipal Jwt jwt) {
        authService.logoutAll(UUID.fromString(jwt.getSubject()));
        return ResponseEntity.noContent().build();
    }

    /** The body token wins; the cookie is only read when the caller identifies as the web client (CSRF guard). */
    private static Optional<String> presentedToken(RefreshRequest request, boolean web, HttpServletRequest servletRequest) {
        if (request != null && request.refreshToken() != null && !request.refreshToken().isBlank()) {
            return Optional.of(request.refreshToken());
        }
        return web ? RefreshCookie.read(servletRequest) : Optional.empty();
    }

    private static ResponseEntity<TokenResponse> tokens(TokenResponse tokens, boolean web) {
        return tokens(tokens, web, HttpStatus.OK);
    }

    private static ResponseEntity<TokenResponse> tokens(TokenResponse tokens, boolean web, HttpStatus status) {
        if (!web) {
            return ResponseEntity.status(status).body(tokens);
        }
        return ResponseEntity.status(status)
                .header(HttpHeaders.SET_COOKIE, RefreshCookie.issue(tokens.refreshToken()).toString())
                .body(tokens.withoutRefreshToken());
    }

    private static String deviceInfo(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return null;
        }
        return userAgent.length() > MAX_DEVICE_INFO ? userAgent.substring(0, MAX_DEVICE_INFO) : userAgent;
    }
}
