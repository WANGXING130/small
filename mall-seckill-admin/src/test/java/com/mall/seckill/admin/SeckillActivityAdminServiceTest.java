package com.mall.seckill.admin;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.seckill.api.dto.ActivityCreateRequest;
import com.mall.seckill.api.dto.ActivityCreateResponse;
import com.mall.seckill.api.dto.ActivityCreationResponse;
import com.mall.seckill.api.dto.SkuItem;
import com.mall.seckill.api.enums.ActivityCreateStatus;
import com.mall.seckill.core.entity.SeckillActivityCreation;
import com.mall.seckill.core.entity.SeckillSku;
import com.mall.seckill.core.redis.RedisDistributedLock;
import com.mall.seckill.core.redis.SeckillKeyBuilder;
import com.mall.seckill.core.repository.SeckillActivityRepository;
import com.mall.seckill.core.repository.SeckillSkuRepository;
import com.mall.trade.api.dto.SeckillStockReserveCommand;
import com.mall.trade.api.dto.SeckillStockReserveItem;
import com.mall.trade.api.port.InventoryAllocationPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SeckillActivityAdminServiceTest {

    private static final long ACTIVITY_ID = 100L;
    private static final long OPERATOR_ID = 1000L;
    private static final String REQUEST_ID = "req-1";
    private static final LocalDateTime START = LocalDateTime.of(2030, 1, 1, 10, 0);
    private static final LocalDateTime END = LocalDateTime.of(2030, 1, 1, 12, 0);

    @Mock
    private SeckillActivityRepository activityRepository;
    @Mock
    private SeckillSkuRepository skuRepository;
    @Mock
    private SeckillActivityCreateTxService createTxService;
    @Mock
    private InventoryAllocationPort inventoryAllocationPort;
    @Mock
    private SeckillStockRecycleService stockRecycleService;
    @Mock
    private RedisDistributedLock distributedLock;

    private final SeckillKeyBuilder keys = new SeckillKeyBuilder();
    private SeckillActivityAdminService service;

    @BeforeEach
    void setUp() {
        service = new SeckillActivityAdminService(activityRepository, skuRepository,
                createTxService, inventoryAllocationPort, stockRecycleService,
                distributedLock, keys);
        lenient().when(distributedLock.tryLock(anyString(), anyString())).thenReturn(true);
    }

    @Test
    void shouldCreateDraftAllocateAndActivate() {
        when(activityRepository.findCreationByRequestId(REQUEST_ID)).thenReturn(Optional.empty());
        when(createTxService.createDraft(any(), eq(REQUEST_ID), eq(OPERATOR_ID)))
                .thenReturn(ACTIVITY_ID);
        when(createTxService.activate(ACTIVITY_ID, OPERATOR_ID)).thenReturn(true);
        ActivityCreateRequest request = requestWithId(REQUEST_ID);

        ActivityCreateResponse response = service.create(request, OPERATOR_ID);

        assertThat(response.activityId()).isEqualTo(ACTIVITY_ID);
        assertThat(response.createStatus()).isEqualTo(ActivityCreateStatus.ACTIVE.name());
        ArgumentCaptor<SeckillStockReserveCommand> command =
                ArgumentCaptor.forClass(SeckillStockReserveCommand.class);
        verify(inventoryAllocationPort).reserveForSeckill(command.capture());
        assertThat(command.getValue().activityId()).isEqualTo(ACTIVITY_ID);
        assertThat(command.getValue().items()).containsExactly(
                new SeckillStockReserveItem(4001L, 5));
        verify(createTxService).activate(ACTIVITY_ID, OPERATOR_ID);
        verify(distributedLock).unlock(eq(keys.activityCreateLockKey(REQUEST_ID)), anyString());
    }

    @Test
    void shouldRejectNullSkuBeforeLock() {
        LocalDateTime now = LocalDateTime.now();
        ActivityCreateRequest request = new ActivityCreateRequest("test",
                now.minusMinutes(1), now.plusHours(1),
                List.of(new SkuItem(null, new BigDecimal("9.90"), 5)), REQUEST_ID);

        assertThatThrownBy(() -> service.create(request))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PARAM_ERROR));
        verifyNoInteractions(activityRepository, createTxService, inventoryAllocationPort,
                distributedLock);
    }

    @Test
    void shouldRequireClientRequestId() {
        LocalDateTime now = LocalDateTime.now();
        ActivityCreateRequest request = new ActivityCreateRequest("test",
                now.minusMinutes(1), now.plusHours(1),
                List.of(new SkuItem(4001L, new BigDecimal("9.90"), 5)), "  ");

        assertThatThrownBy(() -> service.create(request))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PARAM_ERROR));
        verifyNoInteractions(activityRepository, distributedLock);
    }

    @Test
    void shouldReturnManualReviewWhenReserveFails() {
        when(activityRepository.findCreationByRequestId(REQUEST_ID)).thenReturn(Optional.empty());
        when(createTxService.createDraft(any(), eq(REQUEST_ID), eq(OPERATOR_ID)))
                .thenReturn(ACTIVITY_ID);
        doThrow(new BizException(ErrorCode.STOCK_NOT_ENOUGH))
                .when(inventoryAllocationPort).reserveForSeckill(any());

        ActivityCreateResponse response = service.create(requestWithId(REQUEST_ID), OPERATOR_ID);

        assertThat(response.activityId()).isEqualTo(ACTIVITY_ID);
        assertThat(response.createStatus()).isEqualTo(ActivityCreateStatus.MANUAL_REVIEW.name());
        assertThat(response.lastError()).contains("2006");
        verify(createTxService).markManual(eq(ACTIVITY_ID), eq("RESERVE"), anyString(),
                eq(OPERATOR_ID));
        verify(createTxService, never()).activate(anyLong(), any());
    }

    @Test
    void shouldReturnManualReviewWhenActivateFails() {
        when(activityRepository.findCreationByRequestId(REQUEST_ID)).thenReturn(Optional.empty());
        when(createTxService.createDraft(any(), eq(REQUEST_ID), eq(OPERATOR_ID)))
                .thenReturn(ACTIVITY_ID);
        when(createTxService.activate(ACTIVITY_ID, OPERATOR_ID))
                .thenThrow(new IllegalStateException("db down"));

        ActivityCreateResponse response = service.create(requestWithId(REQUEST_ID), OPERATOR_ID);

        assertThat(response.createStatus()).isEqualTo(ActivityCreateStatus.MANUAL_REVIEW.name());
        assertThat(response.lastError()).contains("db down");
        verify(createTxService).markManual(eq(ACTIVITY_ID), eq("ACTIVATE"), anyString(),
                eq(OPERATOR_ID));
    }

    @Test
    void shouldReturnExistingActiveForSameRequestId() {
        ActivityCreateRequest request = requestWithId(REQUEST_ID);
        when(activityRepository.findCreationByRequestId(REQUEST_ID))
                .thenReturn(Optional.of(creation(1, 1, null)));
        when(skuRepository.findByActivityId(ACTIVITY_ID)).thenReturn(List.of(storedSku()));

        ActivityCreateResponse response = service.create(request, OPERATOR_ID);

        assertThat(response.activityId()).isEqualTo(ACTIVITY_ID);
        assertThat(response.createStatus()).isEqualTo(ActivityCreateStatus.ACTIVE.name());
        verifyNoInteractions(createTxService, inventoryAllocationPort);
    }

    @Test
    void shouldReturnExistingManualWithoutAutoRetry() {
        when(activityRepository.findCreationByRequestId(REQUEST_ID))
                .thenReturn(Optional.of(creation(0, 2, "2006:库存不足")));
        when(skuRepository.findByActivityId(ACTIVITY_ID)).thenReturn(List.of(storedSku()));

        ActivityCreateResponse response = service.create(requestWithId(REQUEST_ID), OPERATOR_ID);

        assertThat(response.createStatus()).isEqualTo(ActivityCreateStatus.MANUAL_REVIEW.name());
        assertThat(response.lastError()).isEqualTo("2006:库存不足");
        verifyNoInteractions(createTxService, inventoryAllocationPort);
    }

    @Test
    void shouldRejectReplayWithDifferentSkuBody() {
        when(activityRepository.findCreationByRequestId(REQUEST_ID))
                .thenReturn(Optional.of(creation(1, 1, null)));
        when(skuRepository.findByActivityId(ACTIVITY_ID)).thenReturn(List.of(
                new SeckillSku(1L, ACTIVITY_ID, 4001L, new BigDecimal("9.90"), 6, 1, 1)));

        assertThatThrownBy(() -> service.create(requestWithId(REQUEST_ID), OPERATOR_ID))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.IDEMPOTENCY_CONFLICT));
        verifyNoInteractions(createTxService, inventoryAllocationPort);
    }

    @Test
    void shouldRejectWhenCreateLockBusy() {
        when(distributedLock.tryLock(anyString(), anyString())).thenReturn(false);

        assertThatThrownBy(() -> service.create(requestWithId(REQUEST_ID), OPERATOR_ID))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONCURRENT_CONFLICT));
        verifyNoInteractions(activityRepository, createTxService);
    }

    @Test
    void shouldRetryManualCreationAndActivate() {
        when(activityRepository.findCreationById(ACTIVITY_ID))
                .thenReturn(Optional.of(creation(0, 2, "2006:库存不足")));
        when(skuRepository.findByActivityId(ACTIVITY_ID)).thenReturn(List.of(storedSku()));
        when(createTxService.activate(ACTIVITY_ID, OPERATOR_ID)).thenReturn(true);

        ActivityCreateResponse response = service.retryCreate(ACTIVITY_ID, OPERATOR_ID);

        assertThat(response.createStatus()).isEqualTo(ActivityCreateStatus.ACTIVE.name());
        verify(inventoryAllocationPort).reserveForSeckill(any());
        verify(createTxService).activate(ACTIVITY_ID, OPERATOR_ID);
    }

    @Test
    void shouldRejectRetryWhenActivityEnded() {
        LocalDateTime now = LocalDateTime.now();
        SeckillActivityCreation ended = new SeckillActivityCreation(ACTIVITY_ID, "test",
                REQUEST_ID, now.minusHours(2), now.minusHours(1), 0, 0, 900, true,
                0, 2, "err", now, "RESERVE", null, null, null, null, now);
        when(activityRepository.findCreationById(ACTIVITY_ID)).thenReturn(Optional.of(ended));

        assertThatThrownBy(() -> service.retryCreate(ACTIVITY_ID, OPERATOR_ID))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ACTIVITY_NOT_OPEN));
        verifyNoInteractions(inventoryAllocationPort, createTxService);
    }

    @Test
    void shouldAbortManualCreationByReleasingAndMarkingCanceled() {
        when(activityRepository.findCreationById(ACTIVITY_ID))
                .thenReturn(Optional.of(creation(0, 2, "2006:库存不足")));
        when(createTxService.markAborting(ACTIVITY_ID, OPERATOR_ID)).thenReturn(1);
        when(createTxService.markAborted(eq(ACTIVITY_ID), anyString(), eq(OPERATOR_ID)))
                .thenReturn(1);

        service.abortCreate(ACTIVITY_ID, OPERATOR_ID);

        verify(createTxService).markAborting(ACTIVITY_ID, OPERATOR_ID);
        verify(inventoryAllocationPort).abortSeckillReservation(ACTIVITY_ID);
        verify(createTxService).markAborted(eq(ACTIVITY_ID), anyString(), eq(OPERATOR_ID));
    }

    @Test
    void shouldResumeAbortingCreationWhenReleaseFailedPreviously() {
        when(activityRepository.findCreationById(ACTIVITY_ID))
                .thenReturn(Optional.of(creation(4, 4, "release failed")));
        when(createTxService.markAborted(eq(ACTIVITY_ID), anyString(), eq(OPERATOR_ID)))
                .thenReturn(1);

        service.abortCreate(ACTIVITY_ID, OPERATOR_ID);

        verify(createTxService, never()).markAborting(ACTIVITY_ID, OPERATOR_ID);
        verify(inventoryAllocationPort).abortSeckillReservation(ACTIVITY_ID);
        verify(createTxService).markAborted(eq(ACTIVITY_ID), anyString(), eq(OPERATOR_ID));
    }

    @Test
    void shouldRecordAbortFailureAndKeepAbortingState() {
        when(activityRepository.findCreationById(ACTIVITY_ID))
                .thenReturn(Optional.of(creation(0, 2, "err")));
        when(createTxService.markAborting(ACTIVITY_ID, OPERATOR_ID)).thenReturn(1);
        doThrow(new BizException(ErrorCode.SKU_NOT_FOUND, "普通库存不存在: 4001"))
                .when(inventoryAllocationPort).abortSeckillReservation(ACTIVITY_ID);

        assertThatThrownBy(() -> service.abortCreate(ACTIVITY_ID, OPERATOR_ID))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SKU_NOT_FOUND));

        verify(createTxService).markAbortFailed(eq(ACTIVITY_ID), anyString(), eq(OPERATOR_ID));
        verify(createTxService, never()).markAborted(anyLong(), anyString(), any());
    }

    @Test
    void shouldRejectAbortForActiveActivity() {
        when(activityRepository.findCreationById(ACTIVITY_ID))
                .thenReturn(Optional.of(creation(1, 1, null)));

        assertThatThrownBy(() -> service.abortCreate(ACTIVITY_ID, OPERATOR_ID))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ORDER_STATUS_ILLEGAL));
        verifyNoInteractions(inventoryAllocationPort, createTxService);
    }

    @Test
    void shouldRejectCancelForDraftActivity() {
        when(activityRepository.findCreationById(ACTIVITY_ID))
                .thenReturn(Optional.of(creation(0, 2, "err")));

        assertThatThrownBy(() -> service.cancel(ACTIVITY_ID))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ORDER_STATUS_ILLEGAL));
        verifyNoInteractions(stockRecycleService);
    }

    @Test
    void shouldDelegateCancelForActiveActivity() {
        when(activityRepository.findCreationById(ACTIVITY_ID))
                .thenReturn(Optional.of(creation(1, 1, null)));

        service.cancel(ACTIVITY_ID);

        verify(stockRecycleService).cancel(ACTIVITY_ID);
    }

    @Test
    void shouldListManualCreationsByAlias() {
        when(activityRepository.findCreationsByCreateStatus(2, 50))
                .thenReturn(List.of(creation(0, 2, "err")));

        List<ActivityCreationResponse> list = service.listCreations("FAILED_MANUAL", 50);

        assertThat(list).singleElement().satisfies(item -> {
            assertThat(item.activityId()).isEqualTo(ACTIVITY_ID);
            assertThat(item.createStatusName()).isEqualTo("MANUAL_REVIEW");
        });
    }

    @Test
    void shouldGetCreationByRequestId() {
        when(activityRepository.findCreationByRequestId(REQUEST_ID))
                .thenReturn(Optional.of(creation(1, 1, null)));

        ActivityCreationResponse response = service.getCreationByRequestId(REQUEST_ID);

        assertThat(response.activityId()).isEqualTo(ACTIVITY_ID);
        assertThat(response.createStatus()).isEqualTo(1);
    }


    @Test
    void shouldExposeActivityStatusWhenReplayingCanceledActiveActivity() {
        when(activityRepository.findCreationByRequestId(REQUEST_ID))
                .thenReturn(Optional.of(creation(4, 1, null)));
        when(skuRepository.findByActivityId(ACTIVITY_ID)).thenReturn(List.of(storedSku()));

        ActivityCreateResponse response = service.create(requestWithId(REQUEST_ID), OPERATOR_ID);

        assertThat(response.createStatus()).isEqualTo("CANCELLED");
        assertThat(response.activityStatus()).isEqualTo(4);
        verifyNoInteractions(createTxService, inventoryAllocationPort);
    }

    @Test
    void shouldListAttentionStatusesAsManualAndAborting() {
        when(activityRepository.findCreationsByCreateStatus(2, 50))
                .thenReturn(List.of(creation(0, 2, "err")));
        when(activityRepository.findCreationsByCreateStatus(4, 50))
                .thenReturn(List.of(creation(4, 4, "aborting")));

        List<ActivityCreationResponse> list = service.listCreations("ATTENTION", 50);

        assertThat(list).extracting(ActivityCreationResponse::createStatusName)
                .containsExactly("MANUAL_REVIEW", "ABORTING");
    }

    private static SeckillActivityCreation creation(int status, int createStatus,
                                                    String lastError) {
        return new SeckillActivityCreation(ACTIVITY_ID, "test", REQUEST_ID,
                START, END, status, 0, 900, true,
                createStatus == 1 ? 1 : 0, createStatus, lastError, null, null,
                null, null, null, null, START);
    }

    private static SeckillSku storedSku() {
        return new SeckillSku(1L, ACTIVITY_ID, 4001L, new BigDecimal("9.90"), 5,
                1, 1);
    }

    private static ActivityCreateRequest requestWithId(String requestId) {
        return new ActivityCreateRequest("test", START, END,
                List.of(new SkuItem(4001L, new BigDecimal("9.90"), 5)), requestId);
    }
}
