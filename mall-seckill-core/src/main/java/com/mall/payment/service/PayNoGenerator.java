package com.mall.payment.service;

import com.mall.seckill.core.id.RedisIdWorker;
import org.springframework.stereotype.Component;

@Component
public class PayNoGenerator {

    private final RedisIdWorker idWorker;

    public PayNoGenerator(RedisIdWorker idWorker) {
        this.idWorker = idWorker;
    }

    public String next() {
        return "P" + idWorker.nextId("pay");
    }
}
