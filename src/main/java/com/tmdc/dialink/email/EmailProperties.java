package com.tmdc.dialink.email;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * How email leaves the app (OPEN_QUESTIONS #22), from {@code EMAIL_PROVIDER}:
 * <ul>
 *   <li>{@code none}: nothing is sent. Invite links are returned to the admin instead.</li>
 *   <li>{@code log}: the whole message, links included, is written to the log. For local and
 *       dev only, which hold no real PHI; startup fails with it in prod.</li>
 *   <li>{@code smtp}: sent through {@code spring.mail.*} (Amazon SES's SMTP interface).</li>
 * </ul>
 */
@ConfigurationProperties(prefix = "dialink.email")
public record EmailProperties(@DefaultValue("none") Provider provider, String from) {

    public enum Provider { NONE, LOG, SMTP }

    public EmailProperties {
        if (provider == Provider.SMTP && (from == null || from.isBlank())) {
            throw new IllegalArgumentException("EMAIL_FROM must be set when EMAIL_PROVIDER=smtp");
        }
    }

    /** Whether messages actually reach the person, so links need not be handed over another way. */
    public boolean delivers() {
        return provider == Provider.SMTP;
    }
}
