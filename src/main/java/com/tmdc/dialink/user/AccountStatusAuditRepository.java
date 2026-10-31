package com.tmdc.dialink.user;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.Repository;

import java.util.UUID;

/** Insert and read only: no update or delete methods, matching the database grants. */
public interface AccountStatusAuditRepository extends Repository<AccountStatusAudit, UUID> {

    AccountStatusAudit save(AccountStatusAudit audit);

    Page<AccountStatusAudit> findAllByUserId(UUID userId, Pageable pageable);
}
