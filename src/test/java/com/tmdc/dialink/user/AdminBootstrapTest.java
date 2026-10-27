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
                .withProperty("dialink.bootstrap.admin-password", password)
                .withProperty("dialink.bootstrap.admin-first-name", "Root")
                .withProperty("dialink.bootstrap.admin-last-name", "Admin");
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

        verify(accounts, never()).create(any(), any());
    }

    @Test
    void createsTheFirstAdmin() {
        when(accounts.create(any(), any()))
                .thenReturn(User.create(new NewAccount("root@example.com", "Test", "User", null, Role.ADMIN), "h", java.time.Instant.now()));

        bootstrap("root@example.com", "a very long admin password").run(null);

        verify(accounts).create(new NewAccount("root@example.com", "Root", "Admin", null, Role.ADMIN), "a very long admin password");
    }

    @Test
    void requiresNames() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("dialink.bootstrap.admin-email", "root@example.com")
                .withProperty("dialink.bootstrap.admin-password", "a very long admin password");
        assertThatThrownBy(() -> new AdminBootstrap(users, accounts, env).run(null))
                .hasMessageContaining("FIRST_NAME");
        verify(accounts, never()).create(any(), any());
    }

    @Test
    void refusesAShortPassword() {
        assertThatThrownBy(() -> bootstrap("root@example.com", "short").run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 12");
        verify(accounts, never()).create(any(), any());
    }
}
