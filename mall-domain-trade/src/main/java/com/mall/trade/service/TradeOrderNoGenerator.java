package com.mall.trade.service;

import com.mall.infra.id.RedisIdWorker;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
@Component
@RequiredArgsConstructor
public class TradeOrderNoGenerator {

    private final RedisIdWorker idWorker;



    public String next() {
        return "N" + idWorker.nextId("trade-order");
    }
}
