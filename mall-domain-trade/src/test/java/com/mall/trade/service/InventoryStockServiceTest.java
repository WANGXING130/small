package com.mall.trade.service;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.trade.api.dto.InventorySeedRequest;
import com.mall.trade.entity.InvStock;
import com.mall.trade.repository.InvStockFlowRepository;
import com.mall.trade.repository.InvStockRepository;
import com.mall.trade.repository.NormalOrderRepository;
import com.mall.trade.repository.ProductSkuRepository;
import com.mall.trade.repository.StockAllocationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InventoryStockServiceTest {

    private static final long SKU_ID = 4001L;

    @Mock
    private ProductSkuRepository productSkuRepository;
    @Mock
    private InvStockRepository stockRepository;
    @Mock
    private InvStockFlowRepository flowRepository;
    @Mock
    private StockAllocationRepository allocationRepository;
    @Mock
    private NormalOrderRepository normalOrderRepository;

    private InventoryStockService service;

    @BeforeEach
    void setUp() {
        service = new InventoryStockService(productSkuRepository, stockRepository, flowRepository,
                allocationRepository, normalOrderRepository);
    }

    @Test
    void shouldSeedNewSku() {
        InvStock stock = new InvStock(SKU_ID, 10, 0);
        when(stockRepository.findForUpdate(SKU_ID)).thenReturn(Optional.empty());
        when(stockRepository.find(SKU_ID)).thenReturn(Optional.of(stock));

        InvStock result = service.seed(request(false));

        assertThat(result.availableStock()).isEqualTo(10);
        verify(productSkuRepository).upsert(SKU_ID, "sku", new BigDecimal("19.90"));
        verify(stockRepository).setStock(SKU_ID, 10);
    }

    @Test
    void shouldRejectResetWithoutExplicitFlag() {
        when(stockRepository.findForUpdate(SKU_ID)).thenReturn(Optional.of(new InvStock(SKU_ID, 5, 0)));

        assertThatThrownBy(() -> service.seed(request(false)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PARAM_ERROR));
        verifyNoInteractions(productSkuRepository, normalOrderRepository, allocationRepository);
        verify(stockRepository, never()).setStock(SKU_ID, 10);
    }

    @Test
    void shouldRejectResetWithActiveNormalOrder() {
        when(stockRepository.findForUpdate(SKU_ID)).thenReturn(Optional.of(new InvStock(SKU_ID, 5, 0)));
        when(normalOrderRepository.existsActiveBySku(SKU_ID)).thenReturn(true);

        assertThatThrownBy(() -> service.seed(request(true)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ORDER_STATUS_ILLEGAL));
        verify(stockRepository, never()).setStock(SKU_ID, 10);
    }

    @Test
    void shouldRejectResetWithUnrecycledSeckillAllocation() {
        when(stockRepository.findForUpdate(SKU_ID)).thenReturn(Optional.of(new InvStock(SKU_ID, 5, 0)));
        when(normalOrderRepository.existsActiveBySku(SKU_ID)).thenReturn(false);
        when(allocationRepository.existsUnrecycledBySku(SKU_ID)).thenReturn(true);

        assertThatThrownBy(() -> service.seed(request(true)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ORDER_STATUS_ILLEGAL));
        verify(stockRepository, never()).setStock(SKU_ID, 10);
    }

    @Test
    void shouldResetWhenExplicitlyAllowedAndNoInFlightBusiness() {
        InvStock stock = new InvStock(SKU_ID, 10, 0);
        when(stockRepository.findForUpdate(SKU_ID)).thenReturn(Optional.of(stock));
        when(stockRepository.find(SKU_ID)).thenReturn(Optional.of(stock));
        when(normalOrderRepository.existsActiveBySku(SKU_ID)).thenReturn(false);
        when(allocationRepository.existsUnrecycledBySku(SKU_ID)).thenReturn(false);

        service.seed(request(true));

        verify(stockRepository).findForUpdate(SKU_ID);
        verify(stockRepository).setStock(SKU_ID, 10);
    }

    private static InventorySeedRequest request(boolean allowReset) {
        return new InventorySeedRequest(SKU_ID, "sku", new BigDecimal("19.90"), 10, allowReset);
    }
}
