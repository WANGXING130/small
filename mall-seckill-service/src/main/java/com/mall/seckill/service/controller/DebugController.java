package com.mall.seckill.service.controller;

import com.mall.common.api.Result;
import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.seckill.core.mq.SeckillMessagePublisher;
import com.mall.seckill.core.mq.SeckillOrderMessage;
import com.mall.seckill.core.redis.SeckillStateStore;
import com.mall.seckill.core.state.StateSnapshot;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 仅 local profile 暴露的演练入口：按当前状态重放建单消息，用于验证消费者幂等。
 * 生产环境严禁暴露。
 */
@RestController
@RequestMapping("/api/v1/admin/seckill/debug")
@Profile("local")
public class DebugController {

    private final SeckillStateStore stateStore;
    private final SeckillMessagePublisher publisher;

    public DebugController(SeckillStateStore stateStore, SeckillMessagePublisher publisher) {
        this.stateStore = stateStore;
        this.publisher = publisher;
    }

    @PostMapping("/replay")
    public Result<Void> replay(@RequestHeader("X-User-Id") long userId,
                               @RequestParam("activityId") long activityId,
                               @RequestParam("skuId") long skuId) {
        StateSnapshot state = stateStore.get(activityId, skuId, userId)
                .orElseThrow(() -> new BizException(ErrorCode.ORDER_NOT_FOUND, "状态不存在"));
        if (state.attempt() == null) {
            throw new BizException(ErrorCode.ORDER_NOT_FOUND, "状态缺少 attempt");
        }
        publisher.publish(new SeckillOrderMessage(state.attempt(), activityId, skuId, userId, 1));
        return Result.ok();
    }
}
