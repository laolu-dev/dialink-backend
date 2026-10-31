package com.tmdc.dialink.appointment;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Soft-deleted appointments are invisible to every query here except {@link #findById}. */
public interface AppointmentRepository extends JpaRepository<Appointment, UUID> {

    Optional<Appointment> findByIdAndDeletedAtIsNull(UUID id);

    /** Serialises status changes on one appointment, so two cannot both pass the state check. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Appointment a where a.id = :id and a.deletedAt is null")
    Optional<Appointment> findForUpdate(@Param("id") UUID id);

    Page<Appointment> findAllByDeletedAtIsNull(Pageable pageable);

    /**
     * Confirmed appointments starting in [from, to) whose patient has not been reminded,
     * locked so instances share the work (AppointmentReminders). Needs dialink.role = SYSTEM
     * to see past RLS.
     */
    @Query(value = """
            SELECT * FROM appointments
            WHERE status = 'CONFIRMED' AND reminder_sent_at IS NULL AND deleted_at IS NULL
              AND start_time >= :from AND start_time < :to
            ORDER BY start_time, id
            LIMIT :limit
            FOR UPDATE SKIP LOCKED""", nativeQuery = true)
    List<Appointment> lockDueReminders(@Param("from") Instant from, @Param("to") Instant to, @Param("limit") int limit);

    /** Serialises bookings by one patient for the rest of the transaction, so the limit counts cannot race. */
    @Query(value = "select cast(pg_advisory_xact_lock(hashtextextended(:key, 0)) as text)", nativeQuery = true)
    String lockForBooking(@Param("key") String key);

    @Query("""
            select count(a) from Appointment a
            where a.patientId = :patientId and a.deletedAt is null and a.endTime > :now
              and a.status in (com.tmdc.dialink.appointment.AppointmentStatus.REQUESTED,
                               com.tmdc.dialink.appointment.AppointmentStatus.CONFIRMED)""")
    long countActive(@Param("patientId") UUID patientId, @Param("now") Instant now);

    @Query("""
            select count(a) from Appointment a
            where a.patientId = :patientId and a.providerId = :providerId and a.deletedAt is null and a.endTime > :now
              and a.status in (com.tmdc.dialink.appointment.AppointmentStatus.REQUESTED,
                               com.tmdc.dialink.appointment.AppointmentStatus.CONFIRMED)""")
    long countActiveWithProvider(@Param("patientId") UUID patientId, @Param("providerId") UUID providerId,
                                 @Param("now") Instant now);

    Page<Appointment> findAllByPatientIdAndDeletedAtIsNull(UUID patientId, Pageable pageable);

    /** Active appointments of a patient or a provider profile that have not started, locked for cancelling. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select a from Appointment a
            where (a.patientId = :patientId or a.providerId = :providerId) and a.deletedAt is null
              and a.startTime > :now
              and a.status in (com.tmdc.dialink.appointment.AppointmentStatus.REQUESTED,
                               com.tmdc.dialink.appointment.AppointmentStatus.CONFIRMED)
            order by a.startTime, a.id""")
    List<Appointment> lockUpcoming(@Param("patientId") UUID patientId, @Param("providerId") UUID providerId,
                                   @Param("now") Instant now);

    Page<Appointment> findAllByProviderIdAndDeletedAtIsNull(UUID providerId, Pageable pageable);

    /**
     * Whether the provider account has a current or past (not cancelled, not deleted)
     * appointment with the patient: the care relationship that lets a provider read the
     * patient's profile (OPEN_QUESTIONS #21). The RLS policy in V8 uses the same rule.
     */
    @Query("""
            select count(a) > 0 from Appointment a, com.tmdc.dialink.provider.ProviderProfile p
            where p.id = a.providerId and p.userId = :providerUserId and a.patientId = :patientId
              and a.deletedAt is null and a.status <> com.tmdc.dialink.appointment.AppointmentStatus.CANCELLED""")
    boolean hasCareRelationship(@Param("providerUserId") UUID providerUserId, @Param("patientId") UUID patientId);
}
