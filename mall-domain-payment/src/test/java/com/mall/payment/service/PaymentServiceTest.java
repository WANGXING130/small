package com.mall.payment.service;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.payment.api.dto.CreatePaymentRequest;
import com.mall.payment.api.dto.PayableOrder;
import com.mall.payment.api.dto.PaymentResponse;
import com.mall.payment.api.dto.RefundResponse;
import com.mall.payment.entity.PayOrder;
import com.mall.payment.entity.PayRefund;
import com.mall.payment.repository.PayOrderRepository;
import com.mall.payment.repository.PayRefundRepository;
import com.mall.trade.api.port.RefundStockPort;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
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
    private RefundStockPort refundStockPort;
    @Mock
    private PaymentOutboxWriter paymentOutboxWriter;

    private PaymentService service;

    @BeforeEach
    void setUp() {
        service = new PaymentService(payOrderRepository, payRefundRepository, orderGateway,
                payNoGenerator, refundNoGenerator, refundStockPort, paymentOutboxWriter,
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
        when(payOrderRepository.findByPayNo(PAY_NO))
                .thenReturn(Optional.of(pay(0)), Optional.of(pay(1)));
        when(payOrderRepository.findByPayNoForUpdate(PAY_NO)).thenReturn(Optional.of(pay(0)));
        when(orderGateway.find(1, ORDER_NO)).thenReturn(Optional.of(order(0, future())));
        when(orderGateway.markPaid(1, ORDER_NO)).thenReturn(true);
        when(payOrderRepository.markPaid(PAY_NO)).thenReturn(1);

        PaymentResponse response = service.pay(USER_ID, PAY_NO);

        assertThat(response.status()).isEqualTo("PAID");
        verify(orderGateway).markPaid(1, ORDER_NO);
        verify(payOrderRepository).markPaid(PAY_NO);
    }

    @Test
    void shouldReturnPaidPaymentIdempotently() {
        when(payOrderRepository.findByPayNo(PAY_NO)).thenReturn(Optional.of(pay(1)));

        PaymentResponse response = service.pay(USER_ID, PAY_NO);

        assertThat(response.status()).isEqualTo("PAID");
        verify(orderGateway, never()).markPaid(anyInt(), anyString());
    }

    @Test
    void shouldRejectPayWhenOrderClosed() {
        when(payOrderRepository.findByPayNo(PAY_NO)).thenReturn(Optional.of(pay(0)));
        when(payOrderRepository.findByPayNoForUpdate(PAY_NO)).thenReturn(Optional.of(pay(0)));
        when(orderGateway.find(1, ORDER_NO)).thenReturn(Optional.of(order(2, future())));

        assertThatThrownBy(() -> service.pay(USER_ID, PAY_NO))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ORDER_STATUS_ILLEGAL));
        verify(payOrderRepository, never()).markPaid(anyString());
    }

    @Test
    void shouldPaySeckillOrderRemotelyOutsideLocalTransactionAndConverge() {
        when(payOrderRepository.findByPayNo(PAY_NO))
                .thenReturn(Optional.of(pay(0, PaymentOrderGateway.BIZ_SECKILL)),
                        Optional.of(pay(1, PaymentOrderGateway.BIZ_SECKILL)));
        when(orderGateway.find(PaymentOrderGateway.BIZ_SECKILL, ORDER_NO))
                .thenReturn(Optional.of(order(PaymentOrderGateway.BIZ_SECKILL, 0, future())));
        when(orderGateway.markPaid(PaymentOrderGateway.BIZ_SECKILL, ORDER_NO)).thenReturn(true);
        when(payOrderRepository.findByPayNoForUpdate(PAY_NO))
                .thenReturn(Optional.of(pay(0, PaymentOrderGateway.BIZ_SECKILL)));
        when(payOrderRepository.markPaid(PAY_NO)).thenReturn(1);

        PaymentResponse response = service.pay(USER_ID, PAY_NO);

        assertThat(response.status()).isEqualTo("PAID");
        verify(orderGateway).markPaid(PaymentOrderGateway.BIZ_SECKILL, ORDER_NO);
        verify(payOrderRepository).markPaid(PAY_NO);
    }

    @Test
    void shouldConvergeSeckillPayWhenRemoteOrderAlreadyPaid() {
        when(payOrderRepository.findByPayNo(PAY_NO))
                .thenReturn(Optional.of(pay(0, PaymentOrderGateway.BIZ_SECKILL)),
                        Optional.of(pay(1, PaymentOrderGateway.BIZ_SECKILL)));
        when(orderGateway.find(PaymentOrderGateway.BIZ_SECKILL, ORDER_NO))
                .thenReturn(Optional.of(order(PaymentOrderGateway.BIZ_SECKILL, 1, future())));
        when(payOrderRepository.findByPayNoForUpdate(PAY_NO))
                .thenReturn(Optional.of(pay(0, PaymentOrderGateway.BIZ_SECKILL)));
        when(payOrderRepository.markPaid(PAY_NO)).thenReturn(1);

        PaymentResponse response = service.pay(USER_ID, PAY_NO);

        assertThat(response.status()).isEqualTo("PAID");
        verify(orderGateway, never()).markPaid(anyInt(), anyString());
        verify(payOrderRepository).markPaid(PAY_NO);
    }

    @Test
    void shouldRefundPaidPayment() {
        when(payOrderRepository.findByPayNo(PAY_NO)).thenReturn(Optional.of(pay(1)));
        when(payOrderRepository.findByPayNoForUpdate(PAY_NO)).thenReturn(Optional.of(pay(1)));
        when(payRefundRepository.findByPayNo(PAY_NO)).thenReturn(Optional.empty());
        when(payOrderRepository.markRefunded(PAY_NO)).thenReturn(1);
        when(orderGateway.markRefunded(1, ORDER_NO)).thenReturn(true);
        when(refundNoGenerator.next()).thenReturn("R-1");

        RefundResponse response = service.refund(USER_ID, PAY_NO, "test");

        assertThat(response.refundNo()).isEqualTo("R-1");
        assertThat(response.status()).isEqualTo("SUCCESS");
        verify(refundStockPort).restore(1, ORDER_NO);
        verify(payRefundRepository).insert("R-1", PAY_NO, 1, ORDER_NO, USER_ID, AMOUNT, "test");
        verifyNoInteractions(paymentOutboxWriter);
    }

    @Test
    void shouldCommitSeckillRefundAndDispatchCompensationOutbox() {
        when(payOrderRepository.findByPayNo(PAY_NO))
                .thenReturn(Optional.of(pay(1, PaymentOrderGateway.BIZ_SECKILL)));
        when(payRefundRepository.findByPayNo(PAY_NO)).thenReturn(Optional.empty());
        when(orderGateway.find(PaymentOrderGateway.BIZ_SECKILL, ORDER_NO))
                .thenReturn(Optional.of(order(PaymentOrderGateway.BIZ_SECKILL, 1, future())));
        when(orderGateway.markRefunded(PaymentOrderGateway.BIZ_SECKILL, ORDER_NO))
                .thenReturn(true);
        when(payOrderRepository.findByPayNoForUpdate(PAY_NO))
                .thenReturn(Optional.of(pay(1, PaymentOrderGateway.BIZ_SECKILL)));
        when(payOrderRepository.markRefunded(PAY_NO)).thenReturn(1);
        when(refundNoGenerator.next()).thenReturn("R-1");
        when(paymentOutboxWriter.appendRefundCompensation("R-1", PAY_NO,
                PaymentOrderGateway.BIZ_SECKILL, ORDER_NO)).thenReturn("evt-1");

        RefundResponse response = service.refund(USER_ID, PAY_NO, "test");

        assertThat(response.refundNo()).isEqualTo("R-1");
        verify(orderGateway).markRefunded(PaymentOrderGateway.BIZ_SECKILL, ORDER_NO);
        verify(payRefundRepository).insert("R-1", PAY_NO, PaymentOrderGateway.BIZ_SECKILL,
                ORDER_NO, USER_ID, AMOUNT, "test");
        verify(paymentOutboxWriter).appendRefundCompensation("R-1", PAY_NO,
                PaymentOrderGateway.BIZ_SECKILL, ORDER_NO);
        verify(refundStockPort, never()).restore(anyInt(), anyString());
        verify(refundStockPort, never()).restoreSeckillLine(anyString(), anyLong(), anyInt());
    }

    @Test
    void shouldConvergeSeckillRefundWhenRemoteOrderAlreadyRefunded() {
        when(payOrderRepository.findByPayNo(PAY_NO))
                .thenReturn(Optional.of(pay(1, PaymentOrderGateway.BIZ_SECKILL)));
        when(payRefundRepository.findByPayNo(PAY_NO)).thenReturn(Optional.empty());
        when(orderGateway.find(PaymentOrderGateway.BIZ_SECKILL, ORDER_NO))
                .thenReturn(Optional.of(order(PaymentOrderGateway.BIZ_SECKILL, 3, future())));
        when(payOrderRepository.findByPayNoForUpdate(PAY_NO))
                .thenReturn(Optional.of(pay(1, PaymentOrderGateway.BIZ_SECKILL)));
        when(payOrderRepository.markRefunded(PAY_NO)).thenReturn(1);
        when(refundNoGenerator.next()).thenReturn("R-1");
        when(paymentOutboxWriter.appendRefundCompensation("R-1", PAY_NO,
                PaymentOrderGateway.BIZ_SECKILL, ORDER_NO)).thenReturn("evt-1");

        RefundResponse response = service.refund(USER_ID, PAY_NO, "test");

        assertThat(response.status()).isEqualTo("SUCCESS");
        verify(orderGateway, never()).markRefunded(anyInt(), anyString());
        verify(paymentOutboxWriter).appendRefundCompensation("R-1", PAY_NO,
                PaymentOrderGateway.BIZ_SECKILL, ORDER_NO);
        verifyNoInteractions(refundStockPort);
    }

    @Test
    void shouldRejectSeckillRefundBeforeLocalTransactionWhenRemoteOrderNotPaid() {
        when(payOrderRepository.findByPayNo(PAY_NO))
                .thenReturn(Optional.of(pay(1, PaymentOrderGateway.BIZ_SECKILL)));
        when(payRefundRepository.findByPayNo(PAY_NO)).thenReturn(Optional.empty());
        when(orderGateway.find(PaymentOrderGateway.BIZ_SECKILL, ORDER_NO))
                .thenReturn(Optional.of(order(PaymentOrderGateway.BIZ_SECKILL, 0, future())));
        when(refundNoGenerator.next()).thenReturn("R-1");

        assertThatThrownBy(() -> service.refund(USER_ID, PAY_NO, "test"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ORDER_STATUS_ILLEGAL));
        verify(payOrderRepository, never()).markRefunded(anyString());
        verify(payRefundRepository, never()).insert(anyString(), anyString(), anyInt(), anyString(),
                anyLong(), any(), anyString());
        verifyNoInteractions(paymentOutboxWriter, refundStockPort);
    }

    @Test
    void shouldRollbackRefundWhenBusinessOrderCannotBeRefunded() {
        when(payOrderRepository.findByPayNo(PAY_NO)).thenReturn(Optional.of(pay(1)));
        when(payOrderRepository.findByPayNoForUpdate(PAY_NO)).thenReturn(Optional.of(pay(1)));
        when(payRefundRepository.findByPayNo(PAY_NO)).thenReturn(Optional.empty());
        when(payOrderRepository.markRefunded(PAY_NO)).thenReturn(1);
        when(orderGateway.markRefunded(1, ORDER_NO)).thenReturn(false);

        assertThatThrownBy(() -> service.refund(USER_ID, PAY_NO, "test"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ORDER_STATUS_ILLEGAL));
        verify(refundStockPort, never()).restore(anyInt(), anyString());
        verify(payRefundRepository, never()).insert(anyString(), anyString(), anyInt(), anyString(),
                anyLong(), any(), anyString());
        verifyNoInteractions(paymentOutboxWriter);
    }

    @Test
    void shouldReturnExistingRefundIdempotently() {
        when(payOrderRepository.findByPayNo(PAY_NO)).thenReturn(Optional.of(pay(4)));
        when(payOrderRepository.findByPayNoForUpdate(PAY_NO)).thenReturn(Optional.of(pay(4)));
        when(payRefundRepository.findByPayNo(PAY_NO)).thenReturn(Optional.of(refund()));

        RefundResponse response = service.refund(USER_ID, PAY_NO, "again");

        assertThat(response.refundNo()).isEqualTo("R-1");
        verify(payOrderRepository, never()).markRefunded(anyString());
        verify(refundStockPort, never()).restore(anyInt(), anyString());
        verifyNoInteractions(paymentOutboxWriter);
    }

    @Test
    void shouldRejectRefundForUnpaidPayment() {
        when(payOrderRepository.findByPayNo(PAY_NO)).thenReturn(Optional.of(pay(0)));
        when(payOrderRepository.findByPayNoForUpdate(PAY_NO)).thenReturn(Optional.of(pay(0)));
        when(payRefundRepository.findByPayNo(PAY_NO)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.refund(USER_ID, PAY_NO, "x"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PAYMENT_STATUS_ILLEGAL));
        verify(payOrderRepository, never()).markRefunded(anyString());
    }

    @Test
    void shouldRecoverSeckillRefundLocallyWhenRemoteOrderAlreadyRefunded() {
        when(payRefundRepository.findByPayNo(PAY_NO)).thenReturn(Optional.empty());
        when(payOrderRepository.findByPayNoForUpdate(PAY_NO))
                .thenReturn(Optional.of(pay(1, PaymentOrderGateway.BIZ_SECKILL)));
        when(payOrderRepository.markRefunded(PAY_NO)).thenReturn(1);
        when(refundNoGenerator.next()).thenReturn("R-REC");

        boolean recovered = service.recoverSeckillRefund(
                pay(1, PaymentOrderGateway.BIZ_SECKILL));

        assertThat(recovered).isTrue();
        verify(payRefundRepository).insert("R-REC", PAY_NO,
                PaymentOrderGateway.BIZ_SECKILL, ORDER_NO, USER_ID, AMOUNT,
                "REMOTE_ORDER_REFUNDED_RECOVERY");
        verify(paymentOutboxWriter).appendRefundCompensation("R-REC", PAY_NO,
                PaymentOrderGateway.BIZ_SECKILL, ORDER_NO);
    }

    private static PayableOrder order(int status, LocalDateTime expireTime) {
        return order(1, status, expireTime);
    }

    private static PayableOrder order(int bizType, int status, LocalDateTime expireTime) {
        return new PayableOrder(bizType, ORDER_NO, USER_ID, AMOUNT, status, expireTime);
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
