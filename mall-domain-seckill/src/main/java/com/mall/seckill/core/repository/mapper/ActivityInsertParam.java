package com.mall.seckill.core.repository.mapper;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 活动插入参数：MyBatis useGeneratedKeys 需要可写的 id 属性。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ActivityInsertParam {

    private Long id;
    private String name;
    private String requestId;
    private LocalDateTime startTime;
    private LocalDateTime endTime;
    private int payTimeoutSeconds;
    private boolean releaseQuotaOnCancel;
    private Long createdBy;
}
