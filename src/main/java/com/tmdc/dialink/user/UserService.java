package com.tmdc.dialink.user;

import com.tmdc.dialink.common.PageResponse;
import com.tmdc.dialink.common.ResourceNotFoundException;
import com.tmdc.dialink.security.CurrentUser;
import com.tmdc.dialink.user.InviteService.IssuedInvite;
import com.tmdc.dialink.user.UserDtos.CreateUserRequest;
import com.tmdc.dialink.user.UserDtos.CreatedUser;
import com.tmdc.dialink.user.UserDtos.InviteDetails;
import com.tmdc.dialink.user.UserDtos.UpdateUserRequest;
import com.tmdc.dialink.user.UserDtos.UserDetails;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Set;
import java.util.UUID;

/**
 * User reads, edits and admin account creation. Ownership is enforced here, not only by
 * controller annotations (spec 7): a non-admin asking for anyone but themselves gets
 * the same 404 as for an id that does not exist.
 */
@Service
public class UserService {

    private final UserRepository users;
    private final UserAccounts accounts;
    private final InviteService invites;
    private final InviteDelivery delivery;
    private final UserIdentityRepository identities;
    private final Clock clock;

    public UserService(UserRepository users, UserAccounts accounts, InviteService invites, InviteDelivery delivery,
                       UserIdentityRepository identities, Clock clock) {
        this.users = users;
        this.accounts = accounts;
        this.invites = invites;
        this.delivery = delivery;
        this.identities = identities;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PageResponse<UserDetails> list(CurrentUser caller, int page, int size) {
        requireAdmin(caller);
        PageRequest request = PageRequest.of(page, Math.min(size, PageResponse.MAX_SIZE),
                Sort.by("createdAt", "id"));
        Page<User> found = users.findAllByDeletedAtIsNull(request);
        Set<UUID> linked = found.isEmpty() ? Set.of()
                : identities.linkedUserIds(UserIdentity.Provider.GOOGLE, found.map(User::getId).toList());
        return PageResponse.of(found, user -> UserDetails.of(user, linked.contains(user.getId())));
    }

    @Transactional(readOnly = true)
    public UserDetails get(CurrentUser caller, UUID userId) {
        return details(visible(caller, userId));
    }

    @Transactional
    public UserDetails update(CurrentUser caller, UUID userId, UpdateUserRequest request) {
        User user = visible(caller, userId);
        user.updateDetails(strip(request.firstName()), strip(request.lastName()), request.phone(), clock.instant());
        return details(users.saveAndFlush(user));
    }

    /** Creates the account without a password and issues its invite (OPEN_QUESTIONS #14). */
    @Transactional
    public CreatedUser create(CurrentUser caller, CreateUserRequest request) {
        requireAdmin(caller);
        User user = accounts.createInvited(
                new NewAccount(request.email(), request.firstName(), request.lastName(), request.phone(), request.role()));
        return new CreatedUser(UserDetails.of(user, false), sendInvite(user, caller));
    }

    private UserDetails details(User user) {
        return UserDetails.of(user, identities.findByUserIdAndProvider(user.getId(), UserIdentity.Provider.GOOGLE).isPresent());
    }

    /** A new link for an account that has not accepted yet; the previous link stops working. */
    @Transactional
    public InviteDetails reissueInvite(CurrentUser caller, UUID userId) {
        requireAdmin(caller);
        User user = users.findByIdAndDeletedAtIsNull(userId).orElseThrow(ResourceNotFoundException::new);
        return sendInvite(user, caller);
    }

    private InviteDetails sendInvite(User user, CurrentUser caller) {
        IssuedInvite invite = invites.issue(user, caller.id());
        return InviteDetails.of(invite, delivery.deliver(user, invite));
    }

    /** Ownership before any lookup, so another user's id costs and looks the same as an unknown id. */
    private User visible(CurrentUser caller, UUID userId) {
        if (!caller.canActOn(userId)) {
            throw new ResourceNotFoundException();
        }
        return users.findByIdAndDeletedAtIsNull(userId).orElseThrow(ResourceNotFoundException::new);
    }

    private static String strip(String value) {
        return value == null ? null : value.strip();
    }

    /** Defence in depth behind @PreAuthorize: the service is safe even if called from elsewhere. */
    private static void requireAdmin(CurrentUser caller) {
        if (!caller.isAdmin()) {
            throw new AccessDeniedException("Admin role required");
        }
    }
}
