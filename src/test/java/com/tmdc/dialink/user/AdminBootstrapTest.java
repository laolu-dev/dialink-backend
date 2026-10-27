package com.tmdc.dialink.user;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AdminBootstrapTest {

    private final UserRepository users = mock(UserRepository.class);
    private final UserAccounts accounts = mock(UserAccounts.class);

    private AdminBootstrap bootstrap(String email, String password) {
        MockEnvironment env = new MockEnvironment()
                .withProperty("dialink.bootstrap.admin-email", email)
                .withProperty("dialink.bootstrap.admin-password", password);
        return new AdminBootstrap(users, accounts, env);
    }

    @Test
    void doesNothingWhenNotConfigured() {
        bootstrap("", "").run(null);
        verifyNoInteractions(users, accounts);
    }

    @Test
    void doesNothingWhenAnAdminAlreadyExists() {
        when(users.existsByRoleAndDeletedAtIsNull(Role.ADMIN)).thenReturn(true);

        bootstrap("root@example.com", "a very long admin password").run(null);

        verify(accounts, never()).create(any(), any(), any(), any());
    }

    @Test
    void createsTheFirstAdmin() {
        when(accounts.create(any(), any(), any(), any()))
                .thenReturn(User.create("root@example.com", null, "h", Role.ADMIN, java.time.Instant.now()));

        bootstrap("root@example.com", "a very long admin password").run(null);

        verify(accounts).create("root@example.com", null, "a very long admin password", Role.ADMIN);
    }

    @Test
    void refusesAShortPassword() {
        assertThatThrownBy(() -> bootstrap("root@example.com", "short").run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 12");
        verify(accounts, never()).create(any(), any(), any(), any());
    }
}
