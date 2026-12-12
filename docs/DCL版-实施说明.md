# DCL 版实施说明

| 项目 | 内容 |
|---|---|
| 版本 | v1.1 |
| 日期 | 2026-12-10 |
| 状态 | 当前实现 |
| 取代 | 《方案 A 实施说明》中的 lock/processed Set/失败回查/补偿重投部分 |

---

## 1. 设计取舍

| 项 | DCL 版 |
|---|---|
| 幂等键 | `(activityId, skuId, userId)` |
| 消息 ID | 服务端生成的 attempt |
| Redis 状态 | `PENDING:<attempt>` / `SUCCESS:orderNo` / `FAILED` / `CANCELLED:orderNo` / `REFUNDED:orderNo` |
| 去重 | `processed` Set，member=attempt |
| 待处理清单 | `pending` ZSet，member=`userId:attempt`，score=预占时间 |
| 消费者 | 用户+SKU 锁 + DCL + DB 事务 |
| MQ 重试 | **不重试**，异常直接 ACK |
| 补偿 | **超时恢复 Job**，按 DB 事实修复 |
| 自动回滚 | **移除** |
| 发送失败 | 保持 PENDING，由恢复 Job 到期后按 DB 事实置失败并回补库存 |
| 消息丢失 | pending 清单 + 恢复 Job 收敛 |
| 正确性兜底 | DB 条件扣减 + active 唯一键 + 失败回查 + 读修复 |

---

## 2. Redis key

| key | 类型 | 说明 |
|---|---|---|
| `seckill:stock:{aid:skuId}` | String | 剩余库存 |
| `seckill:state:{aid:skuId}` | Hash | field=userId，value=状态 |
| `seckill:processed:{aid:skuId}` | Set | 终态 attempt，去重 |
| `seckill:pending:{aid:skuId}` | ZSet | 未结案预占，member=`userId:attempt` |
| `seckill:lock:<activityId>:<skuId>:<userId>` | String | 用户+SKU 锁，不做 hash tag |
| `seckill:activity:{aid}` | Hash | 活动快照 |
| `seckill:token:{aid:skuId}:{userId}` | String | 动态令牌 |

stock/state/processed/pending 共用 `{aid:skuId}` 同槽，保证在同一个 Lua 中原子操作。

锁 key 存放在独立的单节点 Redis（默认 `localhost:6380`），不参与库存 Lua；锁 Redis 不做 HA/持久化，
它不可用时消费者、关单、恢复 Job 和退款状态修复的锁获取失败，最终由 DB 唯一键和状态机兜底。

---

## 3. 预占

`seckill_state_deduct.lua`，原子完成：

- state 为 `PENDING` / `PENDING:*` / `SUCCESS:*` → 直接返回；
- `FAILED` → 允许重试；
- `CANCELLED:*` → 按 `release_quota` 决定是否允许重试；
- 库存不足 → `SOLD_OUT`；
- 新请求：`DECR` 库存、`HSET state PENDING:<attempt>`、`ZADD pending now userId:attempt`，设置 TTL，返回 `PENDING:<attempt>`。

服务端只有在返回值等于 `PENDING:<本次attempt>` 时才发送 MQ，避免并发请求重复发送。

发送失败不回滚、不重发：state 保持 PENDING，pending 清单保留，由恢复 Job 在超时后处理。

---

## 4. 消费者

```
1. SISMEMBER processed attempt → 命中直接 ACK
2. HGET state：
   - 缺失 → 丢弃并 ACK（不建单）
   - 非 PENDING → 丢弃并 ACK
   - PENDING 属于其他 attempt → 丢弃并 ACK
3. SET NX PX 获取用户+SKU 锁；短暂重试仍失败 → 保留 pending，ACK
4. 锁内 DCL：重复 1、2
5. 查 DB active 订单：
   - 已存在 → 按订单状态收敛
6. DB 事务建单
   - 成功 → 按订单状态收敛
   - 失败 → 再查 active 订单
       - 有单 → 按订单状态收敛
       - 无单 → claimFailed：ORDERED → 按订单状态；FAILED/ALREADY_FAILED → markFailed
       - claim 自身 DB 异常 → 保留 PENDING，恢复 Job 下一轮重读
7. 锁释放；ACK
```

失败策略：

| 情况 | 处理 |
|---|---|
| 重复消息（同 attempt） | processed Set / state 拦截 |
| 锁忙 | 短暂重试；仍忙保留 pending，不下终态 |
| state 缺失 | 丢弃，ACK；由恢复 Job 按 pending 清单修复 |
| state 属于其他 attempt | 丢弃，ACK |
| DB 事务失败但已有 active 订单 | 按订单状态收敛 |
| 无单 | claimFailed：ORDERED → 按订单状态；FAILED → Failed + 回补 Redis |
| commit 结果未知 | claimFailed 通过 attempt 主键读回已提交的 ORDERED，不会写 FAILED |
| claim 自身 DB 异常 | 保留 PENDING，恢复 Job 下一轮重读 |
| 时间限制 | `@Transactional(timeout=5)` 语句级超时；单体阶段不全局设置 `innodb_lock_wait_timeout=3`，拆出秒杀服务后由其 DataSource 设置 |
| 其他异常 | 记录日志，ACK（不重试），pending 清单兜底 |

---

## 5. Lua 终态

- `PENDING:<attempt>` → `SUCCESS:orderNo`：`SADD processed attempt`，`ZREM pending`；
- `PENDING:<attempt>` → `FAILED`：`INCR` 库存（stock key 不存在时不重建），`SADD processed attempt`，`ZREM pending`；
- `SUCCESS:orderNo` 或 `PENDING:<attempt>` → `CANCELLED:orderNo`：`INCR` 库存（stock key 不存在时不重建），`SADD processed attempt`，`ZREM pending`。
- `PENDING:<attempt>` → `REFUNDED:orderNo`：只写终态、`SADD processed attempt`、`ZREM pending`，**不回补秒杀库存**。

所有终态写入都要求 attempt 精确匹配（滚动升级期间兼容旧的 `PENDING`），避免重复回补和陈旧消息误写。

---

## 6. 恢复 Job（mall-job）

`SeckillPendingRecoveryService` 扫描预热活动的 pending ZSet，处理 `score <= now - timeout-millis` 的成员：

| state | DB 事实 | 处理 |
|---|---|---|
| SUCCESS / FAILED / CANCELLED / REFUNDED | - | 正常已由终态脚本移除；残留成员在锁内按 DB 事实与 processed 判定，未结案才回补 |
| 缺失 / 已被新 attempt 接管 | 该 attempt 有活跃订单 | 加锁后补写 `SUCCESS:orderNo`（仅 state 为空时），不回补库存 |
| 缺失 / 已被新 attempt 接管 | 该 attempt 订单已取消 | 加锁后补写 `CANCELLED:orderNo` 并回补库存 |
| 缺失 / 已被新 attempt 接管 | 该 attempt 订单已退款 | 加锁后补写 `REFUNDED:orderNo`，不回补秒杀库存 |
| 缺失 / 已被新 attempt 接管 | 用户已有其他 attempt 的活跃订单 | 加锁后回补旧成员；state 仍为空时才写 `SUCCESS:该订单号` |
| 缺失 / 已被新 attempt 接管 | 无订单 | 加锁后幂等回补库存并清理成员；stock key 不存在时只清理、不重建 |
| PENDING（属于当前 attempt） | 该 attempt 有活跃订单 | markSuccess |
| PENDING（属于当前 attempt） | 该 attempt 订单已取消 | markCancelled（PENDING → CANCELLED + 回补库存） |
| PENDING（属于当前 attempt） | 该 attempt 订单已退款 | markRefunded（PENDING → REFUNDED，不回补库存） |
| PENDING（属于当前 attempt） | 用户已有其他 attempt 的活跃订单 | supersede：回补本 attempt 库存，写 `SUCCESS:其他订单号` |
| PENDING（属于当前 attempt） | 无订单、无 attempt | 锁内 claim FAILED → markFailed 并回补库存 |
| PENDING（属于其他 attempt） | - | 锁内按 DB 事实结算旧成员；未结案则回补，不覆盖新 state |

不再重投。Job 与消费者共用用户+SKU 锁，PENDING 的订单检查、attempt 检查和 claim 全部在锁内执行；state 缺失/被新 attempt 接管的修复也在锁内执行，避免与在途消费事务交叉。

所有“按订单收敛”都先比较 `order.attempt_id` 与当前 attempt：不一致说明 state 丢失后用户重试过，本次预占是多余的，必须用 `supersede` 释放库存并写回旧订单终态，不能 `markSuccess` 吞掉这份预占。repair/supersede 只在 state 仍为空时补写目标状态，不会覆盖并发新 attempt 的 PENDING。

state/processed 是 key 级 TTL：`markRefunded`、修复和 supersede 脚本只延长 TTL（`PTTL` 不足时才 `EXPIRE`），目标值为 `活动结束 + state.retention-hours`；否则一次早退款会把活动进行中其他用户的 state 提前删掉。

### 6.1 DB attempt 抢占

`seckill_attempt` 表以 `attempt_id` 为唯一键，只有两个状态：

```text
1 ORDERED  消费者建单事务已提交
2 FAILED   消费者事务失败或恢复 Job 判失败
```

- 消费者建单事务内插入 `ORDERED`，与订单同事务提交；
- 消费者事务失败、恢复 Job 判失败时插入 `FAILED`；
- 唯一键冲突说明另一方已经抢占：
  - 已存在 `ORDERED` → 按 orderNo 再查订单状态（active/cancelled/refunded）；
  - 已存在 `FAILED` → 以失败处理，`markFailed`；
- 消费者晚于 Job 失败提交时，`ORDERED` 插入会冲突，整个订单事务回滚，不会出现“DB 有单、Redis FAILED”；
- Job 判失败不再依赖“查不到未提交订单”的瞬时可见性，由 DB 唯一键仲裁；
- PENDING 状态读取 attempt 收敛：FAILED → `markFailed`；ORDERED → 按 orderNo 再查订单，active/cancelled/refunded 分别写 SUCCESS/CANCELLED/REFUNDED；
- 活跃订单的 `attempt_id` 与当前 attempt 不一致时，走 `supersede`（回补多余预占 + 写回旧订单终态），不按当前 attempt 写 SUCCESS；
- 消费者 Handler、恢复 Job、结果查询和下单幂等判断都会读取 attempt，避免 DB 已 FAILED 而 API 长期 PENDING。

建单事务 `timeout=5` 是语句级超时：JdbcTemplate 会按剩余事务时间设置 queryTimeout，但连接获取/提交/GC 不在其中。单体阶段不把 `innodb_lock_wait_timeout=3` 设到共享数据源，避免误伤关单/支付/对账；拆出秒杀服务后由秒杀自己的 DataSource 设置。正确性仍由 attempt 唯一键保证；commit 结果未知时 claimFailed 会读回已提交的 ORDERED，只有 claim 自身写不进去才保留 PENDING。恢复 Job 扫描间隔 60 秒，不再重投，最坏收敛约 `timeout + scan-interval`（~75s）。

V6/V7/V8 只由 `mall-seckill-service` 的 Flyway 执行；consumer/job 的 Flyway 为 false，部署时必须先启动 service 完成迁移，再启动 consumer/job，并确认应用账号对 `seckill_attempt` 有 SELECT/INSERT 权限。consumer/job 启动时会检查实际列（最多等待 60 秒），缺失则启动失败，避免运行期才报错。

尝试表清理 Job 默认每 10 分钟执行，单轮最多 10 批、每批 5000 行。主路径按活动结束时间清理：只处理 `activity.end_time + state.retentionHours < now` 且 `attempt.created_at < cutoff` 的行；删除前再确认该用户 state 字段和 pending 成员都不存在，因此活动窗口不再受固定 retention 限制，state/pending 存活期间也不会删。`retention-days` 只用于孤儿 attempt 兜底。V8 增加 `(activity_id, created_at)` 索引。活动回收按 `state → pending → processed → stock` 顺序删除 key。

查询接口另有读修复：PENDING 超时后直接查 DB 活跃订单，有单返回 SUCCESS 并补齐 Redis 状态；若订单属于其他 attempt，则释放当前多余预占，而不是 `markSuccess`。

回收活动时按 `state → pending → processed → stock` 的顺序删除 key，先关状态入口，避免在途消费者把已删除的库存 key 重新写出来。

---

## 7. 关单

主链路：下单事务提交后向 `ORDER_CLOSE_SECKILL` 发送定时消息（延迟 = `expire_time - now`），由独立 consumer group 消费：

- 获取同一把用户+SKU 锁（与消费者共用）；
- DB CAS 取消 + DB 库存回补 + 流水；
- Redis `SUCCESS:orderNo` 或 `PENDING:<attempt>` → `CANCELLED:orderNo` + 库存回补 + `ZREM pending`；
- 拿不到锁返回 RETRY，消费失败重投，重试耗尽进入 DLQ 并落 `order_close_dead`；
- DB CAS + 库存回补成功后，Redis 终态只做一次 best-effort 写入；失败记录 `seckill_cancel_state_write_error_total`（告警 `SeckillCancelStateWriteError`），不回滚 DB、不重试、不做补偿扫描。
- 结果查询和重复下单按 state 的 orderNo 查 DB（走 `uk_order_no`）：DB 已是 CANCELLED/REFUNDED 时返回 DB 状态，并 best-effort 修复 Redis；FAILED/无 orderNo 不查 DB。

兜底：Job 每 5 分钟扫描“过期超过 60s 仍未关闭”的订单，复用同一套 `SeckillCancelService.cancelOne`；Redis 终态写失败由读路径按 DB 事实兜底。消息丢失/消费者停机时最长约 6 分钟收敛（5 分钟扫描间隔 + 60s grace）。详见 [延迟关单-实施说明](延迟关单-实施说明.md)。

---

## 8. 配置

```yaml
seckill:
  state:
    retention-hours: 72
  lock:
    enabled: true
    lease-millis: 15000
    redis:
      host: localhost
      port: 6380
      database: 0
      timeout-millis: 2000
  pending:
    timeout-millis: 15000
    scan-interval-ms: 60000
    batch: 200
  attempt:
    retention-days: 30
    clean-batch: 5000
    clean-interval-ms: 600000
    startup-check: true
  order:
    pay-timeout-seconds: 900
  cancel:
    release-quota: true
```

- 无 auto-rollback、无锁等待/续期；
- processed Set TTL 复用 `state.retention-hours`；state 的终态/修复写入只延长 TTL，目标为 `活动结束 + retention`；
- 锁租约 15s 必须大于事务 p99；单体阶段不全局设置 `innodb_lock_wait_timeout=3`，拆出秒杀服务后由其 DataSource 设置。

---

## 9. 已知边界

1. **发送失败/消息丢失**：由 pending 清单 + 恢复 Job 收敛，最长收敛时间约为 `scan-interval + timeout-millis`（默认 ~75s）；到期无订单/无 ORDERED 时锁内 claim FAILED 并回补库存，不再重投。
2. **锁忙**：消费者短暂重试，仍忙保留 pending；持锁者崩溃时锁 15s 后自动释放，由 Job 在锁内收敛。
3. **锁租约**：DB 事务超过 lease 时另一个消费者可进入；state 要求 attempt 精确匹配 + attempt 唯一键兜底，最多把本可成功的单判失败，不会产生重复订单。
4. **state 缺失 / 被新 attempt 接管**：Job 在用户锁内按 DB 事实补写终态或幂等回补库存；旧成员与当前 attempt 不一致时先 `supersede` 释放旧预占，不覆盖新 state。查询可回落 DB。stock key 已不存在时只清理 pending、不重建库存（FAILED/CANCELLED 回补同样遵守该规则）。
5. **FAILED 误判**：`seckill_attempt` 唯一键仲裁后，消费者已提交订单时 Job 不能抢占 FAILED；残余风险主要是 attempt 表本身异常或 Redis 终态写入失败，由恢复 Job 重扫/对账收敛。
6. **主 Redis 不可用**：秒杀状态/库存无法自愈，依赖主 Redis 高可用；锁 Redis 为单节点、不做 HA，锁不可用时依靠 DB 唯一键和状态机兜底。
7. **秒杀建单消费链路无 MQ 重试/DLQ**：瞬时失败直接 claim FAILED，用户重试；只有消息未被可靠处理时才留给 Job。延迟关单链路另有独立 DLQ。
8. **Redis 发号器**：`RedisIdWorker` 用 `INCR icr:<prefix>:<yyyyMMdd>` 生成“秒级时间戳 + 当日序列”，计数器依赖 Redis 持久化且不能被淘汰；Redis 数据丢失/淘汰会让序列从 1 重新开始，极端情况下可能重复，由 `order_no/pay_no/refund_no` 唯一键兜底，必要时重试。不同业务保留 `S/N/P/R` 字符串前缀，数字部分不包含前缀；订单/支付/退款号均在 DB 事务外生成，避免持有行锁时等待 Redis INCR，事务回滚/幂等重放会消耗未使用的号码，可接受。
9. **pending 扫描窗口**：只扫描 `end_time > now - 1 天` 且已预热的活动；Job 长期停机超过该窗口时，残留 pending 依赖活动回收清理。
10. **Job 调度**：`mall-job` 使用 `spring.task.scheduling.pool.size=4`，并开启 30s 优雅关闭；pending/cleanup/关单/回收不再共用单线程，同时给 Hikari 连接池留余量。生产可切 XXL-Job 分片。
11. **关单 Redis 终态**：DB CAS 成功后只 best-effort 写一次 Redis；失败记录 `seckill_cancel_state_write_error_total`，不回滚 DB、不重试、不做补偿扫描。结果查询和重复下单按 state.orderNo 查 DB 兜底（FAILED 不查），并在状态不一致时尽力修复 Redis。

---

## 10. 本地验证（2026-12-10）

- `mvn test`：**244 个单元测试 + 25 个 Testcontainers**（共 269 个用例；本地无 Docker 时集成测试自动跳过，CI 全量执行；seckill 全部仓储已迁移 MyBatis mapper，构造器注入统一为 Lombok `@RequiredArgsConstructor`）；新增 Redis Lua 集成测试覆盖 state TTL 只延长、旧 attempt 预占回补、supersede；RedisIdWorker 覆盖秒级位布局、并发唯一性、跨日序列、计数器 TTL 与溢出保护；关单读路径覆盖 Redis 终态与 DB 不一致时按 orderNo 查 DB 兜底并修复 Redis，FAILED 不查 DB；新增 ArchUnit 架构护栏、跨域 port 提取与应用装配冒烟测试；
- 真实 Redis 上验证修复 Lua 五个分支：缺失态回补、重复执行不重复回补、state 已存在跳过、补写 `SUCCESS`、stock key 缺失返回 2 不重建；
- **消息丢失恢复演练（简化前基线）**：停 broker → 下单返回 PENDING（DB 0 单、stock−1、pending 成员在）→ 启动 broker → Job 按 DB 事实收敛；简化后不再重投，预期为到期 claim FAILED、回补库存，用户可重试；终态后 pending 清空、processed Set 命中；
- 回归：冒烟、超卖（10/90）、同用户并发（20 请求 1 单）通过；普通下单/超时关单/库存回收未改动。

### 10.1 架构护栏

`ArchitectureBoundaryTest`（ArchUnit）随 `mall-seckill-service` 测试执行，跨域 repository/entity 访问是硬规则：

- `seckill.core.redis` 不得依赖 `seckill.core.service`；
- 各域不得直接访问其他域的 repository/entity；
- `@Transactional` 方法只能在 service/tx 层，`JdbcTemplate` 只能在 repository 层，controller 只能在 web 层。

跨域访问已收敛到 service/port：

- `ProductSkuService`（trade）替代商品 SKU repository；
- `PayableOrderPort`（`payment.api`）由普通/秒杀订单适配器实现，`PaymentOrderGateway` 不再直连 repository；
- `SeckillOrderQueryPort`（`seckill.api`）供 `RefundStockService` 读取 sku/quantity；
- `InventoryAllocationPort`（`trade.api`）负责库存回收回补普通库存；
- `NormalOrderCloseService` 归入 trade，`CloseResult` 移到 `close.api`。

---

*文档结束*
