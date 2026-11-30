# 微服务秒杀商城（方案 A：无 requestId 状态机）

按《秒杀商城系统设计文档》与《方案 A 实施说明》落地的可运行切片：

**活动创建 → 库存预热 → 动态令牌 → Redis 状态机预扣 → MQ 异步建单 → 结果查询 → 超时关单/回补 → pending 补偿 → 取消重抢**。

技术基线：JDK 17、Spring Boot 3.3.5、MySQL 8、Redis 7、RocketMQ 5.3.1。

## 1. 模块结构

```
seckill-mall
├── mall-common              统一响应、错误码、业务异常
├── mall-seckill-api         对外 DTO、枚举
├── mall-seckill-core        状态机、Lua、消息端口、仓储、消费者/Job 逻辑
├── mall-seckill-service     REST 服务（下单、令牌、结果查询、管理端、本地演示/调试）
├── mall-seckill-consumer    RocketMQ 消费者（异步建单）
├── mall-job                 超时关单 + pending 补偿
├── deploy/rocketmq          本地 broker 配置
├── deploy/redis-cluster     本地 Redis Cluster 编排脚本
├── scripts                  冒烟、压测、演练脚本
└── docs                     设计文档、方案 A 说明、P0-04 报告
```

## 2. 快速启动

### 2.1 启动中间件

```bash
docker compose up -d --wait mysql redis rocketmq-namesrv rocketmq-broker
docker compose ps
```

> 本机 3306 若已被占用（例如本地 MySQL 服务），Docker MySQL 映射到 **3307**，应用默认连接 `localhost:3307`。

### 2.2 构建与测试

```bash
mvn clean package
npm install --prefix scripts --no-audit --no-fund
```

### 2.3 启动应用（三个终端）

```bash
java -jar mall-seckill-service/target/mall-seckill-service-1.0.0-SNAPSHOT.jar --spring.profiles.active=local
java -jar mall-seckill-consumer/target/mall-seckill-consumer-1.0.0-SNAPSHOT.jar
java -jar mall-job/target/mall-job-1.0.0-SNAPSHOT.jar
```

> `local` profile 才会启用 `demo-setup` 与 `debug/replay` 接口；生产禁止激活 local。

### 2.4 演示

```bash
node scripts/smoke-test.mjs
```

脚本会：创建/预热活动 → 获取令牌 → 下单 → 轮询结果 → 重复请求校验。

手工步骤：

```bash
# 1. 创建并预热活动（库存 100，SKU 2001）
curl -s -X POST http://localhost:8080/api/v1/admin/seckill/demo-setup

# 2. 获取令牌
curl -s -X POST http://localhost:8080/api/v1/seckill/token \
  -H 'Content-Type: application/json' -H 'X-User-Id: 1' \
  -d '{"activityId":1,"skuId":2001}'

# 3. 下单（无需 requestId）
curl -s -X POST http://localhost:8080/api/v1/seckill/orders \
  -H 'Content-Type: application/json' -H 'X-User-Id: 1' \
  -d '{"activityId":1,"skuId":2001,"quantity":1,"token":"<上一步 token>"}'

# 4. 查询结果（按活动 + SKU + 用户）
curl -s "http://localhost:8080/api/v1/seckill/orders/result?activityId=1&skuId=2001" \
  -H 'X-User-Id: 1'
```

预期：

- 下单返回 `PENDING`（或已处理时为 `SUCCESS`）；
- 同一用户重复请求返回同一状态/订单号，不重复扣减、不重复建单；
- 15 分钟后未支付，job 关单，库存回补，状态变为 `CANCELLED`；
- 取消后（`release_quota=true`）用户可重抢，生成新 attempt / 新订单。

### 2.5 无 RocketMQ 快速体验

```bash
java -jar mall-seckill-service/target/mall-seckill-service-1.0.0-SNAPSHOT.jar \
  --spring.profiles.active=local --seckill.mq.enabled=false
```

此时只启动 service 即可；本地发布器同步调用消费者逻辑，仅用于开发验证。

## 3. 方案 A 核心模型

| 项 | 实现 |
|---|---|
| 幂等键 | `(activityId, skuId, userId)` |
| attempt | 服务端 UUID，每次真正进入 PENDING 时生成 |
| Redis 状态 | `seckill:state:{aid:skuId}` Hash，field=userId |
| 状态值 | `PENDING:attempt` / `SUCCESS:attempt:orderNo` / `FAILED:attempt` / `CANCELLED:attempt:orderNo` |
| pending | `seckill:pending:{aid:skuId}` ZSet，member=`userId:attempt` |
| processed | `seckill:processed:{aid:skuId}` Set，记录终态 attempt，去重优化 |
| 用户级锁 | `seckill:lock:{aid:skuId}:{userId}`，SET NX PX，按用户+SKU 串行消费者 |
| 发送异常 | **不回滚**，保持 PENDING，由补偿任务重投 |
| 结果查询 | `activityId + skuId + userId` |
| 取消后重抢 | `active_user_key` 生成列仅对进行中/已支付订单唯一 |

详细状态机与 Lua 见 `docs/方案A-实施说明.md`。

## 4. 本地验证结果（2026-11-26）

### 4.1 构建与测试

| 验证项 | 结果 |
|---|---|
| `mvn clean package` | 35 个单元测试全部通过 |
| 冒烟 | PENDING → SUCCESS；重复请求返回同一 SUCCESS/orderNo |
| 超卖专项（100 用户抢 10 库存） | accepted=10，soldOut=90；10 笔成功订单；库存 0/10 |
| 同用户并发（20 个相同请求） | 全部返回状态；仅 1 笔订单；重复请求同一 orderNo |
| MQ 重复消费（重放 5 次） | 订单数 1；状态 SUCCESS；pending 0 |
| 用户级锁 / processed Set | state 含 attempt；processed Set 命中；锁已释放；pending=0；无消费者 ERROR |
| 消费者停机恢复 | 停机期间 PENDING；重启后 SUCCESS；订单数 1 |
| Broker 停机 | 200/PENDING，不回滚；DB 0 订单；Redis 库存 4；pending=1 |
| Broker 恢复 + 补偿 | 补偿重投后 SUCCESS；DB 库存 4/sold 1 |
| 取消后重抢 | 取消后状态 CANCELLED、库存回 5；重抢生成新订单，active 库存 4/sold 1 |
| Lua 单机基准 | 33,003 QPS，P99 5.688ms |
| Lua Cluster 单热点槽 | 27,090 QPS，P99 6.281ms（EVAL，保守） |
| Cluster 同槽 | 3 主 3 从；三键同槽（slot 220）；跨 tag `CROSSSLOT` |

### 4.2 专项脚本

```bash
node scripts/smoke-test.mjs
node scripts/oversell-test.mjs http://localhost:8080 10 100
node scripts/same-user-test.mjs http://localhost:8080
node scripts/mq-duplicate-test.mjs
node scripts/rebuy-test.mjs <activityId> <skuId> <userId>

# 消费者停机演练
node scripts/consumer-outage-prepare.mjs
node scripts/wait-result.mjs <activityId> <skuId> <userId>

# Broker 停机演练
docker compose stop rocketmq-broker
node scripts/broker-outage-test.mjs
docker compose start rocketmq-broker
```

### 4.3 P0-04 技术验证

```bash
docker compose --profile cluster up -d --wait redis-cluster
node scripts/cluster-validation.mjs
node scripts/lua-benchmark.mjs --host 127.0.0.1 --port 6379 --concurrency 50 --ops 100000
node scripts/lua-benchmark.mjs --cluster --concurrency 50 --ops 50000
```

报告见 `docs/P0-04-技术验证报告.md`（含方案 A 回归附录），演练手册见 `docs/P0-04-MQ可靠性演练手册.md`。

## 5. 接口

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/api/v1/seckill/token` | 获取动态令牌，Header `X-User-Id` |
| POST | `/api/v1/seckill/orders` | 下单，Header `X-User-Id` |
| GET | `/api/v1/seckill/orders/result` | 查询结果，参数 `activityId`、`skuId`，Header `X-User-Id` |
| POST | `/api/v1/admin/seckill/activities` | 创建活动（骨架阶段无鉴权） |
| POST | `/api/v1/admin/seckill/activities/{id}/preheat` | 手动预热 |
| POST | `/api/v1/admin/seckill/demo-setup` | 本地演示初始化（仅 local） |
| POST | `/api/v1/admin/seckill/debug/replay` | 按状态重放消息（仅 local，演练用） |

## 6. 关键配置

```yaml
seckill:
  mq:
    enabled: true
    consumer-enabled: true
  order:
    pay-timeout-seconds: 900
  pending:
    stale-seconds: 120
    rollback-seconds: 600
    auto-rollback-enabled: false   # 超阈值仅告警，人工处置
  token:
    secret: dev-secret-change-me
    ttl-seconds: 60
  state:
    retention-hours: 72            # 必须大于 MQ 消息保留时间
    processed-set-ttl-hours: 168   # processed attempt Set TTL
  lock:
    enabled: true
    lease-millis: 5000
    wait-millis: 200
    retry-interval-millis: 20
  cancel:
    release-quota: true
```

## 7. 当前骨架的边界

- **普通下单链路**尚未接入（本切片聚焦秒杀核心）；
- **库存划拨**未实现：活动库存直接创建，尚未从普通库存冻结/回收；
- **支付**未接入：订单停留在待支付，靠关单 Job 演示回补；
- **网关签名/防重放、限流、黑名单**未实现：当前仅令牌校验，接口直接暴露；
- **对账 Job**仅实现 pending 补偿，库存/订单全量对账待补；
- **调度**使用 Spring Scheduling，单实例；生产替换 XXL-Job 并加分布式锁；
- 管理端接口无 RBAC/审批，`demo-setup`/`debug/replay` 仅 local profile 暴露；
- 持久层使用 JdbcTemplate 以最小化依赖，正式开发可按团队规范替换 MyBatis-Plus；
- 消费者失败重试依赖 RocketMQ 默认策略，死信处理与补偿联动待补；
- 状态 Hash TTL 若小于 MQ 保留时间，迟到消息可能造成二次扣减，生产必须校验配置；
- 用户级 Redis 锁是减少重复 DB 事务的优化；锁失效时仍由 DB 条件更新、`active_user_key`、attempt CAS 和失败回查兜底。

## 8. 建议的下一步

1. 完成 P0-05：CI 流水线、镜像构建、测试环境部署；
2. 补普通下单链路与库存划拨；
3. 接入网关签名、限流、WAF 规则；
4. 补库存/订单对账 Job、死信处理与管理端鉴权；
5. 生产机型复测并决定是否启用库存分桶（Q-06）。
