# Job、监控与对账

> 状态：当前实现
> 最后更新：2026-12-12
> 关联代码：`mall-job`、`mall-domain-payment`、`mall-domain-seckill`、`mall-seckill-admin`
> 关联文档：[close.md](close.md)、[payment.md](payment.md)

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

`spring.task.scheduling.pool.size=4`，pending/cleanup/关单/回收不再共用单线程；开启 30s 优雅关闭。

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

执行器 Handler：

| Handler | 作用 |
|---|---|
| `seckillPendingRecovery` | pending 恢复 |
| `seckillPaymentReconcile` | 支付对账 |
| `seckillRefundState` | 秒杀退款 Redis 终态修复 |
| `seckillRefundStateRetry` | 瞬时死信任务重试 |
| `seckillAttemptCleanup` | 清理过期 `seckill_attempt` |
| `seckillTradeReconcile` | 交易/库存对账 |
| `seckillCloseOrders` | 秒杀超时关单 |
| `normalOrderClose` | 普通订单超时关单 |
| `seckillActivityRecycle` | 活动结束库存回收 |
| `seckillActivityCreateStuckScan` | 活动创建超时扫描（标记 MANUAL_REVIEW，不自动修复） |
| `seckillActivityCreateReconcile` | 活动创建只读对账（ACTIVE 无划拨 / ABORTED 有划拨） |

> xxl-job-admin 不在本项目内，生产/联调需单独部署并配置执行器地址；本地默认仍用 `scheduling`。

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
| `seckill_job_events_total{event}` | 业务事件数 |
| `mq_consume_failures_total{topic}` | 消费异常次数（仍 ACK） |
| `seckill_cancel_state_write_error_total` | DB 已取消但 Redis 终态写失败 |
| `seckill_refund_state_total{result}` | 秒杀退款状态修复结果 |

事件名：`pending_recovered`、`payment_anomaly`、`payment_fixed`、`payment_needs_refund`、`payment_stale_closed`、`trade_anomaly`、`seckill_closed`、`normal_closed`、`activity_recycled`、`activity_create_stuck`、`activity_create_reconcile_anomaly`、`seckill_attempt_cleaned`、`seckill_refund_state_success`、`seckill_refund_state_dead_retry_success`。

## 3. Prometheus / Alertmanager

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
| `ActivityCreateStuck` | 活动创建超时扫描标记 MANUAL_REVIEW |
| `ActivityCreateReconcileAnomaly` | 活动创建只读对账发现 ACTIVE 无划拨 / ABORTED 有划拨等 |
| `PaymentReconcileAnomaly` | 支付对账异常新增 |
| `TradeReconcileAnomaly` | 交易/库存对账异常新增 |
| `SeckillRefundStateDead` | 秒杀退款 Redis 状态任务进入死信 |
| `SeckillRefundStateDeadPermanent` | 死信原因变为永久不匹配，停止自动重试 |
| `OrderCloseDlq` | 延迟关单消息进入死信 |
| `OrderCloseMessageError` | 延迟关单消费异常持续 |
| `SeckillCancelStateWriteError` | DB 已取消但 Redis 终态写失败 |
| `HighHttp5xx` | 5 分钟 5xx 比例 > 5% |

## 4. 交易/库存对账

`TradeReconcileService` 是秒杀链路的**报告型对账**，只发现异常并告警，不自动改数据。

原因：秒杀库存、state、pending 之间存在在途窗口，自动修复容易误伤；先保证异常可见，再由恢复 Job/人工处理。

由 `mall-job` 定时执行（默认 60s，单轮最多 50 个活动），检查：

| 检查 | 说明 |
|---|---|
| Redis 库存为负 | `seckill:stock` < 0 |
| Redis 库存 > DB 库存 | `seckill:stock` > `seckill_stock.stock` |
| DB 库存行缺失 | Redis 有库存但 `seckill_stock` 没有对应行 |
| 活动进行中但 Redis 库存 key 缺失 | DB 库存 > 0 且当前时间在活动窗口内 |
| 陈旧 PENDING | pending ZSet 中超过 `2 × pending.timeout` 且 state 仍为 PENDING |

活动范围：已预热且最近的活动；按 `id > cursor` 游标分页，避免固定扫描前 N 条造成饥饿。

输出：WARN 日志含 activityId/skuId/Redis 值/DB 值或 member；汇总 `TradeReconcileResult(activities, anomalies)`。

## 5. 支付对账与退款状态修复

- `PaymentReconcileService` 每 60s 扫描“支付记录已支付、业务订单不是已支付”；订单仍待支付时自动补 PAID，订单已取消/退款/缺失时只告警；
- 秒杀退款 Redis 终态由 `seckill_refund_task` 在事务提交后异步修复；Job 每 30s 处理 PENDING，失败按退避重试，耗尽置 DEAD 并告警；
- 瞬时原因（Redis/锁）的死信由 5 分钟 Job 再尝试，永久原因写 `DEAD_PERMANENT:...`，停止无限重试。

详见 [payment.md](payment.md)。

## 6. 本地验证

- `mvn -B -ntp -Dapi.version=1.44 test`：全量单测 + Testcontainers；测试数量和用例列表见根 [README](../README.md)；
- `JobTasksTest` 覆盖成功/失败/事件指标、退款状态修复/死信重试、attempt 清理、对账指标；
- 启动后检查：
  - `localhost:18081/actuator/prometheus` 含 `seckill_job_runs_total`、`seckill_job_events_total`；
  - Prometheus 三个 target 均为 `up`；
  - 告警规则成功加载；
  - Alertmanager `/-/ready` 返回 OK。

## 7. 已知边界

1. xxl-job-admin 未包含在 compose 中，需要外部部署；
2. 本地默认单实例 Spring Scheduling，多副本必须切 `mode=xxl`；
3. Alertmanager receiver 是占位 webhook，未接真实通知渠道；
4. 指标为进程级，未做按活动/SKU 的细粒度标签，避免高基数；
5. 交易/库存对账只报告，不自动修复；单轮有活动数量上限，超大活动集需要多轮或分片；
6. 交易对账只检查最近活动，历史活动依赖回收后清理；不检查业务订单与支付单（由支付对账负责）；
7. 没有 Grafana 看板，指标可在 Prometheus 直接查询。
