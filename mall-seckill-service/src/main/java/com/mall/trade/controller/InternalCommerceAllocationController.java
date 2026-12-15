package com.mall.trade.controller;

import com.mall.common.api.Result;
import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.trade.api.dto.SeckillAllocationReleaseRequest;
import com.mall.trade.api.dto.SeckillStockReservation;
import com.mall.trade.api.dto.SeckillStockReserveCommand;
import com.mall.trade.api.port.InventoryAllocationPort;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * commerce/trade 内部接口（commerce-internal-api.yaml），供 mall-seckill 调用。
 * 仅内网访问，需 X-Internal-Token；gateway 不路由 /internal/**。
 */
@RestController
@RequestMapping("/internal/commerce/seckill/allocations")
@RequiredArgsConstructor
public class InternalCommerceAllocationController {

    private final InventoryAllocationPort inventoryAllocationPort;

    @PostMapping
    public Result<Void> reserve(@RequestBody SeckillStockReserveCommand command) {
        inventoryAllocationPort.reserveForSeckill(command);
        return Result.ok();
    }

    @GetMapping("/{activityId}")
    public Result<SeckillStockReservation> find(@PathVariable long activityId) {
        return inventoryAllocationPort.findSeckillReservation(activityId)
                .map(Result::ok)
                .orElseThrow(() -> new BizException(ErrorCode.RESOURCE_NOT_FOUND,
                        "划拨记录不存在"));
    }

    @PostMapping("/{activityId}/abort")
    public Result<Void> abort(@PathVariable long activityId) {
        inventoryAllocationPort.abortSeckillReservation(activityId);
        return Result.ok();
    }

    @PostMapping("/{activityId}/release")
    public Result<Void> release(@PathVariable long activityId,
                                @Valid @RequestBody SeckillAllocationReleaseRequest request) {
        inventoryAllocationPort.releaseFromSeckill(activityId, request.skuId(),
                request.remaining(), request.bizNo(), request.invRemark());
        return Result.ok();
    }

    @PostMapping("/{activityId}/mark-recycled")
    public Result<Void> markRecycled(@PathVariable long activityId) {
        inventoryAllocationPort.markAllocationRecycled(activityId);
        return Result.ok();
    }
}
