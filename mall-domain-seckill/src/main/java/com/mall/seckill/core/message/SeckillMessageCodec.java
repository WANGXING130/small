package com.mall.seckill.core.message;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

@Component
public class SeckillMessageCodec {

    private final ObjectMapper objectMapper = new ObjectMapper();

    public String encode(SeckillOrderMessage message) {
        try {
            return objectMapper.writeValueAsString(message);
        } catch (Exception e) {
            throw new IllegalArgumentException("failed to encode seckill message", e);
        }
    }

    public SeckillOrderMessage decode(String json) {
        try {
            return objectMapper.readValue(json, SeckillOrderMessage.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("failed to decode seckill message: " + json, e);
        }
    }
}
