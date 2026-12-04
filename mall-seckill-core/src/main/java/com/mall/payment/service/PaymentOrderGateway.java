package com.mall.payment.service;

import com.mall.payment.entity.PayableOrder;
import com.mall.seckill.core.repository.SeckillOrderRepository;
import com.mall.trade.repository.NormalOrderRepository;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 统一普通订单与秒杀订单的支付视图。
 */
@Component
public class PaymentOrderGateway {

    public static final int BIZ_NORMAL = 1;
    public static final int BIZ_SECKILL = 2;

    private final NormalOrderRepository normalOrderRepository;
    private final SeckillOrderRepository seckillOrderRepository;

    public PaymentOrderGateway(NormalOrderRepository normalOrderRepository,
                               SeckillOrderRepository seckillOrderRepository) {
        this.normalOrderRepository = normalOrderRepository;
        this.seckillOrderRepository = seckillOrderRepository;
    }

    public Optional<PayableOrder> find(String orderNo) {
        Optional<PayableOrder> normal = normalOrderRepository.findByOrderNo(orderNo)
                .map(order -> new PayableOrder(BIZ_NORMAL, order.orderNo(), order.userId(),
                        order.payAmount(), order.status(), order.expireTime()));
        if (normal.isPresent()) {
            return normal;
        }
        return seckillOrderRepository.findByOrderNo(orderNo)
                .map(order -> new PayableOrder(BIZ_SECKILL, order.orderNo(), order.userId(),
                        order.payAmount(), order.status(), order.expireTime()));
    }

    public boolean markPaid(int bizType, String orderNo) {
        if (bizType == BIZ_NORMAL) {
            return normalOrderRepository.markPaidByPayment(orderNo) > 0;
        }
        return seckillOrderRepository.markPaid(orderNo) > 0;
    }

    public boolean markRefunded(int bizType, String orderNo) {
        if (bizType == BIZ_NORMAL) {
            return normalOrderRepository.markRefundedByPayment(orderNo) > 0;
        }
        return seckillOrderRepository.markRefunded(orderNo) > 0;
    }
}
