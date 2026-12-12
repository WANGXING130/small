package com.mall.trade.controller;

import com.mall.common.api.Result;
import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.trade.api.dto.CreateNormalOrderRequest;
import com.mall.trade.api.dto.NormalOrderItemRequest;
import com.mall.trade.api.dto.NormalOrderItemResponse;
import com.mall.trade.api.dto.NormalOrderResponse;
import com.mall.trade.exception.DuplicateClientRequestException;
import com.mall.trade.service.NormalOrderService;
import com.mall.seckill.service.auth.AuthUser;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NormalOrderControllerTest {

    private static final long USER_ID = 1L;
    private static final long SKU_ID = 4001L;
    private static final String CLIENT_REQUEST_ID = "req-1";
    private static final AuthUser USER = new AuthUser(USER_ID, "demo", "USER");

    @Mock
    private NormalOrderService orderService;

    private final CreateNormalOrderRequest request = new CreateNormalOrderRequest(
            CLIENT_REQUEST_ID, List.of(new NormalOrderItemRequest(SKU_ID, 1)));

    private NormalOrderController controller;

    @BeforeEach
    void setUp() {
        controller = new NormalOrderController(orderService);
    }

    @Test
    void shouldReturnWinnerOrderWhenDuplicateKeyRecovered() {
        NormalOrderResponse winner = response();
        when(orderService.create(USER_ID, request))
                .thenThrow(new DuplicateClientRequestException(USER_ID, CLIENT_REQUEST_ID));
        when(orderService.findByIdempotencyKey(USER_ID, CLIENT_REQUEST_ID, request.items()))
                .thenReturn(Optional.of(winner));

        Result<NormalOrderResponse> result = controller.create(USER, request);

        assertThat(result.code()).isZero();
        assertThat(result.data()).isEqualTo(winner);
        verify(orderService).findByIdempotencyKey(USER_ID, CLIENT_REQUEST_ID, request.items());
    }

    @Test
    void shouldReturnBusyWhenWinnerNotFound() {
        when(orderService.create(USER_ID, request))
                .thenThrow(new DuplicateClientRequestException(USER_ID, CLIENT_REQUEST_ID));
        when(orderService.findByIdempotencyKey(USER_ID, CLIENT_REQUEST_ID, request.items()))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.create(USER, request))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SYSTEM_BUSY));
    }

    private static NormalOrderResponse response() {
        return new NormalOrderResponse("N-1", "PENDING_PAYMENT",
                new BigDecimal("19.90"), new BigDecimal("19.90"),
                LocalDateTime.now().plusMinutes(15),
                List.of(new NormalOrderItemResponse(SKU_ID, 1, new BigDecimal("19.90"))));
    }
}
