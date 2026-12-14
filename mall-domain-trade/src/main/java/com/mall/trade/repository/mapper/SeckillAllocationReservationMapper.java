package com.mall.trade.repository.mapper;

import com.mall.trade.entity.SeckillAllocationReservation;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 秒杀划拨预约状态 MyBatis 映射。SQL 见同包 SeckillAllocationReservationMapper.xml。
 */
@Mapper
public interface SeckillAllocationReservationMapper {

    int insertIfAbsent(@Param("activityId") long activityId, @Param("status") int status);

    SeckillAllocationReservation findForUpdate(@Param("activityId") long activityId);

    int markAborted(@Param("activityId") long activityId);
}
