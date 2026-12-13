package com.mall.trade.service;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.trade.entity.InvStock;
import com.mall.trade.repository.InvStockFlowRepository;
import com.mall.trade.repository.InvStockRepository;
import com.mall.trade.repository.StockAllocationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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

    private InventoryAllocationService service;

    @BeforeEach
    void setUp() {
        service = new InventoryAllocationService(stockRepository, flowRepository,
                allocationRepository);
    }

    @Test
    void shouldReleaseAndWriteFlows() {
        when(stockRepository.restore(SKU_ID, 5)).thenReturn(1);
        when(stockRepository.find(SKU_ID))
                .thenReturn(Optional.of(new InvStock(SKU_ID, 1005, 0)));

        service.releaseFromSeckill(ACTIVITY_ID, SKU_ID, 5, BIZ_NO, "秒杀库存回收");

        verify(flowRepository).insert(SKU_ID, BIZ_NO, 3, 5, 1000, 1005, "秒杀库存回收");
        verify(allocationRepository).insert(ACTIVITY_ID, SKU_ID, BIZ_NO, 2, 5);
    }

    @Test
    void shouldMarkAllocationRecycled() {
        service.markAllocationRecycled(ACTIVITY_ID);

        verify(allocationRepository).markRecycledByActivity(ACTIVITY_ID);
    }

    @Test
    void shouldRejectWhenStockRowMissing() {
        when(stockRepository.restore(SKU_ID, 5)).thenReturn(0);

        assertThatThrownBy(() -> service.releaseFromSeckill(
                ACTIVITY_ID, SKU_ID, 5, BIZ_NO, "秒杀库存回收"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SKU_NOT_FOUND));
        verifyNoInteractions(flowRepository, allocationRepository);
    }

    @Test
    void shouldRejectWhenStockMissingAfterRestore() {
        when(stockRepository.restore(SKU_ID, 5)).thenReturn(1);
        when(stockRepository.find(SKU_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.releaseFromSeckill(
                ACTIVITY_ID, SKU_ID, 5, BIZ_NO, "秒杀库存回收"))
                .isInstanceOf(IllegalStateException.class);
    }
}
