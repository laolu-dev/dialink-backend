package com.tmdc.dialink.support;

import com.tmdc.dialink.crypto.PhiCipher;
import com.tmdc.dialink.email.EmailMessage;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** Reads what the app queued in email_outbox (tests run with EMAIL_PROVIDER=log). Add with @Import. */
@TestComponent
public class SentEmails {

    private final JdbcTemplate jdbc;
    private final PhiCipher cipher;

    public SentEmails(JdbcTemplate jdbc, PhiCipher cipher) {
        this.jdbc = jdbc;
        this.cipher = cipher;
    }

    /** Every email queued for the address, oldest first. */
    public List<EmailMessage> to(String address) {
        return jdbc.query("SELECT recipient, subject, body FROM email_outbox WHERE recipient = ? ORDER BY created_at, id",
                (rs, n) -> new EmailMessage(rs.getString(1), rs.getString(2),
                        new String(cipher.decrypt(rs.getBytes(3)), StandardCharsets.UTF_8)),
                address);
    }

    public EmailMessage last(String address) {
        List<EmailMessage> emails = to(address);
        if (emails.isEmpty()) {
            throw new AssertionError("No email queued for " + address);
        }
        return emails.getLast();
    }

    /** The token from a {@code #token=} link (or a bare code) in the last email to the address. */
    public String lastToken(String address) {
        String body = last(address).body();
        int at = body.indexOf("#token=");
        if (at >= 0) {
            return body.substring(at + 7).split("\\s", 2)[0];
        }
        String[] paragraphs = body.split("\n\n");
        return paragraphs[2].trim();
    }
}
