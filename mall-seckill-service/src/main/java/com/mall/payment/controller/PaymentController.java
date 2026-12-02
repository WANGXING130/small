package com.mall.payment.controller;

import com.mall.common.api.Result;
import com.mall.payment.api.dto.CreatePaymentRequest;
import com.mall.payment.api.dto.PaymentResponse;
import com.mall.payment.service.PaymentService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @PostMapping
    public Result<PaymentResponse> create(@RequestHeader("X-User-Id") long userId,
                                          @Valid @RequestBody CreatePaymentRequest request) {
        return Result.ok(paymentService.create(userId, request));
    }

    /**
     * 渠道回调：使用原始报文验签，避免反序列化后再签名导致验签失败。
     */
    @PostMapping("/callback/{channel}")
    public Result<Void> callback(@PathVariable String channel,
                                 @RequestHeader("X-Pay-Signature") String signature,
                                 @RequestBody String rawBody) {
        paymentService.handleCallback(channel, rawBody, signature);
        return Result.ok();
    }

    @GetMapping("/{payNo}")
    public Result<PaymentResponse> query(@RequestHeader("X-User-Id") long userId,
                                         @PathVariable String payNo) {
        return Result.ok(paymentService.query(userId, payNo));
    }
}
