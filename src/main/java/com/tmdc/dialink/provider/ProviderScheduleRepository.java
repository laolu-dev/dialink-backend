package com.tmdc.dialink.provider;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProviderScheduleRepository extends JpaRepository<ProviderSchedule, UUID> {

    Page<ProviderSchedule> findAllByProviderId(UUID providerId, Pageable pageable);

    List<ProviderSchedule> findAllByProviderId(UUID providerId);

    Optional<ProviderSchedule> findByIdAndProviderId(UUID id, UUID providerId);

    /** Windows on the same day that overlap [start, end); touching windows (09-12, 12-15) do not. */
    @Query("""
            select count(s) > 0 from ProviderSchedule s
            where s.providerId = :providerId and s.dayOfWeek = :day and s.id <> :excludeId
              and s.startTime < :end and s.endTime > :start""")
    boolean overlaps(@Param("providerId") UUID providerId, @Param("day") short day,
                     @Param("start") LocalTime start, @Param("end") LocalTime end,
                     @Param("excludeId") UUID excludeId);
}
