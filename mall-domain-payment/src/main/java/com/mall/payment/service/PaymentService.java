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
import com.mall.seckill.api.enums.OrderStatus;
import com.mall.trade.api.port.RefundStockPort;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

import java.time.LocalDateTime;
import java.util.Optional;

import lombok.RequiredArgsConstructor;

/**
 * 同步 mock 支付/退款：
 * - 支付 = 订单状态 CAS + 支付记录 CAS，无渠道回调；
 * - 退款 = 支付记录/退款记录本地事务 + payment_outbox_event，事务后补偿库存回补与秒杀终态任务；
 * - 秒杀远程订单调用不在本地事务内执行；远程成功但本地提交失败时，重试按订单已支付/已退款收敛。
 */
@Service
@RequiredArgsConstructor
public class PaymentService {

    private static final int STATUS_PENDING = 0;
    private static final int STATUS_PAID = 1;
    private static final int STATUS_REFUNDED = 4;

    private final PayOrderRepository payOrderRepository;
    private final PayRefundRepository payRefundRepository;
    private final PaymentOrderGateway orderGateway;
    private final PayNoGenerator payNoGenerator;
    private final RefundNoGenerator refundNoGenerator;
    private final RefundStockPort refundStockPort;
    private final PaymentOutboxWriter paymentOutboxWriter;
    private final TransactionOperations transactionOperations;

    public PaymentResponse create(long userId, CreatePaymentRequest request) {
        // 支付单号与订单查询放在本地事务外，避免持有本地连接/锁等待远程读取
        String payNo = payNoGenerator.next();
        PayableOrder order = orderGateway.find(request.orderNo())
                .orElseThrow(() -> new BizException(ErrorCode.ORDER_NOT_FOUND));
        if (order.userId() != userId) {
            throw new BizException(ErrorCode.ORDER_NOT_FOUND);
        }
        return transactionOperations.execute(status ->
                createInTransaction(userId, request, payNo, order));
    }

    private PaymentResponse createInTransaction(long userId, CreatePaymentRequest request,
                                                String payNo, PayableOrder order) {
        Optional<PayOrder> existing = payOrderRepository.findByBizOrder(
                order.bizType(), order.orderNo());
        if (existing.isPresent()) {
            PayOrder pay = existing.get();
            if (pay.userId() != userId || pay.amount().compareTo(order.amount()) != 0) {
                throw new BizException(ErrorCode.PAYMENT_AMOUNT_MISMATCH);
            }
            if (pay.status() == STATUS_REFUNDED) {
                throw new BizException(ErrorCode.PAYMENT_STATUS_ILLEGAL, "订单已退款");
            }
            // 订单被关单/退款后，不能继续返回之前的待支付单
            if (order.status() == OrderStatus.PAID.getCode()) {
                return toResponse(pay);
            }
            if (order.status() != OrderStatus.PENDING_PAYMENT.getCode()) {
                throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL, "订单不是待支付状态");
            }
            if (!order.expireTime().isAfter(LocalDateTime.now())) {
                throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL, "订单已超时");
            }
            return toResponse(pay);
        }
        if (order.status() == OrderStatus.PAID.getCode()) {
            throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL, "订单已支付");
        }
        if (order.status() != OrderStatus.PENDING_PAYMENT.getCode()) {
            throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL, "订单不是待支付状态");
        }
        if (!order.expireTime().isAfter(LocalDateTime.now())) {
            throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL, "订单已超时");
        }

        try {
            payOrderRepository.insert(payNo, order.bizType(), order.orderNo(), userId, order.amount());
        } catch (DuplicateKeyException e) {
            PayOrder winner = payOrderRepository.findByBizOrder(order.bizType(), order.orderNo())
                    .orElseThrow(() -> new BizException(ErrorCode.SYSTEM_BUSY));
            return toResponse(winner);
        }
        PayOrder pay = new PayOrder(0L, payNo, order.bizType(), order.orderNo(), userId,
                order.amount(), STATUS_PENDING, null, null);
        return toResponse(pay);
    }

    /**
     * 支付：本地支付单状态与业务订单状态分属不同库时，不在本地事务内发起远程调用。
     * 秒杀订单先事务外校验并 CAS 业务订单，再本地短事务标记支付单；失败重试按订单状态收敛。
     */
    public PaymentResponse pay(long userId, String payNo) {
        PayOrder snapshot = payOrderRepository.findByPayNo(payNo)
                .filter(value -> value.userId() == userId)
                .orElseThrow(() -> new BizException(ErrorCode.PAYMENT_NOT_FOUND));
        if (snapshot.status() == STATUS_PAID) {
            return toResponse(snapshot);
        }
        if (snapshot.status() != STATUS_PENDING) {
            throw new BizException(ErrorCode.PAYMENT_STATUS_ILLEGAL, "支付单已关闭或已退款");
        }
        if (snapshot.bizType() == PaymentOrderGateway.BIZ_SECKILL) {
            return paySeckill(userId, payNo, snapshot);
        }
        return transactionOperations.execute(status -> payLocalInTransaction(userId, payNo));
    }

    private PaymentResponse payLocalInTransaction(long userId, String payNo) {
        // 与退款统一按 pay row -> order row 的加锁顺序，避免 pay/refund 互相死锁
        PayOrder pay = payOrderRepository.findByPayNoForUpdate(payNo)
                .filter(value -> value.userId() == userId)
                .orElseThrow(() -> new BizException(ErrorCode.PAYMENT_NOT_FOUND));
        if (pay.status() == STATUS_PAID) {
            return toResponse(pay);
        }
        if (pay.status() != STATUS_PENDING) {
            throw new BizException(ErrorCode.PAYMENT_STATUS_ILLEGAL, "支付单已关闭或已退款");
        }

        PayableOrder order = orderGateway.find(pay.bizType(), pay.orderNo())
                .orElseThrow(() -> new BizException(ErrorCode.ORDER_NOT_FOUND));
        if (order.status() == OrderStatus.PAID.getCode()) {
            // 订单已由其他路径支付，补写支付记录
            payOrderRepository.markPaid(payNo);
            return toResponse(reload(payNo));
        }
        if (order.status() != OrderStatus.PENDING_PAYMENT.getCode()) {
            throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL, "订单不可支付");
        }
        if (!order.expireTime().isAfter(LocalDateTime.now())) {
            throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL, "订单已超时");
        }
        if (!orderGateway.markPaid(pay.bizType(), pay.orderNo())) {
            throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL, "订单状态已变化");
        }
        if (payOrderRepository.markPaid(payNo) == 0) {
            // 支付记录状态被并发修改，抛异常让订单 CAS 回滚
            throw new BizException(ErrorCode.PAYMENT_STATUS_ILLEGAL);
        }
        return toResponse(reload(payNo));
    }

    private PaymentResponse paySeckill(long userId, String payNo, PayOrder snapshot) {
        PayableOrder order = orderGateway.find(PaymentOrderGateway.BIZ_SECKILL, snapshot.orderNo())
                .orElseThrow(() -> new BizException(ErrorCode.ORDER_NOT_FOUND));
        if (order.status() != OrderStatus.PAID.getCode()) {
            if (order.status() != OrderStatus.PENDING_PAYMENT.getCode()) {
                throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL, "订单不可支付");
            }
            if (order.expireTime() == null || !order.expireTime().isAfter(LocalDateTime.now())) {
                throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL, "订单已超时");
            }
            if (!orderGateway.markPaid(PaymentOrderGateway.BIZ_SECKILL, order.orderNo())) {
                PayableOrder latest = orderGateway.find(
                                PaymentOrderGateway.BIZ_SECKILL, order.orderNo())
                        .orElseThrow(() -> new BizException(ErrorCode.ORDER_NOT_FOUND));
                if (latest.status() != OrderStatus.PAID.getCode()) {
                    throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL, "订单状态已变化");
                }
            }
        }
        return transactionOperations.execute(status ->
                markPayPaidInTransaction(userId, payNo));
    }

    private PaymentResponse markPayPaidInTransaction(long userId, String payNo) {
        PayOrder pay = payOrderRepository.findByPayNoForUpdate(payNo)
                .filter(value -> value.userId() == userId)
                .orElseThrow(() -> new BizException(ErrorCode.PAYMENT_NOT_FOUND));
        if (pay.status() == STATUS_PAID) {
            return toResponse(pay);
        }
        if (pay.status() != STATUS_PENDING) {
            throw new BizException(ErrorCode.PAYMENT_STATUS_ILLEGAL, "支付单已关闭或已退款");
        }
        if (payOrderRepository.markPaid(payNo) == 0) {
            throw new BizException(ErrorCode.PAYMENT_STATUS_ILLEGAL);
        }
        return toResponse(reload(payNo));
    }

    /**
     * 同步 mock 退款。
     * 普通订单全部在本地事务内完成；秒杀订单先在事务外校验/标记远程订单，
     * 再本地事务写支付单/退款单/outbox，事务提交后补偿库存回补与秒杀终态任务。
     */
    public RefundResponse refund(long userId, String payNo, String reason) {
        // 退款单号在事务外生成，避免持有支付行锁时等待 Redis INCR
        String refundNo = refundNoGenerator.next();
        PayOrder snapshot = payOrderRepository.findByPayNo(payNo)
                .filter(value -> value.userId() == userId)
                .orElseThrow(() -> new BizException(ErrorCode.PAYMENT_NOT_FOUND));
        if (snapshot.bizType() != PaymentOrderGateway.BIZ_SECKILL) {
            return transactionOperations.execute(status ->
                    refundInTransaction(userId, payNo, reason, refundNo));
        }
        return refundSeckill(userId, payNo, reason, refundNo, snapshot);
    }

    private RefundResponse refundSeckill(long userId, String payNo, String reason,
                                         String refundNo, PayOrder snapshot) {
        Optional<PayRefund> existing = payRefundRepository.findByPayNo(payNo);
        if (existing.isPresent()) {
            return toRefundResponse(existing.get());
        }
        if (snapshot.status() != STATUS_PAID) {
            throw new BizException(ErrorCode.PAYMENT_STATUS_ILLEGAL, "只有已支付的支付单可以退款");
        }

        PayableOrder order = orderGateway.find(PaymentOrderGateway.BIZ_SECKILL, snapshot.orderNo())
                .orElseThrow(() -> new BizException(ErrorCode.ORDER_NOT_FOUND));
        if (order.status() == OrderStatus.PAID.getCode()) {
            if (!orderGateway.markRefunded(PaymentOrderGateway.BIZ_SECKILL, order.orderNo())) {
                PayableOrder latest = orderGateway.find(
                                PaymentOrderGateway.BIZ_SECKILL, order.orderNo())
                        .orElseThrow(() -> new BizException(ErrorCode.ORDER_NOT_FOUND));
                if (latest.status() != OrderStatus.REFUNDED.getCode()) {
                    throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL, "业务订单状态已变化，退款失败");
                }
            }
        } else if (order.status() != OrderStatus.REFUNDED.getCode()) {
            throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL, "业务订单状态已变化，退款失败");
        }

        RefundResponse response = transactionOperations.execute(status ->
                refundSeckillInTransaction(userId, payNo, reason, refundNo));
        if (response == null) {
            throw new BizException(ErrorCode.SYSTEM_BUSY);
        }
        // 补偿动作由 payment_outbox_event + Job relay 在事务外异步执行，避免拉长退款响应
        return response;
    }

    /**
     * 后台收敛：远端订单已退款但本地支付单仍未退款时，补写本地退款记录与 outbox。
     * 由 PaymentReconcileService 调用；幂等由支付行锁 + 唯一退款记录 + outbox 补偿动作幂等保证。
     *
     * @return true 表示本次已完成本地收敛
     */
    public boolean recoverSeckillRefund(PayOrder pay) {
        if (pay == null || pay.bizType() != PaymentOrderGateway.BIZ_SECKILL) {
            return false;
        }
        if (payRefundRepository.findByPayNo(pay.payNo()).isPresent()) {
            return false;
        }
        String refundNo = refundNoGenerator.next();
        Boolean recovered = transactionOperations.execute(status -> {
            PayOrder locked = payOrderRepository.findByPayNoForUpdate(pay.payNo()).orElse(null);
            if (locked == null || locked.status() != STATUS_PAID) {
                return false;
            }
            if (payRefundRepository.findByPayNo(locked.payNo()).isPresent()) {
                return false;
            }
            if (payOrderRepository.markRefunded(locked.payNo()) == 0) {
                return false;
            }
            payRefundRepository.insert(refundNo, locked.payNo(), locked.bizType(),
                    locked.orderNo(), locked.userId(), locked.amount(),
                    "REMOTE_ORDER_REFUNDED_RECOVERY");
            paymentOutboxWriter.appendRefundCompensation(refundNo, locked.payNo(),
                    locked.bizType(), locked.orderNo());
            return true;
        });
        return Boolean.TRUE.equals(recovered);
    }

    private RefundResponse refundSeckillInTransaction(long userId, String payNo, String reason,
                                                      String refundNo) {
        PayOrder pay = payOrderRepository.findByPayNoForUpdate(payNo)
                .filter(value -> value.userId() == userId)
                .orElseThrow(() -> new BizException(ErrorCode.PAYMENT_NOT_FOUND));
        Optional<PayRefund> existing = payRefundRepository.findByPayNo(payNo);
        if (existing.isPresent()) {
            return toRefundResponse(existing.get());
        }
        if (pay.status() != STATUS_PAID) {
            throw new BizException(ErrorCode.PAYMENT_STATUS_ILLEGAL, "只有已支付的支付单可以退款");
        }
        if (payOrderRepository.markRefunded(payNo) == 0) {
            PayOrder latest = reload(payNo);
            if (latest.status() == STATUS_REFUNDED) {
                PayRefund refund = payRefundRepository.findByPayNo(payNo)
                        .orElseThrow(() -> new BizException(ErrorCode.PAYMENT_STATUS_ILLEGAL));
                return toRefundResponse(refund);
            }
            throw new BizException(ErrorCode.PAYMENT_STATUS_ILLEGAL);
        }
        payRefundRepository.insert(refundNo, payNo, pay.bizType(), pay.orderNo(), pay.userId(),
                pay.amount(), reason);
        paymentOutboxWriter.appendRefundCompensation(
                refundNo, payNo, pay.bizType(), pay.orderNo());
        return new RefundResponse(refundNo, payNo, pay.orderNo(), pay.amount(), "SUCCESS");
    }

    private RefundResponse refundInTransaction(long userId, String payNo, String reason,
                                               String refundNo) {
        PayOrder pay = payOrderRepository.findByPayNoForUpdate(payNo)
                .filter(value -> value.userId() == userId)
                .orElseThrow(() -> new BizException(ErrorCode.PAYMENT_NOT_FOUND));

        Optional<PayRefund> existing = payRefundRepository.findByPayNo(payNo);
        if (existing.isPresent()) {
            return toRefundResponse(existing.get());
        }
        if (pay.status() != STATUS_PAID) {
            throw new BizException(ErrorCode.PAYMENT_STATUS_ILLEGAL, "只有已支付的支付单可以退款");
        }

        if (payOrderRepository.markRefunded(payNo) == 0) {
            PayOrder latest = reload(payNo);
            if (latest.status() == STATUS_REFUNDED) {
                return payRefundRepository.findByPayNo(payNo)
                        .map(PaymentService::toRefundResponse)
                        .orElseThrow(() -> new BizException(ErrorCode.PAYMENT_STATUS_ILLEGAL));
            }
            throw new BizException(ErrorCode.PAYMENT_STATUS_ILLEGAL);
        }
        if (!orderGateway.markRefunded(pay.bizType(), pay.orderNo())) {
            // 业务订单已不是已支付状态：整笔退款回滚，避免支付单退款/退款记录与业务订单不一致
            throw new BizException(ErrorCode.ORDER_STATUS_ILLEGAL, "业务订单状态已变化，退款失败");
        }
        // 已支付退款只回补普通库存，不把商品放回秒杀池；失败会连同退款一起回滚
        refundStockPort.restore(pay.bizType(), pay.orderNo());
        payRefundRepository.insert(refundNo, payNo, pay.bizType(), pay.orderNo(), pay.userId(),
                pay.amount(), reason);
        return new RefundResponse(refundNo, payNo, pay.orderNo(), pay.amount(), "SUCCESS");
    }

    public PaymentResponse query(long userId, String payNo) {
        PayOrder pay = payOrderRepository.findByPayNo(payNo)
                .filter(value -> value.userId() == userId)
                .orElseThrow(() -> new BizException(ErrorCode.PAYMENT_NOT_FOUND));
        return toResponse(pay);
    }

    private PayOrder reload(String payNo) {
        return payOrderRepository.findByPayNo(payNo)
                .orElseThrow(() -> new BizException(ErrorCode.PAYMENT_NOT_FOUND));
    }

    private static PaymentResponse toResponse(PayOrder pay) {
        return new PaymentResponse(pay.payNo(), pay.orderNo(), pay.bizType(), pay.amount(),
                statusName(pay.status()));
    }

    private static RefundResponse toRefundResponse(PayRefund refund) {
        return new RefundResponse(refund.refundNo(), refund.payNo(), refund.orderNo(),
                refund.amount(), "SUCCESS");
    }

    private static String statusName(int status) {
        return switch (status) {
            case 1 -> "PAID";
            case 2 -> "CLOSED";
            case 3 -> "FAILED";
            case 4 -> "REFUNDED";
            default -> "PENDING";
        };
    }
}
