package com.tmdc.dialink.user;

import com.tmdc.dialink.common.PageResponse;
import com.tmdc.dialink.common.ResourceNotFoundException;
import com.tmdc.dialink.security.CurrentUser;
import com.tmdc.dialink.user.UserDtos.CreateUserRequest;
import com.tmdc.dialink.user.UserDtos.UserDetails;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * User reads and admin account creation. Ownership is enforced here, not only by
 * controller annotations (spec 7): a non-admin asking for anyone but themselves gets
 * the same 404 as for an id that does not exist.
 */
@Service
public class UserService {

    private final UserRepository users;
    private final UserAccounts accounts;

    public UserService(UserRepository users, UserAccounts accounts) {
        this.users = users;
        this.accounts = accounts;
    }

    @Transactional(readOnly = true)
    public PageResponse<UserDetails> list(CurrentUser caller, int page, int size) {
        requireAdmin(caller);
        PageRequest request = PageRequest.of(page, Math.min(size, PageResponse.MAX_SIZE),
                Sort.by("createdAt", "id"));
        return PageResponse.of(users.findAllByDeletedAtIsNull(request), UserDetails::of);
    }

    @Transactional(readOnly = true)
    public UserDetails get(CurrentUser caller, UUID userId) {
        if (!caller.canActOn(userId)) {
            throw new ResourceNotFoundException();
        }
        return users.findByIdAndDeletedAtIsNull(userId)
                .map(UserDetails::of)
                .orElseThrow(ResourceNotFoundException::new);
    }

    @Transactional
    public UserDetails create(CurrentUser caller, CreateUserRequest request) {
        requireAdmin(caller);
        return UserDetails.of(accounts.create(request.email(), request.phone(), request.password(), request.role()));
    }

    /** Defence in depth behind @PreAuthorize: the service is safe even if called from elsewhere. */
    private static void requireAdmin(CurrentUser caller) {
        if (!caller.isAdmin()) {
            throw new org.springframework.security.access.AccessDeniedException("Admin role required");
        }
    }
}
