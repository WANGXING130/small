package com.mall.seckill.api.port;

import com.mall.seckill.api.dto.SeckillOrderLine;

import java.util.Optional;

/**
 * 秒杀订单查询端口：退款等场景只需要 sku/quantity，不直接访问 seckill.repository/entity。
 */
public interface SeckillOrderQueryPort {

    Optional<SeckillOrderLine> findLine(String orderNo);
}
