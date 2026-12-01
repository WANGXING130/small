package com.mall.trade.controller;

import com.mall.common.api.Result;
import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.trade.api.dto.InventorySeedRequest;
import com.mall.trade.api.dto.InventoryStockResponse;
import com.mall.trade.entity.InvStock;
import com.mall.trade.service.InventoryStockService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/inventory")
public class InventoryAdminController {

    private final InventoryStockService inventoryStockService;

    public InventoryAdminController(InventoryStockService inventoryStockService) {
        this.inventoryStockService = inventoryStockService;
    }

    @PostMapping("/stocks")
    public Result<InventoryStockResponse> seed(@Valid @RequestBody InventorySeedRequest request) {
        return Result.ok(toResponse(inventoryStockService.seed(request)));
    }

    @GetMapping("/stocks/{skuId}")
    public Result<InventoryStockResponse> stock(@PathVariable long skuId) {
        InvStock stock = inventoryStockService.findStock(skuId)
                .orElseThrow(() -> new BizException(ErrorCode.SKU_NOT_FOUND));
        return Result.ok(toResponse(stock));
    }

    private static InventoryStockResponse toResponse(InvStock stock) {
        return new InventoryStockResponse(stock.skuId(), stock.availableStock(), stock.lockedStock());
    }
}
