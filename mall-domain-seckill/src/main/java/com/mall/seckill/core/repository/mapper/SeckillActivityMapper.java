package com.mall.seckill.core.repository.mapper;

import com.mall.seckill.core.entity.SeckillActivity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 秒杀活动 MyBatis 映射。SQL 见同包 SeckillActivityMapper.xml。
 */
@Mapper
public interface SeckillActivityMapper {

    int insert(ActivityInsertParam param);

    Long findIdByRequestId(@Param("requestId") String requestId);

    SeckillActivity findById(@Param("id") long id);

    int updatePreheatStatus(@Param("id") long id, @Param("preheatStatus") int preheatStatus);

    List<SeckillActivity> findCompensatableAfter(@Param("cutoff") LocalDateTime cutoff,
                                                @Param("afterId") long afterId,
                                                @Param("limit") int limit);

    List<Long> findRecyclable(@Param("cutoff") LocalDateTime cutoff, @Param("limit") int limit);

    int markRecycled(@Param("activityId") long activityId);

    int markCancelled(@Param("activityId") long activityId);
}
