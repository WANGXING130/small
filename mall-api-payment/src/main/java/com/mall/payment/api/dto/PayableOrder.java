package com.mall.payment.api.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 支付服务看到的业务订单视图，普通订单与秒杀订单统一。
 */
public record PayableOrder(
        int bizType,
        String orderNo,
        long userId,
        BigDecimal amount,
        int status,
        LocalDateTime expireTime) {
}
