package com.tmdc.dialink.provider;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalTime;
import java.util.UUID;

public final class ScheduleDtos {

    private ScheduleDtos() {
    }

    @Schema(description = "A weekly availability window in the provider's time zone")
    public record ScheduleRequest(
            @NotNull @Schema(example = "MONDAY") DayOfWeek dayOfWeek,
            @NotNull @Schema(type = "string", example = "09:00") LocalTime startTime,
            @NotNull @Schema(type = "string", example = "17:00") LocalTime endTime,
            @Min(5) @Max(240) int slotMinutes
    ) {
        /** Ends after it starts and fits at least one slot. */
        @AssertTrue(message = "endTime must be after startTime and leave room for at least one slot")
        @Schema(hidden = true)
        public boolean isWindowValid() {
            return startTime == null || endTime == null
                    || Duration.between(startTime, endTime).toMinutes() >= Math.max(slotMinutes, 1);
        }
    }

    public record ScheduleResponse(UUID id, UUID providerId, DayOfWeek dayOfWeek, LocalTime startTime,
                                   LocalTime endTime, int slotMinutes) {
        static ScheduleResponse of(ProviderSchedule s) {
            return new ScheduleResponse(s.getId(), s.getProviderId(), s.day(), s.getStartTime(), s.getEndTime(),
                    s.getSlotMinutes());
        }
    }
}
