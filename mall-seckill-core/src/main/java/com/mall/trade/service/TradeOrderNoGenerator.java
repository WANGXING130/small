package com.mall.trade.service;

import com.mall.seckill.core.id.RedisIdWorker;
import org.springframework.stereotype.Component;

@Component
public class TradeOrderNoGenerator {

    private final RedisIdWorker idWorker;

    public TradeOrderNoGenerator(RedisIdWorker idWorker) {
        this.idWorker = idWorker;
    }

    public String next() {
        return "N" + idWorker.nextId("trade-order");
    }
}
