package com.tmdc.dialink.provider;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProviderProfileRepository extends JpaRepository<ProviderProfile, UUID> {

    String BOOKABLE = "exists (select u from User u where u.id = p.userId"
            + " and u.deletedAt is null and u.status = com.tmdc.dialink.user.UserStatus.ACTIVE)";

    /** Profiles whose account is active and not deleted: the ones patients may see and book. */
    @Query("select p from ProviderProfile p where p.id = :id and " + BOOKABLE)
    Optional<ProviderProfile> findBookable(@Param("id") UUID id);

    /**
     * Bookable providers matching optional, case-insensitive substring filters. Callers pass
     * lower-case LIKE patterns with % _ and \\ escaped (ProviderService), or null for no filter.
     */
    @Query(value = "select p from ProviderProfile p, com.tmdc.dialink.user.User u where u.id = p.userId"
            + " and u.deletedAt is null and u.status = com.tmdc.dialink.user.UserStatus.ACTIVE"
            + " and (:specialty is null or lower(p.specialty) like :specialty escape '\\')"
            + " and (:name is null or lower(concat(u.firstName, ' ', u.lastName)) like :name escape '\\')",
            countQuery = "select count(p) from ProviderProfile p, com.tmdc.dialink.user.User u where u.id = p.userId"
            + " and u.deletedAt is null and u.status = com.tmdc.dialink.user.UserStatus.ACTIVE"
            + " and (:specialty is null or lower(p.specialty) like :specialty escape '\\')"
            + " and (:name is null or lower(concat(u.firstName, ' ', u.lastName)) like :name escape '\\')")
    Page<ProviderProfile> searchBookable(@Param("specialty") String specialty, @Param("name") String name,
                                         Pageable pageable);

    /** Distinct specialties of bookable providers, for a filter list. */
    @Query("select distinct p.specialty from ProviderProfile p where " + BOOKABLE + " order by p.specialty")
    List<String> bookableSpecialties();

    /** Serialises schedule changes and bookings for one provider, so overlap checks cannot race or deadlock. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from ProviderProfile p where p.id = :id")
    Optional<ProviderProfile> findForUpdate(@Param("id") UUID id);

    boolean existsByUserId(UUID userId);

    Optional<ProviderProfile> findByUserId(UUID userId);

    boolean existsByLicenseNumberAndIdNot(String licenseNumber, UUID id);

    boolean existsByNpiNumberAndIdNot(String npiNumber, UUID id);
}
