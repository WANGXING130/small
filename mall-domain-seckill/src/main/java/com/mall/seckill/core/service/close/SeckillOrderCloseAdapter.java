package com.mall.seckill.core.service.close;

import com.mall.close.api.CloseResult;
import com.mall.close.api.port.SeckillOrderClosePort;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * 秒杀订单关单端口实现，供 close 域调用。
 * seckill.remote.enabled=true 时由 HTTP 适配器替代。
 */
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "seckill.remote", name = "enabled",
        havingValue = "false", matchIfMissing = true)
public class SeckillOrderCloseAdapter implements SeckillOrderClosePort {

    private final SeckillCancelService cancelService;

    @Override
    public CloseResult close(String orderNo) {
        return cancelService.cancelOne(orderNo);
    }
}
