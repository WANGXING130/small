package com.mall.trade.service;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.trade.api.dto.CreateNormalOrderRequest;
import com.mall.trade.api.dto.NormalOrderItemRequest;
import com.mall.trade.api.dto.NormalOrderResponse;
import com.mall.trade.entity.NormalOrder;
import com.mall.trade.entity.NormalOrderItem;
import com.mall.trade.entity.ProductSku;
import com.mall.trade.repository.NormalOrderRepository;
import com.mall.trade.repository.ProductSkuRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NormalOrderServiceTest {

    private static final long USER_ID = 1L;
    private static final long SKU_ID = 4001L;

    @Mock
    private ProductSkuRepository productSkuRepository;
    @Mock
    private InventoryStockService inventoryStockService;
    @Mock
    private NormalOrderRepository orderRepository;
    @Mock
    private TradeOrderNoGenerator orderNoGenerator;

    private final SeckillProperties properties = new SeckillProperties();
    private final CreateNormalOrderRequest request = new CreateNormalOrderRequest(
            "req-1", List.of(new NormalOrderItemRequest(SKU_ID, 2)));

    private NormalOrderService service;

    @BeforeEach
    void setUp() {
        service = new NormalOrderService(productSkuRepository, inventoryStockService,
                orderRepository, orderNoGenerator, properties);
    }

    @Test
    void shouldCreateOrderAndDeductStock() {
        when(orderRepository.findByClientRequestId("req-1")).thenReturn(Optional.empty());
        when(productSkuRepository.findById(SKU_ID))
                .thenReturn(Optional.of(new ProductSku(SKU_ID, "sku", new BigDecimal("19.90"), 1)));
        when(orderNoGenerator.next()).thenReturn("N-1");

        NormalOrderResponse response = service.create(USER_ID, request);

        assertThat(response.orderNo()).isEqualTo("N-1");
        assertThat(response.status()).isEqualTo("PENDING_PAYMENT");
        assertThat(response.payAmount()).isEqualByComparingTo("39.80");
        verify(inventoryStockService).deductForOrder(SKU_ID, 2, "N-1");
        verify(orderRepository).insert(eq("N-1"), eq("req-1"), eq(USER_ID), eq(1),
                eq(new BigDecimal("39.80")), eq(new BigDecimal("39.80")), eq(0), any(LocalDateTime.class));
        verify(orderRepository).insertItem("N-1", SKU_ID, 2, new BigDecimal("19.90"));
    }

    @Test
    void shouldReturnExistingOrderForSameClientRequestId() {
        NormalOrder order = new NormalOrder(1L, "N-1", "req-1", USER_ID, 1,
                new BigDecimal("39.80"), new BigDecimal("39.80"), 0, LocalDateTime.now().plusMinutes(15));
        when(orderRepository.findByClientRequestId("req-1")).thenReturn(Optional.of(order));
        when(orderRepository.findItems("N-1"))
                .thenReturn(List.of(new NormalOrderItem(SKU_ID, 2, new BigDecimal("19.90"))));

        NormalOrderResponse response = service.create(USER_ID, request);

        assertThat(response.orderNo()).isEqualTo("N-1");
        verifyNoInteractions(productSkuRepository, inventoryStockService, orderNoGenerator);
        verify(orderRepository, never()).insert(anyString(), anyString(), anyLong(), anyInt(),
                any(), any(), anyInt(), any());
    }

    @Test
    void shouldFailWhenStockNotEnough() {
        when(orderRepository.findByClientRequestId("req-1")).thenReturn(Optional.empty());
        when(productSkuRepository.findById(SKU_ID))
                .thenReturn(Optional.of(new ProductSku(SKU_ID, "sku", new BigDecimal("19.90"), 1)));
        when(orderNoGenerator.next()).thenReturn("N-1");
        doThrow(new BizException(ErrorCode.STOCK_NOT_ENOUGH))
                .when(inventoryStockService).deductForOrder(SKU_ID, 2, "N-1");

        assertThatThrownBy(() -> service.create(USER_ID, request))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.STOCK_NOT_ENOUGH));

        verify(orderRepository, never()).insert(anyString(), anyString(), anyLong(), anyInt(),
                any(), any(), anyInt(), any());
    }

    @Test
    void shouldCancelAndRestoreStock() {
        NormalOrder order = new NormalOrder(1L, "N-1", "req-1", USER_ID, 1,
                new BigDecimal("39.80"), new BigDecimal("39.80"), 0, LocalDateTime.now().plusMinutes(15));
        when(orderRepository.findByOrderNo("N-1")).thenReturn(Optional.of(order));
        when(orderRepository.cancel("N-1")).thenReturn(1);
        when(orderRepository.findItems("N-1"))
                .thenReturn(List.of(new NormalOrderItem(SKU_ID, 2, new BigDecimal("19.90"))));

        NormalOrderResponse response = service.cancel(USER_ID, "N-1");

        assertThat(response.status()).isEqualTo("CANCELLED");
        verify(inventoryStockService).restoreForOrder(SKU_ID, 2, "N-1");
    }

    @Test
    void shouldPayPendingOrder() {
        NormalOrder order = new NormalOrder(1L, "N-1", "req-1", USER_ID, 1,
                new BigDecimal("39.80"), new BigDecimal("39.80"), 0, LocalDateTime.now().plusMinutes(15));
        when(orderRepository.findByOrderNo("N-1")).thenReturn(Optional.of(order));
        when(orderRepository.markPaid("N-1")).thenReturn(1);
        when(orderRepository.findItems("N-1"))
                .thenReturn(List.of(new NormalOrderItem(SKU_ID, 2, new BigDecimal("19.90"))));

        NormalOrderResponse response = service.pay(USER_ID, "N-1");

        assertThat(response.status()).isEqualTo("PAID");
        verify(inventoryStockService, never()).restoreForOrder(anyLong(), anyInt(), anyString());
    }
}
