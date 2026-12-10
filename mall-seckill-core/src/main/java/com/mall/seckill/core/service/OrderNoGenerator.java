package com.mall.seckill.core.service;

import com.mall.seckill.core.id.RedisIdWorker;
import org.springframework.stereotype.Component;

@Component
public class OrderNoGenerator {

    private final RedisIdWorker idWorker;

    public OrderNoGenerator(RedisIdWorker idWorker) {
        this.idWorker = idWorker;
    }

    public String next() {
        return "S" + idWorker.nextId("seckill-order");
    }
}
