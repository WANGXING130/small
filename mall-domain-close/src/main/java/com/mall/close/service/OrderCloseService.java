package com.mall.close.service;

import com.mall.close.api.CloseResult;
import com.mall.close.event.OrderCreatedEvent;
import com.mall.trade.service.NormalOrderCloseService;
import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;
/**
 * 关单分发：按 bizType 选择普通/秒杀关单。
 */
@Service
@RequiredArgsConstructor
public class OrderCloseService {

    private final NormalOrderCloseService normalOrderCloseService;
    private final SeckillOrderCloseService seckillOrderCloseService;



    public CloseResult close(int bizType, String orderNo) {
        if (bizType == OrderCreatedEvent.BIZ_NORMAL) {
            return normalOrderCloseService.close(orderNo);
        }
        if (bizType == OrderCreatedEvent.BIZ_SECKILL) {
            return seckillOrderCloseService.close(orderNo);
        }
        return CloseResult.skipped();
    }
}
