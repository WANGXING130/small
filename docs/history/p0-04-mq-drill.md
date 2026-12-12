> **历史文档（2026-11）**：当前实现为 DCL 简化版，MQ 不重试、没有 pending 补偿和 debug replay。
> 本文保留方案 A 演练模板，当前行为见 [../seckill.md](../seckill.md)。

# P0-04 MQ 可靠性演练手册（模板）

| 项目 | 内容 |
|---|---|
| 文档版本 | v1.1 |
| 编写日期 | 2026-11-26 |
| 适用范围 | 本地/预发环境的秒杀建单消息可靠性演练 |
| 关联文档 | 《P0-04 技术验证报告》《方案 A 实施说明》 |
| 基线结果 | 2026-11-26 方案 A 本地演练通过（见第 9 节） |

> **v1.1 变更**：已移除 requestId。幂等键为 `(activityId, skuId, userId)`，消息携带服务端 attempt；ACK 超时不回滚，保持 PENDING 由补偿重投。Broker 停机场景的预期结果已从“回滚 + FAIL”改为“保持 PENDING + 后续补偿”。

---

## 1. 目的与安全要求

### 1.1 目的

验证以下链路在异常与重复场景下的正确性：

1. 重复消费不重复建单；
2. 消费者停机期间消息不丢，恢复后自动补消费；
3. Broker 停机时发布失败能够回滚 Redis 扣减；
4. pending 超时策略不会引入新的库存漂移。

### 1.2 安全要求

- **仅允许在本地/隔离环境执行**；禁止在生产或共享预发环境演练；
- 场景 D 若开启自动回滚，会**故意制造 DB 与 Redis 的不一致**，必须在隔离环境执行，演练后重建数据；
- 所有停止/启动操作由双人确认，记录操作时间与操作人；
- 演练期间禁止同时进行其他压测或数据修复；
- 演练结束后必须恢复全部进程与中间件，并跑一次 smoke test。

---

## 2. 演练前检查

| 检查项 | 命令/方式 | 结果 |
|---|---|---|
| MySQL 可用 | `docker compose ps`，健康状态 | □ |
| Redis 可用 | `docker exec small-seckill-redis redis-cli ping` | □ |
| RocketMQ 可用 | `docker logs --tail 5 small-seckill-rocketmq-broker` 出现 boot success | □ |
| service 可用 | `curl localhost:8080/actuator/health` = UP | □ |
| consumer 已启动 | `tail -n 50 logs/consumer.log` 出现 `RocketMQ consumer started` | □ |
| job 已启动 | `tail -n 50 logs/job.log` 出现 `Started SeckillJobApplication` | □ |
| 无历史残留 | 检查 pending ZSet、未支付订单是否为空 | □ |
| 记录环境版本 | `git`（如已初始化）/ 镜像版本 / JDK 版本 | □ |

记录：

| 项 | 内容 |
|---|---|
| 演练日期 | |
| 执行人 / 复核人 | |
| 环境 | |
| 代码版本 / 镜像版本 | |
| 备注 | |

---

## 3. 场景 A：重复消费

### 3.1 前置

- service、consumer、broker 均正常；
- 准备一个未开始或进行中的测试活动（脚本自动创建）。

### 3.2 步骤

```bash
node scripts/mq-duplicate-test.mjs
```

脚本执行：

1. 创建活动并预热；
2. 正常下单，等待 SUCCESS；
3. 通过 `POST /api/v1/admin/seckill/debug/replay` 重放同一消息 5 次；
4. 再次查询结果，断言订单号不变。

### 3.3 预期

| 检查项 | 预期 |
|---|---|
| 重放接口 | 5 次均成功 |
| 结果状态 | SUCCESS |
| 订单号 | 与首次一致 |
| 订单数 | 1 |
| 库存 / 已售 | 初始库存 - 1 / 1 |
| 库存流水 | 1 条 |
| Redis pending | 0 |

### 3.4 记录

| 活动 ID | SKU | 用户 | 订单号 | 订单数 | stock/sold | Redis stock/state/pending | 结论 |
|---|---|---|---|---|---|---|---|
| | | | | | | |

> 验证 SQL/Redis 命令见第 8 节。

---

## 4. 场景 B：消费者停机与恢复

### 4.1 步骤

```bash
# 1. 找到 consumer PID
jps -l | grep mall-seckill-consumer

# 2. 停止 consumer（Windows Git Bash）
powershell.exe -NoProfile -Command "Stop-Process -Id <PID> -Force"

# 3. 消费者已停机时创建订单，脚本断言结果为 PENDING
node scripts/consumer-outage-prepare.mjs
# 记录输出的 activityId、skuId、userId

# 4. 重启 consumer（新开一个终端）
java -jar mall-seckill-consumer/target/mall-seckill-consumer-1.0.0-SNAPSHOT.jar > logs/consumer.log 2>&1

# 5. 轮询结果
node scripts/wait-result.mjs <activityId> <skuId> <userId> http://localhost:8080 120
```

### 4.2 预期

| 阶段 | 预期 |
|---|---|
| 消费者停机期间下单 | 接口返回 PENDING |
| 消费者停机期间结果查询 | PENDING，无订单 |
| 消费者重启后 | 自动消费积压消息 |
| 结果 | SUCCESS，订单号出现 |
| 订单数 | 1 |
| 库存 / 已售 | 初始库存 - 1 / 1 |
| Redis pending | 0 |

### 4.3 记录

| 活动 ID | SKU | 用户 | 停机时长 | 恢复耗时 | 结果 | 订单数 | stock/sold | 结论 |
|---|---|---|---|---|---|---|---|---|
| | | | | | | | | |

---

## 5. 场景 C：Broker 停机

### 5.1 步骤

```bash
# 1. 停止 broker
docker compose stop rocketmq-broker

# 2. 执行演练脚本（预期 200 / PENDING，不回滚）
node scripts/broker-outage-test.mjs

# 3. 恢复 broker
docker compose start rocketmq-broker

# 4. 等待 broker 就绪
docker logs --tail 5 small-seckill-rocketmq-broker

# 5. 等待补偿重投（默认 stale=120s；演练环境可用短阈值 job 加速）
node scripts/wait-result.mjs <activityId> <skuId> <userId> http://localhost:8080 180

# 6. 全链路恢复确认
node scripts/smoke-test.mjs
```

### 5.2 预期

| 检查项 | 预期 |
|---|---|
| 下单接口 | HTTP 200，code=0，status=PENDING |
| 结果状态 | PENDING（不立即失败、不回滚） |
| DB 订单数 | 0 |
| DB 库存 / 已售 | 初始库存 / 0 |
| Redis 库存 | 初始库存 - 1 |
| Redis state | PENDING:attempt |
| pending ZSet | 1 |
| broker 恢复后 | 补偿重投 → SUCCESS，订单数 1 |
| 全链路 smoke test | 通过 |

### 5.3 记录

| 活动 ID | SKU | 用户 | 接口返回 | 结果状态 | 订单数 | stock/sold | Redis 状态 | 恢复情况 | 结论 |
|---|---|---|---|---|---|---|---|---|---|
| | | | | | | | | | |

---

## 6. 场景 D：pending 超时与自动回滚

> **高风险场景**：仅在隔离环境执行。默认配置 `auto-rollback-enabled=false`，不会自动回滚。

### 6.1 推荐演练（默认安全策略）

1. 停止 consumer；
2. 临时以更短阈值启动 job（仅演练环境）：

```bash
java -jar mall-job/target/mall-job-1.0.0-SNAPSHOT.jar \
  --seckill.pending.stale-seconds=5 \
  --seckill.pending.rollback-seconds=20 \
  --seckill.job.compensation-interval-ms=3000 \
  --seckill.pending.auto-rollback-enabled=false
```

3. 创建订单（consumer 停机），记录 activityId/skuId/userId；
4. 等待超过 20s，观察：
   - pending 仍然存在（未被自动回滚）；
   - job 日志出现 `pending exceeded rollback threshold, auto-rollback disabled, manual action required`；
   - 结果保持 PENDING；
5. 重启 consumer，结果应变为 SUCCESS，订单数 1；
6. 恢复为默认配置的 job。

### 6.2 风险演示（可选，仅隔离环境）

将 job 启动参数改为 `--seckill.pending.auto-rollback-enabled=true`，重复上述步骤：

- 超阈值后 Redis 库存恢复、结果置 FAIL；
- 再启动 consumer，旧消息可能仍被消费并建单；
- 预期观察到 **DB 订单存在但 Redis 库存已恢复** 的漂移。

该演示用于证明“自动回滚 + 队列中残留消息”的风险，**禁止在共享环境执行**；演练后删除测试活动数据并重建 Redis 状态。

### 6.3 记录

| 配置 | 超时后 pending | 超时后结果 | 消费者恢复后结果 | DB 订单数 | stock/sold | Redis 状态 | 结论 |
|---|---|---|---|---|---|---|---|
| auto-rollback=false | | | | | | | |
| auto-rollback=true（风险演示） | | | | | | | |

---

## 7. 演练后恢复检查

- [ ] consumer / job 已按默认配置重启；
- [ ] broker、MySQL、Redis 容器均健康；
- [ ] `node scripts/smoke-test.mjs` 通过；
- [ ] 测试活动数据已标记或清理；
- [ ] pending ZSet 为空或已记录原因；
- [ ] 监控告警恢复正常；
- [ ] 演练记录归档，问题单创建。

---

## 8. 验证 SQL / Redis 命令

```bash
# 订单与库存（替换 activityId / skuId / userId）
docker exec small-seckill-mysql mysql -uroot -proot -N -s -e "
SELECT id, status, attempt_id, order_no FROM seckill_db.seckill_order
  WHERE activity_id=<activityId> AND sku_id=<skuId> AND user_id=<userId> ORDER BY id;
SELECT stock, sold FROM seckill_db.seckill_stock
  WHERE activity_id=<activityId> AND sku_id=<skuId>;
SELECT biz_no, biz_type, quantity, before_stock, after_stock
  FROM seckill_db.stock_flow WHERE activity_id=<activityId> ORDER BY id;"

# Redis（替换 aid:skuId / userId）
docker exec small-seckill-redis redis-cli GET 'seckill:stock:{<aid>:<skuId>}'
docker exec small-seckill-redis redis-cli HGET 'seckill:state:{<aid>:<skuId>}' <userId>
docker exec small-seckill-redis redis-cli ZCARD 'seckill:pending:{<aid>:<skuId>}'
docker exec small-seckill-redis redis-cli ZRANGE 'seckill:pending:{<aid>:<skuId>}' 0 -1 WITHSCORES

# 结果
curl -s "http://localhost:8080/api/v1/seckill/orders/result?activityId=<activityId>&skuId=<skuId>" \
  -H 'X-User-Id: <userId>'

# 日志
tail -n 100 logs/consumer.log
tail -n 100 logs/job.log
tail -n 100 logs/service.log
```

---

## 9. 基线结果（2026-11-26 本地）

| 场景 | 基线结果 |
|---|---|
| A 重复消费 | 重放 5 次，订单号不变，订单数 1，stock 4/sold 1，state SUCCESS，pending 0 |
| B 消费者停机恢复 | 停机期间 PENDING；恢复后 SUCCESS；订单数 1，stock 4/sold 1，state SUCCESS |
| C Broker 停机 | 200/PENDING，不回滚；DB 订单 0；stock 5/sold 0；Redis 库存 4、state PENDING、pending 1；恢复后补偿重投 SUCCESS，stock 4/sold 1 |
| D pending 策略 | 自动回滚默认关闭；超阈值告警并保持 PENDING；代码与设计文档已更新 |
| E 取消后重抢 | 取消后 state CANCELLED、库存回 5；重抢生成新 attempt/新订单，active 库存 4/sold 1 |

---

## 10. 常见问题与注意事项

| 问题 | 处理 |
|---|---|
| consumer 重启后长时间未消费 | 检查 broker 是否就绪、消费组位点、日志中的连接错误 |
| broker 恢复后 producer 仍发送失败 | RocketMQ 客户端路由缓存刷新有延迟，等待 10～30s 后重试 |
| 结果一直 PENDING | 查 pending ZSet、MQ 堆积、consumer 日志；确认 auto-rollback 是否被误开 |
| 发现 DB/Redis 库存不一致 | 立即停止接单，保留现场，按设计文档对账流程处理，禁止直接改 Redis |
| 重复消费产生多笔订单（异常） | 检查唯一键是否生效、消费者是否绕过预检查单；保留日志与订单号 |

---

*文档结束*
