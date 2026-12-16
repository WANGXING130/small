# 微服务秒杀商城（DCL 版）

当前实现采用 **msgIdSet + 用户锁 + DCL + DB 约束**，并用 **pending 清单 + 超时恢复 Job** 收敛异常路径；仍不做 MQ 重试和自动回滚。

技术基线：JDK 17、Spring Boot 3.3.5、MySQL 8、Redis 7、RocketMQ 5.3.1；全部 16 个仓储已迁移 MyBatis（公共映射配置在 `mall-infra`，mapper 仅限 repository 层）；构造器注入统一使用 Lombok `@RequiredArgsConstructor`。

## 1. 模块结构

```
seckill-mall
├── mall-common              统一响应、错误码、业务异常
├── mall-archunit            共享 ArchUnit 规则（service/consumer/job 复用）
├── mall-infra               RedisIdWorker、Clock、共享配置（Order/Close/Payment/Job）
├── mall-api-auth            认证 DTO
├── mall-api-payment         支付 DTO、PayableOrderPort
├── mall-api-seckill         秒杀 DTO、枚举、SeckillOrderQueryPort
├── mall-api-trade           交易 DTO、InventoryAllocationPort
├── mall-api-close           CloseResult、OrderCreatedEvent
├── mall-domain-trade        普通下单、库存划拨/回收、退款库存、普通关单
├── mall-domain-seckill        seckill 域：DCL 状态机、Lua、锁、仓储、消费者
├── mall-seckill-admin       管理端活动创建、预热、库存回收
├── mall-domain-close        延迟关单、DLQ、关单消息发布
├── mall-domain-payment      支付、退款、对账
├── mall-seckill-service     REST 服务（下单、令牌、结果查询、管理端、本地演示）
├── mall-seckill-consumer    RocketMQ 消费者（建单 + 延迟关单 + DLQ）
├── mall-job                 本地调度 / XXL-Job 执行器、对账、关单、恢复、回收
├── deploy/                  RocketMQ 配置
├── scripts                  冒烟、压测、演练脚本
└── docs                     当前文档索引、设计说明、历史归档
```

配置分组：`seckill.*`（mq/token/cancel/state/lock/pending/attempt）保留在 `mall-domain-seckill` 的 `SeckillProperties`；`seckill.order`、`seckill.close`、`seckill.payment`、`seckill.job` 拆到 `mall-infra` 的 `OrderProperties`、`CloseProperties`、`PaymentProperties`、`JobProperties`，由 `InfraPropertiesConfiguration` 统一注册。

应用装配改为模块显式 `@Import`，不再统一 `scanBasePackages = "com.mall"`：

- infra 暴露 `InfraModuleConfiguration`（Clock、RedisIdWorker、共享配置属性）；trade/payment/admin 各暴露一个模块配置；close 拆成 `CloseMqConfiguration` / `CloseServiceConfiguration` / `CloseRepositoryConfiguration`；
- seckill 按角色切片：`SeckillCoreConfiguration`（message/redis/repository/base）、`SeckillMqConfiguration`、`SeckillApiConfiguration`、`SeckillOrderConfiguration`、`SeckillLocalOrderConfiguration`（mq.enabled=false 时装配建单处理器）、`SeckillCloseConfiguration`、`SeckillRefundConfiguration`、`SeckillJobConfiguration`、`SeckillStartupConfiguration`；
- `mall-seckill-service`：Infra + Trade + Payment + CloseMq + SeckillCore/Mq/Api/LocalOrder/Refund + SeckillAdmin；
- `mall-seckill-consumer`：Infra + Trade + SeckillCore/Order/Close/Startup + 三个 Close 配置（需要 close 生产者投递/重投延迟关单消息）；
- `mall-job`：Infra + Trade + Payment + SeckillCore/Close/Refund/Job/Startup + SeckillAdmin。

三个应用各有一个 `@SpringBootTest` 上下文冒烟测试，同时断言必需 Bean 存在、非本角色 Bean 不存在（如 consumer 不创建退款状态服务和秒杀消息生产者）；装配回归会在 CI 直接失败。

## 2. 快速启动

```bash
docker compose up -d --wait mysql redis redis-lock rocketmq-namesrv rocketmq-broker
mvn clean package
npm install --prefix scripts --no-audit --no-fund
```

三个终端：

```bash
java -jar mall-seckill-service/target/mall-seckill-service-1.0.0-SNAPSHOT.jar --spring.profiles.active=local
java -jar mall-seckill-consumer/target/mall-seckill-consumer-1.0.0-SNAPSHOT.jar
java -jar mall-job/target/mall-job-1.0.0-SNAPSHOT.jar
```

> 本机 3306 被占用时 Docker MySQL 映射到 **3307**，应用默认连接 3307。

> 锁使用独立的单节点 Redis `6380`（容器 `redis-lock`），主 Redis `6379` 继续存 stock/state/pending/token。
> 锁 Redis 不做 HA、不持久化；它不可用时锁获取失败，由 DB 唯一键和状态机兜底。

> 迁移使用 Flyway：V1 建表、V2 关单死信、V3 登录用户、V4 退款任务、V5 移除演示账号、V6 attempt 表、V7/V8 索引、V9 边界标志。从旧版本升级需重建数据库：
> `DROP DATABASE seckill_db; CREATE DATABASE seckill_db;`，或 `docker compose down -v`，
> 否则 Flyway 会因历史版本文件缺失/校验失败。

> V6-V9 只由 `mall-seckill-service` 的 Flyway 执行；consumer/job 的 Flyway 为 false，部署时先启动 service 完成迁移，再启动 consumer/job。consumer/job 启动时会校验 `seckill_attempt` 实际列。

### 2.1 登录与鉴权

```bash
curl -s -X POST http://localhost:8080/api/v1/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"demo","password":"demo123"}'
```

返回 `token` 后，所有 `/api/**` 请求携带：

```text
Authorization: Bearer <token>
```

- 演示账号只在 `local` profile 下由 `LocalDemoUserInitializer` 创建：`demo/demo123`（USER）、`admin/admin123`（ADMIN）；V5 迁移会删除 V3 中已知密码的种子账号，生产环境不会再自动出现这两个账号；
- 生产管理员必须通过独立运维流程创建；`JWT_SECRET` 必须至少 32 字节，未设置时服务启动失败；
- 经网关部署时设置 `TRUST_GATEWAY_HEADERS=true` + `GATEWAY_INTERNAL_TOKEN`，信任网关注入的 `X-User-Id/X-Username/X-Role`；未开启或 token 不匹配时回落 Bearer JWT；
- `/api/v1/admin/**` 需要 ADMIN 角色，用户 token 访问返回 403；
- 未登录或 token 无效返回 401；
- 本地测试脚本通过 `scripts/auth.mjs` 按测试用户签发 token，真实客户端必须走登录接口；
- 本地脚本默认使用 `application-local.yml` 中的开发密钥，服务与脚本需使用同一密钥。

## 3. DCL 模型

| 项 | 实现 |
|---|---|
| 幂等键 | `(activityId, skuId, userId)` |
| attempt | 服务端 UUID；写入 `PENDING:<attempt>`，并作为 processed Set 的 member |
| state | `PENDING:<attempt>` / `SUCCESS:orderNo` / `FAILED` / `CANCELLED:orderNo` / `REFUNDED:orderNo` |
| processed | `seckill:processed:{aid:skuId}` Set，member=attempt |
| pending | `seckill:pending:{aid:skuId}` ZSet，member=`userId:attempt`，score=预占时间 |
| 用户锁 | `seckill:lock:<activityId>:<skuId>:<userId>`，SET NX PX，锁租约 15s；建单事务 `timeout=5`；单体阶段不全局设置 3s，拆出秒杀服务后由其 DataSource 设置 |
| 消费者 | 锁 + DCL + DB 事务；锁忙保留 pending，不写终态 |
| 失败 | 先查 active 订单：有单按订单状态收敛；无单 claimFailed，由 attempt 唯一键裁决 ORDERED/FAILED；claim 自身 DB 异常才保留 PENDING |
| 发送失败 | 保持 PENDING；恢复 Job 到期后锁内 claim FAILED 并回补库存，不再重投 |
| MQ 异常 | 记录日志后 ACK，不重试；pending 清单兜底 |
| 补偿 | 超时恢复 Job：锁内重读 state/order/attempt；有单补 SUCCESS/CANCELLED/REFUNDED，无单 claim FAILED；state 缺失幂等回补库存 |
| 读修复 | 查询发现 PENDING 超时，直接查 DB 活跃订单并补状态 |
| 关单 | 与消费者共用用户+SKU 锁；支持 `PENDING -> CANCELLED` 并回补库存；DB 是最终事实，Redis 终态 best-effort，查询按 DB 兜底 |

详细流程见 `docs/seckill.md`。

### 3.1 普通下单与库存划拨

普通商品、普通库存、普通订单暂以模块化单体切片落在同一服务/数据库：

- `POST /api/v1/admin/inventory/stocks`：种子 SKU 与普通库存，已存在时必须显式 `allowReset=true`，且有待支付订单/未回收划拨时拒绝；
- `POST /api/v1/orders`：本地事务 + 条件扣减 + `(userId, clientRequestId)` 幂等，并发撞键后返回同一订单；同键但请求体（SKU+数量）不一致返回 1007；
- `GET /api/v1/orders/{orderNo}`、`POST /cancel`；支付统一走 `POST /api/v1/payments`；
- 秒杀活动创建时从 `inv_stock` 划拨库存，写 `stock_allocation` 与 `inv_stock_flow`；`clientRequestId` 必填，重复创建返回同一活动/创建状态；
- 活动创建采用“草稿活动 + 两个本地短事务 + trade 幂等划拨”；任一步失败落 `create_status=2` 需人工处理，不自动回滚/重试，由管理端 `retry-create` / `abort-create` 人工决策；中止通过 trade 预约墓碑防止迟到划拨；
- 普通下单和秒杀共享商品主数据，但库存通过划拨隔离。

详细见 `docs/trade.md`。

### 3.2 活动创建失败的人工处理

```text
POST /activities  -> Tx1 建草稿活动(status=0, create_status=0) + 停用 SKU
                  -> trade.reserveForSeckill（幂等，独立事务）
                  -> Tx2 激活(status=1, create_status=1, allocated=1) + 启用 SKU + 写 seckill_stock
```

- 任一步失败：活动保持隐藏草稿 `status=0`，`create_status=2`，记录 `failed_step/last_error/failed_at`，不自动回滚/重试；接口返回 HTTP `202` + `createStatus=MANUAL_REVIEW` + `activityId`；正常激活返回 HTTP `200`。
- 失败后可能有一笔库存被 trade 暂时占用，直到人工处理；活动创建低频、可提前发布，该代价可接受。
- `create_status`: 0 创建中、1 已激活、2 需人工处理、3 已中止、4 中止中。
- 管理端查询 `GET /activities?createStatus=ATTENTION`（默认，返回 MANUAL_REVIEW + ABORTING）；也兼容 `FAILED_MANUAL`/`MANUAL_REVIEW`/`ABORTING`/数字。
- 已取消活动用同一 `clientRequestId` 重放时返回 `createStatus=CANCELLED`，`activityStatus=4`，不会伪装成可用的 `ACTIVE`。
- `retry-create`：读草稿 SKU -> 幂等 `reserveForSeckill` -> Tx2 激活；失败继续停在人工状态；活动已结束则拒绝。
- `abort-create`：先把活动置为 `ABORTING(status=4, create_status=4)` 阻止激活，再调用 trade `abortSeckillReservation`（按已划拨明细释放 + 写 `ABORT:` 流水 + 标记已回收 + 写 ABORTED 墓碑），最后置 `status=4, create_status=3`；重复调用安全；释放失败停在 `ABORTING`，可重试。
- Job 扫描 `create_status=0 AND created_at < now - stuck-seconds`，标记 `create_status=2, failed_step=STUCK` 并告警；不自动修复。
- 只读对账 Job 报告 `ACTIVE` 无划拨、`ABORTED`/`ABORTING` 仍有未回收划拨；只告警不修复。

## 4. 演示

```bash
node scripts/smoke-test.mjs
```

本地验证（2026-12-14，B-06 活动创建人工补偿、草稿/激活/中止状态、trade 划拨预约墓碑、commerce 内部接口与释放幂等、payment/close 远程端口适配、payment 退款 outbox、job 远程适配与 outbox claim/heartbeat 后）：**385 个用例（345 个单测 + 40 个 Testcontainers）**；本地无 Docker 时 40 个集成测试跳过，CI 全量执行。简化前基线（2026-12-01）已覆盖：冒烟、超卖（10/90）、同用户并发（20 请求 1 单）、取消重抢、普通下单/取消/支付、超时关单、库存划拨与活动回收、跨用户 `clientRequestId` 隔离、幂等重放、过期支付拒绝、库存种子保护、退款只回补普通库存、活动创建幂等、交易对账与 Prometheus/Alertmanager 接入。简化后 smoke 通过；停 consumer 演练：下单保持 PENDING，约 65s 后由恢复 Job claim FAILED 并回补库存，consumer 重启后旧消息不再建单。

另含 40 个 Testcontainers 集成测试（MySQL：异常映射 + V6/V7/V8 attempt 表、claimOrdered 冲突回滚、activity-based 清理、schema 缺列检测、mapper 级锁等待翻译、支付/交易/秒杀/outbox mapper SQL 与 record 构造映射、活动创建人工状态与划拨中止墓碑、V1–V13 空库迁移；Redis：state TTL 只延长、attempt 归属修复、supersede 释放多余预占、RedisIdWorker 位布局/并发/跨日/溢出）；没有可用 Docker 时自动跳过，CI Linux 会执行。登录用户与关单死信 mapper 通过真实启动/鉴权脚本验证。

CI：`.github/workflows/ci.yml` 在 push `main` / PR 时执行 `mvn -B -ntp -Dapi.version=1.44 clean test`，并在 Testcontainers 被跳过时让 CI 失败。

### 架构护栏

`ArchitectureBoundaryTest`（ArchUnit，规则由 `mall-archunit` 共享，在 service/consumer/job 各自 classpath 执行）随 `mvn test` 执行，跨域 repository/entity 访问是硬规则：

- redis 基础设施不得依赖 seckill service；
- 各域不得直接访问其他域的 repository/entity；
- `@Transactional` 只能出现在 service/tx/admin 层，`JdbcTemplate` 与 MyBatis mapper 只能出现在 repository 层，mapper 只能被 repository 适配器使用；
- close/payment 只能依赖 API/端口，禁止依赖 trade/seckill 的实现（close 的 MQ namesrv 已收到 `CloseProperties`）；
- 关单事件通过 `outbox_event` 在订单事务内落库，由 Job relay 投递；失败退避重试、超限死信，Job 兜底关单；
- `TableOwnershipTest` 用 DOM 解析 mapper XML（CDATA 已展开，且断言每个 mapper 解析出的表集合非空），按 `table-ownership.properties` 校验表归属；B-01/B-02/B-03 均已消除跨域 JOIN，当前无豁免；
- controller 只允许放在 `controller` 包。

跨域访问已收敛到 service/port：

- `ProductSkuService`（trade）替代商品 SKU repository；
- `PayableOrderPort`（`payment.api`）由普通/秒杀订单适配器实现，支付网关不再直连 repository；
- `SeckillOrderQueryPort`（`seckill.api`）供退款回补读取 sku/quantity；
- `InventoryAllocationPort`（`trade.api`）负责秒杀库存回收回补普通库存；
- `NormalOrderCloseService` 归入 trade，`CloseResult` 移到 `close.api`。

手工：

```bash
ADMIN_TOKEN=$(curl -s -X POST http://localhost:8080/api/v1/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"admin123"}' | jq -r .data.token)
USER_TOKEN=$(curl -s -X POST http://localhost:8080/api/v1/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"demo","password":"demo123"}' | jq -r .data.token)

curl -s -X POST http://localhost:8080/api/v1/admin/seckill/demo-setup \
  -H "Authorization: Bearer $ADMIN_TOKEN"
curl -s -X POST http://localhost:8080/api/v1/seckill/token \
  -H 'Content-Type: application/json' -H "Authorization: Bearer $USER_TOKEN" \
  -d '{"activityId":1,"skuId":2001}'
curl -s -X POST http://localhost:8080/api/v1/seckill/orders \
  -H 'Content-Type: application/json' -H "Authorization: Bearer $USER_TOKEN" \
  -d '{"activityId":1,"skuId":2001,"quantity":1,"token":"<token>"}'
curl -s "http://localhost:8080/api/v1/seckill/orders/result?activityId=1&skuId=2001" \
  -H "Authorization: Bearer $USER_TOKEN"
```

## 5. 专项脚本

```bash
node scripts/auth-test.mjs
node scripts/oversell-test.mjs http://localhost:8080 10 100
node scripts/same-user-test.mjs http://localhost:8080
node scripts/rebuy-test.mjs <activityId> <skuId> <userId>
node scripts/normal-order-test.mjs
node scripts/normal-order-idempotency-test.mjs
# 需要 job 使用短回收周期/grace=0，见脚本注释
node scripts/recycle-test.mjs

node scripts/cluster-validation.mjs
node scripts/lua-benchmark.mjs --host 127.0.0.1 --port 6379 --concurrency 50 --ops 100000
```

> 脚本通过 `scripts/auth.mjs` 使用 `JWT_SECRET`（默认开发密钥）签发测试 token；如果服务启动时设置了 `JWT_SECRET`，运行脚本也要设置同一个值。

## 6. 接口

所有 `/api/**` 接口（除登录外）都要求 `Authorization: Bearer <token>`。

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/api/v1/auth/login` | 登录，返回 JWT |
| GET | `/api/v1/auth/me` | 当前用户 |
| POST | `/api/v1/seckill/token` | 秒杀动态令牌 |
| POST | `/api/v1/seckill/orders` | 秒杀下单 |
| GET | `/api/v1/seckill/orders/result` | 结果，参数 `activityId`、`skuId` |
| POST | `/api/v1/admin/seckill/activities` | 创建活动（`clientRequestId` 必填；失败返回 HTTP 202 + `MANUAL_REVIEW` + activityId） |
| GET | `/api/v1/admin/seckill/activities?createStatus=ATTENTION` | 查询需人工处理 + 中止中的活动创建（默认） |
| GET | `/api/v1/admin/seckill/activity-requests/{requestId}` | 按幂等键查询创建状态 |
| POST | `/api/v1/admin/seckill/activities/{id}/retry-create` | 人工重试（幂等划拨 + 激活） |
| POST | `/api/v1/admin/seckill/activities/{id}/abort-create` | 人工中止（释放划拨 + 墓碑 + 取消活动） |
| POST | `/api/v1/admin/seckill/activities/{id}/preheat` | 预热（仅已激活活动） |
| POST | `/api/v1/admin/seckill/activities/{id}/cancel` | 取消活动并释放剩余库存（仅已激活活动；有未支付订单时拒绝） |
| POST | `/api/v1/admin/seckill/demo-setup` | 本地演示（仅 local） |
| POST | `/api/v1/orders` | 普通下单，body 含 `clientRequestId` |
| GET | `/api/v1/orders/{orderNo}` | 普通订单查询 |
| POST | `/api/v1/orders/{orderNo}/cancel` | 取消普通订单并回补库存 |
| POST | `/api/v1/payments` | 创建支付单（普通/秒杀订单） |
| GET | `/api/v1/payments/{payNo}` | 查询支付单 |
| POST | `/api/v1/payments/{payNo}/pay` | 同步 mock 支付 |
| POST | `/api/v1/payments/{payNo}/refund` | 同步 mock 退款 |
| POST | `/api/v1/admin/inventory/stocks` | 种子/重置普通库存，重置需 `allowReset=true` |
| GET | `/api/v1/admin/inventory/stocks/{skuId}` | 查询普通库存 |

## 7. 配置

```yaml
seckill:
  mq:
    enabled: true
  order:
    pay-timeout-seconds: 900
  token:
    secret: dev-secret-change-me
    ttl-seconds: 60
  auth:
    # 非 local 必须通过 JWT_SECRET 注入；local profile 在 application-local.yml 中提供开发密钥
    jwt-secret: ${JWT_SECRET:}
    token-ttl-seconds: 3600
    # 经网关部署时开启；必须同时注入与 gateway 一致的 GATEWAY_INTERNAL_TOKEN
    trust-gateway-headers: ${TRUST_GATEWAY_HEADERS:false}
    gateway-token: ${GATEWAY_INTERNAL_TOKEN:}
    actuator-public: false
  internal:
    # /internal/** 内部 API 校验 token（mall-seckill 调用 commerce 划拨接口）；未配置时 fail-closed
    token: ${INTERNAL_API_TOKEN:}
  remote:
    # 切流阶段：仅当网关已切流、单体秒杀写入口停用且数据已迁移时显式设置 SECKILL_REMOTE_ENABLED=true
    # payment/close 改调 mall-seckill /internal/seckill/**；默认关闭避免未切流时误调用
    # 支付/退款远程调用已移到本地事务外，并通过 payment_outbox_event 补偿库存回补与秒杀终态任务
    enabled: ${SECKILL_REMOTE_ENABLED:false}
    base-url: ${SECKILL_SERVICE_URL:http://localhost:8082}
    connect-timeout-ms: ${SECKILL_CLIENT_CONNECT_TIMEOUT_MS:2000}
    read-timeout-ms: ${SECKILL_CLIENT_READ_TIMEOUT_MS:5000}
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
    # 主清理按 activity.end_time + state.retentionHours；retention-days 只用于孤儿 attempt 兜底
    retention-days: 30
    clean-batch: 5000
    clean-interval-ms: 600000
    startup-check: true
  job:
    close-interval-ms: 300000
    close-batch: 200
    normal-close-interval-ms: 300000
    normal-close-batch: 200
    recycle-interval-ms: 60000
    recycle-batch: 50
    recycle-grace-seconds: 1800
    trade-reconcile-interval-ms: 60000
    trade-reconcile-batch: 50
  payment:
    reconcile-interval-ms: 60000
    reconcile-batch: 200
    refund-state-interval-ms: 30000
    refund-state-retry-interval-ms: 300000
    refund-state-batch: 100
    refund-state-max-attempts: 5
    refund-state-backoff-seconds: 30
  close:
    mq-enabled: true
    normal-topic: ORDER_CLOSE_NORMAL
    seckill-topic: ORDER_CLOSE_SECKILL
    producer-group: order-close-producer-group
    normal-consumer-group: order-close-normal-group
    seckill-consumer-group: order-close-seckill-group
    dlq-consumer-group: order-close-dlq-group
    max-reconsume-times: 5
    fallback-grace-seconds: 60
  cancel:
    release-quota: true
```

Job 调度：`seckill.job.mode=scheduling`（默认，本地单实例）或 `xxl`（外部 xxl-job-admin 调度）。

监控：

- service `8080`、job `18081`、consumer `18082` 的 `/actuator/prometheus`；
- 本地启动 Prometheus/Alertmanager：

```bash
docker compose --profile monitoring up -d prometheus alertmanager
```

## 8. 已知边界（按业务取舍）

- **发送失败/消息丢失**：state 保持 PENDING；恢复 Job 在 `timeout-millis` 后锁内按 DB 事实收敛，无单则 claim FAILED 并回补库存，不再重投；最坏收敛约 `timeout + scan-interval`（默认 ~75s）。
- **秒杀建单消费链路无 MQ 重试**：瞬时失败、解析失败、DB 抖动会直接 claim FAILED，由用户重试；pending 清单和恢复 Job 只兜底“消息没被可靠处理”。
- **锁忙**：消费者短暂重试，仍忙则保留 pending，由恢复 Job 在锁内收敛。
- **锁租约**：lease 15s、事务 timeout 5s；单体阶段不全局设置 `innodb_lock_wait_timeout=3`，拆出秒杀服务后由其 DataSource 设置；即使租约过期，attempt 唯一键仍能裁决，不允许重复订单。
- **state 缺失**：恢复 Job 以 pending 清单为凭据，幂等回补库存；查询可回落 DB。
- **Job 调度**：`mall-job` 配置 `spring.task.scheduling.pool.size=4`，避免 pending/cleanup/关单/回收互相阻塞，同时给 Hikari 连接池留余量；开启优雅关闭；生产可切 XXL-Job 分片。
- **attempt 清理**：主路径按活动结束时间清理，只处理 `end_time + state.retentionHours < now` 且 `created_at < cutoff` 的 attempt；删除前再确认该用户 state 字段和 pending 成员都不存在，活动和 state 存活期间不会删；`retention-days` 只兜底孤儿 attempt。因此活动窗口不再受固定 retention 限制。
- **commit 结果未知**：订单与 ORDERED 同事务，claimFailed 通过 attempt 主键裁决；只有 claim 本身写不进去时才保留 PENDING。
- **Redis 整体不可用**：主 Redis 不可用时秒杀状态/库存无法自愈；锁 Redis 是单节点、不做 HA，不可用时消费者/关单/恢复 Job 的锁获取失败，依赖 DB 唯一键和状态机兜底。
- 秒杀消费链路无 auto-rollback；延迟关单链路有独立的 DLQ 消费者，死信落 `order_close_dead`。
- 已接入 JWT + USER/ADMIN 角色；部署在 gateway 后时可按开关信任网关透传身份头（内部 token 校验），并保留 JWT 兜底；演示账号只在 `local` profile 创建，生产需通过运维流程创建管理员并注入 `JWT_SECRET`；Actuator 默认仅 ADMIN 可访问，`local` profile 才匿名开放，job/consumer 的 Actuator 仍需按网络策略收紧。
- 应用层不做限流（含登录失败次数限制）；后续拆微服务时统一在网关实现。
- 支付/退款为同步 mock：订单与支付记录双 CAS、退款唯一键幂等；退款成功只回补普通库存 `inv_stock`，不回补秒杀库存/资格；秒杀退款 Redis 终态由 `seckill_refund_task` 在事务提交后异步修复，死信可按瞬时原因由 Job 重试并告警。
- 交易/库存对账只报告（Redis 库存与 DB 不一致、陈旧 PENDING），不自动修复。
- 普通下单与秒杀仍在同一应用/DB，后续按微服务拆分。
- 秒杀库存回收默认在活动结束后 30 分钟执行；有未支付秒杀订单时不会回收，避免关单回补到已清零的秒杀库存；退款直接回补普通库存，不参与活动库存回收。
- 关单以 RocketMQ 定时消息为主、Job 兜底；消息丢失/消费者停机时最长约 6 分钟（5 分钟扫描间隔 + 60s grace）由 Job 关闭。DB 是订单状态最终事实；Redis 终态写入失败会记录 `seckill_cancel_state_write_error_total`（`SeckillCancelStateWriteError` 告警），结果查询和重复下单按 state 的 orderNo 唯一索引查 DB 兜底并 best-effort 修复 Redis。
- 订单/支付/退款号由 `RedisIdWorker` 在 DB 事务外生成，避免持有行锁时等待 Redis INCR；计数器依赖主 Redis 持久化且不淘汰。
- Job 支持 Spring Scheduling 与 XXL-Job 双模式；xxl-job-admin 未包含在本仓库，需要外部部署。
- 监控已接入 Prometheus/Alertmanager，但 Alertmanager receiver 是占位 webhook，未接真实通知渠道。

## 9. 核心不变量（修改核心链路前必读）

- **库存归属**：秒杀库存由 `inv_stock` 划拨而来，不凭空生成；任何回补/回收都必须以 `(biz_no, biz_type)` 唯一流水作为幂等闸门。
- **退款与库存解耦**：未支付关单/取消回补库存；已支付退款只回补 `inv_stock`，不回补 `seckill_stock`，不恢复秒杀购买资格。
- **状态推进**：订单、支付、退款全部使用条件 UPDATE（CAS），禁止无条件覆盖；重复请求必须幂等返回。
- **支付/关单竞态**：两者竞争 `status=0`，只有一方成功；支付前校验订单待支付，关单只处理仍待支付的订单。
- **秒杀权威**：Redis 只是流量与状态闸门，DB 订单/库存是最终事实；Redis 状态缺失时以 DB 为准修复。
- **attempt 仲裁**：消费者建单写 `seckill_attempt ORDERED`，失败/恢复 Job 在用户+SKU 锁内写 `FAILED`；`attempt_id` 唯一键决定谁赢，避免查不到未提交订单而误判。
- **消息语义**：延迟关单消息只携带 `orderNo`，消费者以 DB 为准；消费失败重投，耗尽进 DLQ；Job 始终兜底。
- **退款回补顺序**：先锁库存行 → 写 `REFUND:<orderNo>:<skuId>` 流水 → 条件回补库存；流水冲突即幂等跳过。

## 10. 生产部署下一步

1. 按需扩展真实支付渠道、退款回调与账单对账；
2. 补 DB/state/库存对账修复；
3. 生产环境评估锁 lease 与 DB 事务 p99；
4. 网关鉴权/限流/签名、XXL-Job 化、微服务拆分。

## 11. 相关文档

- `docs/README.md`（文档索引：当前实现 / 历史归档）
- `docs/architecture.md`（当前模块、数据模型、核心不变量）
- `docs/seckill.md`（DCL 秒杀链路）
- `docs/trade.md`（普通下单、库存、划拨）
- `docs/payment.md`（mock 支付、退款、支付对账）
- `docs/close.md`（延迟关单、活动取消与库存回收）
- `docs/operations.md`（Job 调度、监控告警、交易/库存对账）
- `docs/auth.md`（JWT、角色与 Actuator 授权）
- `docs/seckill-evolution.md`（秒杀链路 V1 → V2 → DCL 演进）
- `docs/history/`（方案 A、初始设计与排期，仅历史参考）
