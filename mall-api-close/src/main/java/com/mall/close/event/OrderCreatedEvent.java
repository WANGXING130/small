package com.mall.close.event;

import java.time.LocalDateTime;

/**
 * 订单创建事件，事务提交后触发延迟关单消息。
 */
public record OrderCreatedEvent(String orderNo, int bizType, LocalDateTime expireTime) {

    public static final int BIZ_NORMAL = 1;
    public static final int BIZ_SECKILL = 2;
}
