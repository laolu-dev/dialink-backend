package com.tmdc.dialink.user;

import com.tmdc.dialink.user.AccountToken.Purpose;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface AccountTokenRepository extends JpaRepository<AccountToken, UUID> {

    /** Locked, so two concurrent uses of one link cannot both succeed. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from AccountToken t where t.tokenHash = :hash and t.purpose = :purpose")
    Optional<AccountToken> findForUpdate(@Param("hash") String hash, @Param("purpose") Purpose purpose);

    @Modifying(flushAutomatically = true)
    @Query("update AccountToken t set t.revokedAt = :now"
            + " where t.userId = :userId and t.purpose = :purpose and t.usedAt is null and t.revokedAt is null")
    int revokeOpen(@Param("userId") UUID userId, @Param("purpose") Purpose purpose, @Param("now") Instant now);

    @Modifying
    @Query("delete from AccountToken t where t.expiresAt < :before")
    int deleteExpiredBefore(@Param("before") Instant before);
}
