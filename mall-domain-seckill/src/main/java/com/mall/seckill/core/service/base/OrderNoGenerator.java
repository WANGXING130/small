package com.mall.seckill.core.service.base;

import com.mall.infra.id.RedisIdWorker;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
@Component
@RequiredArgsConstructor
public class OrderNoGenerator {

    private final RedisIdWorker idWorker;



    public String next() {
        return "S" + idWorker.nextId("seckill-order");
    }
}
