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
import com.mall.seckill.api.enums.OrderStatus;
import com.mall.seckill.core.service.refund.SeckillRefundStateService;
import com.mall.trade.service.RefundStockService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 同步 mock 支付/退款：
 * - 支付 = 订单状态 CAS + 支付记录 CAS，无渠道回调；
 * - 退款 = 支付记录 CAS + 订单状态 CAS + 一条退款记录，无 outbox/重试。
 */
@Service
public class PaymentService {

    private static final int STATUS_PENDING = 0;
    private static final int STATUS_PAID = 1;
    private static final int STATUS_REFUNDED = 4;

    private final PayOrderRepository payOrderRepository;
    private final PayRefundRepository payRefundRepository;
    private final PaymentOrderGateway orderGateway;
    private final PayNoGenerator payNoGenerator;
    private final RefundNoGenerator refundNoGenerator;
    private final RefundStockService refundStockService;
    private final SeckillRefundStateService seckillRefundStateService;
    private final TransactionOperations transactionOperations;

    public PaymentService(PayOrderRepository payOrderRepository,
                          PayRefundRepository payRefundRepository,
                          PaymentOrderGateway orderGateway,
                          PayNoGenerator payNoGenerator,
                          RefundNoGenerator refundNoGenerator,
                          RefundStockService refundStockService,
                          SeckillRefundStateService seckillRefundStateService,
                          TransactionOperations transactionOperations) {
        this.payOrderRepository = payOrderRepository;
        this.payRefundRepository = payRefundRepository;
        this.orderGateway = orderGateway;
        this.payNoGenerator = payNoGenerator;
        this.refundNoGenerator = refundNoGenerator;
        this.refundStockService = refundStockService;
        this.seckillRefundStateService = seckillRefundStateService;
        this.transactionOperations = transactionOperations;
    }

    public PaymentResponse create(long userId, CreatePaymentRequest request) {
        // 支付单号在事务外生成，避免持有支付/订单行锁时等待 Redis INCR
        String payNo = payNoGenerator.next();
        return transactionOperations.execute(status -> createInTransaction(userId, request, payNo));
    }

    private PaymentResponse createInTransaction(long userId, CreatePaymentRequest request,
                                                String payNo) {
        PayableOrder order = orderGateway.find(request.orderNo())
                .orElseThrow(() -> new BizException(ErrorCode.ORDER_NOT_FOUND));
        if (order.userId() != userId) {
            throw new BizException(ErrorCode.ORDER_NOT_FOUND);
        }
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
     * 同步 mock 支付：先 CAS 订单 0→1，再 CAS 支付记录 0→1；任一步失败整体回滚。
     */
    @Transactional
    public PaymentResponse pay(long userId, String payNo) {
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

        PayableOrder order = orderGateway.find(pay.orderNo())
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

    /**
     * 同步 mock 退款：支付记录 1→4、订单 1→3、写退款记录；重复退款幂等。
     */
    public RefundResponse refund(long userId, String payNo, String reason) {
        // 退款单号在事务外生成，避免持有支付行锁时等待 Redis INCR
        String refundNo = refundNoGenerator.next();
        return transactionOperations.execute(status ->
                refundInTransaction(userId, payNo, reason, refundNo));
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
        refundStockService.restore(pay.bizType(), pay.orderNo());

        if (pay.bizType() == PaymentOrderGateway.BIZ_SECKILL) {
            // 秒杀退款：只回补普通库存，Redis state 在事务提交后改成 REFUNDED
            seckillRefundStateService.schedule(refundNo, pay.orderNo());
            payRefundRepository.insert(refundNo, payNo, pay.bizType(), pay.orderNo(), pay.userId(),
                    pay.amount(), reason);
            return new RefundResponse(refundNo, payNo, pay.orderNo(), pay.amount(), "SUCCESS");
        }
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
