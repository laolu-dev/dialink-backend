package com.tmdc.dialink.mfa;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

interface MfaChallengeRepository extends JpaRepository<MfaChallenge, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from MfaChallenge c where c.tokenHash = :hash")
    Optional<MfaChallenge> findForUpdateByTokenHash(@Param("hash") String hash);

    @Modifying(flushAutomatically = true)
    @Query("update MfaChallenge c set c.usedAt = :now where c.userId = :userId and c.usedAt is null")
    int closeOpen(@Param("userId") UUID userId, @Param("now") Instant now);

    @Modifying
    @Query("delete from MfaChallenge c where c.expiresAt < :cutoff")
    int deleteExpiredBefore(@Param("cutoff") Instant cutoff);
}
