package com.mall.trade.repository.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 库存划拨记录 MyBatis 映射。SQL 见同包 StockAllocationMapper.xml。
 */
@Mapper
public interface StockAllocationMapper {

    int insert(@Param("activityId") long activityId,
               @Param("skuId") long skuId,
               @Param("bizNo") String bizNo,
               @Param("direction") int direction,
               @Param("quantity") int quantity);

    int countUnrecycledBySku(@Param("skuId") long skuId);

    int markRecycledByActivity(@Param("activityId") long activityId);
}
