package com.mall.seckill.core.service.startup;

import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.seckill.core.repository.SeckillAttemptRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.DefaultApplicationArguments;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SeckillAttemptStartupCheckerTest {

    @Mock
    private SeckillAttemptRepository attemptRepository;

    private final SeckillProperties properties = new SeckillProperties();

    @Test
    void shouldPassWhenSchemaReady() {
        when(attemptRepository.schemaReady()).thenReturn(true);
        SeckillAttemptStartupChecker checker =
                new SeckillAttemptStartupChecker(attemptRepository, properties, 1);

        assertThatCode(() -> checker.run(new DefaultApplicationArguments()))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldFailFastWhenTableMissing() {
        SeckillAttemptStartupChecker checker =
                new SeckillAttemptStartupChecker(attemptRepository, properties, 0);

        assertThatThrownBy(() -> checker.run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("seckill_attempt table is missing");
    }

    @Test
    void shouldSkipWhenDisabled() {
        properties.getAttempt().setStartupCheck(false);
        SeckillAttemptStartupChecker checker =
                new SeckillAttemptStartupChecker(attemptRepository, properties, 0);

        assertThatCode(() -> checker.run(new DefaultApplicationArguments()))
                .doesNotThrowAnyException();
    }
}
