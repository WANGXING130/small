# 关单与库存回收

> 状态：当前实现
> 最后更新：2026-12-12
> 关联代码：`mall-domain-close`、`mall-domain-trade`、`mall-seckill-admin`、`mall-job`
> 关联文档：[seckill.md](seckill.md)、[trade.md](trade.md)、[operations.md](operations.md)

## 1. 总体设计

```text
下单事务提交
   → ORDER_CLOSE_NORMAL / ORDER_CLOSE_SECKILL 定时消息（只带 orderNo）
        → 独立 consumer group
             ├─ 已支付/已取消/不存在 → SKIP
             ├─ 未到期 → 按剩余时间重投
             ├─ 到期 → CAS 关单 + 回补库存
             └─ 临时异常 → RECONSUME_LATER → 重试耗尽进 DLQ

兜底：Job 每 5 分钟扫描“过期超过 60s 仍未关闭”的订单
```

延迟消息负责“准时”，Job 负责“消息丢失/消费者停机”的兜底，订单状态 CAS 负责“只关一次”。
`seckill.close.mq-enabled=false` 时使用 `NoopOrderClosePublisher`，完全退回 Job 扫描。

## 2. 两个独立 Topic

| 订单类型 | Topic | Consumer Group | 关单逻辑 |
|---|---|---|---|
| 普通 | `ORDER_CLOSE_NORMAL` | `order-close-normal-group` | DB CAS + 普通库存回补 |
| 秒杀 | `ORDER_CLOSE_SECKILL` | `order-close-seckill-group` | 用户+SKU 锁 + DB CAS + 秒杀库存回补 + Redis 终态 |

消息体只有 `orderNo`，消费者以 DB 为准重新查询，不携带业务快照。

## 3. 投递时机

订单事务内写 `outbox_event`（V10）：

- 普通订单：`NormalOrderService.create` 建单/明细后调用 `OrderCloseEventOutboxPort.append`；
- 秒杀订单：`SeckillOrderTxService.create` 建单/流水后调用同一端口；
- 事件与订单在同一 DB 事务内落库，避免“提交成功但消息没写”的窗口。

Job 的 `close-outbox-relay` 每 5s 扫描 pending 事件：

```java
OrderCreatedEvent payload = objectMapper.readValue(event.payload(), OrderCreatedEvent.class);
long delaySeconds = max(1, expireTime - now);
publisher.publish(payload.bizType(), payload.orderNo(), delaySeconds);
```

- 成功 `markSent`，指标 `close_outbox_relayed_total`；
- 失败 `retry_count + 1`、`next_retry_at` 退避，指标 `close_outbox_retry_total`；
- 超过 `outbox-max-attempts` 标记死信，指标 `close_outbox_dead_total`，触发 `CloseOutboxDead` 告警；
- relay 当前按单实例运行；多实例/XXL-Job 分片时需要租约或 `SKIP LOCKED`，否则可能重复投递；重复消息由关单消费者幂等兜底；
- 发送成功但标记失败时也可能重复投递，同样由消费者幂等处理；
- Job 的 `closeSeckillOrders` / `closeNormalOrders` 继续兜底。

## 4. 消费者

`OrderCloseConsumerConfiguration` 创建两个 `DefaultMQPushConsumer`，`maxReconsumeTimes=5`。

`OrderCloseMessageListener`：

| 结果 | 处理 |
|---|---|
| `CLOSED` / `SKIPPED` | ACK |
| `NOT_DUE` | 按剩余秒数重投，ACK |
| `RETRY`（秒杀锁忙） | `RECONSUME_LATER` |
| 异常 | `RECONSUME_LATER` |

重试耗尽后 RocketMQ 自动进入：

```text
%DLQ%order-close-normal-group
%DLQ%order-close-seckill-group
```

## 5. 普通订单关单

`NormalOrderCloseService` → `NormalOrderCancelTxService.cancel`：

1. 查订单：不存在或非待支付 → SKIP；未到期 → 重投；到期才关单；
2. 本地事务：状态 CAS `0 -> 2` + 按 skuId 升序回补 `inv_stock` + 写 `inv_stock_flow`（`CANCEL:{orderNo}:{skuId}`）；
3. CAS 失败（已支付/已取消）跳过；
4. 重复消息由 CAS 保证只回补一次；
5. commerce 切流后：单体 `mall-seckill-consumer` 设置 `COMMERCE_REMOTE_ENABLED=true`（`COMMERCE_SERVICE_URL` 指向 `mall-commerce`，共享 `INTERNAL_API_TOKEN`），`OrderCloseService` 的 `NormalOrderClosePort` 切换为 `mall-commerce-remote` 的 `HttpNormalOrderCloseAdapter`，调用 `POST /internal/commerce/orders/{orderNo}/close`；本地 `NormalOrderCloseService` 不再注册。新普通订单由 `mall-commerce` 的 `commerce_outbox_event` relay 投递 `ORDER_CLOSE_NORMAL`，并可通过 `COMMERCE_JOB_ENABLED=true` 启用 commerce 内置超时关单兜底；同时应关闭单体 `SECKILL_JOB_NORMAL_ORDER_ENABLED`。为避免重启 `mall-seckill-consumer` 后与 `mall-seckill` 双消费秒杀消息，commerce 窗口需使用按 topic 开关：`SECKILL_ORDER_CREATE_CONSUMER_ENABLED=false`、`ORDER_CLOSE_SECKILL_CONSUMER_ENABLED=false`、`ORDER_CLOSE_SECKILL_DLQ_CONSUMER_ENABLED=false`，只保留普通关单与普通 DLQ 消费。

## 6. 秒杀订单关单

`SeckillOrderCloseService` → `SeckillCancelService.cancelOne`：

1. 获取与消费者共用的用户+SKU 锁；拿不到锁返回 RETRY，由 MQ 重投；
2. DB CAS 取消 `seckill_order status 0 -> 2`；
3. DB 回补 `seckill_stock` + 写 `stock_flow`；
4. 事务成功后 Redis 终态只做一次 best-effort 写入：
   - `SUCCESS:orderNo` 或 `PENDING:<attempt>` → `CANCELLED:orderNo`；
   - 回补 Redis 库存、`ZREM pending`、`SADD processed`；
5. Redis 写失败不回滚 DB、不重试、不做补偿扫描，记录 `seckill_cancel_state_write_error_total`（告警 `SeckillCancelStateWriteError`）；
6. 结果查询/重复下单按 state 的 `orderNo` 查 DB（`uk_order_no`）兜底，并在状态不一致时尽力修复 Redis；`FAILED`/无 orderNo 不查 DB。

DB 是订单状态最终事实；Redis 终态只是加速和展示。

## 7. DLQ 与死信

`OrderCloseDlqConsumerConfiguration` 订阅两个 DLQ topic：

- 记录 `order_close_dead`，`msg_id` 唯一，重复投递忽略；
- 按消费组精确判断 `bizType`，秒杀死信不会记成普通订单；
- 指标 `order_close_dlq_total{bizType}`，告警 `OrderCloseDlq`；
- 日志 ERROR，可后续按 orderNo 人工重放。

## 8. 兜底 Job

`mall-job` 每 5 分钟扫描“过期超过 `fallback-grace-seconds=60` 仍未关闭”的订单：

- 普通订单：`NormalOrderTimeoutService.cancelExpired`；
- 秒杀订单：复用 `SeckillCancelService.cancelOne`；
- 扫描使用 `now - grace`，给 MQ 留出处理窗口；
- CAS 保证 MQ 与 Job 同时处理也只关一次。

消息丢失/消费者停机时，最长约 6 分钟收敛（5 分钟扫描 + 60s grace）。

## 9. 秒杀活动库存回收

`SeckillStockRecycleService` 由 `mall-job` 定时执行：

- 扫描预过滤：“已结束 + 有普通库存划拨 + 未回收 + 没有待支付秒杀订单”的活动；
- 默认延迟 `recycle-grace-seconds=1800`，建议覆盖普通订单支付超时；启动时若 `recycle-grace-seconds <= pay-timeout-seconds` 会打 WARN；
- 逐活动本地事务：
  1. 加载该活动全部 SKU；
  2. 对所有 SKU 的 `seckill_stock` 行执行 `SELECT ... FOR UPDATE`，阻断在途消费者继续扣减；
  3. 在锁内复查 `seckill_order status=0`：仍有未支付订单 → 放弃本轮（不 `markRecycled`，事务无变更）；
  4. `markRecycled` CAS（`stock_recycled 0->1`，status=3）；
  5. 剩余库存回补 `inv_stock`；写 `inv_stock_flow`（RECYCLE，type=3）、`stock_allocation`（direction=2）、`stock_flow`（type=4）；秒杀库存清零；
- 事务提交后清理 Redis `stock/state/processed/activity` key。

## 10. 活动取消（管理端）

```http
POST /api/v1/admin/seckill/activities/{activityId}/cancel
```

- 待开始/进行中/已结束但未回收（status 0/1/2/3）均可取消；已回收的重复调用幂等返回成功；
- 存在未支付秒杀订单时返回 409，避免关单回补到已清零的秒杀库存；
- 事务内先锁库存行，再标记 `status=4, stock_recycled=1`，剩余库存回补 `inv_stock`；
- 写 `CANCEL:{activityId}:{skuId}` 的库存流水与 `direction=2` 划拨记录，秒杀库存清零；
- 事务提交后清理 Redis key；重复取消幂等返回成功；
- 扫描时的 `NOT EXISTS` 只是预过滤；事务内“锁全部库存行 + 复查”才阻止扫描后新订单造成的竞态。

## 11. 配置

```yaml
seckill:
  order:
    pay-timeout-seconds: 900
  job:
    close-interval-ms: 300000
    close-batch: 200
    normal-close-interval-ms: 300000
    normal-close-batch: 200
    recycle-interval-ms: 60000
    recycle-batch: 50
    recycle-grace-seconds: 1800
  close:
    mq-enabled: true
    normal-topic: ORDER_CLOSE_NORMAL
    seckill-topic: ORDER_CLOSE_SECKILL
    producer-group: order-close-producer-group
    normal-consumer-group: order-close-normal-group
    seckill-consumer-group: order-close-seckill-group
    dlq-consumer-group: order-close-dlq-group
    max-reconsume-times: 5
    fallback-grace-seconds: 60
```

完整配置见根 [README](../README.md)。

## 12. 已知边界

1. 依赖 RocketMQ 定时消息能力；broker 只支持延迟等级时需取最近等级；
2. 消息体只带 orderNo，消费者多一次 DB 查询；
3. 死信目前只落表 + 告警，重放需脚本/人工；
4. Job 兜底不能关闭；普通订单量大时每单一条延迟消息会增加 broker 存储成本；
5. 关单消息使用有界异步队列，队列满时丢弃消息，由兜底 Job 关闭；
6. 秒杀关单 Redis 终态是 best-effort，DB 与 Redis 的短暂不一致由读路径按 DB 修复；
7. 活动回收 Job 默认单实例 Spring Scheduling，多副本需 XXL-Job 分片/锁。
