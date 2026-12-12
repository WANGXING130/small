> **历史文档（2026-11）**：当前实现已切换为 DCL 简化版，见 [../seckill.md](../seckill.md)。
> 本文保留方案 A 的 attempt-in-state、pending 补偿、MQ 重试与自动回滚设计，供对比；版本演进见 [../seckill-evolution.md](../seckill-evolution.md)。

# 方案 A 实施说明：无 requestId 的状态机秒杀

| 项目 | 内容 |
|---|---|
| 版本 | v1.1 |
| 日期 | 2026-11-30 |
| 状态 | 已实现并本地验证 |
| 取代 | 设计文档 v1.1 中基于 requestId 的幂等实现 |
| 关联 | 《秒杀商城系统设计文档》《秒杀商城实施执行计划》《P0-04 技术验证报告》 |

> v1.1 变更：保留 state 内的 attempt 作为权威归属；新增 processed attempt Set 作为终态去重优化；新增按 `(aid, skuId, userId)` 的 Redis 分布式锁，用于减少重复 DB 事务；DB 条件更新、active 唯一键与失败回查仍是正确性兜底。

---

## 1. 变更摘要

| 项 | 旧方案（v1.1） | 方案 A（当前） |
|---|---|---|
| 幂等键 | 客户端 requestId | 服务端 `(activityId, skuId, userId)` + 服务端 attempt |
| Redis 购买者 | `buyers` Set | `state` Hash（每用户状态） |
| 请求结果 | `seckill:result:{requestId}` | state Hash 内的状态值 |
| 发送异常 | 立即回滚 Redis + 置 FAIL | **不回滚，保持 PENDING，由补偿重投** |
| 消息内容 | requestId | attempt |
| 消费者幂等 | 按 requestId 查单 | state attempt + processed attempt Set + DB active 唯一键 |
| 并发控制 | 无锁，DB 仲裁 | 用户级 Redis 锁（优化）+ DB 条件更新/唯一键兜底 |
| 取消后重抢 | DB `uk_aid_sku_user` 永久唯一，实际无法重抢 | `active_user_key` 仅对进行中/已支付订单唯一，可重抢 |
| 结果查询 | `requestId` | `activityId + skuId + userId` |

---

## 2. 状态模型

### 2.1 Redis key

与库存 key 同一 hash tag，保证 Cluster 同槽：

| key | 类型 | 说明 |
|---|---|---|
| `seckill:stock:{aid:skuId}` | String | 剩余库存 |
| `seckill:state:{aid:skuId}` | Hash | field=`userId`，value=状态 |
| `seckill:pending:{aid:skuId}` | ZSet | member=`userId:attempt`，score=时间戳 |
| `seckill:processed:{aid:skuId}` | Set | 已进入终态的 attempt，去重优化 |
| `seckill:lock:{aid:skuId}:{userId}` | String | 消费者用户级锁，SET NX PX |
| `seckill:activity:{aid}` | Hash | 活动快照，含 start/end/release_quota |
| `seckill:token:{aid:skuId}:{userId}` | String | 动态令牌，TTL 60s |

### 2.2 状态值

```
PENDING:attempt
SUCCESS:attempt:orderNo
FAILED:attempt
CANCELLED:attempt:orderNo
```

`attempt` 由服务端在**新尝试**时生成（UUID），客户端无需感知；用于丢弃旧尝试的迟到消息。

### 2.3 TTL

- 状态 Hash TTL = 活动结束 + `seckill.state.retention-hours`（默认 72 小时）；
- 必须大于 MQ 消息保留时间，避免状态过期后旧消息二次消费造成二次扣减；
- 结果查询在 state 缺失时回源 DB。

---

## 3. 原子 Lua

### 3.1 扣减 + 状态迁移

`seckill_state_deduct.lua`：

- 已存在 `PENDING/SUCCESS` → 直接返回状态，不重复扣减；
- `FAILED` → 允许新尝试（覆盖为新 `PENDING:newAttempt`）；
- `CANCELLED` → 仅当活动 `release_quota=1` 时允许新尝试；
- 无状态 → 校验库存、DECR、HSET PENDING、EXPIRE、ZADD pending，全部在一个脚本内完成。

### 3.2 其他迁移

| 脚本 | 迁移 | 附加动作 | 用途 |
|---|---|---|---|
| `seckill_state_success.lua` | PENDING:attempt → SUCCESS:attempt:orderNo | ZREM pending | 消费者建单成功后 |
| `seckill_state_fail.lua` | PENDING:attempt → FAILED:attempt | INCR stock、ZREM pending | 仅确定不会建单的失败 |
| `seckill_state_cancel.lua` | SUCCESS:attempt:orderNo → CANCELLED:attempt:orderNo | INCR stock、ZREM pending | 超时关单/退款 |

所有迁移均使用精确值 CAS，重复执行不会二次回补。

---

## 4. 下单流程

```
1. 按 (aid, sku, userId) 读 state
2. 若 PENDING/SUCCESS：直接返回状态（不校验 token，不重复发消息）
3. 若 FAILED/CANCELLED：
   - 活动仍开放且（FAILED 或 release_quota=1）→ 走新尝试
   - 否则直接返回终态
4. 新尝试：校验 token + 活动窗口，生成 attempt
5. 执行 deduct Lua
6. 若返回本次 PENDING：发送 MQ
   - 发送异常：不回滚、不置 FAIL，保持 PENDING，补偿任务重投
7. 返回当前状态
```

**关键原则**：发送 ACK 超时属于“结果未知”，不能当作确定失败回滚。消息若已投递，消费者会正常建单；若未投递，补偿任务会按 attempt 重投；重复消息由状态与唯一键幂等。

---

## 5. 消费者

```
0. 预检 processed Set；命中则清理 pending，ack
1. 预检 state：
   - SUCCESS/CANCELLED/FAILED → 清理 pending，ack
   - PENDING 且 attempt 不匹配 → 旧消息，清理 pending，ack
2. 按 (aid, skuId, userId) 获取 Redis 分布式锁；拿不到锁抛异常交给 MQ 重试
3. 锁内 DCL：重新检查 processed Set 和 state/attempt
4. 查 DB active 订单（status in 0,1）
   - 已存在 → CAS 置 SUCCESS，清理 pending，ack
5. 本地事务：DB 条件扣减 + 建单（attempt_id）+ 流水
6. CAS 置 SUCCESS + SADD(attempt) + 清理 pending
7. 失败分类：
   - StockInconsistent / DuplicateKey：先回查 active 订单
       - 有订单（输掉并发仲裁）→ 按 SUCCESS 处理
       - 无订单（真实漂移）→ FAILED + 回补 + 告警
   - PermanentMessageException → FAILED + 回补
   - 瞬时异常 → 抛出，MQ 重试，不改 state
```

### 5.1 锁的定位

- 锁按 `(aid, skuId, userId)`，只用于减少重复消息带来的并发 DB 事务；
- 锁租约默认 5s，等待默认 200ms；拿不到锁抛 `SeckillLockBusyException`，由 MQ 重试；
- 锁失效/过期时，DB 条件更新 + `active_user_key` + attempt CAS 仍然是最终保证；
- 锁不覆盖 pre-MQ 的 Failed/Cancelled → Pending，跨代际仍由 state attempt + processed Set 兜底。

### 5.2 两个重复消息只有一个库存时的处理

库存剩 1，两个同 attempt 消息并发进入 DB：

- C1 的条件更新成功，建单并提交；
- C2 的条件更新等待后返回 0 行，抛 `StockInconsistentException`；
- C2 在锁内回查 active 订单，发现 C1 的订单 → `markSuccess`，不是 `markFailed`；
- 最终 state=SUCCESS，订单 1 笔，Redis 库存不变。

如果 C2 的错误是唯一键冲突，同样回查 active 订单，按成功处理。

---

## 6. 取消与重抢

- 超时关单：DB 状态 CAS 为已取消 + 回补 DB 库存 + 流水；随后 Redis `SUCCESS → CANCELLED` 并 INCR 库存；
- 是否允许重抢由活动快照 `release_quota` 控制（Q-01 默认允许）；
- 重抢时生成新 attempt，旧 attempt 的迟到消息因状态 attempt 不匹配被丢弃；
- DB 唯一键改为：

```sql
active_user_key = CASE WHEN status IN (0,1)
  THEN CONCAT(activity_id, ':', sku_id, ':', user_id) ELSE NULL END
UNIQUE KEY uk_active_user (active_user_key)
```

取消后该列为 NULL，不阻塞新订单；历史订单保留。

---

## 7. API 变更

### 7.1 下单

```
POST /api/v1/seckill/orders
Header: X-User-Id
Body: { "activityId": 1, "skuId": 2001, "quantity": 1, "token": "..." }
Resp: { "code":0, "data": { "status":"PENDING|SUCCESS|FAILED|CANCELLED", "orderNo": "...", "failReason": null } }
```

- 不再需要 `X-Request-Id`；
- 重复请求只返回当前状态，不重复扣减/发消息。

### 7.2 结果查询

```
GET /api/v1/seckill/orders/result?activityId=1&skuId=2001
Header: X-User-Id
```

### 7.3 演练接口（仅 local）

```
POST /api/v1/admin/seckill/debug/replay?activityId=1&skuId=2001
Header: X-User-Id
```

按当前 state 的 attempt 重放消息，用于重复消费演练。

---

## 8. 数据库迁移

`V2__state_and_active_order.sql`：

1. `request_id` → `attempt_id`；
2. 删除 `uk_aid_sku_user`；
3. 增加 `active_user_key` 生成列与唯一索引；
4. `uk_request_id` 重命名为 `uk_attempt_id`。

已有测试数据在本地已验证迁移成功。生产执行前需检查是否存在“同活动+SKU+用户”多笔进行中订单，否则唯一索引创建会失败。

---

## 9. 配置

```yaml
seckill:
  pending:
    stale-seconds: 120
    rollback-seconds: 600
    auto-rollback-enabled: false
  state:
    retention-hours: 72
    processed-set-ttl-hours: 168
  lock:
    enabled: true
    lease-millis: 5000
    wait-millis: 200
    retry-interval-millis: 20
  cancel:
    release-quota: true
```

- `auto-rollback-enabled=false`：pending 超阈值仅告警，人工处置；
- `state.retention-hours` 必须大于 MQ 消息保留时间；
- `processed-set-ttl-hours` 应覆盖 MQ/DLQ 迟到消息；
- `lock.enabled=false` 可回退为无锁模式，DB 兜底仍然有效。

---

## 10. 本地验证结果（2026-11-26）

### 10.1 单测与构建

- `mvn test`：**35 个单元测试全部通过**；
- 覆盖状态解析、状态机下单、令牌、并发/幂等、关单、取消重抢、processed Set 命中、锁忙重试、库存冲突/唯一键冲突转 Success 分支。

### 10.2 功能演练

| 场景 | 结果 |
|---|---|
| 冒烟 | PENDING → SUCCESS；重复请求返回同一 SUCCESS/orderNo |
| 超卖专项（100 用户抢 10 件） | accepted=10，soldOut=90；10 笔成功订单；库存 0/10 |
| 同用户并发（20 个相同请求） | 全部返回状态；仅 1 笔订单；重复请求返回同一 orderNo |
| MQ 重复消费（重放 5 次） | 订单数 1；状态 SUCCESS；pending 0 |
| 消费者停机恢复 | 停机期间 PENDING；重启后 SUCCESS；订单数 1 |
| Broker 停机 | 接口 200/PENDING；DB 0 订单；Redis 库存 4；state PENDING；pending=1 |
| Broker 恢复 + 补偿 | 补偿重投后 SUCCESS；DB 库存 4/sold 1 |
| 取消后重抢 | 取消后 state CANCELLED、库存回 5；重抢生成新 attempt/新订单，active 库存 4/sold 1 |
| 用户级锁 + processed Set | state=`SUCCESS:attempt:orderNo`；processed Set 命中该 attempt（TTL≈168h）；锁已释放；pending=0；订单 1 笔；消费者无 ERROR |

### 10.3 Lua 基准（状态机版本）

| 指标 | 单机 Redis | Cluster 单热点槽 |
|---|---|---|
| QPS | 33,003 | 27,090 |
| P50 | 1.165 ms | 1.398 ms |
| P95 | 3.338 ms | 4.107 ms |
| P99 | 5.688 ms | 6.281 ms |
| 失败 / 售罄 | 0 / 0 | 0 / 0 |

> 相比 v1.1 的 requestId 版本（单机约 4.9 万 QPS），状态机版本增加了 Hash 状态读写、EXPIRE 与更多分支，吞吐下降约 30%，但仍满足本地验证目标。生产需按目标机型复测。

### 10.4 Cluster 同槽

- 3 主 3 从；`stock/state/pending` 三键同槽（slot 220）；
- 跨 tag 返回 `CROSSSLOT`；
- 新 Lua 在 Cluster 执行成功。

---

## 11. 残留风险与后续

| 风险 | 说明 | 建议 |
|---|---|---|
| 状态 TTL 小于 MQ 保留期 | 状态过期后旧消息可能二次扣减 | 确保 retention > MQ 保留时间；监控 |
| Redis 丢失/过期 | state 缺失，消费者回源 DB；库存可能漂移 | 对账修复；状态 TTL 冗余 |
| processed Set 丢失/过期 | 去重优化失效，但 state attempt 仍能挡住旧消息 | Set TTL 覆盖消息生命周期；监控 Set 大小 |
| 锁租约过期/Redis 切换 | 两个消费者可能同时进入 DB | DB 条件更新 + active 唯一键 + 失败回查是最终兜底 |
| 锁竞争 | 同一用户+SKU 的消息串行化，拿不到锁走 MQ 重试 | 监控 lock busy 次数；必要时调整 wait/lease |
| PROCESSING 状态缺失 | 方案 A 不引入 claim，依赖“发送不回滚”避免生产者/消费者竞争 | 若后续允许发送失败立即回滚，需补 claim/CAS 协议 |
| Broker 长时间不可用 | pending 持续累积，用户长时间 PENDING | 监控、告警、容量与人工兜底 |
| DB 生成列迁移 | 历史数据若存在重复 active 订单会失败 | 上线前预检 |
| 基准为本地 Docker 数字 | 不能直接作为生产容量 | 生产目标机型复测 |

---

*文档结束*
