package com.tmdc.dialink.user;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {

    /** Matches the case-insensitive partial unique index ux_users_email. */
    @Query("select u from User u where lower(u.email) = lower(:email) and u.deletedAt is null")
    Optional<User> findActiveByEmail(@Param("email") String email);

    @Query("select count(u) > 0 from User u where lower(u.email) = lower(:email) and u.deletedAt is null")
    boolean existsActiveByEmail(@Param("email") String email);

    Optional<User> findByIdAndDeletedAtIsNull(UUID id);

    /** Every access token issued so far stops working (AccountStillValid compares token_version). */
    @Modifying(flushAutomatically = true)
    @Query(value = "UPDATE users SET token_version = token_version + 1 WHERE id = :id", nativeQuery = true)
    int endSessions(@Param("id") UUID id);

    Page<User> findAllByDeletedAtIsNull(Pageable pageable);

    boolean existsByRoleAndDeletedAtIsNull(Role role);
}
