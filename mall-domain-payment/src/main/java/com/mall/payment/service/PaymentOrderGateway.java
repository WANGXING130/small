package com.mall.payment.service;

import com.mall.payment.api.dto.PayableOrder;
import com.mall.payment.api.port.PayableOrderPort;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 统一普通订单与秒杀订单的支付视图。
 * 只依赖各域实现的 {@link PayableOrderPort}，不再直接访问其他域的 repository。
 */
@Component
public class PaymentOrderGateway {

    public static final int BIZ_NORMAL = PayableOrderPort.BIZ_NORMAL;
    public static final int BIZ_SECKILL = PayableOrderPort.BIZ_SECKILL;

    private final List<PayableOrderPort> ports;
    private final Map<Integer, PayableOrderPort> portByBizType = new HashMap<>();

    public PaymentOrderGateway(List<PayableOrderPort> ports) {
        this.ports = ports;
        for (PayableOrderPort port : ports) {
            portByBizType.put(port.bizType(), port);
        }
    }

    public Optional<PayableOrder> find(String orderNo) {
        int knownBizType = inferBizType(orderNo);
        if (knownBizType > 0) {
            PayableOrderPort port = portByBizType.get(knownBizType);
            return port == null ? Optional.empty() : port.find(orderNo);
        }
        for (PayableOrderPort port : ports) {
            Optional<PayableOrder> order = port.find(orderNo);
            if (order.isPresent()) {
                return order;
            }
        }
        return Optional.empty();
    }

    private static int inferBizType(String orderNo) {
        if (orderNo == null || orderNo.isEmpty()) {
            return 0;
        }
        if (orderNo.startsWith("N")) {
            return BIZ_NORMAL;
        }
        if (orderNo.startsWith("S")) {
            return BIZ_SECKILL;
        }
        return 0;
    }

    public Optional<PayableOrder> find(int bizType, String orderNo) {
        PayableOrderPort port = portByBizType.get(bizType);
        return port == null ? Optional.empty() : port.find(orderNo);
    }

    public boolean markPaid(int bizType, String orderNo) {
        PayableOrderPort port = portByBizType.get(bizType);
        return port != null && port.markPaid(orderNo);
    }

    public boolean markRefunded(int bizType, String orderNo) {
        PayableOrderPort port = portByBizType.get(bizType);
        return port != null && port.markRefunded(orderNo);
    }
}
