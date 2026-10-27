package com.tmdc.dialink.idempotency;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.UUID;

interface IdempotencyRecordRepository extends JpaRepository<IdempotencyRecord, IdempotencyRecord.Key> {

    @Modifying(flushAutomatically = true)
    @Query("delete from IdempotencyRecord r where r.id.userId = :userId and r.createdAt < :cutoff")
    int deleteExpired(@Param("userId") UUID userId, @Param("cutoff") Instant cutoff);

    @Modifying
    @Query("delete from IdempotencyRecord r where r.createdAt < :cutoff")
    int deleteAllExpired(@Param("cutoff") Instant cutoff);
}
