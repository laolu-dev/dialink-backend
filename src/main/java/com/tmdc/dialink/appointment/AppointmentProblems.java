package com.tmdc.dialink.appointment;

import com.tmdc.dialink.common.ProblemException;
import org.springframework.http.HttpStatus;

final class AppointmentProblems {

    private AppointmentProblems() {
    }

    static ProblemException slotUnavailable() {
        return ProblemException.conflict("slot-unavailable", "Slot unavailable",
                "This provider already has an appointment at that time. Choose another slot.");
    }

    static ProblemException invalidTransition(AppointmentStatus from, AppointmentStatus to) {
        return ProblemException.conflict("invalid-transition", "Invalid status change",
                "An appointment that is " + from + " cannot become " + to + ".");
    }

    static ProblemException notStarted() {
        return ProblemException.conflict("not-started", "Appointment not started",
                "An appointment can only be completed or marked as a no-show once it has started.");
    }

    static ProblemException patientMayOnlyDeleteRequested() {
        return ProblemException.conflict("not-deletable", "Appointment cannot be deleted",
                "Only a REQUESTED appointment can be deleted. Cancel a confirmed appointment instead.");
    }

    static ProblemException startInPast() {
        return ProblemException.unprocessable("start-in-past", "Start time in the past",
                "The appointment must start in the future.");
    }

    static ProblemException tooSoon() {
        return ProblemException.unprocessable("too-soon", "Too soon",
                "Appointments must be booked at least " + BookingLimits.MIN_NOTICE.toHours() + " hours before they start.");
    }

    static ProblemException tooFarAhead() {
        return ProblemException.unprocessable("too-far-ahead", "Too far ahead",
                "Appointments can be booked at most " + BookingLimits.HORIZON.toDays() + " days ahead.");
    }

    static ProblemException bookingLimit() {
        return ProblemException.conflict("booking-limit", "Booking limit reached",
                "A patient can hold at most " + BookingLimits.MAX_ACTIVE + " upcoming appointments.");
    }

    static ProblemException providerBookingLimit() {
        return ProblemException.conflict("provider-booking-limit", "Booking limit reached",
                "A patient can hold at most " + BookingLimits.MAX_ACTIVE_PER_PROVIDER + " upcoming appointments with one provider.");
    }

    static ProblemException patientOverlap() {
        return ProblemException.conflict("patient-overlap", "Overlapping appointment",
                "The patient already has an appointment at that time.");
    }

    static ProblemException alreadyStarted() {
        return ProblemException.conflict("already-started", "Appointment already started",
                "An appointment can only be rescheduled before it starts.");
    }

    static ProblemException sameSlot() {
        return ProblemException.unprocessable("same-slot", "Same slot",
                "The new start time is the appointment's current start time.");
    }

    static ProblemException outsideSchedule() {
        return ProblemException.unprocessable("outside-schedule", "Not an available slot",
                "The start time is not a slot in the provider's schedule for that day.");
    }

    static ProblemException unknownProvider() {
        return ProblemException.unprocessable("unknown-provider", "Unknown provider",
                "No bookable provider has that id.");
    }

    static ProblemException patientRequired() {
        return ProblemException.unprocessable("patient-required", "Patient required",
                "Admins must give the patientId of the patient they are booking for.");
    }

    static ProblemException emailNotVerified() {
        return new ProblemException(HttpStatus.FORBIDDEN, "email-not-verified", "Email not verified",
                "Confirm your email address before booking: open the link we emailed you, or ask for a new one.");
    }

    static ProblemException notAPatient() {
        return ProblemException.unprocessable("not-a-patient", "Not a patient",
                "patientId is not an active patient account.");
    }
}
