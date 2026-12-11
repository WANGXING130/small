package com.mall.trade.service;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.trade.entity.ProductSku;
import com.mall.trade.repository.ProductSkuRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProductSkuServiceTest {

    private static final long SKU_ID = 4001L;

    @Mock
    private ProductSkuRepository productSkuRepository;

    private ProductSkuService service;

    @BeforeEach
    void setUp() {
        service = new ProductSkuService(productSkuRepository);
    }

    @Test
    void shouldAcceptOnSaleSku() {
        when(productSkuRepository.findById(SKU_ID))
                .thenReturn(Optional.of(new ProductSku(SKU_ID, "sku", new BigDecimal("10.00"), 1)));

        assertThatCode(() -> service.requireOnSale(SKU_ID)).doesNotThrowAnyException();
    }

    @Test
    void shouldRejectMissingSku() {
        when(productSkuRepository.findById(SKU_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.requireOnSale(SKU_ID))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SKU_NOT_FOUND));
    }

    @Test
    void shouldRejectOffShelfSku() {
        when(productSkuRepository.findById(SKU_ID))
                .thenReturn(Optional.of(new ProductSku(SKU_ID, "sku", new BigDecimal("10.00"), 0)));

        assertThatThrownBy(() -> service.requireOnSale(SKU_ID))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SKU_NOT_FOUND));
    }
}
