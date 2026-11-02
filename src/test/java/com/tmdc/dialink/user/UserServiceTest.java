package com.tmdc.dialink.user;

import com.tmdc.dialink.common.ResourceNotFoundException;
import com.tmdc.dialink.security.CurrentUser;
import com.tmdc.dialink.user.UserDtos.CreateUserRequest;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Ownership lives in the service layer, independent of controller annotations (spec 7). */
class UserServiceTest {

    private final UserRepository users = mock(UserRepository.class);
    private final UserAccounts accounts = mock(UserAccounts.class);
    private final InviteService invites = mock(InviteService.class);
    private final UserService service = new UserService(users, accounts, invites, (user, invite) -> false,
            mock(UserIdentityRepository.class), java.time.Clock.systemUTC());

    private final User patientB = User.newPatient(new NewAccount("b@example.com", "Test", "User", null, Role.PATIENT), "h", Instant.now());

    @Test
    void patientCannotEditAnotherUser() {
        CurrentUser patientA = new CurrentUser(UUID.randomUUID(), Role.PATIENT);
        assertThatThrownBy(() -> service.update(patientA, patientB.getId(), new UserDtos.UpdateUserRequest("Mallory", null, null)))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(users, never()).findByIdAndDeletedAtIsNull(any());
    }

    @Test
    void patientCannotReadAnotherUserAndCannotTellWhetherItExists() {
        CurrentUser patientA = new CurrentUser(UUID.randomUUID(), Role.PATIENT);

        assertThatThrownBy(() -> service.get(patientA, patientB.getId()))
                .isInstanceOf(ResourceNotFoundException.class);
        // The repository is never consulted, so existence cannot leak through timing either.
        verify(users, never()).findByIdAndDeletedAtIsNull(any());
    }

    @Test
    void providerCannotReadAnotherUser() {
        CurrentUser provider = new CurrentUser(UUID.randomUUID(), Role.PROVIDER);
        assertThatThrownBy(() -> service.get(provider, patientB.getId()))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void userCanReadThemselves() {
        when(users.findByIdAndDeletedAtIsNull(patientB.getId())).thenReturn(Optional.of(patientB));

        assertThat(service.get(new CurrentUser(patientB.getId(), Role.PATIENT), patientB.getId()).email())
                .isEqualTo("b@example.com");
    }

    @Test
    void adminCanReadAnyoneButUnknownIdsAre404() {
        CurrentUser admin = new CurrentUser(UUID.randomUUID(), Role.ADMIN);
        when(users.findByIdAndDeletedAtIsNull(patientB.getId())).thenReturn(Optional.of(patientB));

        assertThat(service.get(admin, patientB.getId()).id()).isEqualTo(patientB.getId());
        assertThatThrownBy(() -> service.get(admin, UUID.randomUUID())).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void nonAdminsCannotListOrCreateEvenIfTheControllerCheckIsBypassed() {
        CurrentUser provider = new CurrentUser(UUID.randomUUID(), Role.PROVIDER);

        assertThatThrownBy(() -> service.list(provider, 0, 20)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.create(provider,
                new CreateUserRequest("x@example.com", "X", "Y", Role.ADMIN, null)))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.reissueInvite(provider, UUID.randomUUID()))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(accounts, invites);
    }
}
