package com.tmdc.dialink.email;

/** Hands one message to the configured provider ({@link EmailProperties}). Throws if it could not. */
public interface MailTransport {

    void send(EmailMessage message);
}
