package com.mall.payment.channel;

import com.mall.common.error.BizException;
import com.mall.common.error.ErrorCode;
import com.mall.seckill.core.properties.SeckillProperties;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MockPaymentChannelTest {

    private final SeckillProperties properties = new SeckillProperties();
    private final MockPaymentChannel channel = new MockPaymentChannel(properties);

    @Test
    void shouldVerifyValidSignature() {
        String body = "{\"payNo\":\"P-1\",\"amount\":10.00,\"status\":\"SUCCESS\"}";
        String signature = MockPaymentChannel.sign(properties.getPayment().getMockSecret(), body);

        channel.verifyCallback(body, signature);
    }

    @Test
    void shouldRejectTamperedBody() {
        String body = "{\"payNo\":\"P-1\",\"amount\":10.00,\"status\":\"SUCCESS\"}";
        String signature = MockPaymentChannel.sign(properties.getPayment().getMockSecret(), body);

        assertThatThrownBy(() -> channel.verifyCallback(body + " ", signature))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SIGN_INVALID));
    }

    @Test
    void shouldRejectBlankSignature() {
        assertThatThrownBy(() -> channel.verifyCallback("{}", " "))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SIGN_INVALID));
    }
}
