package com.mall.seckill.service.client;

import com.mall.close.api.CloseResult;
import com.mall.close.api.port.SeckillOrderClosePort;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * 切流阶段：单体 close 通过 mall-seckill 内部 API 关闭秒杀订单。
 */
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "seckill.remote", name = "enabled", havingValue = "true")
public class HttpSeckillOrderCloseAdapter implements SeckillOrderClosePort {

    private final SeckillInternalClient client;

    @Override
    public CloseResult close(String orderNo) {
        return client.close(orderNo);
    }
}
