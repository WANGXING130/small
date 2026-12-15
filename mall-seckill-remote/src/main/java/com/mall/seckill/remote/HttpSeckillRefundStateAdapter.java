package com.mall.seckill.remote;

import com.mall.seckill.api.port.SeckillRefundStatePort;
import lombok.RequiredArgsConstructor;

/**
 * 切流阶段：单体 payment 退款后通过 mall-seckill 内部 API 登记退款终态修复任务。
 *
 * <p>本地 SeckillRefundStateService 仍保留给单体 job 使用；启用远程时由配置类把本适配器
 * 注册为 primary 供 payment 注入。</p>
 */
@RequiredArgsConstructor
public class HttpSeckillRefundStateAdapter implements SeckillRefundStatePort {

    private final SeckillInternalClient client;

    @Override
    public void schedule(String refundNo, String orderNo) {
        client.scheduleRefundTask(refundNo, orderNo);
    }
}
