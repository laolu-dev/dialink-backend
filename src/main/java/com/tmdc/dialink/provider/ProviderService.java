package com.tmdc.dialink.provider;

import com.tmdc.dialink.common.PageResponse;
import com.tmdc.dialink.common.ProblemException;
import com.tmdc.dialink.common.ResourceNotFoundException;
import com.tmdc.dialink.provider.ProviderDtos.CreateProviderRequest;
import com.tmdc.dialink.provider.ProviderDtos.ProviderResponse;
import com.tmdc.dialink.provider.ProviderDtos.UpdateProviderRequest;
import com.tmdc.dialink.security.CurrentUser;
import com.tmdc.dialink.user.Role;
import com.tmdc.dialink.user.User;
import com.tmdc.dialink.user.UserRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Provider directory. Any signed-in user may browse bookable providers (patients need to
 * find one); only admins create or change profiles, because license and NPI numbers are
 * credentials an admin has verified.
 */
@Service
public class ProviderService {

    private final ProviderProfileRepository profiles;
    private final UserRepository users;
    private final Clock clock;

    public ProviderService(ProviderProfileRepository profiles, UserRepository users, Clock clock) {
        this.profiles = profiles;
        this.users = users;
        this.clock = clock;
    }

    /**
     * Bookable providers, optionally filtered: {@code specialty} and {@code name} (first and
     * last name) each match anywhere, ignoring case. Blank filters are ignored.
     */
    @Transactional(readOnly = true)
    public PageResponse<ProviderResponse> list(CurrentUser caller, String specialty, String name, int page, int size) {
        PageRequest request = PageRequest.of(page, Math.min(size, PageResponse.MAX_SIZE), Sort.by("createdAt", "id"));
        Page<ProviderProfile> result = profiles.searchBookable(contains(specialty), contains(name), request);
        Map<UUID, User> owners = users.findAllById(result.map(ProviderProfile::getUserId).toList()).stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));
        return PageResponse.of(result, p -> ProviderResponse.of(p, owners.get(p.getUserId()), privileged(caller, p)));
    }

    @Transactional(readOnly = true)
    public List<String> specialties() {
        return profiles.bookableSpecialties();
    }

    /** A lower-case LIKE pattern matching the text anywhere, with LIKE's own characters escaped; null for no filter. */
    private static String contains(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String escaped = text.strip().toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }

    /** Admins also see profiles whose account is suspended or deleted; everyone else only bookable ones. */
    @Transactional(readOnly = true)
    public ProviderResponse get(CurrentUser caller, UUID id) {
        ProviderProfile profile = (caller.isAdmin() ? profiles.findById(id) : profiles.findBookable(id))
                .orElseThrow(ResourceNotFoundException::new);
        return ProviderResponse.of(profile, owner(profile), privileged(caller, profile));
    }

    @Transactional
    public ProviderResponse create(CurrentUser caller, CreateProviderRequest request) {
        requireAdmin(caller);
        User user = users.findByIdAndDeletedAtIsNull(request.userId())
                .filter(u -> u.getRole() == Role.PROVIDER)
                .orElseThrow(() -> ProblemException.unprocessable("not-a-provider-account", "Not a provider account",
                        "userId must refer to an existing PROVIDER account."));
        if (profiles.existsByUserId(user.getId())) {
            throw ProblemException.conflict("provider-profile-exists", "Provider profile exists",
                    "This account already has a provider profile.");
        }
        ProviderProfile profile = ProviderProfile.create(user.getId(), clock.instant());
        return save(profile, user, request.specialty(), request.licenseNumber(), request.npiNumber(),
                request.yearsExperience(), request.timeZone());
    }

    @Transactional
    public ProviderResponse update(CurrentUser caller, UUID id, UpdateProviderRequest request) {
        requireAdmin(caller);
        ProviderProfile profile = profiles.findById(id).orElseThrow(ResourceNotFoundException::new);
        return save(profile, owner(profile), request.specialty(), request.licenseNumber(), request.npiNumber(),
                request.yearsExperience(), request.timeZone());
    }

    private ProviderResponse save(ProviderProfile profile, User owner, String specialty, String licenseNumber, String npiNumber,
                                  Integer yearsExperience, String timeZone) {
        String license = licenseNumber.trim();
        String npi = npiNumber == null || npiNumber.isBlank() ? null : npiNumber.trim();
        if (profiles.existsByLicenseNumberAndIdNot(license, profile.getId())
                || (npi != null && profiles.existsByNpiNumberAndIdNot(npi, profile.getId()))) {
            throw credentialsTaken();
        }
        profile.replace(specialty.trim(), license, npi, yearsExperience, zone(timeZone), clock.instant());
        try {
            return ProviderResponse.of(profiles.saveAndFlush(profile), owner, true);
        } catch (DataIntegrityViolationException e) {
            // A concurrent request took the same user, license or NPI (all unique in the schema).
            throw credentialsTaken();
        }
    }

    private User owner(ProviderProfile profile) {
        return users.findById(profile.getUserId()).orElse(null);
    }

    private static ZoneId zone(String timeZone) {
        if (!ZoneId.getAvailableZoneIds().contains(timeZone)) {
            throw ProblemException.badRequest("invalid-time-zone", "Invalid time zone",
                    "timeZone must be an IANA zone id such as Africa/Lagos.");
        }
        return ZoneId.of(timeZone);
    }

    private static ProblemException credentialsTaken() {
        return ProblemException.conflict("provider-credentials-taken", "Credentials already registered",
                "This license or NPI number belongs to another provider profile.");
    }

    private static boolean privileged(CurrentUser caller, ProviderProfile profile) {
        return caller.isAdmin() || profile.isOwnedBy(caller.id());
    }

    /** Defence in depth behind @PreAuthorize. */
    private static void requireAdmin(CurrentUser caller) {
        if (!caller.isAdmin()) {
            throw new AccessDeniedException("Admin role required");
        }
    }
}
