package com.mall.seckill.core.service.job;

import com.mall.seckill.core.entity.SeckillAttempt;
import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.seckill.core.redis.SeckillStateStore;
import com.mall.seckill.core.repository.SeckillAttemptRepository;
import com.mall.seckill.core.state.SeckillStateStatus;
import com.mall.seckill.core.state.StateSnapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SeckillAttemptCleanupServiceTest {

    @Mock
    private SeckillAttemptRepository attemptRepository;
    @Mock
    private SeckillStateStore stateStore;

    private final SeckillProperties properties = new SeckillProperties();
    private SeckillAttemptCleanupService service;

    @BeforeEach
    void setUp() {
        service = new SeckillAttemptCleanupService(attemptRepository, stateStore, properties);
    }

    @Test
    void shouldDeleteAttemptsForEndedActivities() {
        when(attemptRepository.findAttemptsByActivityEndBefore(any(LocalDateTime.class), eq(5000)))
                .thenReturn(List.of(attempt("a"), attempt("b")));
        when(attemptRepository.deleteByAttemptIds(List.of("a", "b"))).thenReturn(2);
        when(attemptRepository.findOrphanAttemptsBefore(any(LocalDateTime.class), anyInt()))
                .thenReturn(List.of());

        assertThat(service.cleanup()).isEqualTo(2);

        ArgumentCaptor<LocalDateTime> cutoff = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(attemptRepository).findAttemptsByActivityEndBefore(cutoff.capture(), eq(5000));
        // state retention 72h，cutoff 应该是 now-72h，而不是固定 30 天
        assertThat(cutoff.getValue()).isBefore(LocalDateTime.now().minusHours(71));
        assertThat(cutoff.getValue()).isAfter(LocalDateTime.now().minusHours(73));
        verify(attemptRepository).deleteByAttemptIds(List.of("a", "b"));
    }

    @Test
    void shouldSkipAttemptStillReferencedByPendingState() {
        SeckillAttempt pending = attempt("pending", 9L);
        SeckillAttempt terminal = attempt("terminal", 10L);
        when(attemptRepository.findAttemptsByActivityEndBefore(any(LocalDateTime.class), eq(5000)))
                .thenReturn(List.of(pending, terminal));
        when(stateStore.get(1001L, 2001L, 9L))
                .thenReturn(Optional.of(new StateSnapshot(SeckillStateStatus.PENDING, null, "pending")));
        when(attemptRepository.deleteByAttemptIds(List.of("terminal"))).thenReturn(1);
        when(attemptRepository.findOrphanAttemptsBefore(any(LocalDateTime.class), anyInt()))
                .thenReturn(List.of());

        assertThat(service.cleanup()).isEqualTo(1);

        verify(attemptRepository).deleteByAttemptIds(List.of("terminal"));
        verify(attemptRepository, never()).deleteByAttemptIds(List.of("pending"));
    }

    @Test
    void shouldLoopUntilActivityBatchNotFull() {
        properties.getAttempt().setCleanBatch(2);
        when(attemptRepository.findAttemptsByActivityEndBefore(any(LocalDateTime.class), eq(2)))
                .thenReturn(List.of(attempt("a"), attempt("b")), List.of(attempt("c")));
        when(attemptRepository.deleteByAttemptIds(List.of("a", "b"))).thenReturn(2);
        when(attemptRepository.deleteByAttemptIds(List.of("c"))).thenReturn(1);
        when(attemptRepository.findOrphanAttemptsBefore(any(LocalDateTime.class), anyInt()))
                .thenReturn(List.of());

        assertThat(service.cleanup()).isEqualTo(3);

        verify(attemptRepository, times(2))
                .findAttemptsByActivityEndBefore(any(LocalDateTime.class), eq(2));
    }

    @Test
    void shouldCapBatchesPerRun() {
        properties.getAttempt().setCleanBatch(2);
        when(attemptRepository.findAttemptsByActivityEndBefore(any(LocalDateTime.class), eq(2)))
                .thenReturn(List.of(attempt("a"), attempt("b")));
        when(attemptRepository.deleteByAttemptIds(List.of("a", "b"))).thenReturn(2);

        assertThat(service.cleanup()).isEqualTo(20);

        verify(attemptRepository, times(10))
                .findAttemptsByActivityEndBefore(any(LocalDateTime.class), eq(2));
    }

    @Test
    void shouldCleanOrphanAttemptsWithRoundedUpStateRetention() {
        properties.getAttempt().setRetentionDays(0);
        when(attemptRepository.findAttemptsByActivityEndBefore(any(LocalDateTime.class), anyInt()))
                .thenReturn(List.of());
        when(attemptRepository.findOrphanAttemptsBefore(any(LocalDateTime.class), eq(5000)))
                .thenReturn(List.of(attempt("orphan")));
        when(attemptRepository.deleteByAttemptIds(List.of("orphan"))).thenReturn(1);

        assertThat(service.cleanup()).isEqualTo(1);

        ArgumentCaptor<LocalDateTime> cutoff = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(attemptRepository).findOrphanAttemptsBefore(cutoff.capture(), eq(5000));
        // state retention=72h -> 至少 4 天
        assertThat(cutoff.getValue()).isBefore(LocalDateTime.now().minusDays(3));
    }

    private static SeckillAttempt attempt(String id) {
        return attempt(id, 9L);
    }

    private static SeckillAttempt attempt(String id, long userId) {
        return new SeckillAttempt(id, 1001L, 2001L, userId, SeckillAttempt.STATUS_ORDERED, "S-1",
                LocalDateTime.now());
    }
}
