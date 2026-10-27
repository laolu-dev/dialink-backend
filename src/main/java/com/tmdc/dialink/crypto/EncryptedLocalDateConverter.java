package com.tmdc.dialink.crypto;

import jakarta.persistence.Converter;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

/** Stores the ISO-8601 date ({@code 1990-04-17}) as ciphertext. */
@Component
@Converter
public class EncryptedLocalDateConverter extends EncryptedConverter<LocalDate> {

    public EncryptedLocalDateConverter(PhiCipher cipher) {
        super(cipher);
    }

    @Override
    protected byte[] toBytes(LocalDate value) {
        return value.toString().getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected LocalDate fromBytes(byte[] bytes) {
        return LocalDate.parse(new String(bytes, StandardCharsets.UTF_8));
    }
}
