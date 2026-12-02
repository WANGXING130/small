package com.mall.seckill.core.service;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.seckill.api.dto.ActivityCreateRequest;
import com.mall.seckill.api.dto.SkuItem;
import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.seckill.core.repository.SeckillActivityRepository;
import com.mall.seckill.core.repository.SeckillSkuRepository;
import com.mall.seckill.core.repository.SeckillStockRepository;
import com.mall.trade.service.InventoryStockService;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SeckillActivityAdminServiceTest {

    private static final long ACTIVITY_ID = 100L;

    @Mock
    private SeckillActivityRepository activityRepository;
    @Mock
    private SeckillSkuRepository skuRepository;
    @Mock
    private SeckillStockRepository stockRepository;
    @Mock
    private InventoryStockService inventoryStockService;

    private final SeckillProperties properties = new SeckillProperties();
    private SeckillActivityAdminService service;

    @BeforeEach
    void setUp() {
        service = new SeckillActivityAdminService(activityRepository, skuRepository, stockRepository,
                properties, inventoryStockService);
    }

    @Test
    void shouldAllocateInSkuIdOrder() {
        when(activityRepository.insert(anyString(), any(LocalDateTime.class), any(LocalDateTime.class),
                anyInt(), anyBoolean())).thenReturn(ACTIVITY_ID);
        LocalDateTime now = LocalDateTime.now();
        ActivityCreateRequest request = new ActivityCreateRequest("test",
                now.minusMinutes(1), now.plusHours(1),
                List.of(new SkuItem(5001L, new BigDecimal("9.90"), 5),
                        new SkuItem(4001L, new BigDecimal("9.90"), 5)));

        long activityId = service.create(request);

        assertThat(activityId).isEqualTo(ACTIVITY_ID);
        InOrder inOrder = inOrder(inventoryStockService);
        inOrder.verify(inventoryStockService).reserveForSeckill(ACTIVITY_ID, 4001L, 5);
        inOrder.verify(inventoryStockService).reserveForSeckill(ACTIVITY_ID, 5001L, 5);
    }

    @Test
    void shouldRejectNullSkuBeforeSorting() {
        LocalDateTime now = LocalDateTime.now();
        ActivityCreateRequest request = new ActivityCreateRequest("test",
                now.minusMinutes(1), now.plusHours(1),
                List.of(new SkuItem(null, new BigDecimal("9.90"), 5)));

        assertThatThrownBy(() -> service.create(request))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PARAM_ERROR));
    }
}
