# 支付与退款

> 状态：当前实现（同步 mock 支付/退款）
> 最后更新：2026-12-12
> 关联代码：`mall-domain-payment`、`mall-domain-trade`
> 关联文档：[trade.md](trade.md)、[operations.md](operations.md)、[close.md](close.md)

---

## 1. 定位

支付不做真实渠道，也不做异步回调：

- 支付 = 订单状态 CAS + 支付记录 CAS；
- 退款 = 支付记录 CAS + 订单状态 CAS + 一条退款记录；
- 重点讲清楚**支付与关单的竞态**、**重复支付/重复退款的幂等**。

---

## 2. 数据模型

`pay_order`（一业务订单一条支付记录）：

| 字段 | 说明 |
|---|---|
| `pay_no` | 支付单号，唯一 |
| `biz_type` | 1 普通订单、2 秒杀订单 |
| `order_no` | 业务订单号 |
| `user_id` / `amount` | 用户、金额 |
| `status` | 0 待支付、1 已支付、2 已关闭、3 失败、4 已退款 |

`pay_refund`：

| 字段 | 说明 |
|---|---|
| `refund_no` | 退款单号，唯一 |
| `pay_no` | 支付单号，唯一（一单一退） |
| `status` | 1 成功、2 失败 |

---

## 3. 接口

### 3.1 创建支付记录

```
POST /api/v1/payments
Header: X-User-Id
{ "orderNo": "N..." }
```

- 识别普通/秒杀订单；
- 校验归属、待支付、未过期；
- 已有支付记录直接返回；
- 返回 `payNo / orderNo / bizType / amount / status`。

### 3.2 同步支付

```
POST /api/v1/payments/{payNo}/pay
Header: X-User-Id
```

事务内：

1. 校验支付记录归属、状态为待支付；
2. CAS 订单 `0→1`；
3. CAS 支付记录 `0→1`；
4. 任一步失败整体回滚。

重复调用返回已支付。

### 3.3 查询

```
GET /api/v1/payments/{payNo}
```

### 3.4 退款

```
POST /api/v1/payments/{payNo}/refund
Authorization: Bearer <token>
{ "reason": "可选" }
```

- 只有已支付可退；
- CAS 支付记录 `1→4`；
- CAS 业务订单 `1→3`；
- 订单 CAS 成功后回补普通库存 `inv_stock`：先锁库存行，再以 `REFUND:<orderNo>:<skuId>` 写唯一流水，最后条件回补；流水冲突即幂等跳过；
- **不回补秒杀库存 `seckill_stock`，也不恢复秒杀购买资格**；
- 秒杀订单额外在同一事务内写 `seckill_refund_task`，事务提交后异步把 Redis state 改成 `REFUNDED`，不修改秒杀 stock；
- 写 `pay_refund`；
- `uk_pay_no` 保证一单一退，重复退款返回原记录。

### 3.5 秒杀退款状态修复

```text
退款事务：order 1→3 + inv_stock 回补 + seckill_refund_task(PENDING)
    ↓ afterCommit
独立线程：用户+SKU 锁 → markRefunded Lua → task SUCCESS
    ↓ 失败
Job 每 30s 扫描 PENDING 任务，按退避重试
    ↓ 重试耗尽
task 置 DEAD + 指标/告警；瞬时原因（Redis/锁）由 5 分钟死信重试 Job 再尝试
```

- `markRefunded` 接受 `SUCCESS:orderNo` 或 `PENDING:<attempt>`，写 `REFUNDED:orderNo`；
- 明确**不 INCR 秒杀 stock**；
- 死信不会自动重试永久原因（如 state 属于其它 attempt），保留人工处理；
- `last_error` 入库前统一截断到 240 字符，避免 Redis 异常消息超过 `VARCHAR(255)` 导致重试记账失败；
- 死信重试遇到永久原因时写 `DEAD_PERMANENT:...`，`findDeadRetryable` 不再选中，停止无限重试；
- 指标：`seckill_refund_state_total{result=success|retry|dead|dead_permanent|dead_retry_failed}`。

---

## 4. 并发与幂等

| 场景 | 保证 |
|---|---|
| 重复支付 | 订单/支付记录 `status=0` 条件更新 |
| 支付 vs 关单 | 两者都 CAS `status=0`，只有一个成功 |
| 重复退款 | `pay_refund.uk_pay_no` + 支付记录 CAS |
| 支付后订单已取消 | 支付 CAS 失败或订单 CAS 失败 → 拒绝/回滚 |
| 秒杀订单支付 | 同一套订单 CAS，Redis 状态由秒杀链路维护 |

---

## 5. 对账

`PaymentReconcileService` 每 60s 用游标分页扫描，不再 JOIN 订单表：

- 待支付支付单：通过 `PayableOrderPort` 查业务订单，订单缺失/非待支付/已过期则关闭支付单；
- 已支付支付单：订单缺失或非已支付 → 告警，需要人工处理；
- 订单仍是待支付 → 自动补 PAID；
- 游标按 pay_order.id 递增，避免固定扫描前 N 条导致饥饿。

---

## 6. 配置

```yaml
seckill:
  payment:
    reconcile-interval-ms: 60000
    reconcile-batch: 200
    refund-state-interval-ms: 30000
    refund-state-retry-interval-ms: 300000
    refund-state-batch: 100
    refund-state-max-attempts: 5
    refund-state-backoff-seconds: 30
```

---

## 7. 验证

测试命令和用例数量见根 [README](../README.md)。`node scripts/payment-test.mjs` 覆盖：

- 普通订单创建支付记录 → PENDING；
- 同步支付 → 订单/支付记录 PAID，重复支付幂等；
- 退款 → 订单/支付记录 REFUNDED，`inv_stock` +1；重复退款返回同一 refundNo，库存不重复回补；
- 秒杀订单退款只回补 `inv_stock`，秒杀库存/资格不变。

---

## 8. 已知边界

1. 没有真实渠道、回调、签名、对账账单；
2. 已支付退款只回补普通库存 `inv_stock`，不回补秒杀库存和购买资格；未支付关单/取消仍走原库存回补路径；
3. 秒杀订单支付成功后，Redis state 仍由秒杀链路维护；退款后由 `seckill_refund_task` 异步改为 `REFUNDED`，存在短暂最终一致窗口；
4. 秒杀退款状态任务重试耗尽后置 DEAD，永久原因需人工处理，瞬时原因由死信重试 Job 继续尝试；
5. 支付记录/退款记录为单表，无渠道字段和多 attempt。

---

*文档结束*
