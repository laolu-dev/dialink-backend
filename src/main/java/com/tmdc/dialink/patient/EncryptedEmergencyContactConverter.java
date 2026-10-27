package com.tmdc.dialink.patient;

import com.tmdc.dialink.crypto.EncryptedConverter;
import com.tmdc.dialink.crypto.PhiCipher;
import jakarta.persistence.Converter;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Emergency contact as encrypted JSON (spec 5.3). */
@Component
@Converter
public class EncryptedEmergencyContactConverter extends EncryptedConverter<EmergencyContact> {

    private final JsonMapper json;

    public EncryptedEmergencyContactConverter(PhiCipher cipher, JsonMapper json) {
        super(cipher);
        this.json = json;
    }

    @Override
    protected byte[] toBytes(EmergencyContact value) {
        return json.writeValueAsBytes(value);
    }

    @Override
    protected EmergencyContact fromBytes(byte[] bytes) {
        return json.readValue(bytes, EmergencyContact.class);
    }
}
