package com.mall.close.repository;

import com.mall.close.repository.mapper.OrderCloseDeadMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;

/**
 * 关单死信仓储：对外保留原 JdbcTemplate 仓储的 API，内部委托 MyBatis mapper。
 */
@Repository
@RequiredArgsConstructor
public class OrderCloseDeadRepository {

    private final OrderCloseDeadMapper mapper;

    /**
     * 死信落库，msgId 唯一，重复投递直接忽略。
     */
    public void insertIgnore(String msgId, String topic, int bizType, String orderNo,
                             String payload, String reason) {
        try {
            mapper.insert(msgId, topic, bizType, orderNo, payload, reason);
        } catch (DuplicateKeyException ignored) {
            // 同一死信已记录
        }
    }
}
