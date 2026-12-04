package com.mall.seckill.service.controller;

import com.mall.common.api.Result;
import com.mall.seckill.api.dto.ActivityCreateRequest;
import com.mall.seckill.api.dto.ActivityCreateResponse;
import com.mall.seckill.api.dto.PreheatResponse;
import com.mall.seckill.core.service.SeckillActivityAdminService;
import com.mall.seckill.core.service.SeckillPreheatService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端接口。由 SecurityConfig 统一要求 ADMIN 角色。
 */
@RestController
@RequestMapping("/api/v1/admin/seckill")
public class SeckillAdminController {

    private final SeckillActivityAdminService adminService;
    private final SeckillPreheatService preheatService;

    public SeckillAdminController(SeckillActivityAdminService adminService,
                                  SeckillPreheatService preheatService) {
        this.adminService = adminService;
        this.preheatService = preheatService;
    }

    @PostMapping("/activities")
    public Result<ActivityCreateResponse> createActivity(@Valid @RequestBody ActivityCreateRequest request) {
        return Result.ok(new ActivityCreateResponse(adminService.create(request)));
    }

    @PostMapping("/activities/{activityId}/preheat")
    public Result<PreheatResponse> preheat(@PathVariable long activityId) {
        preheatService.preheat(activityId);
        return Result.ok(new PreheatResponse(activityId, "PREHEATED"));
    }

    @PostMapping("/activities/{activityId}/cancel")
    public Result<Void> cancel(@PathVariable long activityId) {
        adminService.cancel(activityId);
        return Result.ok();
    }
}
