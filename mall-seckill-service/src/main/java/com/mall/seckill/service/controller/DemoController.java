package com.mall.seckill.service.controller;

import com.mall.common.api.Result;
import com.mall.seckill.api.dto.ActivityCreateRequest;
import com.mall.seckill.api.dto.ActivityCreateResponse;
import com.mall.seckill.api.dto.SkuItem;
import com.mall.seckill.admin.SeckillActivityAdminService;
import com.mall.seckill.admin.SeckillPreheatService;
import com.mall.seckill.service.auth.AuthUser;
import com.mall.trade.service.InventoryStockService;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import lombok.RequiredArgsConstructor;
/**
 * 仅 local profile 启用的演示入口：初始化普通库存，再创建并预热一个 100 库存的秒杀活动。
 * 挂在 /api/v1/admin/** 下，需要 ADMIN token。
 */
@RestController
@RequestMapping("/api/v1/admin/seckill")
@Profile("local")
@RequiredArgsConstructor
public class DemoController {

    private final SeckillActivityAdminService adminService;
    private final SeckillPreheatService preheatService;
    private final InventoryStockService inventoryStockService;

    @PostMapping("/demo-setup")
    public Result<Map<String, Object>> demoSetup(@AuthenticationPrincipal AuthUser user) {
        inventoryStockService.ensureStock(2001L, "DEMO-SKU", new BigDecimal("19.90"), 10_000);

        LocalDateTime now = LocalDateTime.now();
        ActivityCreateResponse created = adminService.create(new ActivityCreateRequest(
                "DEMO-" + now,
                now.minusSeconds(60),
                now.plusHours(1),
                List.of(new SkuItem(2001L, new BigDecimal("9.90"), 100)),
                "demo-" + UUID.randomUUID()), user == null ? null : user.id());
        if (!"ACTIVE".equals(created.createStatus())) {
            throw new IllegalStateException("demo activity creation failed: "
                    + created.createStatus() + ", " + created.lastError());
        }
        long activityId = created.activityId();
        preheatService.preheat(activityId);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("activityId", activityId);
        payload.put("skuId", 2001);
        payload.put("stock", 100);
        payload.put("userIdHint", 1);
        return Result.ok(payload);
    }
}
