package com.mall.seckill.core.repository;

import com.mall.seckill.core.entity.SeckillSku;
import com.mall.seckill.core.repository.mapper.SeckillSkuMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/**
 * 秒杀 SKU 仓储：对外保留原 JdbcTemplate 仓储的 API，内部委托 MyBatis mapper。
 */
@Repository
@RequiredArgsConstructor
public class SeckillSkuRepository {

    private final SeckillSkuMapper mapper;

    public long insert(long activityId, long skuId, BigDecimal seckillPrice, int totalStock) {
        mapper.insert(activityId, skuId, seckillPrice, totalStock);
        return skuId;
    }

    public List<SeckillSku> findByActivityId(long activityId) {
        return mapper.findByActivityId(activityId);
    }

    public Optional<SeckillSku> findByActivityIdAndSkuId(long activityId, long skuId) {
        return Optional.ofNullable(mapper.findByActivityIdAndSkuId(activityId, skuId));
    }
}
