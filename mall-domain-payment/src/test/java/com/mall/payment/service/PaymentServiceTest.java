package com.mall.payment.service;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.payment.api.dto.CreatePaymentRequest;
import com.mall.payment.api.dto.PaymentResponse;
import com.mall.payment.api.dto.RefundResponse;
import com.mall.payment.entity.PayOrder;
import com.mall.payment.entity.PayRefund;
import com.mall.payment.api.dto.PayableOrder;
import com.mall.payment.repository.PayOrderRepository;
import com.mall.payment.repository.PayRefundRepository;
import com.mall.seckill.core.service.refund.SeckillRefundStateService;
import com.mall.trade.service.RefundStockService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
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
    private PayRefundRepository payRefundRepository;
    @Mock
    private PaymentOrderGateway orderGateway;
    @Mock
    private PayNoGenerator payNoGenerator;
    @Mock
    private RefundNoGenerator refundNoGenerator;
    @Mock
    private RefundStockService refundStockService;
    @Mock
    private SeckillRefundStateService seckillRefundStateService;

    private PaymentService service;

    @BeforeEach
    void setUp() {
        service = new PaymentService(payOrderRepository, payRefundRepository, orderGateway,
                payNoGenerator, refundNoGenerator, refundStockService, seckillRefundStateService,
                TransactionOperations.withoutTransaction());
    }

    @Test
    void shouldCreatePayment() {
        when(orderGateway.find(ORDER_NO)).thenReturn(Optional.of(order(0, future())));
        when(payOrderRepository.findByBizOrder(1, ORDER_NO)).thenReturn(Optional.empty());
        when(payNoGenerator.next()).thenReturn(PAY_NO);

        PaymentResponse response = service.create(USER_ID, new CreatePaymentRequest(ORDER_NO));

        assertThat(response.payNo()).isEqualTo(PAY_NO);
        assertThat(response.status()).isEqualTo("PENDING");
        verify(payOrderRepository).insert(PAY_NO, 1, ORDER_NO, USER_ID, AMOUNT);
    }

    @Test
    void shouldReturnExistingPayment() {
        when(orderGateway.find(ORDER_NO)).thenReturn(Optional.of(order(0, future())));
        when(payOrderRepository.findByBizOrder(1, ORDER_NO)).thenReturn(Optional.of(pay(0)));

        PaymentResponse response = service.create(USER_ID, new CreatePaymentRequest(ORDER_NO));

        assertThat(response.payNo()).isEqualTo(PAY_NO);
        verify(payOrderRepository, never()).insert(anyString(), anyInt(), anyString(),
                anyLong(), any());
    }

    @Test
    void shouldRejectCreateWhenOrderClosedEvenIfPendingPaymentExists() {
        when(orderGateway.find(ORDER_NO)).thenReturn(Optional.of(order(2, future())));
        when(payOrderRepository.findByBizOrder(1, ORDER_NO)).thenReturn(Optional.of(pay(0)));

        assertThatThrownBy(() -> service.create(USER_ID, new CreatePaymentRequest(ORDER_NO)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ORDER_STATUS_ILLEGAL));
        verify(payOrderRepository, never()).insert(anyString(), anyInt(), anyString(),
                anyLong(), any());
    }

    @Test
    void shouldRejectExpiredOrder() {
        when(orderGateway.find(ORDER_NO))
                .thenReturn(Optional.of(order(0, LocalDateTime.now().minusMinutes(1))));

        assertThatThrownBy(() -> service.create(USER_ID, new CreatePaymentRequest(ORDER_NO)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ORDER_STATUS_ILLEGAL));
    }

    @Test
    void shouldPayPendingOrder() {
        when(payOrderRepository.findByPayNoForUpdate(PAY_NO)).thenReturn(Optional.of(pay(0)));
        when(payOrderRepository.findByPayNo(PAY_NO)).thenReturn(Optional.of(pay(1)));
        when(orderGateway.find(ORDER_NO)).thenReturn(Optional.of(order(0, future())));
        when(orderGateway.markPaid(1, ORDER_NO)).thenReturn(true);
        when(payOrderRepository.markPaid(PAY_NO)).thenReturn(1);

        PaymentResponse response = service.pay(USER_ID, PAY_NO);

        assertThat(response.status()).isEqualTo("PAID");
        verify(orderGateway).markPaid(1, ORDER_NO);
        verify(payOrderRepository).markPaid(PAY_NO);
    }

    @Test
    void shouldReturnPaidPaymentIdempotently() {
        when(payOrderRepository.findByPayNoForUpdate(PAY_NO)).thenReturn(Optional.of(pay(1)));

        PaymentResponse response = service.pay(USER_ID, PAY_NO);

        assertThat(response.status()).isEqualTo("PAID");
        verify(orderGateway, never()).markPaid(anyInt(), anyString());
    }

    @Test
    void shouldRejectPayWhenOrderClosed() {
        when(payOrderRepository.findByPayNoForUpdate(PAY_NO)).thenReturn(Optional.of(pay(0)));
        when(orderGateway.find(ORDER_NO)).thenReturn(Optional.of(order(2, future())));

        assertThatThrownBy(() -> service.pay(USER_ID, PAY_NO))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ORDER_STATUS_ILLEGAL));
        verify(payOrderRepository, never()).markPaid(anyString());
    }

    @Test
    void shouldRefundPaidPayment() {
        when(payOrderRepository.findByPayNoForUpdate(PAY_NO)).thenReturn(Optional.of(pay(1)));
        when(payRefundRepository.findByPayNo(PAY_NO)).thenReturn(Optional.empty());
        when(payOrderRepository.markRefunded(PAY_NO)).thenReturn(1);
        when(orderGateway.markRefunded(1, ORDER_NO)).thenReturn(true);
        when(refundNoGenerator.next()).thenReturn("R-1");

        RefundResponse response = service.refund(USER_ID, PAY_NO, "test");

        assertThat(response.refundNo()).isEqualTo("R-1");
        assertThat(response.status()).isEqualTo("SUCCESS");
        verify(refundStockService).restore(1, ORDER_NO);
        verify(seckillRefundStateService, never()).schedule(anyString(), anyString());
        verify(payRefundRepository).insert("R-1", PAY_NO, 1, ORDER_NO, USER_ID, AMOUNT, "test");
    }

    @Test
    void shouldScheduleRefundStateForSeckillOrder() {
        when(payOrderRepository.findByPayNoForUpdate(PAY_NO))
                .thenReturn(Optional.of(pay(1, PaymentOrderGateway.BIZ_SECKILL)));
        when(payRefundRepository.findByPayNo(PAY_NO)).thenReturn(Optional.empty());
        when(payOrderRepository.markRefunded(PAY_NO)).thenReturn(1);
        when(orderGateway.markRefunded(PaymentOrderGateway.BIZ_SECKILL, ORDER_NO)).thenReturn(true);
        when(refundNoGenerator.next()).thenReturn("R-1");

        RefundResponse response = service.refund(USER_ID, PAY_NO, "test");

        assertThat(response.refundNo()).isEqualTo("R-1");
        verify(refundStockService).restore(PaymentOrderGateway.BIZ_SECKILL, ORDER_NO);
        verify(seckillRefundStateService).schedule("R-1", ORDER_NO);
        verify(payRefundRepository).insert("R-1", PAY_NO, PaymentOrderGateway.BIZ_SECKILL,
                ORDER_NO, USER_ID, AMOUNT, "test");
    }

    @Test
    void shouldRollbackRefundWhenBusinessOrderCannotBeRefunded() {
        when(payOrderRepository.findByPayNoForUpdate(PAY_NO)).thenReturn(Optional.of(pay(1)));
        when(payRefundRepository.findByPayNo(PAY_NO)).thenReturn(Optional.empty());
        when(payOrderRepository.markRefunded(PAY_NO)).thenReturn(1);
        when(orderGateway.markRefunded(1, ORDER_NO)).thenReturn(false);

        assertThatThrownBy(() -> service.refund(USER_ID, PAY_NO, "test"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ORDER_STATUS_ILLEGAL));
        verify(refundStockService, never()).restore(anyInt(), anyString());
        verify(payRefundRepository, never()).insert(anyString(), anyString(), anyInt(), anyString(),
                anyLong(), any(), anyString());
        verify(seckillRefundStateService, never()).schedule(anyString(), anyString());
    }

    @Test
    void shouldReturnExistingRefundIdempotently() {
        when(payOrderRepository.findByPayNoForUpdate(PAY_NO)).thenReturn(Optional.of(pay(4)));
        when(payRefundRepository.findByPayNo(PAY_NO)).thenReturn(Optional.of(refund()));

        RefundResponse response = service.refund(USER_ID, PAY_NO, "again");

        assertThat(response.refundNo()).isEqualTo("R-1");
        verify(payOrderRepository, never()).markRefunded(anyString());
        verify(refundStockService, never()).restore(anyInt(), anyString());
    }

    @Test
    void shouldRejectRefundForUnpaidPayment() {
        when(payOrderRepository.findByPayNoForUpdate(PAY_NO)).thenReturn(Optional.of(pay(0)));
        when(payRefundRepository.findByPayNo(PAY_NO)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.refund(USER_ID, PAY_NO, "x"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PAYMENT_STATUS_ILLEGAL));
        verify(payOrderRepository, never()).markRefunded(anyString());
    }

    private static PayableOrder order(int status, LocalDateTime expireTime) {
        return new PayableOrder(1, ORDER_NO, USER_ID, AMOUNT, status, expireTime);
    }

    private static PayOrder pay(int status) {
        return pay(status, PaymentOrderGateway.BIZ_NORMAL);
    }

    private static PayOrder pay(int status, int bizType) {
        return new PayOrder(1L, PAY_NO, bizType, ORDER_NO, USER_ID, AMOUNT, status,
                status == 1 ? LocalDateTime.now() : null, LocalDateTime.now());
    }

    private static PayRefund refund() {
        return new PayRefund(1L, "R-1", PAY_NO, 1, ORDER_NO, USER_ID, AMOUNT, "test", 1,
                LocalDateTime.now());
    }

    private static LocalDateTime future() {
        return LocalDateTime.now().plusMinutes(15);
    }
}
