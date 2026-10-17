package com.tmdc.dialink.common;

import com.github.f4b6a3.uuid.UuidCreator;

import java.util.UUID;

/** Application-generated primary keys: UUIDv7 (time-ordered, index friendly). */
public final class Ids {

    private Ids() {
    }

    public static UUID newId() {
        return UuidCreator.getTimeOrderedEpoch();
    }
}
