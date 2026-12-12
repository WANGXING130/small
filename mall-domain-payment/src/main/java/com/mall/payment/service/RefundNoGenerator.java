package com.mall.payment.service;

import com.mall.infra.id.RedisIdWorker;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
@Component
@RequiredArgsConstructor
public class RefundNoGenerator {

    private final RedisIdWorker idWorker;



    public String next() {
        return "R" + idWorker.nextId("refund");
    }
}
