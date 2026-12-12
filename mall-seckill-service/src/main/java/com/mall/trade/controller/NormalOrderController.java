package com.mall.trade.controller;

import com.mall.common.api.Result;
import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.trade.api.dto.CreateNormalOrderRequest;
import com.mall.trade.api.dto.NormalOrderResponse;
import com.mall.trade.exception.DuplicateClientRequestException;
import com.mall.trade.service.NormalOrderService;
import com.mall.seckill.service.auth.AuthUser;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/orders")
public class NormalOrderController {

    private final NormalOrderService orderService;

    public NormalOrderController(NormalOrderService orderService) {
        this.orderService = orderService;
    }

    @PostMapping
    public Result<NormalOrderResponse> create(@AuthenticationPrincipal AuthUser user,
                                              @Valid @RequestBody CreateNormalOrderRequest request) {
        try {
            return Result.ok(orderService.create(user.id(), request));
        } catch (DuplicateClientRequestException e) {
            // 失败方事务已回滚；此处新连接读取胜出方已提交的订单，返回幂等结果
            NormalOrderResponse existing = orderService
                    .findByIdempotencyKey(user.id(), request.clientRequestId(), request.items())
                    .orElseThrow(() -> new BizException(ErrorCode.SYSTEM_BUSY, "订单创建冲突，请重试"));
            return Result.ok(existing);
        }
    }

    @GetMapping("/{orderNo}")
    public Result<NormalOrderResponse> query(@AuthenticationPrincipal AuthUser user,
                                             @PathVariable String orderNo) {
        return Result.ok(orderService.query(user.id(), orderNo));
    }

    @PostMapping("/{orderNo}/cancel")
    public Result<NormalOrderResponse> cancel(@AuthenticationPrincipal AuthUser user,
                                              @PathVariable String orderNo) {
        return Result.ok(orderService.cancel(user.id(), orderNo));
    }
}
