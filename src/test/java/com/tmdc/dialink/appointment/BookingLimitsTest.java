package com.tmdc.dialink.appointment;

import com.tmdc.dialink.common.ProblemException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BookingLimitsTest {

    private static final Instant NOW = Instant.parse("2030-01-06T12:00:00Z");

    @Test
    void theStartMustBeBetweenTwoHoursAndNinetyDaysAway() {
        assertThat(type(NOW)).isEqualTo("start-in-past");
        assertThat(type(NOW.minusSeconds(1))).isEqualTo("start-in-past");
        assertThat(type(NOW.plus(Duration.ofMinutes(119)))).isEqualTo("too-soon");
        assertThatCode(() -> BookingLimits.checkStart(NOW.plus(Duration.ofHours(2)), NOW)).doesNotThrowAnyException();
        assertThatCode(() -> BookingLimits.checkStart(NOW.plus(Duration.ofDays(90)), NOW)).doesNotThrowAnyException();
        assertThat(type(NOW.plus(Duration.ofDays(90)).plusSeconds(1))).isEqualTo("too-far-ahead");
    }

    @Test
    void freeSlotsUseTheSameWindow() {
        assertThat(BookingLimits.bookable(NOW.plus(Duration.ofMinutes(119)), NOW)).isFalse();
        assertThat(BookingLimits.bookable(NOW.plus(Duration.ofHours(2)), NOW)).isTrue();
        assertThat(BookingLimits.bookable(NOW.plus(Duration.ofDays(90)), NOW)).isTrue();
        assertThat(BookingLimits.bookable(NOW.plus(Duration.ofDays(91)), NOW)).isFalse();
    }

    private static String type(Instant start) {
        try {
            BookingLimits.checkStart(start, NOW);
        } catch (ProblemException e) {
            String type = e.getBody().getType().toString();
            return type.substring(type.lastIndexOf(':') + 1);
        }
        throw new AssertionError("accepted " + start);
    }

    @Test
    void problemsAreUnprocessable() {
        assertThatThrownBy(() -> BookingLimits.checkStart(NOW.plus(Duration.ofDays(91)), NOW))
                .isInstanceOfSatisfying(ProblemException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(422));
    }
}
