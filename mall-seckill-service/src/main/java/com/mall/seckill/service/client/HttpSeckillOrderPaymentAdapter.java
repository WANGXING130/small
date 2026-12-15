package com.mall.seckill.service.client;

import com.mall.payment.api.dto.PayableOrder;
import com.mall.payment.api.port.PayableOrderPort;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * 切流阶段：单体 payment 通过 mall-seckill 内部 API 读写秒杀订单。
 */
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "seckill.remote", name = "enabled", havingValue = "true")
public class HttpSeckillOrderPaymentAdapter implements PayableOrderPort {

    private final SeckillInternalClient client;

    @Override
    public int bizType() {
        return BIZ_SECKILL;
    }

    @Override
    public Optional<PayableOrder> find(String orderNo) {
        return client.findOrder(orderNo);
    }

    @Override
    public boolean markPaid(String orderNo) {
        return client.markPaid(orderNo);
    }

    @Override
    public boolean markRefunded(String orderNo) {
        return client.markRefunded(orderNo);
    }
}
