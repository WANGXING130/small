package com.mall.seckill.service.client;

import com.mall.seckill.api.port.SeckillRefundStatePort;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;

/**
 * 切流阶段：单体 payment 退款后通过 mall-seckill 内部 API 登记退款终态修复任务。
 *
 * <p>本地 SeckillRefundStateService 仍保留给单体 job 使用（默认远程未启用）；启用远程时由本适配器
 * 作为 primary 供 payment 注入。</p>
 */
@Service
@Primary
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "seckill.remote", name = "enabled", havingValue = "true")
public class HttpSeckillRefundStateAdapter implements SeckillRefundStatePort {

    private final SeckillInternalClient client;

    @Override
    public void schedule(String refundNo, String orderNo) {
        client.scheduleRefundTask(refundNo, orderNo);
    }
}
