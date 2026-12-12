# XXL-Job 与监控告警实施说明

| 项目 | 内容 |
|---|---|
| 版本 | v1.0 |
| 日期 | 2026-12-03 |
| 状态 | XXL-Job 执行器 + Prometheus/Alertmanager |
| 范围 | Job 调度双模式、指标、告警规则 |

---

## 1. Job 双模式

`mall-job` 支持两种调度方式，通过 `seckill.job.mode` 切换：

| mode | 说明 |
|---|---|
| `scheduling`（默认） | Spring `@Scheduled` 单实例，适合本地/单机 |
| `xxl` | XXL-Job 执行器，由 xxl-job-admin 调度，适合多实例 |

两种模式共用 `JobTasks`，不会重复注册。

### 1.1 本地调度

```yaml
seckill:
  job:
    mode: scheduling
```

### 1.2 XXL-Job

```yaml
seckill:
  job:
    mode: xxl
    xxl:
      admin-addresses: http://xxl-job-admin:8080/xxl-job-admin
      access-token: change-me
      appname: mall-job-executor
      address: ""
      ip: ""
      port: 9999
      log-path: ./logs/xxl-job
      log-retention-days: 30
```

执行器 Handler 名称（在 xxl-job-admin 中配置）：

| Handler | 作用 |
|---|---|
| `seckillPendingRecovery` | pending 恢复 |
| `seckillPaymentReconcile` | 支付对账 |
| `seckillRefundState` | 秒杀退款 Redis 终态修复 |
| `seckillRefundStateRetry` | 瞬时死信任务重试 |
| `seckillAttemptCleanup` | 清理过期的 seckill_attempt |
| `seckillTradeReconcile` | 交易/库存对账 |
| `seckillCloseOrders` | 秒杀超时关单 |
| `normalOrderClose` | 普通订单超时关单 |
| `seckillActivityRecycle` | 活动结束库存回收 |

> xxl-job-admin 不在本项目内，生产/联调需单独部署并配置执行器地址；本地默认仍用 `scheduling`。

---

## 2. 指标

三个进程都开启 actuator + Prometheus：

| 进程 | 端口 | 指标地址 |
|---|---|---|
| service | 8080 | `/actuator/prometheus` |
| job | 18081 | `/actuator/prometheus` |
| consumer | 18082 | `/actuator/prometheus` |

自定义指标：

| 指标 | 含义 |
|---|---|
| `seckill_job_runs_total{job,result}` | Job 执行次数/成功失败 |
| `seckill_job_duration_seconds{job}` | Job 耗时 |
| `seckill_job_events_total{event}` | 业务事件数：关单、回收、恢复、支付对账异常等 |
| `mq_consume_failures_total{topic}` | 消费异常次数（仍 ACK） |
| `seckill_cancel_state_write_error_total` | DB 已取消但 Redis 终态写失败的关单数（读路径按 DB 兜底修复） |

事件名：

`pending_recovered`、`payment_anomaly`、`payment_fixed`、`payment_needs_refund`、`payment_stale_closed`、`trade_anomaly`、`seckill_closed`、`normal_closed`、`activity_recycled`、`seckill_attempt_cleaned`、`seckill_refund_state_success`、`seckill_refund_state_dead_retry_success`。

---

## 3. Prometheus / Alertmanager

启动：

```bash
docker compose --profile monitoring up -d prometheus alertmanager
```

| 组件 | 端口 | 说明 |
|---|---|---|
| Prometheus | 9090 | 抓取三个进程的 `/actuator/prometheus` |
| Alertmanager | 9093 | 接收 Prometheus 告警 |

配置：

- `monitoring/prometheus.yml`：抓取 `host.docker.internal:8080/18081/18082`；
- `monitoring/alert-rules.yml`：告警规则；
- `monitoring/alertmanager.yml`：webhook receiver 占位，生产替换为钉钉/企微/邮件等。

告警规则：

| 告警 | 条件 |
|---|---|
| `SeckillServiceDown` | 任一进程 `up == 0` 持续 1 分钟 |
| `SeckillJobFailed` | 5 分钟内 Job 失败次数 > 0 |
| `PaymentReconcileAnomaly` | 支付对账异常新增 |
| `TradeReconcileAnomaly` | 交易/库存对账异常新增 |
| `SeckillRefundStateDead` | 秒杀退款 Redis 状态任务进入死信 |
| `SeckillRefundStateDeadPermanent` | 死信原因变为永久不匹配，停止自动重试 |
| `OrderCloseDlq` | 延迟关单消息进入死信 |
| `OrderCloseMessageError` | 延迟关单消费异常持续 |
| `HighHttp5xx` | 5 分钟 5xx 比例 > 5% |

---

## 4. 本地验证

- `mvn test`：JobTasks 6 个单测（成功/失败/事件指标、退款状态修复/死信重试、attempt 清理事件、对账指标）；
- 启动后：
  - `localhost:18081/actuator/prometheus` 含 `seckill_job_runs_total`、`seckill_job_events_total`；
  - Prometheus 三个 target 均为 `up`；
  - 10 条告警规则成功加载；
  - Alertmanager `/-/ready` 返回 OK。

---

## 5. 已知边界

1. xxl-job-admin 未包含在 compose 中，需要外部部署；
2. 本地默认仍是单实例 Spring Scheduling，多副本必须切 `mode=xxl`；
3. Alertmanager receiver 是占位 webhook，未接真实通知渠道；
4. 指标为进程级，未做按活动/SKU 的细粒度标签，避免高基数；
5. 没有 Grafana 看板，指标可在 Prometheus 直接查询。

---

*文档结束*
