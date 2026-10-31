package com.tmdc.dialink.email;

/**
 * A plain-text email. Messages must never contain health information (OPEN_QUESTIONS #22):
 * no appointment reason, no specialty, nothing from a patient profile. The body may hold a
 * single-use link, so toString shows neither the address nor the body.
 */
public record EmailMessage(String to, String subject, String body) {

    /** "Hello Ada," and a blank line; accounts from before names were required may have none. */
    public static String greeting(String firstName) {
        return "Hello " + (firstName == null || firstName.isBlank() ? "there" : firstName) + ",\n\n";
    }

    @Override
    public String toString() {
        return "EmailMessage[subject=" + subject + ", ***]";
    }
}
