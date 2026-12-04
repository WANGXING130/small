package com.mall.seckill.service.controller;

import com.mall.common.api.Result;
import com.mall.seckill.api.dto.ActivityCreateRequest;
import com.mall.seckill.api.dto.SkuItem;
import com.mall.seckill.core.service.SeckillActivityAdminService;
import com.mall.seckill.core.service.SeckillPreheatService;
import com.mall.trade.service.InventoryStockService;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 仅 local profile 启用的演示入口：初始化普通库存，再创建并预热一个 100 库存的秒杀活动。
 * 挂在 /api/v1/admin/** 下，需要 ADMIN token。
 */
@RestController
@RequestMapping("/api/v1/admin/seckill")
@Profile("local")
public class DemoController {

    private final SeckillActivityAdminService adminService;
    private final SeckillPreheatService preheatService;
    private final InventoryStockService inventoryStockService;

    public DemoController(SeckillActivityAdminService adminService,
                          SeckillPreheatService preheatService,
                          InventoryStockService inventoryStockService) {
        this.adminService = adminService;
        this.preheatService = preheatService;
        this.inventoryStockService = inventoryStockService;
    }

    @PostMapping("/demo-setup")
    public Result<Map<String, Object>> demoSetup() {
        inventoryStockService.ensureStock(2001L, "DEMO-SKU", new BigDecimal("19.90"), 10_000);

        LocalDateTime now = LocalDateTime.now();
        long activityId = adminService.create(new ActivityCreateRequest(
                "DEMO-" + now,
                now.minusSeconds(60),
                now.plusHours(1),
                List.of(new SkuItem(2001L, new BigDecimal("9.90"), 100)),
                null));
        preheatService.preheat(activityId);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("activityId", activityId);
        payload.put("skuId", 2001);
        payload.put("stock", 100);
        payload.put("userIdHint", 1);
        return Result.ok(payload);
    }
}
