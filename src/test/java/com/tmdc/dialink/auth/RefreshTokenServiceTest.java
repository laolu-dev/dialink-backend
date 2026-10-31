package com.tmdc.dialink.auth;

import com.tmdc.dialink.user.UserRepository;

import com.tmdc.dialink.auth.AuthProblems.InvalidRefreshTokenException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RefreshTokenServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-17T10:00:00Z");

    private final RefreshTokenRepository repository = mock(RefreshTokenRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final RefreshTokenService service = new RefreshTokenService(repository, users, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void issueStoresOnlyTheHashWithFourteenDayExpiry() {
        String raw = service.issue(UUID.randomUUID(), "device");

        ArgumentCaptor<RefreshToken> saved = ArgumentCaptor.forClass(RefreshToken.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getTokenHash()).isEqualTo(RefreshTokenService.hash(raw)).hasSize(64).isNotEqualTo(raw);
        assertThat(saved.getValue().getExpiresAt()).isEqualTo(NOW.plus(RefreshTokenService.TTL));
    }

    @Test
    void reuseOfARotatedTokenRevokesAllSessions() {
        UUID userId = UUID.randomUUID();
        RefreshToken rotated = RefreshToken.create(userId, "h", NOW.plusSeconds(60), null, NOW);
        rotated.replaceWith(UUID.randomUUID(), NOW);
        when(repository.findForUpdateByHash(RefreshTokenService.hash("raw"))).thenReturn(Optional.of(rotated));

        assertThatThrownBy(() -> service.rotate("raw", null)).isInstanceOf(InvalidRefreshTokenException.class);
        verify(repository).revokeAllForUser(userId, NOW);
        verify(repository, never()).save(any());
    }

    @Test
    void aTokenEndedBySigningOutIsRejectedWithoutEndingNewerSessions() {
        UUID userId = UUID.randomUUID();
        RefreshToken signedOut = RefreshToken.create(userId, "h", NOW.plusSeconds(60), null, NOW);
        signedOut.revoke(NOW);
        when(repository.findForUpdateByHash(RefreshTokenService.hash("raw"))).thenReturn(Optional.of(signedOut));

        assertThatThrownBy(() -> service.rotate("raw", null)).isInstanceOf(InvalidRefreshTokenException.class);
        verify(repository, never()).revokeAllForUser(any(), any());
        verify(repository, never()).save(any());
    }

    @Test
    void expiredTokenIsRevokedAndRejected() {
        RefreshToken expired = RefreshToken.create(UUID.randomUUID(), "h", NOW, null, NOW.minusSeconds(60));
        when(repository.findForUpdateByHash(RefreshTokenService.hash("raw"))).thenReturn(Optional.of(expired));

        assertThatThrownBy(() -> service.rotate("raw", null)).isInstanceOf(InvalidRefreshTokenException.class);
        assertThat(expired.isRevoked()).isTrue();
        verify(repository, never()).save(any());
    }

    @Test
    void rotationRevokesCurrentAndLinksSuccessor() {
        UUID userId = UUID.randomUUID();
        RefreshToken current = RefreshToken.create(userId, "h", NOW.plusSeconds(3600), null, NOW);
        when(repository.findForUpdateByHash(RefreshTokenService.hash("raw"))).thenReturn(Optional.of(current));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        RefreshTokenService.Rotation rotation = service.rotate("raw", "device");

        ArgumentCaptor<RefreshToken> next = ArgumentCaptor.forClass(RefreshToken.class);
        verify(repository).save(next.capture());
        assertThat(current.isRevoked()).isTrue();
        assertThat(current.getReplacedBy()).isEqualTo(next.getValue().getId());
        assertThat(next.getValue().getTokenHash()).isEqualTo(RefreshTokenService.hash(rotation.refreshToken()));
        assertThat(rotation.userId()).isEqualTo(userId);
        assertThat(rotation.toString()).doesNotContain(rotation.refreshToken());
    }

    @Test
    void unknownTokenIsRejected() {
        when(repository.findForUpdateByHash(any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.rotate("nope", null)).isInstanceOf(InvalidRefreshTokenException.class);
    }
}
