package com.tmdc.dialink.crypto;

import jakarta.persistence.AttributeConverter;

/**
 * Base for JPA converters that store an attribute as a PHI ciphertext ({@code bytea}).
 * Subclasses are Spring beans (Hibernate resolves converters through the Spring container)
 * and only define how the value maps to and from bytes. Null stays null.
 */
public abstract class EncryptedConverter<T> implements AttributeConverter<T, byte[]> {

    private final PhiCipher cipher;

    protected EncryptedConverter(PhiCipher cipher) {
        this.cipher = cipher;
    }

    protected abstract byte[] toBytes(T value);

    protected abstract T fromBytes(byte[] bytes);

    @Override
    public final byte[] convertToDatabaseColumn(T attribute) {
        return attribute == null ? null : cipher.encrypt(toBytes(attribute));
    }

    @Override
    public final T convertToEntityAttribute(byte[] dbData) {
        return dbData == null ? null : fromBytes(cipher.decrypt(dbData));
    }
}
