package com.mall.seckill.core.service;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.seckill.core.entity.SeckillActivity;
import com.mall.seckill.core.entity.SeckillStock;
import com.mall.seckill.core.repository.SeckillActivityRepository;
import com.mall.seckill.core.repository.SeckillOrderRepository;
import com.mall.seckill.core.repository.SeckillStockRepository;
import com.mall.seckill.core.repository.StockFlowRepository;
import com.mall.trade.entity.InvStock;
import com.mall.trade.repository.InvStockFlowRepository;
import com.mall.trade.repository.InvStockRepository;
import com.mall.trade.repository.StockAllocationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SeckillStockRecycleTxServiceTest {

    private static final long ACTIVITY_ID = 1001L;
    private static final long SKU_ID = 2001L;

    @Mock
    private SeckillActivityRepository activityRepository;
    @Mock
    private SeckillStockRepository stockRepository;
    @Mock
    private SeckillOrderRepository orderRepository;
    @Mock
    private StockFlowRepository stockFlowRepository;
    @Mock
    private StockAllocationRepository allocationRepository;
    @Mock
    private InvStockRepository invStockRepository;
    @Mock
    private InvStockFlowRepository invStockFlowRepository;

    private SeckillStockRecycleTxService service;

    @BeforeEach
    void setUp() {
        service = new SeckillStockRecycleTxService(activityRepository, stockRepository,
                orderRepository, stockFlowRepository, allocationRepository,
                invStockRepository, invStockFlowRepository);
    }

    @Test
    void shouldRecycleRemainingStock() {
        stubLockedStock(5);
        when(orderRepository.existsUnpaidByActivity(ACTIVITY_ID)).thenReturn(false);
        when(activityRepository.markRecycled(ACTIVITY_ID)).thenReturn(1);
        when(invStockRepository.restore(SKU_ID, 5)).thenReturn(1);
        when(invStockRepository.find(SKU_ID))
                .thenReturn(Optional.of(new InvStock(SKU_ID, 1005, 0)));

        List<Long> skuIds = service.recycle(ACTIVITY_ID);

        assertThat(skuIds).containsExactly(SKU_ID);
        verify(invStockFlowRepository).insert(SKU_ID, "RECYCLE:1001:2001", 3, 5, 1000, 1005,
                "秒杀库存回收");
        verify(allocationRepository).insert(ACTIVITY_ID, SKU_ID, "RECYCLE:1001:2001", 2, 5);
        verify(stockRepository).clearStock(ACTIVITY_ID, SKU_ID);
        verify(stockFlowRepository).insert(ACTIVITY_ID, SKU_ID, "RECYCLE:1001:2001", 4, 5,
                5, 0, "活动结束库存回收");
    }

    @Test
    void shouldSkipWhenAlreadyRecycled() {
        stubLockedStock(5);
        when(orderRepository.existsUnpaidByActivity(ACTIVITY_ID)).thenReturn(false);
        when(activityRepository.markRecycled(ACTIVITY_ID)).thenReturn(0);

        List<Long> skuIds = service.recycle(ACTIVITY_ID);

        assertThat(skuIds).isEmpty();
        verifyNoInteractions(invStockRepository, invStockFlowRepository,
                allocationRepository, stockFlowRepository);
    }

    @Test
    void shouldSkipWhenUnpaidOrderAppearsAfterScan() {
        stubLockedStock(5);
        when(orderRepository.existsUnpaidByActivity(ACTIVITY_ID)).thenReturn(true);

        List<Long> skuIds = service.recycle(ACTIVITY_ID);

        assertThat(skuIds).isEmpty();
        verify(activityRepository, never()).markRecycled(ACTIVITY_ID);
        verifyNoInteractions(invStockRepository, invStockFlowRepository,
                allocationRepository, stockFlowRepository);
    }

    @Test
    void shouldNotRestoreWhenNoRemainingStock() {
        stubLockedStock(0);
        when(orderRepository.existsUnpaidByActivity(ACTIVITY_ID)).thenReturn(false);
        when(activityRepository.markRecycled(ACTIVITY_ID)).thenReturn(1);

        List<Long> skuIds = service.recycle(ACTIVITY_ID);

        assertThat(skuIds).containsExactly(SKU_ID);
        verifyNoInteractions(invStockRepository, invStockFlowRepository,
                allocationRepository, stockFlowRepository);
    }

    @Test
    void shouldCancelAndReleaseStock() {
        stubLockedStock(5);
        when(activityRepository.findById(ACTIVITY_ID)).thenReturn(Optional.of(activity(2)));
        when(orderRepository.existsUnpaidByActivity(ACTIVITY_ID)).thenReturn(false);
        when(activityRepository.markCancelled(ACTIVITY_ID)).thenReturn(1);
        when(invStockRepository.restore(SKU_ID, 5)).thenReturn(1);
        when(invStockRepository.find(SKU_ID))
                .thenReturn(Optional.of(new InvStock(SKU_ID, 1005, 0)));

        List<Long> skuIds = service.cancel(ACTIVITY_ID);

        assertThat(skuIds).containsExactly(SKU_ID);
        verify(activityRepository).markCancelled(ACTIVITY_ID);
        verify(invStockFlowRepository).insert(SKU_ID, "CANCEL:1001:2001", 3, 5, 1000, 1005,
                "活动取消库存释放");
        verify(allocationRepository).insert(ACTIVITY_ID, SKU_ID, "CANCEL:1001:2001", 2, 5);
        verify(stockRepository).clearStock(ACTIVITY_ID, SKU_ID);
    }

    @Test
    void shouldRejectCancelWhenUnpaidOrderExists() {
        stubLockedStock(5);
        when(activityRepository.findById(ACTIVITY_ID)).thenReturn(Optional.of(activity(2)));
        when(orderRepository.existsUnpaidByActivity(ACTIVITY_ID)).thenReturn(true);

        assertThatThrownBy(() -> service.cancel(ACTIVITY_ID))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ORDER_STATUS_ILLEGAL));
        verify(activityRepository, never()).markCancelled(ACTIVITY_ID);
        verifyNoInteractions(invStockRepository, invStockFlowRepository,
                allocationRepository, stockFlowRepository);
    }

    @Test
    void shouldNoopWhenAlreadyCancelled() {
        stubLockedStock(5);
        when(activityRepository.findById(ACTIVITY_ID)).thenReturn(Optional.of(activity(4)));

        List<Long> skuIds = service.cancel(ACTIVITY_ID);

        assertThat(skuIds).isEmpty();
        verify(activityRepository, never()).markCancelled(ACTIVITY_ID);
        verifyNoInteractions(invStockRepository, invStockFlowRepository,
                allocationRepository, stockFlowRepository);
    }

    @Test
    void shouldAllowManualCancelForEndedButNotRecycledActivity() {
        stubLockedStock(5);
        when(activityRepository.findById(ACTIVITY_ID)).thenReturn(Optional.of(activity(3)));
        when(orderRepository.existsUnpaidByActivity(ACTIVITY_ID)).thenReturn(false);
        when(activityRepository.markCancelled(ACTIVITY_ID)).thenReturn(1);
        when(invStockRepository.restore(SKU_ID, 5)).thenReturn(1);
        when(invStockRepository.find(SKU_ID))
                .thenReturn(Optional.of(new InvStock(SKU_ID, 1005, 0)));

        List<Long> skuIds = service.cancel(ACTIVITY_ID);

        assertThat(skuIds).containsExactly(SKU_ID);
        verify(activityRepository).markCancelled(ACTIVITY_ID);
    }

    @Test
    void shouldRejectCancelWhenActivityMissing() {
        stubLockedStock(5);
        when(activityRepository.findById(ACTIVITY_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.cancel(ACTIVITY_ID))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ACTIVITY_NOT_FOUND));
    }

    private void stubLockedStock(int remaining) {
        when(stockRepository.findAllForUpdate(ACTIVITY_ID))
                .thenReturn(List.of(new SeckillStock(1L, ACTIVITY_ID, SKU_ID,
                        remaining, 10 - remaining)));
    }

    private static SeckillActivity activity(int status) {
        LocalDateTime now = LocalDateTime.now();
        return new SeckillActivity(ACTIVITY_ID, "test", now.minusMinutes(1), now.plusMinutes(30),
                status, 2, 900, true);
    }
}
