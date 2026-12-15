package com.mall.trade.service;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.trade.api.dto.SeckillStockReserveCommand;
import com.mall.trade.api.dto.SeckillStockReserveItem;
import com.mall.trade.api.dto.SeckillStockReservation;
import com.mall.trade.entity.InvStock;
import com.mall.trade.entity.SeckillAllocationReservation;
import com.mall.trade.entity.StockAllocation;
import com.mall.trade.entity.StockAllocationByBizNo;
import com.mall.trade.repository.InvStockFlowRepository;
import com.mall.trade.repository.InvStockRepository;
import com.mall.trade.repository.SeckillAllocationReservationRepository;
import com.mall.trade.repository.StockAllocationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InventoryAllocationServiceTest {

    private static final long ACTIVITY_ID = 1001L;
    private static final long SKU_ID = 2001L;
    private static final String BIZ_NO = "RECYCLE:1001:2001";

    @Mock
    private InvStockRepository stockRepository;
    @Mock
    private InvStockFlowRepository flowRepository;
    @Mock
    private StockAllocationRepository allocationRepository;
    @Mock
    private SeckillAllocationReservationRepository reservationRepository;
    @Mock
    private ProductSkuService productSkuService;

    private InventoryAllocationService service;

    @BeforeEach
    void setUp() {
        service = new InventoryAllocationService(stockRepository, flowRepository,
                allocationRepository, reservationRepository, productSkuService);
    }

    private void stubReservation(int status) {
        when(reservationRepository.findForUpdate(ACTIVITY_ID))
                .thenReturn(Optional.of(new SeckillAllocationReservation(
                        ACTIVITY_ID, status, 0)));
    }

    @Test
    void shouldReserveInSkuOrderAndWriteFlows() {
        stubReservation(SeckillAllocationReservation.STATUS_RESERVED);
        when(allocationRepository.findByActivityIdAndDirection(ACTIVITY_ID, 1))
                .thenReturn(List.of());
        when(stockRepository.deduct(SKU_ID, 5)).thenReturn(1);
        when(stockRepository.find(SKU_ID))
                .thenReturn(Optional.of(new InvStock(SKU_ID, 95, 0)));
        when(stockRepository.deduct(3001L, 2)).thenReturn(1);
        when(stockRepository.find(3001L))
                .thenReturn(Optional.of(new InvStock(3001L, 8, 0)));

        service.reserveForSeckill(new SeckillStockReserveCommand(ACTIVITY_ID, List.of(
                new SeckillStockReserveItem(3001L, 2),
                new SeckillStockReserveItem(SKU_ID, 5))));

        InOrder inOrder = inOrder(productSkuService, stockRepository,
                flowRepository, allocationRepository);
        inOrder.verify(productSkuService).requireOnSale(SKU_ID);
        inOrder.verify(productSkuService).requireOnSale(3001L);
        inOrder.verify(stockRepository).deduct(SKU_ID, 5);
        inOrder.verify(stockRepository).find(SKU_ID);
        inOrder.verify(flowRepository).insert(SKU_ID, "ALLOC:1001:2001", 4, 5,
                100, 95, "划拨到秒杀库存");
        inOrder.verify(allocationRepository).insert(ACTIVITY_ID, SKU_ID,
                "ALLOC:1001:2001", 1, 5);
        inOrder.verify(stockRepository).deduct(3001L, 2);
        inOrder.verify(stockRepository).find(3001L);
        inOrder.verify(flowRepository).insert(3001L, "ALLOC:1001:3001", 4, 2,
                10, 8, "划拨到秒杀库存");
        inOrder.verify(allocationRepository).insert(ACTIVITY_ID, 3001L,
                "ALLOC:1001:3001", 1, 2);
    }

    @Test
    void shouldBeIdempotentWhenAllocationsMatch() {
        stubReservation(SeckillAllocationReservation.STATUS_RESERVED);
        when(allocationRepository.findByActivityIdAndDirection(ACTIVITY_ID, 1))
                .thenReturn(List.of(new StockAllocation(ACTIVITY_ID, SKU_ID, 5, 1, 1, 0)));

        service.reserveForSeckill(new SeckillStockReserveCommand(ACTIVITY_ID,
                List.of(new SeckillStockReserveItem(SKU_ID, 5))));

        verifyNoInteractions(stockRepository, flowRepository, productSkuService);
        verify(allocationRepository, never()).insert(anyLong(), anyLong(), anyString(),
                anyInt(), anyInt());
    }

    @Test
    void shouldRejectConflictingAllocation() {
        stubReservation(SeckillAllocationReservation.STATUS_RESERVED);
        when(allocationRepository.findByActivityIdAndDirection(ACTIVITY_ID, 1))
                .thenReturn(List.of(new StockAllocation(ACTIVITY_ID, SKU_ID, 5, 1, 1, 0)));

        assertThatThrownBy(() -> service.reserveForSeckill(
                new SeckillStockReserveCommand(ACTIVITY_ID,
                        List.of(new SeckillStockReserveItem(SKU_ID, 6)))))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.IDEMPOTENCY_CONFLICT));
        verifyNoInteractions(stockRepository, flowRepository, productSkuService);
    }

    @Test
    void shouldRejectRecycledAllocationAsConflict() {
        stubReservation(SeckillAllocationReservation.STATUS_RESERVED);
        when(allocationRepository.findByActivityIdAndDirection(ACTIVITY_ID, 1))
                .thenReturn(List.of(new StockAllocation(ACTIVITY_ID, SKU_ID, 5, 1, 1, 1)));

        assertThatThrownBy(() -> service.reserveForSeckill(
                new SeckillStockReserveCommand(ACTIVITY_ID,
                        List.of(new SeckillStockReserveItem(SKU_ID, 5)))))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.IDEMPOTENCY_CONFLICT));
        verifyNoInteractions(stockRepository, flowRepository, productSkuService);
    }

    @Test
    void shouldRejectInsufficientStock() {
        stubReservation(SeckillAllocationReservation.STATUS_RESERVED);
        when(allocationRepository.findByActivityIdAndDirection(ACTIVITY_ID, 1))
                .thenReturn(List.of());
        when(stockRepository.deduct(SKU_ID, 5)).thenReturn(0);

        assertThatThrownBy(() -> service.reserveForSeckill(
                new SeckillStockReserveCommand(ACTIVITY_ID,
                        List.of(new SeckillStockReserveItem(SKU_ID, 5)))))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.STOCK_NOT_ENOUGH));
        verifyNoInteractions(flowRepository);
    }

    @Test
    void shouldRejectOffShelfProductBeforeDeducting() {
        stubReservation(SeckillAllocationReservation.STATUS_RESERVED);
        when(allocationRepository.findByActivityIdAndDirection(ACTIVITY_ID, 1))
                .thenReturn(List.of());
        doThrow(new BizException(ErrorCode.SKU_NOT_FOUND, "商品不存在或已下架: 2001"))
                .when(productSkuService).requireOnSale(SKU_ID);

        assertThatThrownBy(() -> service.reserveForSeckill(
                new SeckillStockReserveCommand(ACTIVITY_ID,
                        List.of(new SeckillStockReserveItem(SKU_ID, 5)))))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SKU_NOT_FOUND));
        verifyNoInteractions(stockRepository, flowRepository);
    }

    @Test
    void shouldRejectInvalidCommand() {
        assertThatThrownBy(() -> service.reserveForSeckill(null))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PARAM_ERROR));
        assertThatThrownBy(() -> service.reserveForSeckill(
                new SeckillStockReserveCommand(ACTIVITY_ID, List.of())))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PARAM_ERROR));
        assertThatThrownBy(() -> service.reserveForSeckill(
                new SeckillStockReserveCommand(ACTIVITY_ID, List.of(
                        new SeckillStockReserveItem(SKU_ID, 1),
                        new SeckillStockReserveItem(SKU_ID, 2)))))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PARAM_ERROR));
        assertThatThrownBy(() -> service.reserveForSeckill(
                new SeckillStockReserveCommand(ACTIVITY_ID, Arrays.asList(
                        new SeckillStockReserveItem(SKU_ID, 1), null))))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PARAM_ERROR));
        verifyNoInteractions(allocationRepository, reservationRepository, stockRepository,
                flowRepository, productSkuService);
    }

    @Test
    void shouldTranslateDuplicateKeyToConcurrentConflict() {
        stubReservation(SeckillAllocationReservation.STATUS_RESERVED);
        when(allocationRepository.findByActivityIdAndDirection(ACTIVITY_ID, 1))
                .thenReturn(List.of());
        when(stockRepository.deduct(SKU_ID, 5)).thenReturn(1);
        when(stockRepository.find(SKU_ID))
                .thenReturn(Optional.of(new InvStock(SKU_ID, 95, 0)));
        doThrow(new DuplicateKeyException("dup")).when(allocationRepository)
                .insert(ACTIVITY_ID, SKU_ID, "ALLOC:1001:2001", 1, 5);

        assertThatThrownBy(() -> service.reserveForSeckill(
                new SeckillStockReserveCommand(ACTIVITY_ID,
                        List.of(new SeckillStockReserveItem(SKU_ID, 5)))))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONCURRENT_CONFLICT));
    }

    @Test
    void shouldFindActiveReservation() {
        when(allocationRepository.findByActivityIdAndDirection(ACTIVITY_ID, 1))
                .thenReturn(List.of(
                        new StockAllocation(ACTIVITY_ID, SKU_ID, 5, 1, 1, 0),
                        new StockAllocation(ACTIVITY_ID, 3001L, 2, 1, 1, 0),
                        new StockAllocation(ACTIVITY_ID, 4001L, 1, 1, 1, 1)));

        Optional<SeckillStockReservation> reservation =
                service.findSeckillReservation(ACTIVITY_ID);

        assertThat(reservation).isPresent();
        assertThat(reservation.get().items()).containsExactly(
                new SeckillStockReserveItem(SKU_ID, 5),
                new SeckillStockReserveItem(3001L, 2));
    }

    @Test
    void shouldReturnEmptyReservationWhenNothingAllocated() {
        when(allocationRepository.findByActivityIdAndDirection(ACTIVITY_ID, 1))
                .thenReturn(List.of());

        assertThat(service.findSeckillReservation(ACTIVITY_ID)).isEmpty();
    }

    @Test
    void shouldReleaseAndWriteFlows() {
        when(allocationRepository.insertIfAbsent(ACTIVITY_ID, SKU_ID, BIZ_NO, 2, 5))
                .thenReturn(1);
        when(stockRepository.restore(SKU_ID, 5)).thenReturn(1);
        when(stockRepository.find(SKU_ID))
                .thenReturn(Optional.of(new InvStock(SKU_ID, 1005, 0)));

        service.releaseFromSeckill(ACTIVITY_ID, SKU_ID, 5, BIZ_NO, "秒杀库存回收");

        verify(allocationRepository).insertIfAbsent(ACTIVITY_ID, SKU_ID, BIZ_NO, 2, 5);
        verify(flowRepository).insert(SKU_ID, BIZ_NO, 3, 5, 1000, 1005, "秒杀库存回收");
    }

    @Test
    void shouldTreatDuplicateReleaseWithSameBizNoAsSuccess() {
        when(allocationRepository.insertIfAbsent(ACTIVITY_ID, SKU_ID, BIZ_NO, 2, 5))
                .thenReturn(0);
        when(allocationRepository.findByBizNo(BIZ_NO))
                .thenReturn(Optional.of(new StockAllocationByBizNo(
                        ACTIVITY_ID, SKU_ID, 5, 2, 1)));

        service.releaseFromSeckill(ACTIVITY_ID, SKU_ID, 5, BIZ_NO, "秒杀库存回收");

        verifyNoInteractions(stockRepository, flowRepository);
    }

    @Test
    void shouldRejectDuplicateReleaseWithDifferentBizNoPayload() {
        when(allocationRepository.insertIfAbsent(ACTIVITY_ID, SKU_ID, BIZ_NO, 2, 6))
                .thenReturn(0);
        when(allocationRepository.findByBizNo(BIZ_NO))
                .thenReturn(Optional.of(new StockAllocationByBizNo(
                        ACTIVITY_ID, SKU_ID, 5, 2, 1)));

        assertThatThrownBy(() -> service.releaseFromSeckill(
                ACTIVITY_ID, SKU_ID, 6, BIZ_NO, "秒杀库存回收"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.IDEMPOTENCY_CONFLICT));
        verifyNoInteractions(stockRepository, flowRepository);
    }

    @Test
    void shouldMarkAllocationRecycled() {
        service.markAllocationRecycled(ACTIVITY_ID);

        verify(allocationRepository).markRecycledByActivity(ACTIVITY_ID);
    }

    @Test
    void shouldRejectWhenStockRowMissing() {
        when(allocationRepository.insertIfAbsent(ACTIVITY_ID, SKU_ID, BIZ_NO, 2, 5))
                .thenReturn(1);
        when(stockRepository.restore(SKU_ID, 5)).thenReturn(0);

        assertThatThrownBy(() -> service.releaseFromSeckill(
                ACTIVITY_ID, SKU_ID, 5, BIZ_NO, "秒杀库存回收"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SKU_NOT_FOUND));
        verifyNoInteractions(flowRepository);
    }

    @Test
    void shouldRejectWhenStockMissingAfterRestore() {
        when(allocationRepository.insertIfAbsent(ACTIVITY_ID, SKU_ID, BIZ_NO, 2, 5))
                .thenReturn(1);
        when(stockRepository.restore(SKU_ID, 5)).thenReturn(1);
        when(stockRepository.find(SKU_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.releaseFromSeckill(
                ACTIVITY_ID, SKU_ID, 5, BIZ_NO, "秒杀库存回收"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldRejectReserveAfterAbortedTombstone() {
        stubReservation(SeckillAllocationReservation.STATUS_ABORTED);

        assertThatThrownBy(() -> service.reserveForSeckill(
                new SeckillStockReserveCommand(ACTIVITY_ID,
                        List.of(new SeckillStockReserveItem(SKU_ID, 5)))))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ACTIVITY_NOT_READY));
        verifyNoInteractions(stockRepository, flowRepository, productSkuService);
        verify(allocationRepository, never()).findByActivityIdAndDirection(anyLong(), anyInt());
    }

    @Test
    void shouldAbortReservationReleaseActiveAllocationsAndMarkAborted() {
        stubReservation(SeckillAllocationReservation.STATUS_RESERVED);
        when(allocationRepository.findByActivityIdAndDirection(ACTIVITY_ID, 1))
                .thenReturn(List.of(new StockAllocation(ACTIVITY_ID, SKU_ID, 5, 1, 1, 0)));
        when(stockRepository.restore(SKU_ID, 5)).thenReturn(1);
        when(stockRepository.find(SKU_ID))
                .thenReturn(Optional.of(new InvStock(SKU_ID, 1005, 0)));

        service.abortSeckillReservation(ACTIVITY_ID);

        verify(reservationRepository).insertIfAbsent(ACTIVITY_ID,
                SeckillAllocationReservation.STATUS_ABORTED);
        verify(flowRepository).insert(SKU_ID, "ABORT:1001:2001", 3, 5,
                1000, 1005, "活动创建中止释放");
        verify(allocationRepository).insert(ACTIVITY_ID, SKU_ID, "ABORT:1001:2001", 2, 5);
        verify(allocationRepository).markRecycledByActivity(ACTIVITY_ID);
        verify(reservationRepository).markAborted(ACTIVITY_ID);
    }

    @Test
    void shouldAbortReservationIdempotentlyWhenAlreadyAborted() {
        stubReservation(SeckillAllocationReservation.STATUS_ABORTED);
        when(allocationRepository.findByActivityIdAndDirection(ACTIVITY_ID, 1))
                .thenReturn(List.of());

        service.abortSeckillReservation(ACTIVITY_ID);

        verifyNoInteractions(stockRepository, flowRepository);
        verify(allocationRepository).markRecycledByActivity(ACTIVITY_ID);
        verify(reservationRepository).markAborted(ACTIVITY_ID);
    }
}
