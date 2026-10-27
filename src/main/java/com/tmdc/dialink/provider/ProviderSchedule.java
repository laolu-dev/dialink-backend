package com.tmdc.dialink.provider;

import com.tmdc.dialink.common.Ids;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.util.UUID;

/**
 * A weekly availability window, in the provider's time zone. {@code day_of_week} is stored
 * as 0 = Sunday to 6 = Saturday, matching PostgreSQL's {@code extract(dow ...)}.
 */
@Entity
@Table(name = "provider_schedules")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ProviderSchedule {

    @Id
    private UUID id;

    @Column(name = "provider_id", nullable = false, updatable = false)
    private UUID providerId;

    @Column(name = "day_of_week", nullable = false)
    private short dayOfWeek;

    @Column(name = "start_time", nullable = false)
    private LocalTime startTime;

    @Column(name = "end_time", nullable = false)
    private LocalTime endTime;

    @Column(name = "slot_minutes", nullable = false)
    private int slotMinutes;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    static ProviderSchedule create(UUID providerId, Instant now) {
        ProviderSchedule schedule = new ProviderSchedule();
        schedule.id = Ids.newId();
        schedule.providerId = providerId;
        schedule.createdAt = now;
        return schedule;
    }

    void replace(DayOfWeek day, LocalTime start, LocalTime end, int slotMinutes, Instant now) {
        this.dayOfWeek = toColumn(day);
        this.startTime = start;
        this.endTime = end;
        this.slotMinutes = slotMinutes;
        this.updatedAt = now;
    }

    public DayOfWeek day() {
        return DayOfWeek.of(dayOfWeek == 0 ? 7 : dayOfWeek);
    }

    static short toColumn(DayOfWeek day) {
        return (short) (day.getValue() % 7);
    }
}
