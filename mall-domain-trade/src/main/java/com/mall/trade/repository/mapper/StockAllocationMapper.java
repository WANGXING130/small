package com.mall.trade.repository.mapper;

import com.mall.trade.entity.StockAllocation;
import com.mall.trade.entity.StockAllocationByBizNo;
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

    /**
     * 按 biz_no 幂等占位：已存在时返回 0，不抛 DuplicateKeyException。
     */
    int insertIfAbsent(@Param("activityId") long activityId,
                       @Param("skuId") long skuId,
                       @Param("bizNo") String bizNo,
                       @Param("direction") int direction,
                       @Param("quantity") int quantity);

    StockAllocationByBizNo findByBizNo(@Param("bizNo") String bizNo);

    List<StockAllocation> findByActivityIdAndDirection(@Param("activityId") long activityId,
                                                       @Param("direction") int direction);

    int countUnrecycledBySku(@Param("skuId") long skuId);

    int markRecycledByActivity(@Param("activityId") long activityId);
}
