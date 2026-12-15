package com.mall.seckill.core.repository.mapper;

import com.mall.seckill.core.entity.SeckillRefundTask;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 秒杀退款终态修复任务 MyBatis 映射。SQL 见同包 SeckillRefundTaskMapper.xml。
 */
@Mapper
public interface SeckillRefundTaskMapper {

    int insert(@Param("refundNo") String refundNo,
               @Param("orderNo") String orderNo,
               @Param("attemptId") String attemptId,
               @Param("activityId") long activityId,
               @Param("skuId") long skuId,
               @Param("userId") long userId);

    int insertIgnore(@Param("refundNo") String refundNo,
                     @Param("orderNo") String orderNo,
                     @Param("attemptId") String attemptId,
                     @Param("activityId") long activityId,
                     @Param("skuId") long skuId,
                     @Param("userId") long userId);

    SeckillRefundTask findByRefundNo(@Param("refundNo") String refundNo);

    List<SeckillRefundTask> findProcessing(@Param("limit") int limit);

    List<SeckillRefundTask> findDeadRetryable(@Param("limit") int limit);

    int markSuccess(@Param("refundNo") String refundNo);

    int incrementAttempt(@Param("refundNo") String refundNo,
                         @Param("nextRetryAt") LocalDateTime nextRetryAt,
                         @Param("error") String error);

    int markFailed(@Param("refundNo") String refundNo, @Param("error") String error);

    int markDeadReason(@Param("refundNo") String refundNo, @Param("error") String error);
}
