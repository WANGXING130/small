package com.mall.seckill.core.message;

/**
 * 秒杀建单消息。attempt 由服务端生成，用于关联状态并丢弃旧尝试的迟到消息。
 */
public record SeckillOrderMessage(
        String attempt,
        long activityId,
        long skuId,
        long userId,
        int quantity) {
}
