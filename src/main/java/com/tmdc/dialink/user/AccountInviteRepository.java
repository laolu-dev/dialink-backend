package com.tmdc.dialink.user;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface AccountInviteRepository extends JpaRepository<AccountInvite, UUID> {

    /** Locked, so two concurrent accepts of one link cannot both succeed. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from AccountInvite i where i.tokenHash = :hash")
    Optional<AccountInvite> findForUpdateByTokenHash(@Param("hash") String hash);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update AccountInvite i set i.revokedAt = :now"
            + " where i.userId = :userId and i.usedAt is null and i.revokedAt is null")
    int revokeOpenInvites(@Param("userId") UUID userId, @Param("now") Instant now);
}
