package com.mall.trade.service;

import com.mall.trade.entity.NormalOrder;
import com.mall.trade.entity.NormalOrderItem;
import com.mall.trade.repository.NormalOrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NormalOrderCancelTxServiceTest {

    private static final long USER_ID = 1L;

    @Mock
    private NormalOrderRepository orderRepository;
    @Mock
    private InventoryStockService inventoryStockService;

    private NormalOrderCancelTxService service;

    @BeforeEach
    void setUp() {
        service = new NormalOrderCancelTxService(orderRepository, inventoryStockService);
    }

    @Test
    void shouldRestoreInSkuIdOrder() {
        NormalOrder order = new NormalOrder(1L, "N-1", "req-1", USER_ID, 1,
                new BigDecimal("39.80"), new BigDecimal("39.80"), 0,
                LocalDateTime.now().plusMinutes(15));
        when(orderRepository.cancel("N-1")).thenReturn(1);
        when(orderRepository.findItems("N-1")).thenReturn(List.of(
                new NormalOrderItem(5001L, 1, new BigDecimal("19.90")),
                new NormalOrderItem(4001L, 1, new BigDecimal("19.90"))));

        boolean cancelled = service.cancel(order);

        assertThat(cancelled).isTrue();
        InOrder inOrder = inOrder(inventoryStockService);
        inOrder.verify(inventoryStockService).restoreForOrder(4001L, 1, "N-1");
        inOrder.verify(inventoryStockService).restoreForOrder(5001L, 1, "N-1");
    }

    @Test
    void shouldSkipWhenOrderAlreadyChanged() {
        NormalOrder order = new NormalOrder(1L, "N-1", "req-1", USER_ID, 1,
                new BigDecimal("19.90"), new BigDecimal("19.90"), 0,
                LocalDateTime.now().plusMinutes(15));
        when(orderRepository.cancel("N-1")).thenReturn(0);

        assertThat(service.cancel(order)).isFalse();
    }
}
