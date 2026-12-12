package com.mall.seckill.core.repository.mapper;

import com.mall.seckill.core.entity.SeckillAttempt;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/**
 * attempt 抢占表 MyBatis 映射。SQL 见同包 SeckillAttemptMapper.xml。
 */
@Mapper
public interface SeckillAttemptMapper {

    int insertOrdered(@Param("attemptId") String attemptId,
                      @Param("activityId") long activityId,
                      @Param("skuId") long skuId,
                      @Param("userId") long userId,
                      @Param("orderNo") String orderNo);

    int insertFailed(@Param("attemptId") String attemptId,
                     @Param("activityId") long activityId,
                     @Param("skuId") long skuId,
                     @Param("userId") long userId);

    SeckillAttempt findByAttemptId(@Param("attemptId") String attemptId);

    List<String> findAttemptIdsByActivityEndBefore(@Param("cutoff") LocalDateTime cutoff,
                                                   @Param("limit") int limit);

    List<SeckillAttempt> findAttemptsByActivityEndBefore(@Param("cutoff") LocalDateTime cutoff,
                                                         @Param("limit") int limit);

    List<String> findOrphanAttemptIdsBefore(@Param("cutoff") LocalDateTime cutoff,
                                            @Param("limit") int limit);

    List<SeckillAttempt> findOrphanAttemptsBefore(@Param("cutoff") LocalDateTime cutoff,
                                                  @Param("limit") int limit);

    int deleteByAttemptIds(@Param("attemptIds") List<String> attemptIds);

    int deleteOlderThan(@Param("cutoff") LocalDateTime cutoff, @Param("limit") int limit);

    List<SeckillAttempt> schemaProbe();
}
