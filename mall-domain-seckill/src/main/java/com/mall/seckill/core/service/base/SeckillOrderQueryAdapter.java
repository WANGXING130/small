package com.mall.seckill.core.service.base;

import com.mall.seckill.api.dto.SeckillOrderLine;
import com.mall.seckill.api.port.SeckillOrderQueryPort;
import com.mall.seckill.core.repository.SeckillOrderRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.Optional;

import lombok.RequiredArgsConstructor;
/**
 * 秒杀订单查询端口的实现，仅暴露回补普通库存所需的 sku/quantity。
 * seckill.remote.enabled=true 时由 HTTP 适配器替代。
 */
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "seckill.remote", name = "enabled",
        havingValue = "false", matchIfMissing = true)
public class SeckillOrderQueryAdapter implements SeckillOrderQueryPort {

    private final SeckillOrderRepository orderRepository;



    @Override
    public Optional<SeckillOrderLine> findLine(String orderNo) {
        return orderRepository.findByOrderNo(orderNo)
                .map(order -> new SeckillOrderLine(order.skuId(), order.quantity()));
    }
}
