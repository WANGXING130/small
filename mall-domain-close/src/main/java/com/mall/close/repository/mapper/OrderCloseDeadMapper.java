package com.mall.close.repository.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 关单死信 MyBatis 映射。SQL 见同包 OrderCloseDeadMapper.xml。
 */
@Mapper
public interface OrderCloseDeadMapper {

    int insert(@Param("msgId") String msgId,
               @Param("topic") String topic,
               @Param("bizType") int bizType,
               @Param("orderNo") String orderNo,
               @Param("payload") String payload,
               @Param("reason") String reason);
}
