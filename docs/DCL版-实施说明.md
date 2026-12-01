# DCL 简化版实施说明

| 项目 | 内容 |
|---|---|
| 版本 | v1.0 |
| 日期 | 2026-12-01 |
| 状态 | 当前实现 |
| 取代 | 《方案 A 实施说明》中的 lock/processed Set/失败回查/补偿重投部分 |

---

## 1. 设计取舍

| 项 | DCL 版 |
|---|---|
| 幂等键 | `(activityId, skuId, userId)` |
| 消息 ID | 服务端生成的 attempt |
| Redis 状态 | 只存状态：`PENDING` / `SUCCESS:orderNo` / `FAILED` / `CANCELLED:orderNo` |
| 去重 | `processed` Set，member=attempt |
| 消费者 | 用户+SKU 锁 + DCL + DB 事务 |
| MQ 重试 | **不重试**，异常直接 ACK |
| pending 补偿 | **移除** |
| 自动回滚 | **移除** |
| 发送失败 | 保持 PENDING，不重投；用户按“运气不好”处理 |
| 消息丢失 | 状态可能长期 PENDING，人工/对账处理 |
| 正确性兜底 | DB 条件扣减 + active 唯一键 + 失败回查 |

---

## 2. Redis key

| key | 类型 | 说明 |
|---|---|---|
| `seckill:stock:{aid:skuId}` | String | 剩余库存 |
| `seckill:state:{aid:skuId}` | Hash | field=userId，value=状态 |
| `seckill:processed:{aid:skuId}` | Set | 终态 attempt，去重 |
| `seckill:lock:{userId}:{aid}:{skuId}` | String | 用户+SKU 锁，不做 hash tag |
| `seckill:activity:{aid}` | Hash | 活动快照 |
| `seckill:token:{aid:skuId}:{userId}` | String | 动态令牌 |

---

## 3. 预占

`seckill_state_deduct.lua`，原子完成：

- state 为 `PENDING` / `SUCCESS:*` → 直接返回；
- `FAILED` → 允许重试；
- `CANCELLED:*` → 按 `release_quota` 决定是否允许重试；
- 库存不足 → `SOLD_OUT`；
- 新请求：`DECR` 库存、`HSET state PENDING`、设置 state TTL，返回 `PENDING:<attempt>`。

服务端只有在返回值等于 `PENDING:<本次attempt>` 时才发送 MQ，避免并发请求重复发送。

**发送失败不回滚、不重发**：state 保持 PENDING，库存保持预扣。

---

## 4. 消费者

```
1. SISMEMBER processed attempt → 命中直接 ACK
2. HGET state：
   - 缺失 → 丢弃并 ACK（不建单）
   - 非 PENDING → 丢弃并 ACK
3. SET NX PX 获取用户+SKU 锁；拿不到 → 丢弃并 ACK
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
| 锁忙 | 直接丢弃，ACK |
| state 缺失 | 丢弃，ACK |
| DB 事务失败但已有 active 订单 | 按 Success |
| DB 事务失败且无订单 | Failed + 回补 Redis |
| 其他异常 | 记录日志，ACK（不重试） |

---

## 5. Lua 终态

- `PENDING` → `SUCCESS:orderNo`，`SADD processed attempt`；
- `PENDING` → `FAILED`，`INCR` 库存，`SADD processed attempt`；
- `SUCCESS:orderNo` → `CANCELLED:orderNo`，`INCR` 库存，`SADD processed attempt`。

所有终态写入都要求 state 精确匹配，避免重复回补。

---

## 6. 关单

- 扫描过期未支付订单；
- 获取同一把用户+SKU 锁（与消费者共用）；
- DB CAS 取消 + DB 库存回补 + 流水；
- Redis `SUCCESS -> CANCELLED` + 库存回补 + processed Set；
- 拿不到锁则跳过，下一轮再试。

---

## 7. 配置

```yaml
seckill:
  state:
    retention-hours: 72
  lock:
    enabled: true
    lease-millis: 30000
  order:
    pay-timeout-seconds: 900
  cancel:
    release-quota: true
```

- 无 pending 补偿、无 auto-rollback、无锁等待/续期；
- processed Set TTL 复用 `state.retention-hours`；
- 锁租约需大于 DB 事务 p99。

---

## 8. 已知边界

1. **消息丢失/发送失败**：state 会长期 PENDING，库存被占用，没有自动补偿；需人工或对账处理。
2. **锁忙**：重复消息直接丢弃；如果持锁者崩溃，消息可能丢失，state 仍 PENDING。
3. **锁租约**：DB 事务超过 lease 时，另一个消费者可进入；DB 条件更新/唯一键兜底，但可能多一次 DB 事务。
4. **state 缺失**：直接丢弃消息，不会建单；需要人工/对账恢复。
5. **迁移失败**：只记录日志；没有补偿链路；依赖对账或人工修复。
6. **无 MQ 重试/DLQ**：瞬时失败、解析失败、DB 抖动都表现为用户失败或 PENDING，按“运气不好”处理。

---

## 9. 本地验证（2026-12-01）

- `mvn test`：**42 个单元测试通过**（DCL 32 + 普通下单 5 + 超时关单 2 + 库存回收 3）；
- 冒烟：PENDING → SUCCESS，重复请求返回同一订单；
- 超卖专项：100 用户抢 10 件 → 10 成功、90 售罄；
- 同用户并发：20 个相同请求 → 1 笔订单，重复请求返回同一 orderNo；
- 取消重抢：`SUCCESS:orderNo` → `CANCELLED:orderNo`，库存回补；重抢生成新 attempt/新订单；
- Redis 校验：state 只含 `SUCCESS:orderNo`；processed Set 命中 attempt；锁已释放；无 pending key；
- 消费者日志无 ERROR。

---

*文档结束*
