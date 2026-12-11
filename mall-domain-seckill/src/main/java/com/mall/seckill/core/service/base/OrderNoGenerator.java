package com.mall.seckill.core.service.base;

import com.mall.infra.id.RedisIdWorker;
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
