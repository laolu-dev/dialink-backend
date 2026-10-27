package com.tmdc.dialink.appointment;

import org.springframework.data.repository.Repository;

import java.util.List;
import java.util.UUID;

/** Insert and read only: no update or delete methods, matching the database grants. */
public interface AppointmentAuditRepository extends Repository<AppointmentAudit, UUID> {

    AppointmentAudit save(AppointmentAudit audit);

    List<AppointmentAudit> findAllByAppointmentIdOrderByChangedAtAscIdAsc(UUID appointmentId);
}
