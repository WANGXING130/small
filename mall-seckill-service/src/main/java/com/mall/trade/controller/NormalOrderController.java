package com.mall.trade.controller;

import com.mall.common.api.Result;
import com.mall.trade.api.dto.CreateNormalOrderRequest;
import com.mall.trade.api.dto.NormalOrderResponse;
import com.mall.trade.service.NormalOrderService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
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
    public Result<NormalOrderResponse> create(@RequestHeader("X-User-Id") long userId,
                                              @Valid @RequestBody CreateNormalOrderRequest request) {
        return Result.ok(orderService.create(userId, request));
    }

    @GetMapping("/{orderNo}")
    public Result<NormalOrderResponse> query(@RequestHeader("X-User-Id") long userId,
                                             @PathVariable String orderNo) {
        return Result.ok(orderService.query(userId, orderNo));
    }

    @PostMapping("/{orderNo}/cancel")
    public Result<NormalOrderResponse> cancel(@RequestHeader("X-User-Id") long userId,
                                              @PathVariable String orderNo) {
        return Result.ok(orderService.cancel(userId, orderNo));
    }

    @PostMapping("/{orderNo}/pay")
    public Result<NormalOrderResponse> pay(@RequestHeader("X-User-Id") long userId,
                                           @PathVariable String orderNo) {
        return Result.ok(orderService.pay(userId, orderNo));
    }
}
