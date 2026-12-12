# 普通下单与库存

> 状态：当前实现
> 最后更新：2026-12-12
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

活动创建时：

```java
activityId = insert activity;
for each sku:
    inventoryStockService.reserveForSeckill(activityId, skuId, stock);
    insert seckill_sku;
    insert seckill_stock;
```

`reserveForSeckill`：

- 条件扣减 `inv_stock`；
- 写 `inv_stock_flow`（biz_no=`ALLOC:{activityId}:{skuId}`，type=4 划拨出）；
- 写 `stock_allocation`（direction=1，普通→秒杀）；
- 库存不足 → `STOCK_NOT_ENOUGH`，活动创建整体回滚。

因此：

- 创建活动前校验 `product_sku` 存在且 `status=1`，不存在/已下架返回 2005；
- 支持可选 `clientRequestId`：重复创建返回同一 `activityId`，不会重复划拨库存；
- 秒杀库存不再凭空生成；
- 普通下单和秒杀活动共享商品主数据，但库存通过划拨隔离；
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
6. 支付/退款为同步 mock，详见 [payment.md](payment.md)。
