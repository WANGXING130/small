package com.mall.close.service;

import com.mall.close.api.CloseResult;
import com.mall.close.api.port.NormalOrderClosePort;
import com.mall.close.api.port.SeckillOrderClosePort;
import com.mall.close.event.OrderCreatedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 关单分发：按 bizType 选择普通/秒杀关单；只依赖 API 端口，不依赖其他领域实现。
 */
@Service
@RequiredArgsConstructor
public class OrderCloseService {

    private final NormalOrderClosePort normalClosePort;
    private final SeckillOrderClosePort seckillClosePort;

    public CloseResult close(int bizType, String orderNo) {
        if (bizType == OrderCreatedEvent.BIZ_NORMAL) {
            return normalClosePort.close(orderNo);
        }
        if (bizType == OrderCreatedEvent.BIZ_SECKILL) {
            return seckillClosePort.close(orderNo);
        }
        return CloseResult.skipped();
    }
}
