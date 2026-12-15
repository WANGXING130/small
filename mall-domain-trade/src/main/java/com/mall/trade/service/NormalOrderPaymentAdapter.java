package com.mall.trade.service;

import com.mall.payment.api.dto.PayableOrder;
import com.mall.payment.api.port.PayableOrderPort;
import com.mall.trade.repository.NormalOrderRepository;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;

import java.util.Optional;

import lombok.RequiredArgsConstructor;
/**
 * 普通订单的支付端口实现；支付域只依赖 {@link PayableOrderPort}，不直接访问 trade.repository。
 */
@Service
@Order(Ordered.HIGHEST_PRECEDENCE)
@RequiredArgsConstructor
public class NormalOrderPaymentAdapter implements PayableOrderPort {

    private final NormalOrderRepository orderRepository;



    @Override
    public int bizType() {
        return BIZ_NORMAL;
    }

    @Override
    public Optional<PayableOrder> find(String orderNo) {
        return orderRepository.findByOrderNo(orderNo)
                .map(order -> new PayableOrder(BIZ_NORMAL, order.orderNo(), order.userId(),
                        order.payAmount(), order.status(), order.expireTime()));
    }

    @Override
    public boolean markPaid(String orderNo) {
        return orderRepository.markPaidByPayment(orderNo) > 0;
    }

    @Override
    public boolean markRefunded(String orderNo) {
        return orderRepository.markRefundedByPayment(orderNo) > 0;
    }
}
