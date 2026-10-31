package com.tmdc.dialink.appointment;

import com.tmdc.dialink.email.EmailMessage;
import com.tmdc.dialink.email.EmailOutbox;
import com.tmdc.dialink.provider.ProviderProfile;
import com.tmdc.dialink.provider.ProviderProfileRepository;
import com.tmdc.dialink.security.CurrentUser;
import com.tmdc.dialink.user.Role;
import com.tmdc.dialink.user.User;
import com.tmdc.dialink.user.UserRepository;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;

/**
 * Tells the other side of an appointment what changed, by email through the outbox, in the
 * transaction of the change (OPEN_QUESTIONS #22). Nobody is told about their own action.
 * Messages carry names and the time only: never the reason, the specialty or anything else
 * that hints at health.
 */
@Component
public class AppointmentNotifier {

    private static final DateTimeFormatter WHEN =
            DateTimeFormatter.ofPattern("EEEE d MMMM yyyy 'at' HH:mm", Locale.ENGLISH);

    private final UserRepository users;
    private final ProviderProfileRepository providers;
    private final EmailOutbox outbox;

    public AppointmentNotifier(UserRepository users, ProviderProfileRepository providers, EmailOutbox outbox) {
        this.users = users;
        this.providers = providers;
        this.outbox = outbox;
    }

    /** A new REQUESTED appointment, or the replacement made by a reschedule ({@code movedFrom} set). */
    void requested(Appointment appointment, CurrentUser caller, Instant movedFrom) {
        People people = people(appointment);
        String when = people.at(appointment.getStartTime());
        if (movedFrom != null) {
            send(people.provider(), "Appointment moved: please confirm the new time",
                    people.patientName() + " moved their appointment from " + people.at(movedFrom) + " to " + when
                            + ". Open Dialink to confirm the new time.");
        } else {
            send(people.provider(), "New appointment request",
                    people.patientName() + " asked for an appointment on " + when
                            + ". Open Dialink to confirm or cancel it.");
        }
        if (caller.role() != Role.PATIENT) {
            send(people.patient(), movedFrom != null ? "Your appointment was moved" : "An appointment was booked for you",
                    "Your appointment with " + people.providerName() + " is now requested for " + when
                            + ". You will get another email when it is confirmed.");
        }
    }

    void confirmed(Appointment appointment) {
        People people = people(appointment);
        send(people.patient(), "Your appointment is confirmed",
                "Your appointment with " + people.providerName() + " on " + people.at(appointment.getStartTime())
                        + " is confirmed.");
    }

    /** Tells whoever did not cancel it: the patient, the provider, or both when an admin did. */
    void cancelled(Appointment appointment, CurrentUser caller) {
        People people = people(appointment);
        String when = people.at(appointment.getStartTime());
        if (!people.patient().getId().equals(caller.id())) {
            send(people.patient(), "Your appointment was cancelled",
                    "Your appointment with " + people.providerName() + " on " + when + " was cancelled. "
                            + "You can book another time in Dialink.");
        }
        if (!people.provider().getId().equals(caller.id())) {
            send(people.provider(), "Appointment cancelled",
                    "The appointment with " + people.patientName() + " on " + when + " was cancelled.");
        }
    }

    /** Cancelled because an admin suspended or closed {@code closedUserId}'s account: tells the other side only. */
    void cancelledForAccount(Appointment appointment, UUID closedUserId) {
        People people = people(appointment);
        String when = people.at(appointment.getStartTime());
        if (people.provider().getId().equals(closedUserId)) {
            send(people.patient(), "Your appointment was cancelled",
                    "Your appointment with " + people.providerName() + " on " + when + " was cancelled because "
                            + "the provider is no longer available on Dialink. You can book with another provider.");
        } else {
            send(people.provider(), "Appointment cancelled",
                    "The appointment with " + people.patientName() + " on " + when + " was cancelled by Dialink.");
        }
    }

    /** The day-before reminder (AppointmentReminders). */
    void reminder(Appointment appointment) {
        People people = people(appointment);
        send(people.patient(), "Reminder: your appointment is coming up",
                "This is a reminder of your appointment with " + people.providerName() + " on "
                        + people.at(appointment.getStartTime()) + ". If you cannot come, cancel it in Dialink.");
    }

    private void send(User to, String subject, String text) {
        outbox.queue(new EmailMessage(to.getEmail(), subject, EmailMessage.greeting(to.getFirstName()) + text + "\n"));
    }

    private People people(Appointment appointment) {
        ProviderProfile profile = providers.findById(appointment.getProviderId()).orElseThrow();
        return new People(users.findById(appointment.getPatientId()).orElseThrow(),
                users.findById(profile.getUserId()).orElseThrow(), profile.zone());
    }

    private record People(User patient, User provider, ZoneId zone) {

        String patientName() {
            return patient.getFirstName() + " " + patient.getLastName();
        }

        String providerName() {
            return provider.getFirstName() + " " + provider.getLastName();
        }

        /** In the provider's time zone, where the appointment takes place, e.g. "Monday 3 November 2026 at 09:00 (Africa/Lagos)". */
        String at(Instant instant) {
            return WHEN.format(instant.atZone(zone)) + " (" + zone.getId() + ")";
        }
    }
}
