package com.mall.seckill.core.service;

import com.mall.seckill.core.entity.SeckillSku;
import com.mall.seckill.core.entity.SeckillStock;
import com.mall.seckill.core.repository.SeckillActivityRepository;
import com.mall.seckill.core.repository.SeckillSkuRepository;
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

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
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
    private SeckillSkuRepository skuRepository;
    @Mock
    private SeckillStockRepository stockRepository;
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
        service = new SeckillStockRecycleTxService(activityRepository, skuRepository,
                stockRepository, stockFlowRepository, allocationRepository,
                invStockRepository, invStockFlowRepository);
    }

    @Test
    void shouldRecycleRemainingStock() {
        when(activityRepository.markRecycled(ACTIVITY_ID)).thenReturn(1);
        when(skuRepository.findByActivityId(ACTIVITY_ID))
                .thenReturn(List.of(new SeckillSku(1L, ACTIVITY_ID, SKU_ID,
                        new BigDecimal("9.90"), 10, 1, 1)));
        when(stockRepository.findForUpdate(ACTIVITY_ID, SKU_ID))
                .thenReturn(Optional.of(new SeckillStock(1L, ACTIVITY_ID, SKU_ID, 5, 5)));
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
        when(activityRepository.markRecycled(ACTIVITY_ID)).thenReturn(0);

        List<Long> skuIds = service.recycle(ACTIVITY_ID);

        assertThat(skuIds).isEmpty();
        verifyNoInteractions(skuRepository, stockRepository, stockFlowRepository,
                allocationRepository, invStockRepository, invStockFlowRepository);
    }

    @Test
    void shouldNotRestoreWhenNoRemainingStock() {
        when(activityRepository.markRecycled(ACTIVITY_ID)).thenReturn(1);
        when(skuRepository.findByActivityId(ACTIVITY_ID))
                .thenReturn(List.of(new SeckillSku(1L, ACTIVITY_ID, SKU_ID,
                        new BigDecimal("9.90"), 10, 1, 1)));
        when(stockRepository.findForUpdate(ACTIVITY_ID, SKU_ID))
                .thenReturn(Optional.of(new SeckillStock(1L, ACTIVITY_ID, SKU_ID, 0, 10)));

        List<Long> skuIds = service.recycle(ACTIVITY_ID);

        assertThat(skuIds).containsExactly(SKU_ID);
        verifyNoInteractions(invStockRepository, invStockFlowRepository,
                allocationRepository, stockFlowRepository);
    }
}
