package com.mall.seckill.core.service.base;

import com.mall.seckill.core.entity.SeckillAttempt;
import com.mall.seckill.core.repository.SeckillAttemptRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SeckillAttemptClaimServiceTest {

    private static final String ATTEMPT = "att-1";
    private static final long ACTIVITY_ID = 1001L;
    private static final long SKU_ID = 2001L;
    private static final long USER_ID = 9L;

    @Mock
    private SeckillAttemptRepository attemptRepository;

    private SeckillAttemptClaimService service;

    @BeforeEach
    void setUp() {
        service = new SeckillAttemptClaimService(attemptRepository);
    }

    @Test
    void shouldClaimFailedWhenAttemptIsNew() {
        SeckillAttemptClaimService.ClaimResult result =
                service.claimFailed(ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID);

        assertThat(result.status()).isEqualTo(SeckillAttemptClaimService.Status.FAILED);
    }

    @Test
    void shouldReportOrderedWhenAttemptAlreadyOrdered() {
        doThrow(new DuplicateKeyException("dup")).when(attemptRepository)
                .insertFailed(ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID);
        when(attemptRepository.findByAttemptId(ATTEMPT))
                .thenReturn(Optional.of(attempt(SeckillAttempt.STATUS_ORDERED, "S-1")));

        SeckillAttemptClaimService.ClaimResult result =
                service.claimFailed(ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID);

        assertThat(result.ordered()).isTrue();
        assertThat(result.orderNo()).isEqualTo("S-1");
    }

    @Test
    void shouldReportAlreadyFailedWhenAttemptAlreadyFailed() {
        doThrow(new DuplicateKeyException("dup")).when(attemptRepository)
                .insertFailed(ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID);
        when(attemptRepository.findByAttemptId(ATTEMPT))
                .thenReturn(Optional.of(attempt(SeckillAttempt.STATUS_FAILED, null)));

        SeckillAttemptClaimService.ClaimResult result =
                service.claimFailed(ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID);

        assertThat(result.status()).isEqualTo(SeckillAttemptClaimService.Status.ALREADY_FAILED);
    }

    private static SeckillAttempt attempt(int status, String orderNo) {
        return new SeckillAttempt(ATTEMPT, ACTIVITY_ID, SKU_ID, USER_ID, status, orderNo,
                LocalDateTime.now());
    }
}
