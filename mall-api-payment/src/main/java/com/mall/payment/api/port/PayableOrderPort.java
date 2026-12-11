package com.mall.payment.api.port;

import com.mall.payment.api.dto.PayableOrder;

import java.util.Optional;

/**
 * 支付域看到的业务订单端口。普通订单/秒杀订单各自实现，支付服务只依赖本接口。
 */
public interface PayableOrderPort {

    int BIZ_NORMAL = 1;
    int BIZ_SECKILL = 2;

    int bizType();

    Optional<PayableOrder> find(String orderNo);

    boolean markPaid(String orderNo);

    boolean markRefunded(String orderNo);
}
