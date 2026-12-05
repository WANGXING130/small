# DCL 版实施说明

| 项目 | 内容 |
|---|---|
| 版本 | v1.1 |
| 日期 | 2026-12-01 |
| 状态 | 当前实现 |
| 取代 | 《方案 A 实施说明》中的 lock/processed Set/失败回查/补偿重投部分 |

---

## 1. 设计取舍

| 项 | DCL 版 |
|---|---|
| 幂等键 | `(activityId, skuId, userId)` |
| 消息 ID | 服务端生成的 attempt |
| Redis 状态 | `PENDING:<attempt>` / `SUCCESS:orderNo` / `FAILED` / `CANCELLED:orderNo` |
| 去重 | `processed` Set，member=attempt |
| 待处理清单 | `pending` ZSet，member=`userId:attempt`，score=预占时间 |
| 消费者 | 用户+SKU 锁 + DCL + DB 事务 |
| MQ 重试 | **不重试**，异常直接 ACK |
| 补偿 | **超时恢复 Job**，按 DB 事实修复 |
| 自动回滚 | **移除** |
| 发送失败 | 保持 PENDING，由恢复 Job 重投或置失败 |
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
| `seckill:pending-retry:{aid:skuId}` | Hash | 重投次数，field=`userId:attempt` |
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
   - 已存在 → markSuccess
6. DB 事务建单
   - 成功 → markSuccess
   - 失败 → 再查 active 订单
       - 有单 → markSuccess
       - 无单 → markFailed
7. 锁释放；ACK
```

失败策略：

| 情况 | 处理 |
|---|---|
| 重复消息（同 attempt） | processed Set / state 拦截 |
| 锁忙 | 短暂重试；仍忙保留 pending，不下终态 |
| state 缺失 | 丢弃，ACK；由恢复 Job 按 pending 清单修复 |
| state 属于其他 attempt | 丢弃，ACK |
| DB 事务失败但已有 active 订单 | 按 Success |
| DB 事务失败且无订单 | Failed + 回补 Redis |
| 其他异常 | 记录日志，ACK（不重试），pending 清单兜底 |

---

## 5. Lua 终态

- `PENDING:<attempt>` → `SUCCESS:orderNo`：`SADD processed attempt`，`ZREM pending`，`HDEL retry`；
- `PENDING:<attempt>` → `FAILED`：`INCR` 库存（stock key 不存在时不重建），`SADD processed attempt`，`ZREM pending`，`HDEL retry`；
- `SUCCESS:orderNo` 或 `PENDING:<attempt>` → `CANCELLED:orderNo`：`INCR` 库存（stock key 不存在时不重建），`SADD processed attempt`，`ZREM pending`，`HDEL retry`。

所有终态写入都要求 attempt 精确匹配（滚动升级期间兼容旧的 `PENDING`），避免重复回补和陈旧消息误写。

---

## 6. 恢复 Job（mall-job）

`SeckillPendingRecoveryService` 扫描预热活动的 pending ZSet，处理 `score <= now - timeout-millis` 的成员：

| state | DB 事实 | 处理 |
|---|---|---|
| SUCCESS / FAILED / CANCELLED | - | 清理 pending 成员 |
| 缺失 | 该 attempt 有活跃订单（或用户已有活跃订单） | 加锁后补写 `SUCCESS:orderNo`、SADD processed，不回补库存 |
| 缺失 | 该 attempt 订单已取消 | 加锁后补写 `CANCELLED:orderNo` 并回补库存 |
| 缺失 | 无订单 | 加锁后幂等回补库存并清理成员；stock key 不存在时只清理、不重建 |
| PENDING（属于当前 attempt） | 该 attempt 有活跃订单 | markSuccess |
| PENDING（属于当前 attempt） | 该 attempt 订单已取消 | markCancelled（PENDING → CANCELLED + 回补库存） |
| PENDING（属于当前 attempt） | 用户已有其他活跃订单 | markSuccess（复用该订单号） |
| PENDING（属于当前 attempt） | 无订单 | 加锁后重投；超过 max-retry 或活动结束 → markFailed |
| PENDING（属于其他 attempt） | - | 清理陈旧成员 |

重投记录重试次数并做退避；Job 与消费者共用用户+SKU 锁，state 缺失的修复也在锁内执行，避免与在途消费事务交叉。

查询接口另有读修复：PENDING 超时后直接查 DB 活跃订单，有单返回 SUCCESS 并补齐 Redis 状态。

回收活动时按 `state → pending/retry → processed → stock` 的顺序删除 key，先关状态入口，避免在途消费者把已删除的库存 key 重新写出来。

---

## 7. 关单

主链路：下单事务提交后向 `ORDER_CLOSE_SECKILL` 发送定时消息（延迟 = `expire_time - now`），由独立 consumer group 消费：

- 获取同一把用户+SKU 锁（与消费者共用）；
- DB CAS 取消 + DB 库存回补 + 流水；
- Redis `SUCCESS:orderNo` 或 `PENDING:<attempt>` → `CANCELLED:orderNo` + 库存回补 + `ZREM pending`；
- 拿不到锁返回 RETRY，消费失败重投，重试耗尽进入 DLQ 并落 `order_close_dead`。

兜底：Job 每 5 分钟扫描“过期超过 60s 仍未关闭”的订单，复用同一套 `SeckillCancelService.cancelOne`；消息丢失/消费者停机时最长约 5 分钟收敛。详见 [延迟关单-实施说明](延迟关单-实施说明.md)。

---

## 8. 配置

```yaml
seckill:
  state:
    retention-hours: 72
  lock:
    enabled: true
    lease-millis: 30000
    redis:
      host: localhost
      port: 6380
      database: 0
      timeout-millis: 2000
  pending:
    timeout-millis: 15000
    scan-interval-ms: 30000
    batch: 200
    max-retry: 5
    backoff-millis: 30000
  order:
    pay-timeout-seconds: 900
  cancel:
    release-quota: true
```

- 无 auto-rollback、无锁等待/续期；
- processed Set TTL 复用 `state.retention-hours`；
- 锁租约需大于 DB 事务 p99。

---

## 9. 已知边界

1. **发送失败/消息丢失**：由 pending 清单 + 恢复 Job 收敛，最长收敛时间约为 `timeout-millis + max-retry × backoff-millis`；超过上限会置 FAILED 并回补库存。
2. **锁忙**：消费者短暂重试，仍忙保留 pending；持锁者崩溃时锁 30s 后自动释放，由 Job 重试。
3. **锁租约**：DB 事务超过 lease 时，另一个消费者可进入；state 要求 attempt 精确匹配 + DB 条件更新/唯一键兜底。
4. **state 缺失**：Job 在用户锁内按 DB 事实补写终态或幂等回补库存；查询可回落 DB。stock key 已不存在时只清理 pending、不重建库存（FAILED/CANCELLED 回补同样遵守该规则）。
5. **FAILED 误判**：极端的 commit 可见性问题仍可能把已有订单判成 FAILED，需要用户重试或后续对账修正。
6. **主 Redis 不可用**：秒杀状态/库存无法自愈，依赖主 Redis 高可用；锁 Redis 为单节点、不做 HA，锁不可用时依靠 DB 唯一键和状态机兜底。
7. **秒杀建单消费链路无 MQ 重试/DLQ**：瞬时失败仍表现为 PENDING/FAILED，由 Job 兜底；消费者异常仍直接 ACK。延迟关单链路另有独立 DLQ。
8. **pending 扫描窗口**：只扫描 `end_time > now - 1 天` 且已预热的活动；Job 长期停机超过该窗口时，残留 pending 依赖活动回收清理。

---

## 10. 本地验证（2026-12-01）

- `mvn test`：**156 个单元测试通过**；
- 真实 Redis 上验证修复 Lua 五个分支：缺失态回补、重复执行不重复回补、state 已存在跳过、补写 `SUCCESS`、stock key 缺失返回 2 不重建；
- **消息丢失恢复演练**：停 broker → 下单返回 PENDING（DB 0 单、stock−1、pending 成员在）→ 启动 broker → Job 重投 → 消费者建单 → SUCCESS（实测约 19s）；终态后 pending/retry 清空、processed Set 命中；
- 回归：冒烟、超卖（10/90）、同用户并发（20 请求 1 单）通过；普通下单/超时关单/库存回收未改动。

---

*文档结束*
