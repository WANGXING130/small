package com.mall.seckill.remote;

import com.mall.close.api.CloseResult;
import com.mall.close.api.port.SeckillOrderClosePort;
import lombok.RequiredArgsConstructor;

/**
 * 切流阶段：单体 close 通过 mall-seckill 内部 API 关闭秒杀订单。
 */
@RequiredArgsConstructor
public class HttpSeckillOrderCloseAdapter implements SeckillOrderClosePort {

    private final SeckillInternalClient client;

    @Override
    public CloseResult close(String orderNo) {
        return client.close(orderNo);
    }
}
