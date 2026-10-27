package com.tmdc.dialink.support;

import com.tmdc.dialink.auth.AccessTokenService;
import com.tmdc.dialink.provider.ProviderDtos.CreateProviderRequest;
import com.tmdc.dialink.provider.ProviderService;
import com.tmdc.dialink.provider.ScheduleDtos.ScheduleRequest;
import com.tmdc.dialink.provider.ScheduleService;
import com.tmdc.dialink.security.CurrentUser;
import com.tmdc.dialink.user.NewAccount;
import com.tmdc.dialink.user.Role;
import com.tmdc.dialink.user.User;
import com.tmdc.dialink.user.UserAccounts;
import org.springframework.boot.test.context.TestComponent;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.UUID;

/** Accounts, providers and open schedules for appointment tests. Add with @Import. */
@TestComponent
public class BookingFixtures {

    public static final String PASSWORD = "booking test password";
    public static final ZoneId ZONE = ZoneId.of("Africa/Lagos");
    public static final int SLOT_MINUTES = 30;

    private final UserAccounts accounts;
    private final ProviderService providers;
    private final ScheduleService schedules;
    private final AccessTokenService accessTokens;
    private User admin;

    public BookingFixtures(UserAccounts accounts, ProviderService providers, ScheduleService schedules,
                           AccessTokenService accessTokens) {
        this.accounts = accounts;
        this.providers = providers;
        this.schedules = schedules;
        this.accessTokens = accessTokens;
    }

    public User account(Role role) {
        return accounts.create(new NewAccount(role.name().toLowerCase() + "-" + UUID.randomUUID() + "@example.com",
                "Test", role.name().charAt(0) + role.name().substring(1).toLowerCase(), null, role), PASSWORD);
    }

    public User admin() {
        if (admin == null) {
            admin = account(Role.ADMIN);
        }
        return admin;
    }

    /** A provider with a profile in {@link #ZONE}, open 08:00 to 18:00 every day in 30-minute slots. */
    public Provider provider() {
        User user = account(Role.PROVIDER);
        CurrentUser asAdmin = new CurrentUser(admin().getId(), Role.ADMIN);
        UUID profileId = providers.create(asAdmin, new CreateProviderRequest(user.getId(), "General practice",
                "LIC-" + UUID.randomUUID(), null, 5, ZONE.getId())).id();
        for (DayOfWeek day : DayOfWeek.values()) {
            schedules.create(asAdmin, profileId, new ScheduleRequest(day, LocalTime.of(8, 0), LocalTime.of(18, 0), SLOT_MINUTES));
        }
        return new Provider(user, profileId);
    }

    /** A slot start {@code daysAhead} days from today at the given local time in {@link #ZONE}. */
    public static Instant slot(int daysAhead, int hour, int minute) {
        return LocalDate.now(ZONE).plusDays(daysAhead).atTime(hour, minute).atZone(ZONE).toInstant();
    }

    public String bearer(User user) {
        return "Bearer " + accessTokens.issue(user);
    }

    public record Provider(User user, UUID profileId) {
    }
}
