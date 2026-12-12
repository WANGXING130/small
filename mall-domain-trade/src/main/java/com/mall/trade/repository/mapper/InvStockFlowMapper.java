package com.mall.trade.repository.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 普通库存流水 MyBatis 映射。SQL 见同包 InvStockFlowMapper.xml。
 */
@Mapper
public interface InvStockFlowMapper {

    int insert(@Param("skuId") long skuId,
               @Param("bizNo") String bizNo,
               @Param("bizType") int bizType,
               @Param("quantity") int quantity,
               @Param("beforeStock") int beforeStock,
               @Param("afterStock") int afterStock,
               @Param("remark") String remark);
}
