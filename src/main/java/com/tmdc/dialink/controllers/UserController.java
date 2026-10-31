package com.tmdc.dialink.controllers;

import com.tmdc.dialink.account.AccountStatusService;
import com.tmdc.dialink.account.AccountStatusService.StatusAuditEntry;
import com.tmdc.dialink.account.AccountStatusService.StatusChange;
import com.tmdc.dialink.common.PageResponse;
import com.tmdc.dialink.mfa.MfaService;
import com.tmdc.dialink.security.CurrentUser;
import com.tmdc.dialink.user.UserDtos.CreateUserRequest;
import com.tmdc.dialink.user.UserDtos.CreatedUser;
import com.tmdc.dialink.user.UserDtos.InviteDetails;
import com.tmdc.dialink.user.UserDtos.UpdateUserRequest;
import com.tmdc.dialink.user.UserDtos.UserDetails;
import com.tmdc.dialink.user.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/users")
@Tag(name = "Users")
@SecurityRequirement(name = "bearerAuth")
public class UserController {

    private final UserService userService;
    private final MfaService mfaService;
    private final AccountStatusService statuses;

    public UserController(UserService userService, MfaService mfaService, AccountStatusService statuses) {
        this.userService = userService;
        this.mfaService = mfaService;
        this.statuses = statuses;
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "List users (admin only)", description = "Paginated; size is capped at 100. Soft-deleted users are excluded.")
    @ApiResponse(responseCode = "200", description = "A page of users")
    @ApiResponse(responseCode = "400", description = "Invalid page or size", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = "Not an admin", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public PageResponse<UserDetails> list(@AuthenticationPrincipal Jwt jwt,
                                          @RequestParam(defaultValue = "0") @Min(0) int page,
                                          @RequestParam(defaultValue = PageResponse.DEFAULT_SIZE) @Min(1) @Max(PageResponse.MAX_SIZE) int size) {
        return userService.list(CurrentUser.from(jwt), page, size);
    }

    @GetMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Get a user", description = "Patients and providers may only read themselves; admins may read anyone. Another user's id returns 404, the same as an unknown id.")
    @ApiResponse(responseCode = "200", description = "The user")
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No such user, or not yours to see", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public UserDetails get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return userService.get(CurrentUser.from(jwt), id);
    }

    @PatchMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Update name or phone", description = "Yourself, or anyone as an admin. Omitted fields are unchanged. Email, role and status cannot be changed here.")
    @ApiResponse(responseCode = "200", description = "The updated user")
    @ApiResponse(responseCode = "400", description = "Validation failed", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = "Missing or invalid access token", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No such user, or not yours", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public UserDetails update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @Valid @RequestBody UpdateUserRequest request) {
        return userService.update(CurrentUser.from(jwt), id, request);
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Invite a new account of any role (admin only)",
            description = "The only way to create PROVIDER and ADMIN accounts. The account has no password and cannot sign in until the person opens the invite link (valid 72 hours, single use) and chooses one. Until invite emails are enabled, the response contains the link for the admin to pass on.")
    @ApiResponse(responseCode = "201", description = "Account created and invite issued")
    @ApiResponse(responseCode = "400", description = "Validation failed", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = "Not an admin", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "Email already registered", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<CreatedUser> create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateUserRequest request) {
        CreatedUser created = userService.create(CurrentUser.from(jwt), request);
        return ResponseEntity.created(URI.create("/api/v1/users/" + created.user().id())).body(created);
    }

    @PostMapping("/{id}/invite")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Issue a new invite link (admin only)", description = "For an account that has not accepted its invite yet. The previous link stops working.")
    @ApiResponse(responseCode = "200", description = "New invite issued")
    @ApiResponse(responseCode = "403", description = "Not an admin", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No such user", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "The account already has a password", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public InviteDetails reissueInvite(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return userService.reissueInvite(CurrentUser.from(jwt), id);
    }

    @PostMapping("/{id}/suspend")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Suspend an account (admin only)", description = "Temporary: the account can be reactivated. Its sessions end at once, and its upcoming appointments (as patient or provider) are cancelled and the other side is emailed. A suspended provider leaves the directory. Admins cannot suspend themselves.")
    @ApiResponse(responseCode = "200", description = "Suspended; says how many appointments were cancelled")
    @ApiResponse(responseCode = "403", description = "Not an admin, or your own account", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No such user", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "The account is not ACTIVE", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public StatusChange suspend(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return statuses.suspend(CurrentUser.from(jwt), id);
    }

    @PostMapping("/{id}/reactivate")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Reactivate a suspended account (admin only)", description = "The person signs in again normally. Cancelled appointments stay cancelled.")
    @ApiResponse(responseCode = "200", description = "Active again")
    @ApiResponse(responseCode = "403", description = "Not an admin, or your own account", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No such user", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "The account is not SUSPENDED (a deactivated account cannot come back)", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public StatusChange reactivate(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return statuses.reactivate(CurrentUser.from(jwt), id);
    }

    @PostMapping("/{id}/deactivate")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Deactivate an account for good (admin only)", description = "For someone who has left, or an invite that will never be accepted. Final: it cannot be reactivated. Like a suspension it ends sessions and cancels upcoming appointments. The account and its history are kept, and the email address stays taken.")
    @ApiResponse(responseCode = "200", description = "Deactivated")
    @ApiResponse(responseCode = "403", description = "Not an admin, or your own account", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No such user", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "Already deactivated", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public StatusChange deactivate(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return statuses.deactivate(CurrentUser.from(jwt), id);
    }

    @GetMapping("/{id}/status-history")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Who changed an account's status, and when (admin only)", description = "Newest first, from the append-only account status audit log.")
    @ApiResponse(responseCode = "200", description = "A page of status changes")
    @ApiResponse(responseCode = "403", description = "Not an admin", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No such user", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public PageResponse<StatusAuditEntry> statusHistory(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
                                                        @RequestParam(defaultValue = "0") @Min(0) int page,
                                                        @RequestParam(defaultValue = PageResponse.DEFAULT_SIZE) @Min(1) @Max(PageResponse.MAX_SIZE) int size) {
        return statuses.history(CurrentUser.from(jwt), id, page, size);
    }

    @PostMapping("/{id}/mfa/reset")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Reset a provider's or admin's MFA (admin only)", description = "For a lost phone. Deletes their authenticator and recovery codes and ends all their sessions; they set up a new authenticator at the next sign-in. Admins cannot reset their own.")
    @ApiResponse(responseCode = "204", description = "MFA reset")
    @ApiResponse(responseCode = "403", description = "Not an admin, or your own account", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No such provider or admin", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> resetMfa(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        mfaService.reset(CurrentUser.from(jwt), id);
        return ResponseEntity.noContent().build();
    }
}
