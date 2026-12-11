package com.mall.seckill.api.dto;

public record SeckillResultResponse(String status, String orderNo, String failReason, long serverTime) {
}
