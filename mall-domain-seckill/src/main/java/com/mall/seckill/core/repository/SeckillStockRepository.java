package com.mall.seckill.core.repository;

import com.mall.seckill.core.entity.SeckillStock;
import com.mall.seckill.core.repository.mapper.SeckillStockMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * 秒杀库存仓储：对外保留原 JdbcTemplate 仓储的 API，内部委托 MyBatis mapper。
 */
@Repository
@RequiredArgsConstructor
public class SeckillStockRepository {

    private final SeckillStockMapper mapper;

    public void insert(long activityId, long skuId, int stock) {
        mapper.insert(activityId, skuId, stock);
    }

    public Optional<SeckillStock> find(long activityId, long skuId) {
        return Optional.ofNullable(mapper.find(activityId, skuId));
    }

    /**
     * DB 权威扣减，返回受影响行数；0 表示库存不足或行不存在。
     */
    public int deduct(long activityId, long skuId, int quantity) {
        return mapper.deduct(activityId, skuId, quantity);
    }

    /**
     * 关单回补，返回受影响行数；0 表示库存行不存在。
     */
    public int restore(long activityId, long skuId, int quantity) {
        return mapper.restore(activityId, skuId, quantity);
    }

    /**
     * 活动结束回收时锁定库存行，避免与在途消费者并发。
     */
    public Optional<SeckillStock> findForUpdate(long activityId, long skuId) {
        return Optional.ofNullable(mapper.findForUpdate(activityId, skuId));
    }

    /**
     * 回收事务的第一步：一次性锁住活动下所有库存行。
     * 这样后续“是否还有未支付订单”的普通查询会建立在上锁之后的快照上，
     * 不会漏掉等待锁期间已提交的新订单。
     */
    public List<SeckillStock> findAllForUpdate(long activityId) {
        return mapper.findAllForUpdate(activityId);
    }

    public int clearStock(long activityId, long skuId) {
        return mapper.clearStock(activityId, skuId);
    }
}
