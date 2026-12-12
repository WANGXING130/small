package com.mall.trade.repository;

import com.mall.trade.entity.InvStock;
import com.mall.trade.repository.mapper.InvStockMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * 普通库存仓储：对外保留原 JdbcTemplate 仓储的 API，内部委托 MyBatis mapper。
 */
@Repository
@RequiredArgsConstructor
public class InvStockRepository {

    private final InvStockMapper mapper;

    /**
     * 仅初始化/显式重置时使用；不重置 locked_stock，避免掩盖在途占用。
     */
    public void setStock(long skuId, int stock) {
        mapper.setStock(skuId, stock);
    }

    public void ensureStock(long skuId, int stock) {
        mapper.ensureStock(skuId, stock);
    }

    public Optional<InvStock> find(long skuId) {
        return Optional.ofNullable(mapper.find(skuId));
    }

    /**
     * 锁住库存行。seed 重置前必须先拿到该锁，才能与在途扣减/划拨串行化，
     * 避免“检查时没有在途业务、写入时被并发扣减覆盖”。
     */
    public Optional<InvStock> findForUpdate(long skuId) {
        return Optional.ofNullable(mapper.findForUpdate(skuId));
    }

    public int deduct(long skuId, int quantity) {
        return mapper.deduct(skuId, quantity);
    }

    public int restore(long skuId, int quantity) {
        return mapper.restore(skuId, quantity);
    }
}
