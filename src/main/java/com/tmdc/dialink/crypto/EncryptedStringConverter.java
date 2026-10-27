package com.tmdc.dialink.crypto;

import jakarta.persistence.Converter;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

@Component
@Converter
public class EncryptedStringConverter extends EncryptedConverter<String> {

    public EncryptedStringConverter(PhiCipher cipher) {
        super(cipher);
    }

    @Override
    protected byte[] toBytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected String fromBytes(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
