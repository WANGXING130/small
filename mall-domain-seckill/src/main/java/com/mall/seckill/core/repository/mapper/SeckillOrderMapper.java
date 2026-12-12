package com.mall.seckill.core.repository.mapper;

import com.mall.seckill.core.entity.ExpiredOrder;
import com.mall.seckill.core.entity.SeckillOrder;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 秒杀订单 MyBatis 映射。SQL 见同包 SeckillOrderMapper.xml。
 */
@Mapper
public interface SeckillOrderMapper {

    int insert(@Param("orderNo") String orderNo,
               @Param("attemptId") String attemptId,
               @Param("activityId") long activityId,
               @Param("skuId") long skuId,
               @Param("userId") long userId,
               @Param("quantity") int quantity,
               @Param("seckillPrice") BigDecimal seckillPrice,
               @Param("payAmount") BigDecimal payAmount,
               @Param("expireTime") LocalDateTime expireTime);

    SeckillOrder findByOrderNo(@Param("orderNo") String orderNo);

    SeckillOrder findByAttemptId(@Param("attemptId") String attemptId);

    SeckillOrder findByActivitySkuUser(@Param("activityId") long activityId,
                                       @Param("skuId") long skuId,
                                       @Param("userId") long userId);

    SeckillOrder findLatestByActivitySkuUser(@Param("activityId") long activityId,
                                             @Param("skuId") long skuId,
                                             @Param("userId") long userId);

    List<ExpiredOrder> findExpired(@Param("now") LocalDateTime now, @Param("limit") int limit);

    int cancel(@Param("orderNo") String orderNo, @Param("reason") String reason);

    int markPaid(@Param("orderNo") String orderNo);

    int markRefunded(@Param("orderNo") String orderNo);

    int countUnpaidByActivity(@Param("activityId") long activityId);

    Long countByActivity(@Param("activityId") long activityId);
}
