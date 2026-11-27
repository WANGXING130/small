# 方案 A 实施说明：无 requestId 的状态机秒杀

| 项目 | 内容 |
|---|---|
| 版本 | v1.0 |
| 日期 | 2026-11-26 |
| 状态 | 已实现并本地验证 |
| 取代 | 设计文档 v1.1 中基于 requestId 的幂等实现 |
| 关联 | 《秒杀商城系统设计文档》《秒杀商城实施执行计划》《P0-04 技术验证报告》 |

---

## 1. 变更摘要

| 项 | 旧方案（v1.1） | 方案 A（当前） |
|---|---|---|
| 幂等键 | 客户端 requestId | 服务端 `(activityId, skuId, userId)` + 服务端 attempt |
| Redis 购买者 | `buyers` Set | `state` Hash（每用户状态） |
| 请求结果 | `seckill:result:{requestId}` | state Hash 内的状态值 |
| 发送异常 | 立即回滚 Redis + 置 FAIL | **不回滚，保持 PENDING，由补偿重投** |
| 消息内容 | requestId | attempt |
| 消费者幂等 | 按 requestId 查单 | 状态 + attempt + DB active 唯一键 |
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
1. 读 state
   - SUCCESS/CANCELLED/FAILED → 清理 pending，ack
   - PENDING 且 attempt 不匹配 → 旧消息，清理 pending，ack
   - PENDING 且 attempt 匹配 → 继续
2. 查 DB active 订单（status in 0,1）
   - 已存在 → CAS 置 SUCCESS，清理 pending，ack
3. 本地事务：DB 条件扣减 + 建单（attempt_id）+ 流水
4. CAS 置 SUCCESS，清理 pending
5. 确定失败（SKU/活动配置丢失、DB 库存漂移）→ CAS 置 FAILED + 回补 Redis
6. 其他异常抛出，MQ 重试
```

并发重复消息：多个消费者可同时进入 DB 事务，DB 行锁 + `uk_attempt_id` + `active_user_key` + 本地事务保证只有一个成功，失败方回滚后重试命中已有订单。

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
  cancel:
    release-quota: true
```

- `auto-rollback-enabled=false`：pending 超阈值仅告警，人工处置；
- `state.retention-hours` 必须大于 MQ 消息保留时间。

---

## 10. 本地验证结果（2026-11-26）

### 10.1 单测与构建

- `mvn clean package`：**31 个单元测试全部通过**；
- 覆盖状态解析、状态机下单、令牌、并发/幂等、关单、取消重抢分支。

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
| PROCESSING 状态缺失 | 方案 A 不引入 claim，依赖“发送不回滚”避免生产者/消费者竞争 | 若后续允许发送失败立即回滚，需补 claim/CAS 协议 |
| Broker 长时间不可用 | pending 持续累积，用户长时间 PENDING | 监控、告警、容量与人工兜底 |
| DB 生成列迁移 | 历史数据若存在重复 active 订单会失败 | 上线前预检 |
| 基准为本地 Docker 数字 | 不能直接作为生产容量 | 生产目标机型复测 |

---

*文档结束*
