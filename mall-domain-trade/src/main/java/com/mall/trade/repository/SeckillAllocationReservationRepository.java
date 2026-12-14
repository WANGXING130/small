package com.mall.trade.repository;

import com.mall.trade.entity.SeckillAllocationReservation;
import com.mall.trade.repository.mapper.SeckillAllocationReservationMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * 秒杀划拨预约状态仓储：reserve / abort 共用的串行化锚点。
 */
@Repository
@RequiredArgsConstructor
public class SeckillAllocationReservationRepository {

    private final SeckillAllocationReservationMapper mapper;

    public void insertIfAbsent(long activityId, int status) {
        mapper.insertIfAbsent(activityId, status);
    }

    public Optional<SeckillAllocationReservation> findForUpdate(long activityId) {
        return Optional.ofNullable(mapper.findForUpdate(activityId));
    }

    public int markAborted(long activityId) {
        return mapper.markAborted(activityId);
    }
}
