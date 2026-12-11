package com.mall.close.repository;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class OrderCloseDeadRepository {

    private final JdbcTemplate jdbc;

    public OrderCloseDeadRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 死信落库，msgId 唯一，重复投递直接忽略。
     */
    public void insertIgnore(String msgId, String topic, int bizType, String orderNo,
                             String payload, String reason) {
        try {
            jdbc.update("INSERT INTO order_close_dead(msg_id, topic, biz_type, order_no, payload, reason) "
                            + "VALUES (?, ?, ?, ?, ?, ?)",
                    msgId, topic, bizType, orderNo, payload, reason);
        } catch (DuplicateKeyException ignored) {
            // 同一死信已记录
        }
    }
}
