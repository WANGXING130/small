package com.mall.close.repository.mapper;

import com.mall.close.entity.OutboxEvent;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/**
 * outbox 事件 MyBatis 映射。SQL 见同包 OutboxEventMapper.xml。
 */
@Mapper
public interface OutboxEventMapper {

    int insert(@Param("eventId") String eventId,
               @Param("eventType") String eventType,
               @Param("payload") String payload);

    List<OutboxEvent> findPending(@Param("now") LocalDateTime now, @Param("limit") int limit);

    int markSent(@Param("id") long id);

    int markRetry(@Param("id") long id,
                  @Param("nextRetryAt") LocalDateTime nextRetryAt,
                  @Param("error") String error,
                  @Param("maxAttempts") int maxAttempts);
}
