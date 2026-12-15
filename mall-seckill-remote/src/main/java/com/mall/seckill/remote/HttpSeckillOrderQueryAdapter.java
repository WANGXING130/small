package com.mall.seckill.remote;

import com.mall.seckill.api.dto.SeckillOrderLine;
import com.mall.seckill.api.port.SeckillOrderQueryPort;
import lombok.RequiredArgsConstructor;

import java.util.Optional;

/**
 * 切流阶段：单体 trade 退款回补通过 mall-seckill 内部 API 查询秒杀订单行。
 */
@RequiredArgsConstructor
public class HttpSeckillOrderQueryAdapter implements SeckillOrderQueryPort {

    private final SeckillInternalClient client;

    @Override
    public Optional<SeckillOrderLine> findLine(String orderNo) {
        return client.findLine(orderNo);
    }
}
