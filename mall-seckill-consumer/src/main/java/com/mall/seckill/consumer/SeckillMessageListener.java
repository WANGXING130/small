package com.mall.seckill.consumer;

import com.mall.seckill.core.message.SeckillMessageCodec;
import com.mall.seckill.core.service.order.SeckillOrderMessageHandler;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
@Component
@RequiredArgsConstructor
public class SeckillMessageListener {

    private final SeckillMessageCodec codec;
    private final SeckillOrderMessageHandler handler;



    public void onMessage(String body) {
        handler.handle(codec.decode(body));
    }
}
