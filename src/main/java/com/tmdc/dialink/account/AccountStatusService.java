package com.tmdc.dialink.account;

import com.tmdc.dialink.appointment.AppointmentService;
import com.tmdc.dialink.auth.RefreshTokenService;
import com.tmdc.dialink.common.PageResponse;
import com.tmdc.dialink.common.ProblemException;
import com.tmdc.dialink.common.ResourceNotFoundException;
import com.tmdc.dialink.security.CurrentUser;
import com.tmdc.dialink.user.AccountStatusAudit;
import com.tmdc.dialink.user.AccountStatusAuditRepository;
import com.tmdc.dialink.user.User;
import com.tmdc.dialink.user.UserRepository;
import com.tmdc.dialink.user.UserStatus;
import com.tmdc.dialink.web.RequestOrigin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * Admins take accounts out of use and back (spec 6 statuses).
 * <ul>
 *   <li><b>Suspend</b> (ACTIVE to SUSPENDED): temporary, for example during an investigation.</li>
 *   <li><b>Reactivate</b> (SUSPENDED to ACTIVE).</li>
 *   <li><b>Deactivate</b> (ACTIVE, SUSPENDED or INVITED to DEACTIVATED): final, for someone who
 *       has left. The account and its history stay; the address stays taken.</li>
 * </ul>
 * Taking an account out of use ends its sessions at once and cancels its upcoming
 * appointments, telling the other side. Every change is audited. Admins cannot change their
 * own status, so the last admin cannot lock everyone out.
 */
@Service
public class AccountStatusService {

    private static final Logger log = LoggerFactory.getLogger(AccountStatusService.class);

    private final UserRepository users;
    private final AccountStatusAuditRepository audits;
    private final RefreshTokenService refreshTokens;
    private final AppointmentService appointments;
    private final Clock clock;

    public AccountStatusService(UserRepository users, AccountStatusAuditRepository audits,
                                RefreshTokenService refreshTokens, AppointmentService appointments, Clock clock) {
        this.users = users;
        this.audits = audits;
        this.refreshTokens = refreshTokens;
        this.appointments = appointments;
        this.clock = clock;
    }

    /** What changed. {@code cancelledAppointments} is 0 for a reactivation. */
    public record StatusChange(UUID userId, UserStatus status, int cancelledAppointments) {
    }

    /** One audit row, for the admin audit view. */
    public record StatusAuditEntry(UserStatus oldStatus, UserStatus newStatus, UUID changedBy, Instant changedAt,
                                   String requestId) {
    }

    @Transactional
    public StatusChange suspend(CurrentUser admin, UUID userId) {
        return change(admin, userId, Set.of(UserStatus.ACTIVE), UserStatus.SUSPENDED);
    }

    @Transactional
    public StatusChange reactivate(CurrentUser admin, UUID userId) {
        return change(admin, userId, Set.of(UserStatus.SUSPENDED), UserStatus.ACTIVE);
    }

    @Transactional
    public StatusChange deactivate(CurrentUser admin, UUID userId) {
        return change(admin, userId, Set.of(UserStatus.ACTIVE, UserStatus.SUSPENDED, UserStatus.INVITED),
                UserStatus.DEACTIVATED);
    }

    /** Newest first. */
    @Transactional(readOnly = true)
    public PageResponse<StatusAuditEntry> history(CurrentUser admin, UUID userId, int page, int size) {
        requireAdmin(admin);
        users.findById(userId).orElseThrow(ResourceNotFoundException::new);
        PageRequest request = PageRequest.of(page, Math.min(size, PageResponse.MAX_SIZE),
                Sort.by(Sort.Order.desc("changedAt"), Sort.Order.desc("id")));
        return PageResponse.of(audits.findAllByUserId(userId, request), a -> new StatusAuditEntry(
                a.getOldStatus(), a.getNewStatus(), a.getChangedBy(), a.getChangedAt(), a.getRequestId()));
    }

    private StatusChange change(CurrentUser admin, UUID userId, Set<UserStatus> from, UserStatus to) {
        requireAdmin(admin);
        if (admin.id().equals(userId)) {
            throw new AccessDeniedException("Admins cannot change their own status");
        }
        User user = users.findByIdAndDeletedAtIsNull(userId).orElseThrow(ResourceNotFoundException::new);
        if (!from.contains(user.getStatus())) {
            throw ProblemException.conflict("invalid-status-change", "Invalid status change",
                    "An account that is " + user.getStatus() + " cannot become " + to + ".");
        }
        Instant now = clock.instant();
        UserStatus previous = user.changeStatus(to, now);
        users.saveAndFlush(user);
        audits.save(AccountStatusAudit.of(user.getId(), previous, to, admin.id(), now, RequestOrigin.current()));
        int cancelled = 0;
        if (to != UserStatus.ACTIVE) {
            cancelled = appointments.cancelUpcomingFor(user, admin);
            refreshTokens.revokeAll(user.getId());
        }
        log.warn("Account {} changed from {} to {} by admin {}; {} upcoming appointments cancelled",
                user.getId(), previous, to, admin.id(), cancelled);
        return new StatusChange(user.getId(), to, cancelled);
    }

    /** Defence in depth behind @PreAuthorize. */
    private static void requireAdmin(CurrentUser caller) {
        if (!caller.isAdmin()) {
            throw new AccessDeniedException("Admin role required");
        }
    }
}
