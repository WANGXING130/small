package com.mall.seckill.core.repository.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 库存流水 MyBatis 映射。SQL 见同包 StockFlowMapper.xml。
 */
@Mapper
public interface StockFlowMapper {

    int insert(@Param("activityId") long activityId,
               @Param("skuId") long skuId,
               @Param("bizNo") String bizNo,
               @Param("bizType") int bizType,
               @Param("quantity") int quantity,
               @Param("beforeStock") int beforeStock,
               @Param("afterStock") int afterStock,
               @Param("remark") String remark);
}
