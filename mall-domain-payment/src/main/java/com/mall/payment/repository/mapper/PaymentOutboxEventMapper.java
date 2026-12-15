package com.mall.payment.repository.mapper;

import com.mall.payment.entity.PaymentOutboxEvent;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 支付退款补偿 outbox MyBatis 映射。SQL 见同包 PaymentOutboxEventMapper.xml。
 */
@Mapper
public interface PaymentOutboxEventMapper {

    int insert(@Param("eventId") String eventId,
               @Param("eventType") String eventType,
               @Param("payload") String payload);

    PaymentOutboxEvent findByEventId(@Param("eventId") String eventId);

    List<PaymentOutboxEvent> findPending(@Param("now") LocalDateTime now,
                                         @Param("staleBefore") LocalDateTime staleBefore,
                                         @Param("limit") int limit);

    int claim(@Param("id") long id,
              @Param("workerId") String workerId,
              @Param("now") LocalDateTime now,
              @Param("staleBefore") LocalDateTime staleBefore);

    int countByStatus(@Param("status") int status);

    int markSent(@Param("id") long id);

    int markRetry(@Param("id") long id,
                  @Param("nextRetryAt") LocalDateTime nextRetryAt,
                  @Param("error") String error,
                  @Param("maxAttempts") int maxAttempts);
}
