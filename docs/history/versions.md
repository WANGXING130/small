# V1 → V2 → DCL 版本演进

> 历史总结，仅用于理解设计取舍。当前实现见 [../seckill.md](../seckill.md)。

## V1：客户端 requestId 方案

核心做法：

- 客户端传 `requestId`，Redis 用 `buyers` Set + `result:{requestId}`；
- DB 使用 `(activityId, skuId, userId)` 永久唯一键；
- 发送 MQ 异常立即回滚 Redis 并置失败；
- 没有服务端 attempt，也没有用户级锁。

主要问题：

1. 幂等权在客户端，服务端无法把 `requestId` 当作一次尝试的权威归属；
2. 把“发送异常”当“确定失败”：ACK 超时可能消息已投递，出现 Redis FAILED、DB 有订单；
3. 永久唯一键导致取消/退款后不能重抢；
4. 重复消息直接压 DB，没有 attempt 归属和用户级串行化。

## V2：方案 A，无 requestId 状态机

核心变化：

- 服务端生成 `attempt`，消息携带 attempt；
- 状态：`PENDING:<attempt>`、`SUCCESS:<attempt>:<orderNo>`、`FAILED:<attempt>`、`CANCELLED:<attempt>:<orderNo>`；
- `pending` ZSet 记录未结案预占；
- 发送异常不回滚，保持 PENDING，由补偿处理；
- DB 唯一键改为只约束进行中/已支付订单的 `active_user_key`，允许取消后重抢；
- `v1.1` 增加 `processed` Set 和用户级 Redis 锁，减少重复消息带来的 DB 事务。

V1 → V2 解决的是：

- 服务端 attempt 成为权威归属，旧消息/旧尝试可以丢弃；
- 发送结果未知时保持 PENDING，避免 Redis/DB 直接矛盾；
- 取消后可以重抢；
- 用户级锁 + processed 降低重复消费对 DB 的冲击。

V2 的遗留问题：

- 发送失败要补偿重投，MQ 又要重试，消费者还要失败回查、自动回滚；
- pending 超时和消费者提交可能交叉；
- DB commit 结果未知时，靠“查订单”存在瞬时可见性问题；
- 旧 attempt/新 attempt/补偿消息/自动回滚交织，失败路径太多。

## 当前 DCL：DB 仲裁 + 有界收敛

关键变化：

1. 去掉 MQ 重试和自动回滚；消费者异常 ACK，发送失败/消息丢失保持 PENDING；
2. 增加 `seckill_attempt` 表：消费者建单写 `ORDERED`，失败/恢复 Job 写 `FAILED`，用 `attempt_id` 唯一键仲裁；
3. 恢复 Job 超时后按 DB 事实处理：有单补终态，无单 claim FAILED 并回补库存；
4. 终态简化为 `SUCCESS:orderNo` / `CANCELLED:orderNo` / `REFUNDED:orderNo` / `FAILED`，attempt 只保留在 PENDING、processed、pending 和 DB attempt 表；
5. 锁迁移到独立 Redis 6380，租约 15s，建单事务 `timeout=5`；
6. DB 是最终事实，Redis 终态 best-effort，查询/重复下单按 orderNo 查 DB 修复。

V2 → DCL 的原因：

- commit 未知和消费者/Job 并发需要 DB 级仲裁者；
- 补偿、重试、自动回滚失败路径太多，难以证明；
- 接受“有界收敛 + 用户重试”，换取更少分支和更可运维的系统。

详细当前实现见 [../seckill.md](../seckill.md)、[../close.md](../close.md)。
