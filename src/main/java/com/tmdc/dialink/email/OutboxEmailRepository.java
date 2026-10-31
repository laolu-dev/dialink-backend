package com.tmdc.dialink.email;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

interface OutboxEmailRepository extends JpaRepository<OutboxEmail, UUID> {

    /**
     * Due emails, locked for this transaction. SKIP LOCKED lets several instances (and the
     * send right after commit) work through the queue without sending one email twice.
     */
    @Query(value = """
            SELECT * FROM email_outbox
            WHERE sent_at IS NULL AND failed_at IS NULL AND send_after <= :now
            ORDER BY send_after, id
            LIMIT :limit
            FOR UPDATE SKIP LOCKED""", nativeQuery = true)
    List<OutboxEmail> lockDue(@Param("now") Instant now, @Param("limit") int limit);

    @Query(value = """
            SELECT * FROM email_outbox
            WHERE id = :id AND sent_at IS NULL AND failed_at IS NULL
            FOR UPDATE SKIP LOCKED""", nativeQuery = true)
    List<OutboxEmail> lockUnsent(@Param("id") UUID id);

    @Modifying
    @Query("delete from OutboxEmail e where (e.sentAt is not null and e.sentAt < :sentBefore)"
            + " or (e.failedAt is not null and e.failedAt < :failedBefore)")
    int deleteFinishedBefore(@Param("sentBefore") Instant sentBefore, @Param("failedBefore") Instant failedBefore);
}
