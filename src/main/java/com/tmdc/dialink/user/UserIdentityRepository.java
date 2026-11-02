package com.tmdc.dialink.user;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface UserIdentityRepository extends JpaRepository<UserIdentity, UUID> {

    Optional<UserIdentity> findByProviderAndSubject(UserIdentity.Provider provider, String subject);

    Optional<UserIdentity> findByUserIdAndProvider(UUID userId, UserIdentity.Provider provider);

    /** Which of these accounts have a link with the provider, for a page of user details in one query. */
    @Query("select i.userId from UserIdentity i where i.provider = :provider and i.userId in :userIds")
    Set<UUID> linkedUserIds(@Param("provider") UserIdentity.Provider provider, @Param("userIds") Collection<UUID> userIds);
}
