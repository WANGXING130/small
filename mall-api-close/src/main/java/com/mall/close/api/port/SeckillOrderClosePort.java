package com.mall.close.api.port;

import com.mall.close.api.CloseResult;

/**
 * 秒杀订单关单端口，由 seckill 域实现；close 域只依赖本接口。
 */
public interface SeckillOrderClosePort {

    CloseResult close(String orderNo);
}
