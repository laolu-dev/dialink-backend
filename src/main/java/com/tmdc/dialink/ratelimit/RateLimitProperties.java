package com.tmdc.dialink.ratelimit;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * Requests allowed per {@link #window} on the public auth endpoints (spec 11). Per-IP limits
 * are higher than per-account ones because mobile carriers put many users behind one IP
 * (carrier-grade NAT); the per-account login limit is what stops password guessing. MFA codes
 * are further limited to 5 attempts per sign-in challenge.
 */
@Validated
@ConfigurationProperties(prefix = "dialink.rate-limits")
public record RateLimitProperties(
        @DefaultValue("1m") Duration window,
        @DefaultValue("5") @Min(1) int loginPerAccount,
        @DefaultValue("20") @Min(1) int loginPerIp,
        @DefaultValue("5") @Min(1) int signupPerIp,
        @DefaultValue("30") @Min(1) int refreshPerIp,
        @DefaultValue("10") @Min(1) int acceptInvitePerIp,
        @DefaultValue("20") @Min(1) int mfaPerIp,
        @DefaultValue("10") @Min(1) int verifyEmailPerIp,
        @DefaultValue("3") @Min(1) int emailLinkPerAccount,
        @DefaultValue("5") @Min(1) int forgotPasswordPerIp,
        @DefaultValue("10") @Min(1) int resetPasswordPerIp,
        @DefaultValue("5") @Min(1) int changePasswordPerAccount
) {
}
