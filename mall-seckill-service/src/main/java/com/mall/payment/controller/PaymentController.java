package com.mall.payment.controller;

import com.mall.common.api.Result;
import com.mall.payment.api.dto.CreatePaymentRequest;
import com.mall.payment.api.dto.PaymentResponse;
import com.mall.payment.api.dto.RefundRequest;
import com.mall.payment.api.dto.RefundResponse;
import com.mall.payment.service.PaymentService;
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
@RequestMapping("/api/v1/payments")
public class PaymentController {

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @PostMapping
    public Result<PaymentResponse> create(@AuthenticationPrincipal AuthUser user,
                                          @Valid @RequestBody CreatePaymentRequest request) {
        return Result.ok(paymentService.create(user.id(), request));
    }

    /**
     * 同步 mock 支付：直接置为已支付，无渠道回调。
     */
    @PostMapping("/{payNo}/pay")
    public Result<PaymentResponse> pay(@AuthenticationPrincipal AuthUser user,
                                       @PathVariable String payNo) {
        return Result.ok(paymentService.pay(user.id(), payNo));
    }

    @GetMapping("/{payNo}")
    public Result<PaymentResponse> query(@AuthenticationPrincipal AuthUser user,
                                         @PathVariable String payNo) {
        return Result.ok(paymentService.query(user.id(), payNo));
    }

    @PostMapping("/{payNo}/refund")
    public Result<RefundResponse> refund(@AuthenticationPrincipal AuthUser user,
                                         @PathVariable String payNo,
                                         @Valid @RequestBody(required = false) RefundRequest request) {
        String reason = request == null ? null : request.reason();
        return Result.ok(paymentService.refund(user.id(), payNo, reason));
    }
}
