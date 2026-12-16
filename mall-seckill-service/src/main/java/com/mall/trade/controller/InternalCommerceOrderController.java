package com.mall.trade.controller;

import com.mall.common.api.Result;
import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.payment.api.dto.PayableOrder;
import com.mall.trade.api.dto.SeckillRefundStockRequest;
import com.mall.trade.service.NormalOrderPaymentService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * commerce/trade 内部支付接口（commerce-internal-api.yaml），供 mall-payment 调用。
 * 仅内网访问，需 X-Internal-Token；gateway 不路由 /internal/**。
 */
@RestController
@RequestMapping("/internal/commerce")
@RequiredArgsConstructor
public class InternalCommerceOrderController {

    private final NormalOrderPaymentService normalOrderPaymentService;

    @GetMapping("/orders/{orderNo}")
    public Result<PayableOrder> findOrder(@PathVariable String orderNo) {
        return normalOrderPaymentService.find(orderNo)
                .map(Result::ok)
                .orElseThrow(() -> new BizException(ErrorCode.ORDER_NOT_FOUND));
    }

    @PostMapping("/orders/{orderNo}/paid")
    public Result<Boolean> markPaid(@PathVariable String orderNo) {
        return Result.ok(normalOrderPaymentService.markPaid(orderNo));
    }

    @PostMapping("/orders/{orderNo}/refund")
    public Result<Boolean> refund(@PathVariable String orderNo) {
        return Result.ok(normalOrderPaymentService.refundAndRestore(orderNo));
    }

    @PostMapping("/seckill/refund-stock")
    public Result<Void> restoreSeckillRefundStock(
            @Valid @RequestBody SeckillRefundStockRequest request) {
        normalOrderPaymentService.restoreSeckillRefundStock(request.orderNo(),
                request.skuId(), request.quantity());
        return Result.ok();
    }
}
