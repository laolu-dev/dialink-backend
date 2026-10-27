package com.tmdc.dialink.controllers;

import com.tmdc.dialink.auth.AuthDtos.AcceptInviteRequest;
import com.tmdc.dialink.auth.AuthDtos.LoginRequest;
import com.tmdc.dialink.auth.AuthDtos.RefreshRequest;
import com.tmdc.dialink.auth.AuthDtos.SignupRequest;
import com.tmdc.dialink.auth.AuthDtos.TokenResponse;
import com.tmdc.dialink.auth.AuthDtos.UserResponse;
import com.tmdc.dialink.auth.AuthProblems.InvalidRefreshTokenException;
import com.tmdc.dialink.auth.AuthService;
import com.tmdc.dialink.auth.RefreshCookie;
import com.tmdc.dialink.ratelimit.RateLimiter;
import com.tmdc.dialink.ratelimit.RateLimiter.Limit;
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
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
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

    public AuthenticationController(AuthService authService, RateLimiter rateLimiter) {
        this.authService = authService;
        this.rateLimiter = rateLimiter;
    }

    @PostMapping("/signup")
    @Operation(summary = "Register a patient account", description = "Public. Always creates a PATIENT; provider and admin accounts are created by an admin.")
    @ApiResponse(responseCode = "201", description = "Account created")
    @ApiResponse(responseCode = "400", description = "Validation failed", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "Email already registered", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", description = RATE_LIMITED, content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<UserResponse> signup(@Valid @RequestBody SignupRequest request, HttpServletRequest servletRequest) {
        rateLimiter.check(Limit.SIGNUP_IP, servletRequest.getRemoteAddr());
        UserResponse user = authService.signup(request);
        return ResponseEntity.created(URI.create("/api/v1/users/" + user.id())).body(user);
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
    @ApiResponse(responseCode = "200", description = "Signed in")
    @ApiResponse(responseCode = "401", description = "Invalid email or password", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "429", description = RATE_LIMITED, content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<TokenResponse> login(@Valid @RequestBody LoginRequest request,
                                               @RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String userAgent,
                                               @RequestHeader(value = RefreshCookie.CLIENT_HEADER, required = false) String client,
                                               HttpServletRequest servletRequest) {
        // Both count every attempt, before the password is checked, so guessing is slowed either way.
        rateLimiter.check(Limit.LOGIN_IP, servletRequest.getRemoteAddr());
        rateLimiter.check(Limit.LOGIN_ACCOUNT, request.email());
        return tokens(authService.login(request, deviceInfo(userAgent)), RefreshCookie.isWebClient(client));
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
        if (!web) {
            return ResponseEntity.ok(tokens);
        }
        return ResponseEntity.ok()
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
