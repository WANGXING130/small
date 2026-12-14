# 当前架构

> 状态：当前实现
> 最后更新：2026-12-12
> 关联代码：`mall-*` 模块；快速启动和接口见根 [README](../README.md)

## 1. 定位

当前是**模块化单体**，不是已经拆分的微服务：

- 普通商品、普通库存、普通订单、秒杀、支付、关单在同一个数据库，跨域调用通过 port/API 模块收敛；
- 三个进程：`mall-seckill-service`（REST/管理端）、`mall-seckill-consumer`（秒杀建单 + 延迟关单/DLQ）、`mall-job`（恢复、对账、关单、回收）；
- 秒杀链路仍保持独立状态机：Redis Lua 预占、用户+SKU 锁、`seckill_attempt` 仲裁、恢复 Job 收敛；
- 后续拆微服务时，`mall-api-*` 和模块配置是现成的边界。

## 2. 模块

| 模块 | 职责 |
|---|---|
| `mall-common` | 统一响应、错误码、业务异常 |
| `mall-archunit` | service/consumer/job 共用的 ArchUnit 规则 |
| `mall-infra` | `RedisIdWorker`、`Clock`、共享配置属性、MyBatis 公共配置 |
| `mall-api-auth` / `mall-api-payment` / `mall-api-seckill` / `mall-api-trade` / `mall-api-close` | 跨域 DTO 与 port |
| `mall-domain-trade` | 普通下单、普通库存、库存划拨/回收、退款库存、普通关单 |
| `mall-domain-seckill` | DCL 状态机、Lua、锁、秒杀仓储、消费者处理器 |
| `mall-seckill-admin` | 活动创建、预热、库存回收、活动取消 |
| `mall-domain-close` | 延迟关单消息、DLQ、死信落库 |
| `mall-domain-payment` | 支付、退款、秒杀退款 Redis 终态修复、支付对账 |
| `mall-seckill-service` | REST、管理端、本地演示；默认端口 8080 |
| `mall-seckill-consumer` | RocketMQ 消费者；默认端口 18082 |
| `mall-job` | Spring Scheduling / XXL-Job 执行器；默认端口 18081 |

### 2.1 装配方式

应用使用**显式 `@Import` 模块配置**，不再 `scanBasePackages = "com.mall"`：

- service：Infra + Trade + Payment + CloseMq + SeckillCore/Mq/Api/LocalOrder/Refund + Admin；
- consumer：Infra + Trade + SeckillCore/Order/Close/Startup + Close 三个配置；
- job：Infra + Trade + Payment + SeckillCore/Close/Refund/Job/Startup + Admin。

三个应用各有一个 `@SpringBootTest` 装配测试，同时断言“必需 Bean 存在”和“非本角色 Bean 不存在”。新增跨域依赖时先过 ArchUnit 和装配测试。

## 3. 数据与状态归属

### 3.1 DB 是最终事实

| 表 | 作用 |
|---|---|
| `seckill_activity` / `seckill_sku` / `seckill_stock` | 活动、SKU、秒杀库存 |
| `seckill_order` | 秒杀订单，`order_no` / `attempt_id` / `active_user_key` 唯一 |
| `seckill_attempt` | attempt 仲裁：`ORDERED` / `FAILED`，主键 `attempt_id` |
| `seckill_refund_task` | 秒杀退款后 Redis 终态修复任务 |
| `stock_flow` | 秒杀库存流水 |
| `inv_stock` / `inv_stock_flow` | 普通库存与流水 |
| `oms_order` / `oms_order_item` | 普通订单与明细 |
| `stock_allocation` | 普通库存 ↔ 秒杀库存划拨记录 |
| `seckill_allocation_reservation` | 划拨预约状态（reserved/aborted 墓碑），reserve/abort 行锁锚点 |
| `pay_order` / `pay_refund` | 支付单、退款单 |
| `order_close_dead` | 延迟关单 DLQ 落库 |
| `app_user` | 登录用户 |

订单、支付、退款、库存推进全部使用条件 UPDATE（CAS）；唯一键是幂等和并发仲裁的最终兜底。

### 3.2 Redis 是流量与状态闸门

| key | 作用 |
|---|---|
| `seckill:stock:{aid:skuId}` | 秒杀剩余库存 |
| `seckill:state:{aid:skuId}` | 用户状态 Hash |
| `seckill:processed:{aid:skuId}` | 终态 attempt 去重 |
| `seckill:pending:{aid:skuId}` | 未结案预占 ZSet |
| `seckill:activity:{aid}` / `seckill:token:...` | 活动快照、动态令牌 |

stock/state/processed/pending 共用 `{aid:skuId}` 同槽，保证 Lua 多 key 原子；锁使用独立 Redis 6380，不参与库存 Lua。

### 3.3 Redis 与 DB 的关系

- Redis 状态缺失或被新 attempt 接管：恢复 Job 在用户锁内按 DB 订单/attempt 事实补写或回补；
- 关单、退款等 DB 状态推进成功后，Redis 终态 best-effort 写入；失败由查询/重复下单按 `orderNo` 查 DB 兜底；
- attempt 表唯一键用于解决“事务 commit 结果未知”和“消费者/恢复 Job 同时判终态”的竞态。

## 4. 核心不变量

1. **库存归属**：秒杀库存必须由 `inv_stock` 划拨而来，不凭空生成；回补/回收以 `(biz_no, biz_type)` 唯一流水作为幂等闸门。
2. **退款与库存解耦**：未支付关单/取消回补库存；已支付退款只回补 `inv_stock`，不回补 `seckill_stock`，不恢复秒杀资格。
3. **状态推进**：订单、支付、退款、库存全部条件 UPDATE；重复请求幂等返回，禁止无条件覆盖。
4. **支付/关单竞态**：两者都竞争订单 `status=0`，只有一方成功。
5. **秒杀权威**：Redis 是流量闸门，DB 订单/库存是最终事实；Redis 与 DB 不一致时以 DB 修复。
6. **attempt 仲裁**：消费者建单写 `ORDERED`，失败/恢复 Job 写 `FAILED`；`attempt_id` 唯一键决定谁赢。
7. **消息语义**：延迟关单消息只带 `orderNo`，消费者以 DB 为准；失败重投，耗尽进 DLQ，Job 始终兜底。
8. **退款回补顺序**：先锁库存行 → 写 `REFUND:<orderNo>:<skuId>` 唯一流水 → 条件回补库存；流水冲突即幂等跳过。

## 5. 关键文档

| 主题 | 文档 |
|---|---|
| DCL 秒杀链路 | [seckill.md](seckill.md) |
| 普通下单/库存/划拨 | [trade.md](trade.md) |
| 支付/退款/支付对账 | [payment.md](payment.md) |
| 延迟关单/回收 | [close.md](close.md) |
| Job/监控/交易对账 | [operations.md](operations.md) |
| 鉴权 | [auth.md](auth.md) |
| 版本演进 | [seckill-evolution.md](seckill-evolution.md) |

## 6. 已知边界

- 锁 Redis 单节点、无 HA，锁不可用时依赖 DB 唯一键和状态机兜底；
- 秒杀消费链路无 MQ 重试/自动回滚，失败由恢复 Job 有界收敛，最坏约 `timeout + scan-interval`；
- Job 默认单实例 Spring Scheduling，多副本需切 XXL-Job；
- 支付/退款为同步 mock，没有真实渠道回调和账单；
- 普通下单、秒杀、支付仍在同一数据库，后续按 `mall-product / mall-inventory / mall-order` 拆分；
- 详细边界见各主题文档的“已知边界”一节。
