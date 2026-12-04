package com.mall.trade.service;

import com.mall.seckill.core.entity.SeckillOrder;
import com.mall.seckill.core.repository.SeckillOrderRepository;
import com.mall.trade.entity.InvStock;
import com.mall.trade.entity.NormalOrderItem;
import com.mall.trade.repository.InvStockFlowRepository;
import com.mall.trade.repository.InvStockRepository;
import com.mall.trade.repository.NormalOrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RefundStockServiceTest {

    private static final String ORDER_NO = "N-1";
    private static final long SKU_LOW = 4001L;
    private static final long SKU_HIGH = 5001L;

    @Mock
    private NormalOrderRepository normalOrderRepository;
    @Mock
    private SeckillOrderRepository seckillOrderRepository;
    @Mock
    private InvStockRepository stockRepository;
    @Mock
    private InvStockFlowRepository flowRepository;

    private RefundStockService service;

    @BeforeEach
    void setUp() {
        service = new RefundStockService(normalOrderRepository, seckillOrderRepository,
                stockRepository, flowRepository);
    }

    @Test
    void shouldRestoreNormalItemsInSkuIdOrder() {
        when(normalOrderRepository.findItems(ORDER_NO)).thenReturn(List.of(
                new NormalOrderItem(SKU_HIGH, 1, new BigDecimal("20.00")),
                new NormalOrderItem(SKU_LOW, 2, new BigDecimal("10.00"))));
        when(stockRepository.findForUpdate(SKU_LOW)).thenReturn(Optional.of(new InvStock(SKU_LOW, 10, 0)));
        when(stockRepository.findForUpdate(SKU_HIGH)).thenReturn(Optional.of(new InvStock(SKU_HIGH, 20, 0)));
        when(stockRepository.restore(anyLong(), anyInt())).thenReturn(1);

        service.restore(RefundStockService.BIZ_NORMAL, ORDER_NO);

        InOrder order = inOrder(stockRepository);
        order.verify(stockRepository).restore(SKU_LOW, 2);
        order.verify(stockRepository).restore(SKU_HIGH, 1);
        verify(flowRepository).insert(SKU_LOW, "REFUND:" + ORDER_NO + ":" + SKU_LOW,
                2, 2, 10, 12, "退款回补普通库存");
        verify(flowRepository).insert(SKU_HIGH, "REFUND:" + ORDER_NO + ":" + SKU_HIGH,
                2, 1, 20, 21, "退款回补普通库存");
    }

    @Test
    void shouldSkipWhenFlowAlreadyExists() {
        when(normalOrderRepository.findItems(ORDER_NO)).thenReturn(List.of(
                new NormalOrderItem(SKU_LOW, 2, new BigDecimal("10.00"))));
        when(stockRepository.findForUpdate(SKU_LOW)).thenReturn(Optional.of(new InvStock(SKU_LOW, 10, 0)));
        doThrow(new DuplicateKeyException("dup")).when(flowRepository)
                .insert(eq(SKU_LOW), anyString(), eq(2), eq(2), eq(10), eq(12), anyString());

        service.restore(RefundStockService.BIZ_NORMAL, ORDER_NO);

        verify(stockRepository, never()).restore(anyLong(), anyInt());
    }

    @Test
    void shouldRestoreSeckillOrderToNormalStock() {
        SeckillOrder order = new SeckillOrder(1L, "S-1", "att-1", 1001L, 2001L, 9L, 1,
                new BigDecimal("10.00"), new BigDecimal("10.00"), 1, LocalDateTime.now());
        when(seckillOrderRepository.findByOrderNo("S-1")).thenReturn(Optional.of(order));
        when(stockRepository.findForUpdate(2001L)).thenReturn(Optional.of(new InvStock(2001L, 3, 0)));
        when(stockRepository.restore(2001L, 1)).thenReturn(1);

        service.restore(RefundStockService.BIZ_SECKILL, "S-1");

        verify(flowRepository).insert(2001L, "REFUND:S-1:2001", 2, 1, 3, 4, "退款回补普通库存");
        verify(stockRepository).restore(2001L, 1);
    }

    @Test
    void shouldFailWhenStockRowMissing() {
        when(normalOrderRepository.findItems(ORDER_NO)).thenReturn(List.of(
                new NormalOrderItem(SKU_LOW, 1, new BigDecimal("10.00"))));
        when(stockRepository.findForUpdate(SKU_LOW)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.restore(RefundStockService.BIZ_NORMAL, ORDER_NO))
                .isInstanceOf(IllegalStateException.class);

        verify(stockRepository, never()).restore(anyLong(), anyInt());
    }
}
