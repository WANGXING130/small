package com.mall.seckill.service.controller;

import com.mall.common.api.Result;
import com.mall.seckill.api.dto.ActivityCreateRequest;
import com.mall.seckill.api.dto.ActivityCreateResponse;
import com.mall.seckill.api.dto.ActivityCreationResponse;
import com.mall.seckill.api.dto.PreheatResponse;
import com.mall.seckill.admin.SeckillActivityAdminService;
import com.mall.seckill.admin.SeckillPreheatService;
import com.mall.seckill.service.auth.AuthUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import lombok.RequiredArgsConstructor;
/**
 * 管理端接口。由 SecurityConfig 统一要求 ADMIN 角色。
 */
@RestController
@RequestMapping("/api/v1/admin/seckill")
@RequiredArgsConstructor
public class SeckillAdminController {

    private final SeckillActivityAdminService adminService;
    private final SeckillPreheatService preheatService;

    @PostMapping("/activities")
    public ResponseEntity<Result<ActivityCreateResponse>> createActivity(
            @AuthenticationPrincipal AuthUser user,
            @Valid @RequestBody ActivityCreateRequest request) {
        return respondCreation(adminService.create(request, operatorId(user)));
    }

    @GetMapping("/activities")
    public Result<List<ActivityCreationResponse>> listCreations(
            @RequestParam(defaultValue = "ATTENTION") String createStatus,
            @RequestParam(defaultValue = "50") int limit) {
        return Result.ok(adminService.listCreations(createStatus, limit));
    }

    @GetMapping("/activity-requests/{requestId}")
    public Result<ActivityCreationResponse> getCreation(@PathVariable String requestId) {
        return Result.ok(adminService.getCreationByRequestId(requestId));
    }

    @PostMapping("/activities/{activityId}/retry-create")
    public ResponseEntity<Result<ActivityCreateResponse>> retryCreate(
            @PathVariable long activityId,
            @AuthenticationPrincipal AuthUser user) {
        return respondCreation(adminService.retryCreate(activityId, operatorId(user)));
    }

    @PostMapping("/activities/{activityId}/abort-create")
    public Result<Void> abortCreate(
            @PathVariable long activityId,
            @AuthenticationPrincipal AuthUser user) {
        adminService.abortCreate(activityId, operatorId(user));
        return Result.ok();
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

    private static ResponseEntity<Result<ActivityCreateResponse>> respondCreation(
            ActivityCreateResponse response) {
        HttpStatus httpStatus = "ACTIVE".equals(response.createStatus())
                ? HttpStatus.OK : HttpStatus.ACCEPTED;
        return ResponseEntity.status(httpStatus).body(Result.ok(response));
    }

    private static Long operatorId(AuthUser user) {
        return user == null ? null : user.id();
    }
}
