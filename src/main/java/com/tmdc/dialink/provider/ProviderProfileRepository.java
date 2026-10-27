package com.tmdc.dialink.provider;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface ProviderProfileRepository extends JpaRepository<ProviderProfile, UUID> {

    String BOOKABLE = "exists (select u from User u where u.id = p.userId"
            + " and u.deletedAt is null and u.status = com.tmdc.dialink.user.UserStatus.ACTIVE)";

    /** Profiles whose account is active and not deleted: the ones patients may see and book. */
    @Query("select p from ProviderProfile p where p.id = :id and " + BOOKABLE)
    Optional<ProviderProfile> findBookable(@Param("id") UUID id);

    @Query(value = "select p from ProviderProfile p where " + BOOKABLE,
            countQuery = "select count(p) from ProviderProfile p where " + BOOKABLE)
    Page<ProviderProfile> findAllBookable(Pageable pageable);

    /** Serialises schedule changes and bookings for one provider, so overlap checks cannot race or deadlock. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from ProviderProfile p where p.id = :id")
    Optional<ProviderProfile> findForUpdate(@Param("id") UUID id);

    boolean existsByUserId(UUID userId);

    Optional<ProviderProfile> findByUserId(UUID userId);

    boolean existsByLicenseNumberAndIdNot(String licenseNumber, UUID id);

    boolean existsByNpiNumberAndIdNot(String npiNumber, UUID id);
}
