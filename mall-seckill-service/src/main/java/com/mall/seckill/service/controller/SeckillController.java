package com.mall.seckill.service.controller;

import com.mall.common.api.Result;
import com.mall.seckill.api.dto.CreateSeckillOrderRequest;
import com.mall.seckill.api.dto.CreateSeckillOrderResponse;
import com.mall.seckill.api.dto.SeckillResultResponse;
import com.mall.seckill.api.dto.TokenRequest;
import com.mall.seckill.api.dto.TokenResponse;
import com.mall.seckill.core.service.SeckillOrderApplicationService;
import com.mall.seckill.core.service.SeckillTokenService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户侧秒杀接口。用户身份由网关通过 X-User-Id 透传（本地联调直接携带）。
 * 幂等键为 (activityId, skuId, userId)，客户端无需生成 requestId。
 */
@RestController
@RequestMapping("/api/v1/seckill")
public class SeckillController {

    private final SeckillTokenService tokenService;
    private final SeckillOrderApplicationService orderService;

    public SeckillController(SeckillTokenService tokenService,
                             SeckillOrderApplicationService orderService) {
        this.tokenService = tokenService;
        this.orderService = orderService;
    }

    @PostMapping("/token")
    public Result<TokenResponse> token(@RequestHeader("X-User-Id") long userId,
                                       @Valid @RequestBody TokenRequest request) {
        return Result.ok(tokenService.issue(userId, request.activityId(), request.skuId()));
    }

    @PostMapping("/orders")
    public Result<CreateSeckillOrderResponse> createOrder(
            @RequestHeader("X-User-Id") long userId,
            @Valid @RequestBody CreateSeckillOrderRequest request) {
        return Result.ok(orderService.create(userId, request));
    }

    @GetMapping("/orders/result")
    public Result<SeckillResultResponse> result(@RequestHeader("X-User-Id") long userId,
                                                @RequestParam("activityId") long activityId,
                                                @RequestParam("skuId") long skuId) {
        return Result.ok(orderService.query(userId, activityId, skuId));
    }
}
