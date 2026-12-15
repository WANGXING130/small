package com.mall.job;

import com.mall.close.outbox.CloseOutboxRelayService;
import com.mall.infra.properties.CloseProperties;
import com.mall.infra.properties.JobProperties;
import com.mall.infra.properties.PaymentProperties;
import com.mall.payment.entity.PaymentReconcileResult;
import com.mall.payment.service.PaymentOutboxRelayService;
import com.mall.payment.service.PaymentReconcileService;
import com.mall.seckill.core.entity.TradeReconcileResult;
import com.mall.seckill.core.properties.SeckillProperties;
import com.mall.seckill.core.service.job.SeckillAttemptCleanupService;
import com.mall.seckill.core.service.close.SeckillCancelService;
import com.mall.seckill.core.service.job.SeckillPendingRecoveryService;
import com.mall.seckill.core.service.refund.SeckillRefundStateService;
import com.mall.seckill.admin.SeckillActivityCreateMonitorService;
import com.mall.seckill.admin.SeckillStockRecycleService;
import com.mall.seckill.core.service.job.TradeReconcileService;
import com.mall.trade.service.NormalOrderTimeoutService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JobTasksTest {

    @Mock
    private SeckillCancelService cancelService;
    @Mock
    private NormalOrderTimeoutService normalOrderTimeoutService;
    @Mock
    private SeckillStockRecycleService stockRecycleService;
    @Mock
    private SeckillPendingRecoveryService pendingRecoveryService;
    @Mock
    private PaymentReconcileService paymentReconcileService;
    @Mock
    private PaymentOutboxRelayService paymentOutboxRelayService;
    @Mock
    private SeckillRefundStateService seckillRefundStateService;
    @Mock
    private SeckillAttemptCleanupService attemptCleanupService;
    @Mock
    private TradeReconcileService tradeReconcileService;
    @Mock
    private CloseOutboxRelayService closeOutboxRelayService;
    @Mock
    private SeckillActivityCreateMonitorService activityCreateMonitorService;

    private final SeckillProperties seckillProperties = new SeckillProperties();
    private final PaymentProperties paymentProperties = new PaymentProperties();
    private final JobProperties jobProperties = new JobProperties();
    private final CloseProperties closeProperties = new CloseProperties();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private JobTasks tasks;

    @BeforeEach
    void setUp() {
        tasks = new JobTasks(cancelService, normalOrderTimeoutService, stockRecycleService,
                pendingRecoveryService, paymentReconcileService, paymentOutboxRelayService,
                seckillRefundStateService,
                attemptCleanupService, tradeReconcileService, closeOutboxRelayService,
                activityCreateMonitorService, seckillProperties, paymentProperties,
                jobProperties, closeProperties, registry);
    }

    @Test
    void shouldRecordSuccessAndEventMetrics() {
        when(cancelService.cancelExpired(jobProperties.getCloseBatch(),
                    closeProperties.getFallbackGraceSeconds())).thenReturn(3);

        int count = tasks.closeSeckillOrders();

        assertThat(count).isEqualTo(3);
        assertThat(registry.find("seckill_job_runs_total")
                .tags("job", "seckill-close", "result", "success").counter().count())
                .isEqualTo(1.0);
        assertThat(registry.find("seckill_job_events_total")
                .tag("event", "seckill_closed").counter().count())
                .isEqualTo(3.0);
    }

    @Test
    void shouldRecordErrorWhenTaskFails() {
        when(cancelService.cancelExpired(jobProperties.getCloseBatch(),
                    closeProperties.getFallbackGraceSeconds()))
                .thenThrow(new IllegalStateException("boom"));

        assertThatThrownBy(tasks::closeSeckillOrders).isInstanceOf(IllegalStateException.class);

        assertThat(registry.find("seckill_job_runs_total")
                .tags("job", "seckill-close", "result", "error").counter().count())
                .isEqualTo(1.0);
    }

    @Test
    void shouldProcessSeckillRefundStates() {
        when(seckillRefundStateService.processPending(
                paymentProperties.getRefundStateBatch())).thenReturn(2);

        int count = tasks.processSeckillRefundStates();

        assertThat(count).isEqualTo(2);
        assertThat(registry.find("seckill_job_events_total")
                .tag("event", "seckill_refund_state_success").counter().count())
                .isEqualTo(2.0);
    }

    @Test
    void shouldRetryDeadSeckillRefundStates() {
        when(seckillRefundStateService.retryDead(
                paymentProperties.getRefundStateBatch())).thenReturn(1);

        int count = tasks.retryDeadSeckillRefundStates();

        assertThat(count).isEqualTo(1);
        assertThat(registry.find("seckill_job_events_total")
                .tag("event", "seckill_refund_state_dead_retry_success").counter().count())
                .isEqualTo(1.0);
    }

    @Test
    void shouldCleanupSeckillAttempts() {
        when(attemptCleanupService.cleanup()).thenReturn(3);

        int count = tasks.cleanupSeckillAttempts();

        assertThat(count).isEqualTo(3);
        assertThat(registry.find("seckill_job_events_total")
                .tag("event", "seckill_attempt_cleaned").counter().count())
                .isEqualTo(3.0);
    }

    @Test
    void shouldRelayCloseOutbox() {
        when(closeOutboxRelayService.relay(closeProperties.getOutboxBatch())).thenReturn(2);

        int count = tasks.relayCloseOutbox();

        assertThat(count).isEqualTo(2);
        assertThat(registry.find("seckill_job_events_total")
                .tag("event", "close_outbox_relayed").counter().count())
                .isEqualTo(2.0);
    }

    @Test
    void shouldRelayPaymentOutbox() {
        when(paymentOutboxRelayService.relay(paymentProperties.getOutboxBatch())).thenReturn(2);

        int count = tasks.relayPaymentOutbox();

        assertThat(count).isEqualTo(2);
        assertThat(registry.find("seckill_job_events_total")
                .tag("event", "payment_outbox_relayed").counter().count())
                .isEqualTo(2.0);
    }

    @Test
    void shouldRecordReconcileMetrics() {
        when(paymentReconcileService.reconcile(paymentProperties.getReconcileBatch()))
                .thenReturn(new PaymentReconcileResult(2, 1, 1));
        when(tradeReconcileService.reconcile(jobProperties.getTradeReconcileBatch()))
                .thenReturn(new TradeReconcileResult(5, 2));

        assertThat(tasks.reconcilePayments().anomalies()).isEqualTo(2);
        assertThat(tasks.reconcileTrade().anomalies()).isEqualTo(2);

        assertThat(registry.find("seckill_job_events_total")
                .tag("event", "payment_anomaly").counter().count()).isEqualTo(2.0);
        assertThat(registry.find("seckill_job_events_total")
                .tag("event", "trade_anomaly").counter().count()).isEqualTo(2.0);
    }
}
