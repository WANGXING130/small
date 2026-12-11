package com.mall.close.service;

import com.mall.close.api.CloseResult;
import com.mall.seckill.core.service.close.SeckillCancelService;
import org.springframework.stereotype.Service;

/**
 * 按单号关闭秒杀订单，复用超时关单的用户锁 + DB CAS + Redis 终态。
 */
@Service
public class SeckillOrderCloseService {

    private final SeckillCancelService cancelService;

    public SeckillOrderCloseService(SeckillCancelService cancelService) {
        this.cancelService = cancelService;
    }

    public CloseResult close(String orderNo) {
        return cancelService.cancelOne(orderNo);
    }
}
