> **历史文档（2026-11）**：当前实现为 DCL 简化版，无 MQ 重试/pending 补偿。
> 本文的重复消费、消费者停机、Broker 停机补偿演练属于方案 A 基线；当前行为见 [../seckill.md](../seckill.md)。

# P0-04 技术验证报告：Lua 基准、Cluster 同槽、MQ 可靠性

| 项目 | 内容 |
|---|---|
| 文档版本 | v1.1 |
| 验证日期 | 2026-11-26 |
| 验证环境 | 本地开发机 + Docker Desktop（Windows 11） |
| 关联文档 | 《秒杀商城系统设计文档》《秒杀商城实施执行计划》《P0-04 MQ 可靠性演练手册》 |
| 结论 | **有条件通过**：核心链路与集群同槽设计验证通过；容量数字需在生产目标机型复测 |

---

> **2026-11-26 晚更新（方案 A）**：秒杀实现已重构为“无 requestId + 服务端 attempt 状态机”。本文第 3、5 节的 requestId 版本结果为历史基线；方案 A 最新回归结果见 1.1 节与《方案 A 实施说明》。核心行为变化：ACK 超时不回滚，保持 PENDING 由补偿重投；取消后允许重抢。

---

## 1. 结论摘要

| 验证项 | 结果 | 结论 |
|---|---|---|
| Lua 单分片吞吐（单机 Redis） | 约 **4.9 万 QPS**，P99 **3.85ms**，0 失败 | 满足本地验证目标；生产需按目标机型复测 |
| Lua 热点槽吞吐（Cluster，单槽） | 约 **3.87 万 QPS**，P99 **3.97ms**，0 失败 | 热点 SKU 单分片可承接数万 QPS；超过则启用分桶预案 |
| Cluster 同槽 | `{aid:skuId}` 三键槽位一致；跨 tag 触发 `CROSSSLOT` | 设计有效，Lua 可在 Cluster 执行 |
| MQ 重复消费 | 同一消息重放 5 次，仍只有 1 笔订单、结果订单号不变 | 幂等有效 |
| 消费者停机恢复 | 停机期间结果 PENDING，重启后自动消费并成功 | 消息不丢，恢复后可自愈 |
| Broker 停机 | 接口 503/3002，结果 FAIL/PUBLISH_FAILED，Redis 回滚，DB 无订单 | 发布失败回滚路径有效 |
| pending 自动回滚风险 | 发现“先回滚后消费”可能造成库存漂移 | **已改为默认关闭自动回滚**（`auto-rollback-enabled=false`） |

### 1.1 方案 A 回归结果（2026-11-26 晚）

| 验证项 | 方案 A 结果 |
|---|---|
| 单测 / 构建 | 31 个单元测试全部通过 |
| Lua 单机（状态机版） | 33,003 QPS，P99 5.688ms，0 失败 |
| Lua Cluster 单热点槽 | 27,090 QPS，P99 6.281ms，0 失败（EVAL，保守） |
| Cluster 同槽 | 3 主 3 从；stock/state/pending 同槽（slot 220）；跨 tag `CROSSSLOT` |
| 超卖专项 | 100 用户抢 10 件：10 成功、90 售罄，库存 0/10 |
| 同用户并发 | 20 个相同请求仅 1 笔订单；重复请求返回同一 orderNo |
| 重复消费 | 重放 5 次，订单数 1，状态 SUCCESS |
| 消费者停机恢复 | 停机期间 PENDING；重启后 SUCCESS；订单数 1 |
| Broker 停机 | 200/PENDING，不回滚；DB 0 订单；Redis 库存 -1；pending=1 |
| Broker 恢复补偿 | 补偿重投后 SUCCESS；DB 库存 4/sold 1 |
| 取消后重抢 | 取消后 state CANCELLED、库存回 5；重抢生成新 attempt/新订单，active 库存 4/sold 1 |
| 用户级锁 + processed Set（2026-11-30） | 35 个单测通过；冒烟/重复消费/超卖/同用户并发回归通过；processed Set 命中 attempt、锁释放、pending=0、无 ERROR |

**建议**：

1. 单 SKU 网关限流不超过本环境实测值的 **80%**（约 3.5 万～4 万 QPS），生产按目标 Redis 规格重新压测后确定；
2. Q-06 分桶阈值建议先按“单 SKU 峰值 > 单分片实测 70%”触发预案；
3. 增加 pending 超时数量、自动回滚关闭、MQ 堆积的监控告警；
4. 生产环境禁止使用 `auto-rollback-enabled=true` 自动回滚 pending，等待死信/人工确认。

---

## 2. 验证环境

| 组件 | 版本/规格 | 说明 |
|---|---|---|
| 宿主 | Windows 11，Docker Desktop 29.9.2 | 共享开发机，存在应用与其他容器干扰 |
| JDK | 17.0.12 | 与工程基线一致 |
| Node.js | 24.16.0 | 压测与演练脚本 |
| Redis（单机） | 7.2，AOF everysec，单容器 | 应用与压测共用 |
| Redis Cluster | 7.2，3 主 3 从（6 节点单容器，announce 127.0.0.1） | 仅用于同槽验证与热点槽压测 |
| RocketMQ | 5.3.1（namesrv + broker，brokerIP1=127.0.0.1） | 本地单主 |
| MySQL | 8.0，Docker 映射 3307 | 本机 3306 已被本地 mysqld 占用 |
| 应用 | service / consumer / job，JDK 17 | Runbook 见 README |

> 所有数字均来自本地 Docker Desktop，不代表生产容量；生产压测必须在目标规格、目标网络、目标中间件参数下复测。

---

## 3. Lua 基准压测

### 3.1 方法

- 脚本：`scripts/lua-benchmark.mjs`
- 使用与生产一致的 `seckill_deduct.lua`（库存扣减 + 购买者去重 + pending 写入）；
- 单机模式通过 `EVALSHA` 执行；Cluster 模式通过 `EVAL` 按 key 路由执行（保守，脚本体会随请求发送）；
- 所有压测 key 使用同一 hash tag `{9001:9001}`，模拟单个热点 SKU；
- 每个请求使用唯一 `userId` 与 `requestId`，避免提前命中“已购买”分支；
- 初始库存 = ops + 1000；执行 2000 次预热后重置 key，再开始计时；
- 并发 50，客户端与服务端同机，延迟包含网络与客户端调度开销。

### 3.2 结果

| 指标 | 单机 Redis | Redis Cluster（单热点槽） |
|---|---|---|
| 执行模式 | EVALSHA | EVAL（每请求带脚本） |
| 并发 | 50 | 50 |
| 总请求数 | 100,000 | 50,000 |
| 耗时 | 2,039 ms | 1,290 ms |
| **QPS** | **49,037** | **38,749** |
| 平均延迟 | 1.019 ms | 1.289 ms |
| P50 | 0.854 ms | 1.096 ms |
| P95 | 2.274 ms | 2.774 ms |
| **P99** | **3.853 ms** | **3.970 ms** |
| 最大延迟 | 9.613 ms | 6.248 ms |
| 负结果（售罄/已购） | 0 | 0 |
| 失败 | 0 | 0 |

### 3.3 分析

1. 单机 Redis 在本机约 **4.9 万 QPS**，P99 小于 4ms，作为单 SKU 热点 key 的基准值；
2. Cluster 压测中所有 key 命中同一槽，实际由单个 master 承接；因使用 EVAL（脚本体较大）且经过集群路由，数字低于单机，属于**保守值**；
3. Cluster 的聚合吞吐需要通过多 SKU / 多槽压测另行验证，不能简单按“节点数 × 单槽 QPS”外推；
4. 生产建议：
   - 单 SKU 网关限流 ≤ 生产实测单分片能力的 80%；
   - 单 SKU 预估峰值 > 单分片实测 70% 时，启动库存分桶预案（Q-06）；
   - 热点 SKU 的 Redis 分片需单独监控 CPU、QPS、P99 与网络。

---

## 4. Redis Cluster 同槽验证

### 4.1 环境

- 6 节点（3 主 3 从），`cluster_state=ok`，`cluster_known_nodes=6`；
- 节点全部 announce 到 `127.0.0.1:7001-7006`，宿主机可直接访问；
- 验证脚本：`scripts/cluster-validation.mjs`。

### 4.2 结果

| 检查项 | 结果 |
|---|---|
| Cluster 状态 | `ok`，3 主 3 从 |
| `seckill:stock:{9101:9101}` 槽位 | 220 |
| `seckill:buyers:{9101:9101}` 槽位 | 220 |
| `seckill:pending:{9101:9101}` 槽位 | 220 |
| 不同 tag 的 pending key 槽位 | 12479（与上不同） |
| 三键同槽 Lua 执行 | 返回 9（库存 10 → 9），buyer=1，pending=1 |
| 跨槽 Lua 执行 | `CROSSSLOT Keys in request don't hash to the same slot` |

### 4.3 结论

- `{aid:skuId}` 作为 hash tag 的设计正确：同一 SKU 的三类 key 同槽，Lua 可原子执行；
- 不同 SKU 的 tag 不同，流量可分散到不同 slot/节点；
- 若未来实现“活动级总限购”，需要将活动级计数与库存键统一改为 `{aid}` tag，并接受该活动所有 SKU 落同一槽的取舍。

---

## 5. MQ 可靠性演练

> 完整操作步骤与模板见《P0-04 MQ 可靠性演练手册》。

### 5.1 场景 D1：重复消费

- 正常下单成功，记录订单号；
- 通过 local-only 调试接口 `POST /api/v1/admin/seckill/debug/replay` 将同一消息重放 5 次；
- 结果：

| 检查项 | 结果 |
|---|---|
| 结果状态 / 订单号 | SUCCESS，订单号与首次一致 |
| 订单数（requestId） | 1 |
| 库存 / 已售 | 4 / 1 |
| 库存流水 | 1 条 |
| Redis 库存 / buyers / pending | 4 / 1 / 0 |

**结论**：消费者先查单 + DB 唯一键 + Redis pending 清理共同保证幂等；重复消息不产生新订单、不重复扣减。

### 5.2 场景 D2：消费者停机与恢复

- 停止 consumer；
- 创建订单：接口返回 PENDING，消息留在 RocketMQ；
- 重启 consumer；
- 结果：

| 检查项 | 结果 |
|---|---|
| 停机期间结果 | PENDING |
| 恢复后结果 | SUCCESS |
| 订单数 | 1 |
| 库存 / 已售 | 4 / 1 |
| Redis 库存 / buyers / pending | 4 / 1 / 0 |

**结论**：消息不丢；消费者恢复后自动补消费；pending 在恢复后被正常清理。

### 5.3 场景 D3：Broker 停机

- 停止 RocketMQ broker；
- 提交订单：
  - HTTP 503，业务码 `3002 SYSTEM_BUSY`；
  - 结果状态 `FAIL`，原因 `PUBLISH_FAILED`；
- 恢复 broker 后：

| 检查项 | 结果 |
|---|---|
| 订单数 | 0 |
| 库存 / 已售 | 5 / 0 |
| Redis 库存 / buyers / pending | 5 / 0 / 0 |
| 恢复后 smoke test | 通过 |

**结论**：发布失败时正确回滚 Redis 扣减与购买名额，不产生“扣了没单”的少卖；Broker 恢复后链路自动恢复。

### 5.4 场景 D4：pending 超时与自动回滚风险

**发现**：

原设计中 pending 超过 `rollbackThreshold` 后自动回滚 Redis 并置 FAIL。若消费者长时间不可用，消息可能仍在 RocketMQ 中：

1. 补偿任务因超时回滚 Redis、恢复库存与购买名额；
2. 消费者恢复后继续消费旧消息，DB 条件扣减仍可能成功并建单；
3. 结果：DB 有订单、Redis 库存已恢复 → **超卖/库存漂移**。

**处置**：

- 已增加配置 `seckill.pending.auto-rollback-enabled`，**默认 false**；
- 超阈值时仅记录 ERROR 日志并保持 PENDING，等待消费者恢复或人工确认死信后处理；
- 设计文档 4.13、14.2、15.1 已同步更新。

**后续行动**：

- 增加 pending 超时数量监控与告警；
- 补偿逻辑后续应结合“消息是否进入死信/消费位点”判断，而不是仅依赖时间；
- 若必须自动回滚，需要消费者在建单前校验结果状态与 pending 归属，并处理竞态。

---

## 6. 验证结论与行动项

| 编号 | 行动项 | 优先级 | 状态 |
|---|---|---|---|
| A-01 | 生产目标机型复测 Lua 单分片与多槽聚合吞吐 | P0 | 待办 |
| A-02 | 网关按单 SKU 实测能力的 80% 配置限流 | P0 | 待办 |
| A-03 | 增加 pending 超时、自动回滚关闭、MQ 堆积告警 | P0 | 待办 |
| A-04 | 压测后确定 Q-06 分桶阈值（建议 70% 触发预案） | P1 | 待办 |
| A-05 | 实现基于死信/消费位点的安全补偿，替代纯时间回滚 | P1 | 待办 |
| A-06 | 补多 SKU 多槽 Cluster 聚合压测 | P1 | 待办 |

**总体结论**：P0-04 核心验证通过，可进入 P0-05 工程化与 Phase 1/2 开发；容量数字以生产复测为准。

---

## 7. 复现命令

```bash
# 依赖
npm install --prefix scripts --no-audit --no-fund

# 单机 Lua 基准
node scripts/lua-benchmark.mjs --host 127.0.0.1 --port 6379 --concurrency 50 --ops 100000

# Cluster
docker compose --profile cluster up -d --wait redis-cluster
node scripts/cluster-validation.mjs
node scripts/lua-benchmark.mjs --cluster --concurrency 50 --ops 50000

# MQ 演练（详细步骤见演练手册）
node scripts/mq-duplicate-test.mjs
node scripts/consumer-outage-prepare.mjs
node scripts/wait-result.mjs <activityId> <skuId> <userId>
docker compose stop rocketmq-broker && node scripts/broker-outage-test.mjs
docker compose start rocketmq-broker
```

---

*报告结束*
