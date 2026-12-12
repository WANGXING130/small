package com.mall.payment.service;

import com.mall.infra.id.RedisIdWorker;
import org.springframework.stereotype.Component;

@Component
public class RefundNoGenerator {

    private final RedisIdWorker idWorker;

    public RefundNoGenerator(RedisIdWorker idWorker) {
        this.idWorker = idWorker;
    }

    public String next() {
        return "R" + idWorker.nextId("refund");
    }
}
