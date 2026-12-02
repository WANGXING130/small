package com.mall.payment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.payment.api.dto.CreatePaymentRequest;
import com.mall.payment.api.dto.PaymentResponse;
import com.mall.payment.channel.PaymentChannel;
import com.mall.payment.channel.PaymentIntent;
import com.mall.payment.entity.PayOrder;
import com.mall.payment.entity.PayableOrder;
import com.mall.payment.repository.PayOrderRepository;
import com.mall.seckill.core.properties.SeckillProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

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
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    private static final long USER_ID = 1L;
    private static final String ORDER_NO = "N-1";
    private static final String PAY_NO = "P-1";
    private static final BigDecimal AMOUNT = new BigDecimal("10.00");

    @Mock
    private PayOrderRepository payOrderRepository;
    @Mock
    private PaymentOrderGateway orderGateway;
    @Mock
    private PayNoGenerator payNoGenerator;
    @Mock
    private PaymentChannel channel;

    private final SeckillProperties properties = new SeckillProperties();
    private PaymentService service;

    @BeforeEach
    void setUp() {
        when(channel.name()).thenReturn("mock");
        service = new PaymentService(properties, payOrderRepository, orderGateway, payNoGenerator,
                new ObjectMapper(), List.of(channel));
        lenient().when(channel.create(PAY_NO, ORDER_NO, AMOUNT))
                .thenReturn(new PaymentIntent("mock://pay/" + PAY_NO, "MOCK-" + PAY_NO));
    }

    @Test
    void shouldCreatePayment() {
        when(orderGateway.find(ORDER_NO)).thenReturn(Optional.of(order(0, future())));
        when(payOrderRepository.findByBizOrder(1, ORDER_NO)).thenReturn(Optional.empty());
        when(payNoGenerator.next()).thenReturn(PAY_NO);

        PaymentResponse response = service.create(USER_ID, new CreatePaymentRequest(ORDER_NO));

        assertThat(response.payNo()).isEqualTo(PAY_NO);
        assertThat(response.status()).isEqualTo("PENDING");
        assertThat(response.payUrl()).isEqualTo("mock://pay/" + PAY_NO);
        verify(payOrderRepository).insert(PAY_NO, 1, ORDER_NO, USER_ID, AMOUNT, "mock");
    }

    @Test
    void shouldReturnExistingPendingPayment() {
        when(orderGateway.find(ORDER_NO)).thenReturn(Optional.of(order(0, future())));
        when(payOrderRepository.findByBizOrder(1, ORDER_NO)).thenReturn(Optional.of(pay(0)));

        PaymentResponse response = service.create(USER_ID, new CreatePaymentRequest(ORDER_NO));

        assertThat(response.payNo()).isEqualTo(PAY_NO);
        verify(payOrderRepository, never()).insert(anyString(), anyInt(), anyString(),
                anyLong(), any(), anyString());
    }

    @Test
    void shouldRejectExpiredOrder() {
        when(orderGateway.find(ORDER_NO)).thenReturn(Optional.of(order(0, LocalDateTime.now().minusMinutes(1))));

        assertThatThrownBy(() -> service.create(USER_ID, new CreatePaymentRequest(ORDER_NO)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ORDER_STATUS_ILLEGAL));
    }

    @Test
    void shouldRecoverFromConcurrentInsert() {
        when(orderGateway.find(ORDER_NO)).thenReturn(Optional.of(order(0, future())));
        when(payOrderRepository.findByBizOrder(1, ORDER_NO))
                .thenReturn(Optional.empty(), Optional.of(pay(0)));
        when(payNoGenerator.next()).thenReturn(PAY_NO);
        doThrow(new DuplicateKeyException("dup")).when(payOrderRepository)
                .insert(PAY_NO, 1, ORDER_NO, USER_ID, AMOUNT, "mock");

        PaymentResponse response = service.create(USER_ID, new CreatePaymentRequest(ORDER_NO));

        assertThat(response.payNo()).isEqualTo(PAY_NO);
    }

    @Test
    void shouldMarkOrderPaidOnCallback() {
        String body = callbackBody(PAY_NO, "T-1", AMOUNT, "SUCCESS", System.currentTimeMillis());
        when(payOrderRepository.findByPayNo(PAY_NO)).thenReturn(Optional.of(pay(0)));
        when(payOrderRepository.markPaid(PAY_NO, "T-1")).thenReturn(1);
        when(orderGateway.markPaid(1, ORDER_NO)).thenReturn(true);

        service.handleCallback("mock", body, "sig");

        verify(payOrderRepository).markPaid(PAY_NO, "T-1");
        verify(orderGateway).markPaid(1, ORDER_NO);
    }

    @Test
    void shouldIgnoreDuplicateCallback() {
        String body = callbackBody(PAY_NO, "T-1", AMOUNT, "SUCCESS", System.currentTimeMillis());
        when(payOrderRepository.findByPayNo(PAY_NO)).thenReturn(Optional.of(pay(1)));

        service.handleCallback("mock", body, "sig");

        verify(payOrderRepository, never()).markPaid(anyString(), anyString());
    }

    @Test
    void shouldRejectAmountMismatch() {
        String body = callbackBody(PAY_NO, "T-1", new BigDecimal("9.99"), "SUCCESS",
                System.currentTimeMillis());
        when(payOrderRepository.findByPayNo(PAY_NO)).thenReturn(Optional.of(pay(0)));

        assertThatThrownBy(() -> service.handleCallback("mock", body, "sig"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PAYMENT_AMOUNT_MISMATCH));
        verify(payOrderRepository, never()).markPaid(anyString(), anyString());
    }

    @Test
    void shouldRejectStaleCallbackTimestamp() {
        String body = callbackBody(PAY_NO, "T-1", AMOUNT, "SUCCESS",
                System.currentTimeMillis() - 3600_000L);

        assertThatThrownBy(() -> service.handleCallback("mock", body, "sig"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SIGN_INVALID));
    }

    @Test
    void shouldKeepPaymentPaidWhenOrderClosed() {
        String body = callbackBody(PAY_NO, "T-1", AMOUNT, "SUCCESS", System.currentTimeMillis());
        when(payOrderRepository.findByPayNo(PAY_NO)).thenReturn(Optional.of(pay(0)));
        when(payOrderRepository.markPaid(PAY_NO, "T-1")).thenReturn(1);
        when(orderGateway.markPaid(1, ORDER_NO)).thenReturn(false);

        service.handleCallback("mock", body, "sig");

        verify(payOrderRepository).markPaid(PAY_NO, "T-1");
    }

    private static PayableOrder order(int status, LocalDateTime expireTime) {
        return new PayableOrder(1, ORDER_NO, USER_ID, AMOUNT, status, expireTime);
    }

    private static PayOrder pay(int status) {
        return new PayOrder(1L, PAY_NO, 1, ORDER_NO, USER_ID, AMOUNT, "mock", status,
                status == 1 ? "MOCK-" + PAY_NO : null, null, LocalDateTime.now());
    }

    private static LocalDateTime future() {
        return LocalDateTime.now().plusMinutes(15);
    }

    private static String callbackBody(String payNo, String txnNo, BigDecimal amount,
                                       String status, long timestamp) {
        return "{\"payNo\":\"" + payNo + "\",\"channelTxnNo\":\"" + txnNo + "\","
                + "\"amount\":" + amount.toPlainString() + ",\"status\":\"" + status + "\","
                + "\"timestamp\":" + timestamp + "}";
    }
}
