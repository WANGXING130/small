package com.mall.seckill.core.service.base;

import com.mall.seckill.api.dto.SeckillOrderLine;
import com.mall.seckill.api.port.SeckillOrderQueryPort;
import com.mall.seckill.core.repository.SeckillOrderRepository;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * 秒杀订单查询端口的实现，仅暴露回补普通库存所需的 sku/quantity。
 */
@Service
public class SeckillOrderQueryAdapter implements SeckillOrderQueryPort {

    private final SeckillOrderRepository orderRepository;

    public SeckillOrderQueryAdapter(SeckillOrderRepository orderRepository) {
        this.orderRepository = orderRepository;
    }

    @Override
    public Optional<SeckillOrderLine> findLine(String orderNo) {
        return orderRepository.findByOrderNo(orderNo)
                .map(order -> new SeckillOrderLine(order.skuId(), order.quantity()));
    }
}
