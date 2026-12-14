package com.mall.seckill.core.repository;

import com.mall.seckill.core.entity.SeckillSku;
import com.mall.seckill.core.repository.mapper.SeckillSkuMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/**
 * 秒杀 SKU 仓储：保持仓储 API 不变，内部委托 MyBatis mapper。
 */
@Repository
@RequiredArgsConstructor
public class SeckillSkuRepository {

    private final SeckillSkuMapper mapper;

    /**
     * Tx1 草稿 SKU：status=0 停用，活动激活时再启用。
     */
    public long insertDraft(long activityId, long skuId, BigDecimal seckillPrice, int totalStock) {
        mapper.insert(activityId, skuId, seckillPrice, totalStock, 0);
        return skuId;
    }

    public int enableByActivity(long activityId) {
        return mapper.enableByActivity(activityId);
    }

    public List<SeckillSku> findByActivityId(long activityId) {
        return mapper.findByActivityId(activityId);
    }

    public Optional<SeckillSku> findByActivityIdAndSkuId(long activityId, long skuId) {
        return Optional.ofNullable(mapper.findByActivityIdAndSkuId(activityId, skuId));
    }
}
