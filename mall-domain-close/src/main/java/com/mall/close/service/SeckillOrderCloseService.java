package com.mall.close.service;

import com.mall.close.api.CloseResult;
import com.mall.seckill.core.service.close.SeckillCancelService;
import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;
/**
 * 按单号关闭秒杀订单，复用超时关单的用户锁 + DB CAS + Redis 终态。
 */
@Service
@RequiredArgsConstructor
public class SeckillOrderCloseService {

    private final SeckillCancelService cancelService;



    public CloseResult close(String orderNo) {
        return cancelService.cancelOne(orderNo);
    }
}
