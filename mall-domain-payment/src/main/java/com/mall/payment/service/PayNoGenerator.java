package com.mall.payment.service;

import com.mall.infra.id.RedisIdWorker;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
@Component
@RequiredArgsConstructor
public class PayNoGenerator {

    private final RedisIdWorker idWorker;



    public String next() {
        return "P" + idWorker.nextId("pay");
    }
}
