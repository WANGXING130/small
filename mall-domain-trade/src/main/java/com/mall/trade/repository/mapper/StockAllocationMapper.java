package com.mall.trade.repository.mapper;

import com.mall.trade.entity.StockAllocation;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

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

    List<StockAllocation> findByActivityIdAndDirection(@Param("activityId") long activityId,
                                                       @Param("direction") int direction);

    int countUnrecycledBySku(@Param("skuId") long skuId);

    int markRecycledByActivity(@Param("activityId") long activityId);
}
