package com.tmdc.dialink.appointment;

import com.tmdc.dialink.appointment.AppointmentDtos.AppointmentResponse;
import com.tmdc.dialink.appointment.AppointmentDtos.AuditEntry;
import com.tmdc.dialink.appointment.AppointmentDtos.BookAppointmentRequest;
import com.tmdc.dialink.appointment.AppointmentDtos.Booked;
import com.tmdc.dialink.appointment.AppointmentDtos.PatientSummary;
import com.tmdc.dialink.appointment.AppointmentDtos.ProviderSummary;
import com.tmdc.dialink.appointment.AppointmentDtos.RescheduleRequest;
import com.tmdc.dialink.common.PageResponse;
import com.tmdc.dialink.common.ResourceNotFoundException;
import com.tmdc.dialink.idempotency.IdempotencyService;
import com.tmdc.dialink.idempotency.IdempotencyService.Stored;
import com.tmdc.dialink.provider.ProviderProfile;
import com.tmdc.dialink.provider.ProviderProfileRepository;
import com.tmdc.dialink.provider.ProviderScheduleRepository;
import com.tmdc.dialink.security.CurrentUser;
import com.tmdc.dialink.user.Role;
import com.tmdc.dialink.user.User;
import com.tmdc.dialink.user.UserRepository;
import com.tmdc.dialink.user.UserStatus;
import com.tmdc.dialink.web.RequestOrigin;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Booking and the appointment lifecycle (spec 7 and 8).
 * <p>
 * Who sees an appointment: its patient, its provider and admins. Anyone else gets the same
 * 404 as for an id that does not exist. Ownership is checked here; the RLS policy in V8 is
 * a second, independent check.
 * <p>
 * Booking limits ({@link BookingLimits}) are checked under a per-patient lock.
 * <p>
 * Double booking is prevented by the {@code no_provider_overlap} exclusion constraint, not
 * by a pre-check: the database lets exactly one of two overlapping bookings commit, and the
 * loser's 23P01 becomes a 409. Bookings for one provider also take a row lock on the provider
 * profile first. That is not what prevents double booking; it stops concurrent conflicting
 * inserts from waiting on each other inside the constraint check and deadlocking (which
 * PostgreSQL would resolve by failing one of them with an error instead of a clean 409).
 * <p>
 * Every status change writes an audit row in the same transaction as the change, and the
 * other side is emailed about requests, confirmations and cancellations
 * ({@link AppointmentNotifier}).
 */
@Service
public class AppointmentService {

    private static final String EXCLUSION_VIOLATION = "23P01";
    private static final String PATIENT_OVERLAP = "no_patient_overlap";
    private static final Sort ORDER = Sort.by(Sort.Order.desc("startTime"), Sort.Order.asc("id"));

    private final AppointmentRepository appointments;
    private final AppointmentAuditRepository audits;
    private final ProviderProfileRepository providers;
    private final ProviderScheduleRepository schedules;
    private final UserRepository users;
    private final IdempotencyService idempotency;
    private final JsonMapper json;
    private final AppointmentNotifier notifier;
    private final Clock clock;

    public AppointmentService(AppointmentRepository appointments, AppointmentAuditRepository audits,
                              ProviderProfileRepository providers, ProviderScheduleRepository schedules,
                              UserRepository users, IdempotencyService idempotency, JsonMapper json,
                              AppointmentNotifier notifier, Clock clock) {
        this.appointments = appointments;
        this.audits = audits;
        this.providers = providers;
        this.schedules = schedules;
        this.users = users;
        this.idempotency = idempotency;
        this.json = json;
        this.notifier = notifier;
        this.clock = clock;
    }

    // --- booking ---------------------------------------------------------------------------

    /** Patients book for themselves; admins book for a named patient. Providers are refused before this. */
    @Transactional
    public Booked book(CurrentUser caller, BookAppointmentRequest request, String idempotencyKey) {
        UUID patientId = bookingPatient(caller, request);
        Instant start = request.startTime().toInstant();

        String canonicalRequest = null;
        if (idempotencyKey != null) {
            canonicalRequest = String.join("\n", "POST /api/v1/appointments",
                    request.providerId().toString(), start.toString(), patientId.toString(),
                    Objects.requireNonNullElse(request.reason(), ""));
            Stored stored = idempotency.claim(caller.id(), idempotencyKey, canonicalRequest).orElse(null);
            if (stored != null) {
                // The body holds only the id; the appointment is re-read so no PHI is ever stored there.
                UUID id = UUID.fromString(json.readTree(stored.body()).get("appointmentId").asString());
                return new Booked(response(appointments.findById(id).orElseThrow()), true);
            }
        }

        Appointment appointment = reserve(caller, patientId, request.providerId(), start, request.reason(), null,
                clock.instant());
        notifier.requested(appointment, caller, null);

        if (idempotencyKey != null) {
            idempotency.complete(caller.id(), idempotencyKey, canonicalRequest, HttpStatus.CREATED.value(),
                    json.writeValueAsString(Map.of("appointmentId", appointment.getId())));
        }
        return new Booked(response(appointment), false);
    }

    /**
     * Moves an appointment to another free slot with the same provider: the old one is
     * cancelled and a new REQUESTED one is booked in one transaction, so if the new slot is
     * taken (or any limit refuses it) nothing changes. The provider confirms the new time.
     * Its patient or an admin, before it starts; the old appointment does not count against
     * the limits.
     */
    @Transactional
    public AppointmentResponse reschedule(CurrentUser caller, UUID id, RescheduleRequest request) {
        Appointment old = lockVisible(caller, id);
        if (caller.role() == Role.PROVIDER) {
            throw new AccessDeniedException("Providers cancel instead of rescheduling");
        }
        if (!old.getStatus().canBecome(AppointmentStatus.CANCELLED)) {
            throw AppointmentProblems.invalidTransition(old.getStatus(), AppointmentStatus.CANCELLED);
        }
        Instant now = clock.instant();
        if (old.hasStarted(now)) {
            throw AppointmentProblems.alreadyStarted();
        }
        Instant start = request.startTime().toInstant();
        if (start.equals(old.getStartTime())) {
            throw AppointmentProblems.sameSlot();
        }
        AppointmentStatus previous = old.moveTo(AppointmentStatus.CANCELLED, now);
        appointments.saveAndFlush(old);
        audit(old, previous, AppointmentStatus.CANCELLED, caller, now);
        Appointment replacement = reserve(caller, old.getPatientId(), old.getProviderId(), start, old.getReason(),
                old.getId(), now);
        notifier.requested(replacement, caller, old.getStartTime());
        return response(replacement);
    }

    /**
     * Books one slot after the caller-specific checks: limits, the schedule, then the insert,
     * whose exclusion constraints are the real guarantee. Locks in a fixed order (patient,
     * then provider) so concurrent bookings and reschedules cannot deadlock.
     */
    private Appointment reserve(CurrentUser caller, UUID patientId, UUID providerId, Instant start, String reason,
                                UUID replaces, Instant now) {
        BookingLimits.checkStart(start, now);
        User patient = users.findByIdAndDeletedAtIsNull(patientId)
                .filter(user -> user.getRole() == Role.PATIENT && user.getStatus() == UserStatus.ACTIVE)
                .orElseThrow(AppointmentProblems::notAPatient);
        // Admins book on the patient's behalf (by phone, say) and vouch for them.
        if (!caller.isAdmin() && !patient.isEmailVerified()) {
            throw AppointmentProblems.emailNotVerified();
        }
        ProviderProfile provider = providers.findBookable(providerId)
                .orElseThrow(AppointmentProblems::unknownProvider);

        appointments.lockForBooking("patient:" + patientId);
        if (!caller.isAdmin()) {
            if (appointments.countActive(patientId, now) >= BookingLimits.MAX_ACTIVE) {
                throw AppointmentProblems.bookingLimit();
            }
            if (appointments.countActiveWithProvider(patientId, provider.getId(), now) >= BookingLimits.MAX_ACTIVE_PER_PROVIDER) {
                throw AppointmentProblems.providerBookingLimit();
            }
        }
        providers.findForUpdate(provider.getId());
        Instant end = SlotRules.endOfSlot(schedules.findAllByProviderId(provider.getId()), provider.zone(), start)
                .orElseThrow(AppointmentProblems::outsideSchedule);

        Appointment appointment = Appointment.request(patientId, provider.getId(), start, end, reason, replaces, now);
        try {
            appointments.saveAndFlush(appointment);
        } catch (DataIntegrityViolationException e) {
            if (NestedExceptionUtils.getMostSpecificCause(e) instanceof SQLException sql
                    && EXCLUSION_VIOLATION.equals(sql.getSQLState())) {
                // The driver names the violated constraint in the message, e.g. ... exclusion constraint "no_patient_overlap".
                throw sql.getMessage() != null && sql.getMessage().contains('"' + PATIENT_OVERLAP + '"')
                        ? AppointmentProblems.patientOverlap()
                        : AppointmentProblems.slotUnavailable();
            }
            throw e;
        }
        audit(appointment, null, AppointmentStatus.REQUESTED, caller, now);
        return appointment;
    }

    private static UUID bookingPatient(CurrentUser caller, BookAppointmentRequest request) {
        if (caller.isAdmin()) {
            if (request.patientId() == null) {
                throw AppointmentProblems.patientRequired();
            }
            return request.patientId();
        }
        if (request.patientId() != null && !request.patientId().equals(caller.id())) {
            // Refused whether or not that id exists, so nothing is revealed.
            throw new AccessDeniedException("Patients book for themselves");
        }
        return caller.id();
    }

    // --- reading ---------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public AppointmentResponse get(CurrentUser caller, UUID id) {
        Appointment appointment = appointments.findByIdAndDeletedAtIsNull(id)
                .filter(a -> isParticipant(caller, a))
                .orElseThrow(ResourceNotFoundException::new);
        return response(appointment);
    }

    /** Every status change of one appointment, oldest first, including deleted appointments. Admins only. */
    @Transactional(readOnly = true)
    public List<AuditEntry> auditTrail(CurrentUser caller, UUID id) {
        if (!caller.isAdmin()) {
            throw new AccessDeniedException("Admin role required");
        }
        appointments.findById(id).orElseThrow(ResourceNotFoundException::new);
        return audits.findAllByAppointmentIdOrderByChangedAtAscIdAsc(id).stream()
                .map(a -> new AuditEntry(a.getOldStatus(), a.getNewStatus(), a.getChangedBy(), a.getChangedAt(),
                        a.getRequestId(), a.getIpAddress() == null ? null : a.getIpAddress().getHostAddress()))
                .toList();
    }

    /** Every appointment; admins only (enforced in the controller). */
    @Transactional(readOnly = true)
    public PageResponse<AppointmentResponse> listAll(int page, int size) {
        return page(appointments.findAllByDeletedAtIsNull(pageable(page, size)));
    }

    /**
     * A user's appointments: as the patient for a patient account, as the provider for a
     * provider account. Patients and providers may only ask about themselves; for anyone
     * else they get the same 404 as for an unknown user.
     */
    @Transactional(readOnly = true)
    public PageResponse<AppointmentResponse> listForUser(CurrentUser caller, UUID userId, int page, int size) {
        if (!caller.canActOn(userId)) {
            throw new ResourceNotFoundException();
        }
        User user = users.findByIdAndDeletedAtIsNull(userId).orElseThrow(ResourceNotFoundException::new);
        Pageable pageable = pageable(page, size);
        Page<Appointment> result = switch (user.getRole()) {
            case PATIENT -> appointments.findAllByPatientIdAndDeletedAtIsNull(userId, pageable);
            case PROVIDER -> providers.findByUserId(userId)
                    .map(profile -> appointments.findAllByProviderIdAndDeletedAtIsNull(profile.getId(), pageable))
                    .orElseGet(() -> Page.empty(pageable));
            case ADMIN -> Page.empty(pageable);
        };
        return page(result);
    }

    // --- status changes --------------------------------------------------------------------

    /**
     * The appointment's provider or an admin. Confirming inside the reminder window counts as
     * the reminder, so the patient does not get two emails at once.
     */
    @Transactional
    public AppointmentResponse confirm(CurrentUser caller, UUID id) {
        Appointment appointment = lockVisible(caller, id);
        requireProviderOrAdmin(caller);
        AppointmentResponse response = change(appointment, AppointmentStatus.CONFIRMED, caller);
        notifier.confirmed(appointment);
        Instant now = clock.instant();
        if (appointment.getStartTime().isBefore(now.plus(AppointmentReminders.AHEAD))) {
            appointment.markReminded(now);
        }
        return response;
    }

    /** Its patient, its provider or an admin, while REQUESTED or CONFIRMED. */
    @Transactional
    public AppointmentResponse cancel(CurrentUser caller, UUID id) {
        Appointment appointment = lockVisible(caller, id);
        AppointmentResponse response = change(appointment, AppointmentStatus.CANCELLED, caller);
        notifier.cancelled(appointment, caller);
        return response;
    }

    /** The appointment's provider or an admin, once it has started. */
    @Transactional
    public AppointmentResponse complete(CurrentUser caller, UUID id) {
        return afterStart(caller, id, AppointmentStatus.COMPLETED);
    }

    /** The appointment's provider or an admin, once it has started. */
    @Transactional
    public AppointmentResponse markNoShow(CurrentUser caller, UUID id) {
        return afterStart(caller, id, AppointmentStatus.NO_SHOW);
    }

    /**
     * Soft delete (spec 8): also cancels the appointment if it is still active. Patients may
     * delete their own only while REQUESTED; admins any. An audit row is written even when the
     * status is already terminal (old and new status equal), so the deletion itself is on record.
     */
    @Transactional
    public void delete(CurrentUser caller, UUID id) {
        Appointment appointment = lockVisible(caller, id);
        if (caller.role() == Role.PROVIDER) {
            throw new AccessDeniedException("Providers cancel instead of deleting");
        }
        if (!caller.isAdmin() && appointment.getStatus() != AppointmentStatus.REQUESTED) {
            throw AppointmentProblems.patientMayOnlyDeleteRequested();
        }
        Instant now = clock.instant();
        AppointmentStatus previous = appointment.getStatus();
        if (!previous.isTerminal()) {
            appointment.moveTo(AppointmentStatus.CANCELLED, now);
        }
        appointment.softDelete(now);
        appointments.saveAndFlush(appointment);
        audit(appointment, previous, appointment.getStatus(), caller, now);
        if (!previous.isTerminal()) {
            notifier.cancelled(appointment, caller);
        }
    }

    /**
     * Cancels every upcoming appointment of an account an admin suspended or deactivated (as
     * the patient, or through the provider profile), with an audit row each, and tells the
     * other side. Appointments already under way are left for the provider to close.
     *
     * @return how many were cancelled
     */
    @Transactional
    public int cancelUpcomingFor(User account, CurrentUser admin) {
        if (!admin.isAdmin()) {
            throw new AccessDeniedException("Admin role required");
        }
        UUID providerId = providers.findByUserId(account.getId()).map(ProviderProfile::getId).orElse(null);
        Instant now = clock.instant();
        List<Appointment> upcoming = appointments.lockUpcoming(account.getId(), providerId, now);
        for (Appointment appointment : upcoming) {
            AppointmentStatus previous = appointment.moveTo(AppointmentStatus.CANCELLED, now);
            audit(appointment, previous, AppointmentStatus.CANCELLED, admin, now);
            notifier.cancelledForAccount(appointment, account.getId());
        }
        appointments.flush();
        return upcoming.size();
    }

    private AppointmentResponse afterStart(CurrentUser caller, UUID id, AppointmentStatus target) {
        Appointment appointment = lockVisible(caller, id);
        requireProviderOrAdmin(caller);
        if (appointment.getStatus().canBecome(target) && !appointment.hasStarted(clock.instant())) {
            throw AppointmentProblems.notStarted();
        }
        return change(appointment, target, caller);
    }

    private AppointmentResponse change(Appointment appointment, AppointmentStatus target, CurrentUser caller) {
        if (!appointment.getStatus().canBecome(target)) {
            throw AppointmentProblems.invalidTransition(appointment.getStatus(), target);
        }
        Instant now = clock.instant();
        AppointmentStatus previous = appointment.moveTo(target, now);
        appointments.saveAndFlush(appointment);
        audit(appointment, previous, target, caller, now);
        return response(appointment);
    }

    /** Lock first, then check visibility, so the check and the change see the same row. */
    private Appointment lockVisible(CurrentUser caller, UUID id) {
        return appointments.findForUpdate(id)
                .filter(a -> isParticipant(caller, a))
                .orElseThrow(ResourceNotFoundException::new);
    }

    /** A patient who can see the appointment is its patient; this action is not theirs to take. */
    private static void requireProviderOrAdmin(CurrentUser caller) {
        if (caller.role() == Role.PATIENT) {
            throw new AccessDeniedException("Only the provider or an admin may do this");
        }
    }

    private boolean isParticipant(CurrentUser caller, Appointment appointment) {
        return switch (caller.role()) {
            case ADMIN -> true;
            case PATIENT -> appointment.getPatientId().equals(caller.id());
            case PROVIDER -> providers.findById(appointment.getProviderId())
                    .map(profile -> profile.isOwnedBy(caller.id()))
                    .orElse(false);
        };
    }

    private void audit(Appointment appointment, AppointmentStatus from, AppointmentStatus to,
                       CurrentUser caller, Instant now) {
        audits.save(AppointmentAudit.of(appointment.getId(), from, to, caller.id(), now, RequestOrigin.current()));
    }

    // --- responses -------------------------------------------------------------------------

    private static Pageable pageable(int page, int size) {
        return PageRequest.of(page, Math.min(size, PageResponse.MAX_SIZE), ORDER);
    }

    private PageResponse<AppointmentResponse> page(Page<Appointment> page) {
        List<AppointmentResponse> items = responses(page.getContent());
        return PageResponse.of(new PageImpl<>(items, page.getPageable(), page.getTotalElements()), Function.identity());
    }

    private AppointmentResponse response(Appointment appointment) {
        return responses(List.of(appointment)).getFirst();
    }

    /** Names for a page of appointments in two queries, not two per appointment. */
    private List<AppointmentResponse> responses(List<Appointment> page) {
        Map<UUID, ProviderProfile> profiles = providers.findAllById(
                        page.stream().map(Appointment::getProviderId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(ProviderProfile::getId, Function.identity()));
        Set<UUID> userIds = new HashSet<>();
        page.forEach(a -> userIds.add(a.getPatientId()));
        profiles.values().forEach(p -> userIds.add(p.getUserId()));
        Map<UUID, User> people = users.findAllById(userIds).stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));

        return page.stream().map(a -> {
            User patient = people.get(a.getPatientId());
            ProviderProfile profile = profiles.get(a.getProviderId());
            User providerUser = people.get(profile.getUserId());
            return new AppointmentResponse(a.getId(),
                    new PatientSummary(patient.getId(), patient.getFirstName(), patient.getLastName()),
                    new ProviderSummary(profile.getId(), providerUser.getFirstName(), providerUser.getLastName(),
                            profile.getSpecialty()),
                    a.getStartTime(), a.getEndTime(), a.getStatus(), a.getReason(), a.getRescheduledFrom(),
                    a.getCreatedAt(), a.getUpdatedAt());
        }).toList();
    }
}
