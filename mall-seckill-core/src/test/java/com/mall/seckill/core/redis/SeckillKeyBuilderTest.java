package com.mall.seckill.core.redis;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SeckillKeyBuilderTest {

    private final SeckillKeyBuilder keys = new SeckillKeyBuilder();

    @Test
    void shouldBuildKeysWithSkuLevelHashTag() {
        assertThat(keys.stockKey(1001, 2001)).isEqualTo("seckill:stock:{1001:2001}");
        assertThat(keys.stateKey(1001, 2001)).isEqualTo("seckill:state:{1001:2001}");
        assertThat(keys.pendingKey(1001, 2001)).isEqualTo("seckill:pending:{1001:2001}");
        assertThat(keys.tokenKey(1001, 2001, 9)).isEqualTo("seckill:token:{1001:2001}:9");
        assertThat(keys.activityKey(1001)).isEqualTo("seckill:activity:{1001}");
    }
}
