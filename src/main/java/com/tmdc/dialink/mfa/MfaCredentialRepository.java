package com.tmdc.dialink.mfa;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

interface MfaCredentialRepository extends JpaRepository<MfaCredential, UUID> {

    /** Locked, so two requests cannot both use the same code before last_used_step is saved. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from MfaCredential c where c.userId = :userId")
    Optional<MfaCredential> findForUpdate(@Param("userId") UUID userId);

    @Query("select count(c) > 0 from MfaCredential c where c.userId = :userId and c.confirmedAt is not null")
    boolean isEnrolled(@Param("userId") UUID userId);
}
