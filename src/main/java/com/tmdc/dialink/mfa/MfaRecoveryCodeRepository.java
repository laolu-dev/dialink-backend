package com.tmdc.dialink.mfa;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

interface MfaRecoveryCodeRepository extends JpaRepository<MfaRecoveryCode, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from MfaRecoveryCode r where r.userId = :userId and r.codeHash = :hash and r.usedAt is null")
    Optional<MfaRecoveryCode> findUnusedForUpdate(@Param("userId") UUID userId, @Param("hash") String hash);

    long countByUserIdAndUsedAtIsNull(UUID userId);

    @Modifying(flushAutomatically = true)
    @Query("delete from MfaRecoveryCode r where r.userId = :userId")
    int deleteAllForUser(@Param("userId") UUID userId);
}
