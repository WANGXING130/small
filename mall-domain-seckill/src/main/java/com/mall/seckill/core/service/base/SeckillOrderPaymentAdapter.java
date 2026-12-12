package com.mall.seckill.core.service.base;

import com.mall.payment.api.dto.PayableOrder;
import com.mall.payment.api.port.PayableOrderPort;
import com.mall.seckill.core.repository.SeckillOrderRepository;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * 秒杀订单的支付端口实现；支付域只依赖 {@link PayableOrderPort}，不直接访问 seckill.repository。
 */
@Service
public class SeckillOrderPaymentAdapter implements PayableOrderPort {

    private final SeckillOrderRepository orderRepository;

    public SeckillOrderPaymentAdapter(SeckillOrderRepository orderRepository) {
        this.orderRepository = orderRepository;
    }

    @Override
    public int bizType() {
        return BIZ_SECKILL;
    }

    @Override
    public Optional<PayableOrder> find(String orderNo) {
        return orderRepository.findByOrderNo(orderNo)
                .map(order -> new PayableOrder(BIZ_SECKILL, order.orderNo(), order.userId(),
                        order.payAmount(), order.status(), order.expireTime()));
    }

    @Override
    public boolean markPaid(String orderNo) {
        return orderRepository.markPaid(orderNo) > 0;
    }

    @Override
    public boolean markRefunded(String orderNo) {
        return orderRepository.markRefunded(orderNo) > 0;
    }
}
