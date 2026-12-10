package com.mall.seckill.core.id;

import com.mall.payment.service.PayNoGenerator;
import com.mall.payment.service.RefundNoGenerator;
import com.mall.seckill.core.service.OrderNoGenerator;
import com.mall.trade.service.TradeOrderNoGenerator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NoGeneratorTest {

    @Mock
    private RedisIdWorker idWorker;

    @Test
    void shouldKeepSeckillOrderPrefix() {
        when(idWorker.nextId("seckill-order")).thenReturn(123L);

        assertThat(new OrderNoGenerator(idWorker).next()).isEqualTo("S123");
    }

    @Test
    void shouldKeepTradeOrderPrefix() {
        when(idWorker.nextId("trade-order")).thenReturn(123L);

        assertThat(new TradeOrderNoGenerator(idWorker).next()).isEqualTo("N123");
    }

    @Test
    void shouldKeepPayNoPrefix() {
        when(idWorker.nextId("pay")).thenReturn(123L);

        assertThat(new PayNoGenerator(idWorker).next()).isEqualTo("P123");
    }

    @Test
    void shouldKeepRefundNoPrefix() {
        when(idWorker.nextId("refund")).thenReturn(123L);

        assertThat(new RefundNoGenerator(idWorker).next()).isEqualTo("R123");
    }
}
