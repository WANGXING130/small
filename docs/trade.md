# 普通下单与库存

> 状态：当前实现
> 最后更新：2026-12-14
> 关联代码：`mall-domain-trade`、`mall-seckill-admin`
> 关联文档：[close.md](close.md)、[payment.md](payment.md)、[architecture.md](architecture.md)

## 1. 定位

当前采用**模块化单体切片**：

- 普通商品、普通库存、普通订单暂时与秒杀服务放在同一个应用/数据库；
- 目录包为 `com.mall.trade.*`，后续可拆分为 `mall-product / mall-inventory / mall-order`；
- 普通下单、库存扣减、订单创建在同一个本地事务内，不需要分布式事务；
- 秒杀链路保持独立状态机、Lua、用户锁和 attempt 仲裁。

## 2. 数据模型

| 表 | 说明 |
|---|---|
| `product_sku` | SKU 主数据：sku_id、名称、价格、上下架 |
| `inv_stock` | 普通库存：available_stock、locked_stock、version |
| `inv_stock_flow` | 普通库存流水，唯一键 `(biz_no, biz_type)` |
| `oms_order` | 普通订单，唯一键 `(user_id, client_request_id)` |
| `oms_order_item` | 订单明细，`(order_no, sku_id)` 唯一 |
| `stock_allocation` | 普通→秒杀、秒杀→普通划拨记录 |
| `seckill_allocation_reservation` | 秒杀划拨预约状态（RESERVED / ABORTED 墓碑，与 reserve/abort 共用行锁） |

`oms_order` 的幂等键为 `(user_id, client_request_id)`，避免跨用户复用同一 requestId 拿到他人订单。
普通库存、订单表与秒杀表在同一个 `seckill_db` 中。

## 3. 库存种子

```http
POST /api/v1/admin/inventory/stocks
{
  "skuId": 4001,
  "name": "NORMAL-TEST",
  "price": 19.9,
  "stock": 10
}
```

行为：

- SKU 不存在时插入；已存在时只更新名称/价格，**不覆盖 status**，避免把已下架商品重新上架；
- 库存不存在时直接初始化；已存在时必须显式传 `"allowReset": true`，否则返回 1001；
- 即使允许重置，只要存在以下在途业务也会拒绝（4002）：
  - 该 SKU 有待支付普通订单；
  - 该 SKU 仍有未回收的秒杀库存划拨；
- 检查在途业务前先 `SELECT ... FOR UPDATE` 锁住 `inv_stock` 行，使“检查 + 重置”与并发下单/划拨串行化；
- 重置只改 `available_stock`，不重置 `locked_stock`。

查询：

```http
GET /api/v1/admin/inventory/stocks/{skuId}
```

## 4. 普通下单

```http
POST /api/v1/orders
Header: Authorization: Bearer <token>
{
  "clientRequestId": "unique-request-id",
  "items": [
    { "skuId": 4001, "quantity": 2 }
  ]
}
```

流程（同一个本地事务）：

1. 校验 `clientRequestId`（非空、≤64 字符）以及 items 形状（非空、数量 1~9999、无重复 SKU、最多 100 个）；
2. `(user_id, client_request_id)` 幂等：已存在时比对已落库明细的 SKU + 数量——
   - 一致 → 返回原订单及当前状态；
   - 不一致 → 返回 1007 `IDEMPOTENCY_CONFLICT`；
3. 读取 `product_sku` 价格/状态；
4. 按 **skuId 升序**逐 SKU 条件扣减并写 `inv_stock_flow`（biz_no=`ORDER:{orderNo}:{skuId}`）；取消/超时回补同样按 skuId 升序，统一加锁顺序避免多 SKU 死锁：

```sql
UPDATE inv_stock
SET available_stock = available_stock - ?, version = version + 1
WHERE sku_id = ? AND available_stock >= ?;
```

5. 任一 SKU 扣减 0 行 → 抛 `STOCK_NOT_ENOUGH`，整个事务回滚；
6. 写 `oms_order` + `oms_order_item`；
7. 返回订单号和待支付状态。

### 4.1 并发同一个 `(userId, clientRequestId)`

- 双方都可能通过预查，后插入者撞唯一键 `DuplicateKeyException`；
- 失败方事务回滚（已扣库存一并撤销），抛出 `DuplicateClientRequestException`；
- controller 在事务外的新连接中按 `(userId, clientRequestId)` 重新查询，并比对 SKU + 数量：
  - 一致 → 返回胜出方的订单，HTTP 200；
  - 不一致 → 返回 1007 `IDEMPOTENCY_CONFLICT`。

### 4.2 死锁/锁等待超时

- 普通下单扣减、取消回补、超时关单回补、活动创建划拨全部按 skuId 升序加锁；
- `DeadlockLoserDataAccessException` / `CannotAcquireLockException` 统一映射为 `1008 CONCURRENT_CONFLICT`（HTTP 409），客户端可重试。

### 4.3 查询、取消、支付

```http
GET  /api/v1/orders/{orderNo}
POST /api/v1/orders/{orderNo}/cancel
POST /api/v1/payments
```

取消：

- 状态 CAS `0 -> 2`；
- 回补每个 SKU 库存；
- 写 `inv_stock_flow`（`CANCEL:{orderNo}:{skuId}`）；
- 重复取消返回 CANCELLED。

支付：

- 统一走 `POST /api/v1/payments` + 同步 mock 支付/退款，不再有直接改订单状态的 `/pay`；
- 创建支付单时校验订单归属、待支付状态与 `expire_time`；
- 详见 [payment.md](payment.md)。

## 5. 秒杀库存划拨

活动创建（人工补偿版本）：

```text
Tx1（seckill 本地事务）：insert 草稿活动 status=0/create_status=0/allocated=0 + seckill_sku status=0
trade.reserveForSeckill（trade 独立本地事务，按 activityId 幂等）
Tx2（seckill 本地事务）：CAS 激活 status=1/create_status=1/allocated=1 + 启用 SKU + 写 seckill_stock
```

`reserveForSeckill`：

- 先写/锁 `seckill_allocation_reservation`（status=1）；若已 ABORTED 则拒绝 `ACTIVITY_NOT_READY`；
- 同一 activityId 已存在划拨：内容一致幂等返回，不一致 `IDEMPOTENCY_CONFLICT`；
- 校验 `product_sku` 存在且 `status=1`，不存在/已下架返回 2005；
- 条件扣减 `inv_stock`（按 skuId 升序）；
- 写 `inv_stock_flow`（biz_no=`ALLOC:{activityId}:{skuId}`，type=4 划拨出）；
- 写 `stock_allocation`（direction=1，普通→秒杀）；
- 库存不足 → `STOCK_NOT_ENOUGH`，trade 本地事务整体回滚。

失败与人工处理：

- 任一步失败：活动保持隐藏草稿 `status=0`，`create_status=2`（需人工处理），记录 `failed_step/last_error/failed_at`，不自动回滚/重试；`POST /activities` 返回 HTTP `202` + `createStatus=MANUAL_REVIEW` + `activityId`；正常激活返回 `200`。
- `clientRequestId` 必填：重复创建返回同一活动/状态（含 `activityStatus`，已取消活动返回 `createStatus=CANCELLED` / `activityStatus=4`，不会伪装成可用的 ACTIVE）；同 requestId 不同名称/时间/SKU/价格/数量返回 1007。
- `POST /activities/{id}/retry-create`：读取草稿 SKU -> 幂等 `reserveForSeckill` -> Tx2 激活；失败继续人工状态；活动已结束则拒绝。
- `POST /activities/{id}/abort-create`：先将活动置为 `ABORTING(status=4, create_status=4)`，再调用 `abortSeckillReservation`：
  - 锁预约行，释放所有未回收方向 1 划拨（回补 `inv_stock`，写 `inv_stock_flow` type=3 biz_no=`ABORT:{activityId}:{skuId}`，写方向 2 划拨记录）；
  - 标记方向 1 划拨 `recycled=1`，预约行置 `status=2`（ABORTED 墓碑）；
  - 最后活动置 `status=4, create_status=3`；重复调用幂等；
  - 释放失败停在 `ABORTING`，记录错误，可再次调用 abort 继续释放。
- 墓碑保证 abort 后同一 activityId 的迟到 `reserve` 被拒绝，不会形成孤儿库存。
- 只读查询：`GET /activities?createStatus=ATTENTION`（默认，MANUAL_REVIEW + ABORTING；兼容 `FAILED_MANUAL`/`MANUAL_REVIEW`/`ABORTING`/数字）、`GET /activity-requests/{requestId}`。
- 服务间内部接口（`commerce-internal-api.yaml`）：`/internal/commerce/seckill/allocations` 系列由 trade 提供，供 `mall-seckill` 调用；必须携带 `X-Internal-Token`（`seckill.internal.token` / `INTERNAL_API_TOKEN`），未配置时 fail-closed；gateway 不路由 `/internal/**`。
- 切流远程适配：`seckill.remote.enabled=true`（服务与 `mall-job` 默认 `false`，仅在网关切流 + 单体秒杀写入口停用 + 数据迁移后通过 `SECKILL_REMOTE_ENABLED=true` 显式启用）时，单体 payment/close/job 通过共享模块 `mall-seckill-remote` 的 `SeckillInternalClient` 调用 `mall-seckill` 的 `/internal/seckill/**`（`PayableOrderPort`/`SeckillOrderClosePort`/`SeckillOrderQueryPort`/`SeckillRefundStatePort` 切换为 HTTP 实现，带 `X-Internal-Token`、connect/read 超时与错误码映射）。
- 支付/退款事务边界：秒杀支付先在本地事务外校验并 CAS 远程订单，再短事务落支付单；秒杀退款先在事务外校验/标记远程订单，再本地事务写支付单、退款单与 `payment_outbox_event`，事务提交后由 Job outbox relay 异步回补普通库存并登记秒杀退款终态任务（退避重试、超限死信；库存流水唯一键与退款任务幂等；relay 通过 `claimed_by/claimed_at` 租约 claim 且每条事件重新取 claim 时间，避免多实例重复处理与长批次租约过期）。`PaymentReconcileService` 会对“远端已退款 + 本地仍 PAID”的秒杀支付单自动补写本地退款与 outbox。relay 每次执行（含查询失败）刷新 `payment_outbox_relay_last_run_timestamp_seconds` 心跳，配合 `PaymentOutboxRelayStale`（含 `absent_over_time`）检测 Job 关闭/进程退出/持续失败。
- 切流停用单体秒杀 Job：`scheduling` 模式用 `seckill.job.seckill-enabled=false`（`SECKILL_JOB_SECKILL_ENABLED`）只停秒杀恢复/关单/退款状态/回收/活动扫描与对账，保留 `payment-enabled` 的支付 outbox relay/对账与 `normal-order-enabled` 的普通订单关单；`xxl` 模式在调度后台暂停对应秒杀 JobHandler。
- 订单号路由：`PaymentOrderGateway.find(orderNo)` 按 `N`/`S` 前缀直接路由，普通支付不会触发远端秒杀端口；未知前缀才按端口顺序回退，普通订单适配器 `@Order(HIGHEST_PRECEDENCE)`。
- Job 扫描 `create_status=0` 超过 `seckill.create.stuck-seconds` 的活动，标记 `create_status=2, failed_step=STUCK` 并告警；不自动修复。
- 只读对账 Job 报告：`ACTIVE` 活动无有效划拨、`ABORTED/ABORTING` 活动仍有未回收划拨；只输出指标/告警，不自动修复。

因此：

- 普通下单和秒杀活动共享商品主数据，但库存通过划拨隔离；普通下单无需在活动创建期间禁止；
- 秒杀库存不再凭空生成；
- Demo 接口会先确保 SKU 2001 有 10000 普通库存，再划拨 100 给秒杀活动。

## 6. 关单、取消与回收

普通订单超时关单、秒杀订单关单、活动取消和活动结束库存回收统一见 [close.md](close.md)。
普通库存回补的加锁顺序和唯一流水规则与下单一致。

## 7. 验证

测试命令、用例数量和脚本说明统一见根 [README](../README.md)。核心验证包括：

- 库存种子、重复 seed 保护、有在途业务拒绝重置；
- 同 `(userId, clientRequestId)` 并发只生成一单，库存只扣一次；
- 跨用户同 requestId 各生成一单；
- 取消/超时关单只回补一次；
- 多 SKU 按 skuId 升序加锁，死锁异常映射为 409。

## 8. 已知边界

1. 普通下单与秒杀仍在同一应用/DB，后续需要按设计拆分；
2. 应用层不做限流，后续在网关统一实现；
3. 活动取消有未支付订单时会拒绝，需要等待关单完成（暂无强制取消/批量关单入口）；
4. 回收 Job 仍是 Spring Scheduling 单实例，生产需 XXL-Job + 分片/锁；
5. 已加 `clientRequestId ≤64`、`items ≤100`、`quantity ≤9999` 的校验；极端并发仍需压测；
6. 活动创建失败人工处理期间，已划拨库存会被占用直到人工 retry/abort；无自动补偿/自动重试；
7. 支付/退款为同步 mock，详见 [payment.md](payment.md)。
