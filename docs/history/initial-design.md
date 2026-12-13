> **历史文档（2026-11）**：初始设计，包含未落地的微服务/技术选型规划，不代表当前实现。
> 当前架构见 [../architecture.md](../architecture.md)，秒杀链路见 [../seckill.md](../seckill.md)。

# 微服务秒杀商城系统设计文档

| 项目 | 内容 |
|---|---|
| 文档版本 | v1.3 |
| 编写日期 | 2026-11-26 |
| 文档状态 | 评审稿 |
| 适用范围 | 微服务秒杀商城：普通下单 + 活动秒杀下单 |
| 关联文档 | 《秒杀商城实施执行计划》《方案 A 实施说明》（同目录） |

**变更记录**

| 版本 | 日期 | 变更内容 |
|---|---|---|
| v1.0 | 2026-11-26 | 初稿 |
| v1.1 | 2026-11-26 | 确认 Q-01～Q-08 决策：Q-08 不启用验证码，其余按默认方案 |
| v1.2 | 2026-11-26 | 按方案 A 重构：移除 requestId，改为 `(activityId, skuId, userId)` + 服务端 attempt 状态机；ACK 超时不回滚；取消后重抢；详见《方案 A 实施说明》 |
| v1.3 | 2026-12-01 | 切换 DCL 简化版：state 不再存 attempt；msgIdSet + 用户锁 + DCL；移除 pending 补偿、MQ 重试、自动回滚；详见《DCL 版实施说明》 |

> **v1.2 重要变更**：本文第 4、5、9、10 章中关于 requestId / buyers Set / result key / `uk_aid_sku_user` 的描述已被《方案 A 实施说明》（同目录 `方案A-实施说明.md`）取代。当前实现以该说明和代码为准。核心差异：
> - 幂等键改为 `(activityId, skuId, userId)`，attempt 由服务端生成；
> - Redis 使用 `state` Hash（PENDING/SUCCESS/FAILED/CANCELLED），不再使用 buyers/result；
> - 发送 ACK 超时**不回滚**，保持 PENDING 由补偿重投；
> - DB 唯一键改为 `active_user_key`，仅对进行中/已支付订单唯一，支持取消后重抢；
> - 新增 processed attempt Set 与用户级 Redis 锁作为去重/减少重复 DB 事务的优化；state 内 attempt 与 DB 约束仍是正确性兜底。

---

## 目录

1. 背景与目标
2. 需求分析
3. 总体架构
4. 秒杀核心设计
5. 库存与一致性
6. 普通下单设计
7. 流量治理
8. 高可用与容灾
9. 数据模型
10. 接口设计
11. 可观测性
12. 安全设计
13. 关键架构决策（ADR）
14. 风险与待确认事项
15. 附录

---

## 1. 背景与目标

### 1.1 业务背景

商城同时支持两种下单形态：

- **普通下单**：常规商品交易，流量平稳，强调流程完整、数据正确；
- **秒杀下单**：活动期间对指定商品做限时限量抢购，瞬时流量极高（可达日常流量的数百倍），强调抗压、不超卖、不少卖、可快速降级。

两者共享商品主数据与用户体系，但**交易链路必须隔离**：秒杀过载或故障不得影响普通商城，普通下单的低频特性也不应被秒杀的高复杂度设计拖累。

### 1.2 设计目标

| 类别 | 目标 |
|---|---|
| 功能 | 活动管理、库存划拨、库存预热、秒杀下单、结果查询、支付/取消/退款、普通下单、对账与补偿 |
| 性能 | 秒杀下单接口 P99 < 200ms（仅返回“排队中”）；结果查询 P99 < 50ms；普通下单 P99 < 500ms |
| 一致性 | 超卖 = 0（硬性）；重复下单 = 0（硬性）；少卖在活动结束后通过对账修复为 0（最终） |
| 可用性 | 秒杀链路 99.95%，普通链路 99.9%；秒杀故障可独立降级 |
| 可观测 | 全链路追踪、核心指标大盘、P0/P1 告警分钟级触达 |
| 安全 | 防刷、防重放、防黄牛、限流、鉴权、敏感数据保护 |
| 可扩展 | 支持活动数、SKU 数、峰值 QPS 的水平扩展；预留库存分桶能力 |

> 性能与容量指标为示例目标，需在压测阶段按真实机器规格校准。

### 1.3 关键业务口径（已确认）

1. 秒杀活动包含**多个商品（SKU）**，每个 SKU 拥有**独立库存**；
2. **每个用户对每个 SKU 最多购买 1 件**；不同 SKU 之间的限购互不影响；
3. 同一用户可以在一个活动中抢购**多个不同 SKU**；
4. **一次抢购只对应一个 SKU，生成一笔独立订单**（单 SKU 单订单），不做跨 SKU 合并下单；
5. 普通下单并发不高，**不采用** Redis 预扣 + MQ 异步削峰的秒杀级方案；
6. 秒杀与普通下单共享商品主数据，但**库存独立划拨**，互不挤占；
7. 同一用户对同一 SKU 的唯一性由 **Redis 原子校验 + DB 唯一索引** 双重保证；
8. 订单超时未支付或用户主动取消后，**释放该 SKU 的购买名额**（保留配置开关），库存同步回补（已确认）。

### 1.3.1 已确认决策（2026-11-26）

| 编号 | 决策项 | 结论 |
|---|---|---|
| Q-01 | 取消/超时后是否释放购买名额 | 释放（`SREM`），保留配置开关 |
| Q-02 | 多笔秒杀订单是否合并支付 | 不合并，逐单支付 |
| Q-03 | 支付超时时长 | 15 分钟 |
| Q-04 | 退款是否回补秒杀库存 | 不回补秒杀库存/资格；只回补普通库存 `inv_stock` |
| Q-05 | 活动级总限购 | 不启用 |
| Q-06 | 是否启用库存分桶 | 压测后决策，默认不分桶 |
| Q-07 | 活动结束未售罄库存处置 | 自动回收普通库存并通知运营 |
| Q-08 | 验证码 | **不启用**；依赖动态令牌、签名、多维限流与风险名单防刷 |

### 1.4 术语表

| 术语 | 说明 |
|---|---|
| SKU | 最小库存单元，本系统中一个秒杀商品即一个 SKU |
| 库存划拨 | 活动前将普通可售库存按数量冻结为秒杀专属库存的动作 |
| 预热 | 活动开始前将活动、SKU、库存、令牌规则加载到 Redis 的过程 |
| 预扣 | Redis 中原子扣减库存并记录购买者，形成“购买资格” |
| 待确认请求（pending） | Redis 已扣减、但 DB 尚未落单的请求记录 |
| 回补 | 取消/失败/关单后恢复库存与购买名额 |
| 对账 | 定时比对 Redis、DB、流水的库存/订单一致性并修复 |
| 动态 URL/令牌 | 活动开始前才下发的、与用户/SKU 绑定的短时有效凭证，用于防提前脚本刷单 |

### 1.5 非目标（本期不做）

- 拼团、预售、砍价、优惠券叠加（秒杀价不与优惠叠加）；
- 多仓履约、物流调度、跨境多币种；
- 活动级总限购（如“每人最多抢 3 个不同 SKU”），本期不开启，但预留扩展点；
- 摇号/预约抽签模式，本期为“先到先得”。

---

## 2. 需求分析

### 2.1 功能需求

| 编号 | 模块 | 需求 | 优先级 |
|---|---|---|---|
| F-01 | 活动管理 | 创建/编辑/审核/取消秒杀活动，配置起止时间、SKU、秒杀价、库存 | P0 |
| F-02 | 活动管理 | SKU 独立库存、每人每 SKU 限购 1 件 | P0 |
| F-03 | 库存 | 活动前库存划拨（普通库存 → 秒杀专属库存），活动后剩余库存回收 | P0 |
| F-04 | 库存 | 活动前预热到 Redis，支持重试与状态查询 | P0 |
| F-05 | 秒杀 | 动态令牌获取、下单校验、Redis 原子预扣、异步建单 | P0 |
| F-06 | 秒杀 | 结果查询（轮询/长轮询），返回排队中/成功/失败及订单号 | P0 |
| F-07 | 订单 | 支付、超时关单、取消、退款 | P0 |
| F-08 | 订单 | 统一订单查询（普通 + 秒杀） | P0 |
| F-09 | 普通下单 | 加购/结算/下单/支付，库存乐观锁扣减 | P0 |
| F-10 | 风控 | 用户/IP/设备维度限流、黑名单、签名防重放、动态令牌 | P0 |
| F-11 | 对账 | 库存对账、订单对账、pending 补偿、异常告警 | P0 |
| F-12 | 运营 | 库存余量、订单量、成功率、MQ 堆积等实时大盘 | P1 |
| F-13 | 运营 | 一键降级/关闭活动/限流阈值动态调整 | P0 |
| F-14 | 运营 | 活动级总限购（预留，不开启） | P2 |

### 2.2 非功能需求（SLO）

| 指标 | 目标值（示例） |
|---|---|
| 秒杀下单接口 P99 | ≤ 200ms（含网关、Redis Lua、消息发送） |
| 结果查询 P99 | ≤ 50ms |
| 普通下单 P99 | ≤ 500ms |
| 秒杀链路口径可用性 | 99.95% |
| 超卖数量 | 0 |
| 重复订单数量 | 0 |
| 活动结束对账差异 | 0（自动修复后） |
| 秒杀故障对普通下单影响 | 0（隔离部署、独立资源） |
| 告警触达 | P0 ≤ 1 分钟，P1 ≤ 5 分钟 |

### 2.3 约束与假设

- 峰值流量、单 SKU 库存量需以业务方给出的活动排期为准，本文给出容量计算方法；
- 基础设施基于 Kubernetes + 云数据库/云 Redis/云 MQ，支持多可用区；
- 团队已有 Spring Cloud 技术栈经验；
- 支付渠道支持回调与对账文件；
- 前端秒杀页采用静态化 + CDN，动态请求仅限下单接口。

---

## 3. 总体架构

### 3.1 架构图

```
                     ┌──────────────────────────┐
                     │   CDN / 静态化页面        │  商品详情、活动页、倒计时
                     └────────────┬─────────────┘
                                  │
                     ┌────────────▼─────────────┐
                     │  Nginx / OpenResty / WAF │  IP 黑名单、连接数限制、TLS
                     └────────────┬─────────────┘
                                  │
                     ┌────────────▼─────────────┐
                     │  Spring Cloud Gateway    │  鉴权、路由、Sentinel 限流、
                     │  (秒杀独立域名/独立路由)   │  签名校验、动态令牌校验
                     └───────┬──────────┬───────┘
                             │          │
              ┌──────────────▼──┐   ┌───▼─────────────────────┐
              │ 秒杀服务集群      │   │ 普通业务微服务群          │
              │ (独立部署/独立DB) │   │ user/product/inventory/  │
              │                  │   │ order/payment/marketing  │
              └───┬───────┬──────┘   └───────┬─────────────────┘
                  │       │                  │
        ┌─────────▼──┐ ┌──▼─────────┐  ┌─────▼───────────────┐
        │ Redis      │ │ RocketMQ   │  │ MySQL / ES / Redis  │
        │ Cluster    │ │ 集群        │  │ (普通业务资源池)      │
        │ (秒杀专用)  │ │ (秒杀Topic) │  └─────────────────────┘
        └────────────┘ └──┬─────────┘
                          │
                 ┌────────▼─────────┐
                 │ 秒杀订单消费者     │ → 本地事务：DB 扣减 + 建单
                 │ (消费组，可水平扩展)│ → 延迟/定时关单
                 └────────┬─────────┘
                          │
                 ┌────────▼─────────┐
                 │ 秒杀独立 MySQL    │  seckill_order / seckill_stock / stock_flow
                 └──────────────────┘

  旁路：Nacos（注册/配置）· Sentinel（限流熔断）· XXL-Job（预热/关单/对账）
        SkyWalking（链路）· Prometheus + Grafana（指标）· ELK/Loki（日志）
```

### 3.2 分层职责

| 层 | 组件 | 职责 |
|---|---|---|
| 接入层 | CDN、Nginx/OpenResty、WAF | 静态资源加速、连接限制、IP 黑名单、DDoS 防护 |
| 网关层 | Spring Cloud Gateway + Sentinel | 统一鉴权、路由、限流、防重放、签名与令牌校验 |
| 服务层 | 秒杀服务、订单服务、库存服务、商品服务、用户服务、支付服务、营销服务、通知服务 | 领域逻辑 |
| 异步层 | RocketMQ、XXL-Job | 削峰、异步建单、延迟/定时任务、对账补偿 |
| 缓存层 | Redis Cluster | 库存预扣、购买者去重、请求结果、令牌、热点数据 |
| 存储层 | MySQL、ES | 交易事实、库存权威数据、检索与订单视图 |

### 3.3 微服务清单

| 服务 | 职责 | 数据存储 | 部署隔离 |
|---|---|---|---|
| mall-gateway | 路由、鉴权、限流、签名 | 无 | 公共，但秒杀路由独立规则 |
| mall-user | 用户、登录、设备信息 | user_db | 共享 |
| mall-product | 商品、类目、详情 | product_db + ES | 共享 |
| mall-inventory | 普通库存、库存划拨 | inventory_db | 共享 |
| mall-order | 普通订单、统一订单视图 | order_db | 共享 |
| mall-payment | 支付单、回调、对账 | payment_db | 共享 |
| mall-marketing | 优惠券、价格计算（秒杀不叠加） | marketing_db | 共享 |
| **mall-seckill** | 活动、SKU、库存预扣、秒杀订单、结果查询 | **seckill_db** | **独立集群/独立库/独立 Redis/独立 MQ Topic** |
| mall-notify | 短信、站内信、推送 | 无状态 | 共享 |
| mall-job | 预热、关单、对账、补偿 | 无状态（XXL-Job 执行器） | 秒杀任务独立执行器组 |

### 3.4 技术选型（建议基线，以团队实际为准）

| 领域 | 选型 | 说明 |
|---|---|---|
| 语言/运行时 | JDK 17 (LTS，当前工程基线；生产可评估 21) | 骨架已按 17 构建通过，升级 21 需回归 |
| 框架 | Spring Boot 3.3.x、Spring Cloud 2023.0.x、Spring Cloud Alibaba | 版本需做兼容性验证 |
| 注册/配置 | Nacos 2.x | 配置热更新支撑动态限流/降级开关 |
| 网关 | Spring Cloud Gateway | 与 Sentinel 集成 |
| 限流熔断 | Sentinel | 网关 + 服务双层规则 |
| 缓存 | Redis 7.x Cluster | Lettuce 客户端，Lua 脚本原子扣减 |
| 消息 | RocketMQ 5.x | 削峰、异步建单、消费组重试、死信 |
| 数据库 | MySQL 8.0（云 RDS 多可用区） | 秒杀库独立实例 |
| 分库分表 | ShardingSphere 5.x（按需） | 中期订单量增长后启用 |
| 分布式事务 | Seata AT（仅普通下单跨库场景） | 秒杀链路不使用强事务 |
| ORM | JdbcTemplate（骨架）/ MyBatis-Plus（正式开发） | 骨架阶段以最小依赖验证链路，后续按团队规范替换 |
| 调度 | XXL-Job | 预热、关单、对账、补偿 |
| 链路追踪 | SkyWalking | 采样率活动期间调高 |
| 监控 | Prometheus + Grafana + Alertmanager | 指标与大屏 |
| 日志 | Filebeat + Elasticsearch/Loki | 秒杀日志独立索引 |
| 压测 | JMeter 5.6 / Gatling | 分布式压测 |
| 容器 | Kubernetes 1.28+ | HPA + 独立节点池 |

### 3.5 隔离策略

| 维度 | 秒杀 | 普通业务 | 目的 |
|---|---|---|---|
| 域名/路由 | seckill.xxx.com / `/api/seckill/**` | www.xxx.com / 其他路径 | 可独立摘流、独立限流 |
| 服务集群 | 独立 Deployment + 独立节点池 | 共享集群 | 资源与故障隔离 |
| 数据库 | seckill_db 独立实例 | 各业务库 | 避免慢 SQL/高并发拖垮主站 |
| Redis | 独立 Cluster | 业务缓存 Cluster | 避免大 Key/热 Key 影响缓存 |
| MQ | 独立 Topic 与消费组 | 其他业务 Topic | 隔离堆积与重试 |
| 线程池 | 下单/结果查询/补偿独立线程池 | 各自隔离 | 舱壁模式 |
| 调度任务 | 独立 XXL-Job 执行器组 | 普通任务组 | 避免任务互相拖累 |
| 降级开关 | 独立 Nacos 配置 | 独立 | 秒杀可单独关闭 |

---

## 4. 秒杀核心设计

### 4.1 设计原则：逐层漏斗，把无效流量挡在 DB 之外

| 层 | 手段 | 目标 |
|---|---|---|
| 1 前端 | 按钮置灰、防抖、服务端时间倒计时、静态页 | 减少重复点击与无效请求 |
| 2 CDN | 活动页/商详静态化，只保留下单接口为动态 | 承接 90%+ 读流量 |
| 3 接入层 | Nginx 连接数/IP 限流、WAF、黑名单 | 抵御恶意流量 |
| 4 网关 | 用户/接口维度限流、签名、防重放、动态令牌校验 | 拦截脚本与刷子 |
| 5 秒杀服务 | 活动时间、SKU 状态、限购、风控 | 拦截无效业务请求 |
| 6 Redis Lua | 原子校验库存 + 购买者 + 写 pending | 杜绝超卖，承接核心扣减 |
| 7 MQ + 消费者 | 削峰、异步建单、重试、死信 | 保护数据库 |

核心数据流：**Redis 只记录“资格”，DB 只记录“事实”**。所有进入 MQ 的消息数量不会超过库存数量级，DB 压力被压到最低。

### 4.2 活动生命周期

```
草稿(0) ──提交审核──► 待开始(1) ──到达开始时间──► 进行中(2) ──到达结束时间──► 已结束(3)
   │                     │                          │
   │                     └──取消──► 已取消(4) ◄─────┘
   └──取消──► 已取消(4)               （进行中取消为紧急止损，需走审批）
```

各阶段关键动作：

| 阶段 | 动作 |
|---|---|
| 草稿 | 配置 SKU、秒杀价、库存、限购（固定 1）、支付超时时间 |
| 待开始 | 库存划拨 → 预热（T-10min）→ 预热校验（T-1min）→ 令牌服务就绪 |
| 进行中 | 接收下单、异步建单、支付、关单、实时对账 |
| 已结束 | 停止接单 → 剩余库存回收 → 全量对账 → 清理 Redis（TTL 自然过期） |
| 已取消 | 立即摘流 → 回滚未支付订单 → 库存回收 → 对账 |

状态变更必须走 CAS（`UPDATE ... WHERE status = ?`），并记录操作人与原因。

### 4.3 库存划拨

秒杀库存不是“凭空生成”，而是从普通可售库存中**冻结划拨**：

```
普通可售库存 NORMAL ──划拨 X 件──► 秒杀专属库存 SECKILL（activity_id + sku_id）
活动结束：SECKILL 剩余 ──回收──► NORMAL
```

规则：

1. 划拨在**活动预热前**完成，要求 NORMAL 可用库存 ≥ X，否则预热失败并告警；
2. 划拨幂等：以 `biz_no`（如 `ALLOC:{activityId}:{skuId}`）唯一键保证不重复扣减；
3. 划拨、回收均写 `stock_flow`，可审计、可对账；
4. 活动期间普通下单只能看到 `NORMAL - 已划拨` 的库存，避免两条链路争抢同一行库存；
5. 活动结束或取消后，未售出的秒杀库存回收，回收幂等；
6. 若商品**不参与普通销售**，可跳过划拨，直接创建秒杀库存（`source=SECKILL_ONLY`）。

### 4.4 预热

**触发**：XXL-Job 在活动开始前 10 分钟扫描即将开始的活动，逐活动预热；同时提供管理端手动预热/重试接口。

**步骤**：

1. 获取分布式锁 `SET seckill:preheat:lock:{aid} NX PX 60000`；
2. 校验活动状态、SKU 配置、库存划拨结果；
3. 写入 Redis：
   - `seckill:stock:{aid:skuId}` = 可售库存；
   - 清理 `seckill:buyers:{aid:skuId}`、`seckill:pending:{aid:skuId}`（防脏数据）；
   - 写入 `seckill:activity:{aid}` 活动快照（Hash，TTL = 活动结束 + 24h）；
4. 校验写入结果（GET 回读）；
5. 更新 `seckill_activity.preheat_status = 2`，失败置 3 并告警；
6. 预热可重复执行：已预热且活动未开始时可覆盖，活动开始后禁止重新预热。

**T-1 分钟点检**：再次回读库存与活动状态，确认 Redis 与 DB 初始库存一致，不一致立即告警并禁止开抢。

### 4.5 动态令牌与签名防刷

**目标**：防止脚本提前拿到固定 URL 刷单。**本系统不启用验证码**（Q-08 决策），防刷依赖动态令牌、请求签名、多维限流、设备指纹与风险名单。

1. 用户进入秒杀详情页（活动开始前 60 秒起）请求令牌：
   `POST /api/v1/seckill/token`，参数 `activityId, skuId`；
2. 服务端校验登录态与活动窗口，生成 `token = HMAC(secret, aid + skuId + userId + expire)`，写入
   `seckill:token:{aid:skuId}:{userId}`，TTL 60 秒；
3. 下单时必须携带 token，服务端校验 Redis 中是否存在且与用户/SKU 匹配；
4. 令牌**不一次性消费**（避免用户重试失败），但通过短 TTL + 用户维度限流控制滥用；
5. 无验证码情况下，通过以下手段补足防刷能力：
   - 下单接口强制 HMAC 签名 + 时间戳 + 一次性 nonce；
   - 单用户/单 IP/单设备多维限流，异常请求直接 429；
   - 高风险用户、黑名单、异常设备在网关直接拒绝；
   - 行为特征识别（毫秒级连续请求、无页面停留、批量账号）触发临时封禁；
   - 活动开始前 60 秒仅放行令牌获取，下单接口按活动窗口精确开放。

### 4.6 秒杀下单时序

```
前端            网关           秒杀服务          Redis           RocketMQ        消费者            MySQL(seckill_db)
 |               |               |               |                |               |                  |
 |--1 获取令牌--->|               |               |                |               |                  |
 |               |--2 鉴权/限流/签名校验           |                |               |                  |
 |               |               |--3 校验活动/令牌/风控          |               |                  |
 |--4 下单请求------------------->|               |                |               |                  |
 |               |               |--5 EVAL Lua-->|                |               |                  |
 |               |               |   (校验+扣减+买者+pending)       |               |                  |
 |               |               |<--6 结果-------|                |               |                  |
 |               |               |--7 写结果 PENDING               |               |                  |
 |               |               |--8 发送消息-------------------->|               |                  |
 |<--9 排队中----|               |               |                |--10 消费----->|                  |
 |               |               |               |                |               |--11 本地事务----->|
 |               |               |               |                |               |  条件扣DB库存+建单 |
 |               |               |               |                |               |<--12 提交--------|
 |               |               |<--13 更新结果 SUCCESS / ZREM pending（消费者回调或消费者直接写 Redis）
 |--14 轮询结果----------------->|--15 查结果--->|                |               |                  |
 |<--16 成功/失败---------------|               |                |               |                  |
```

失败分支：

- Lua 返回售罄/已购买 → 直接返回业务错误，不进入 MQ；
- MQ 发送失败 → 重试 3 次，仍失败则**立即回滚** Lua 扣减并返回系统繁忙；
- 消费者失败 → MQ 重试；超过最大次数进入死信 + 补偿 Job 处理；
- 应用在“Lua 成功、消息未发出”之间宕机 → pending 记录兜底，补偿 Job 重投或回滚。

### 4.7 Redis 键设计

| 用途 | Key | 类型 | TTL | 说明 |
|---|---|---|---|---|
| 库存 | `seckill:stock:{aid:skuId}` | String | 活动结束 + 24h | 剩余可售库存 |
| 购买者 | `seckill:buyers:{aid:skuId}` | Set | 同上 | 已购买 userId（实现每 SKU 限 1 件） |
| 待确认 | `seckill:pending:{aid:skuId}` | ZSet | 同上 | member=`requestId|userId`，score=时间戳 |
| 请求结果 | `seckill:result:{requestId}` | Hash | 24h | status/orderNo/failReason |
| 动态令牌 | `seckill:token:{aid:skuId}:{userId}` | String | 60s | 用户 + SKU 绑定 |
| 活动快照 | `seckill:activity:{aid}` | Hash | 结束 + 24h | 活动时间、状态、SKU 列表 |
| 预热锁 | `seckill:preheat:lock:{aid}` | String | 60s | 防并发预热 |
| 风控短封 | `seckill:risk:block:{aid}:{userId}` | String | 5min | 高风险用户临时封禁 |

**Hash Tag 规范（重要）**：

- 参与同一 Lua 的 key 统一使用 `{aid:skuId}` 作为 hash tag，例如 `seckill:stock:{1001:2001}` 与
  `seckill:buyers:{1001:2001}`，Redis 提取的 tag 是 `1001:2001`，两键落在同一 slot，满足 Cluster 下 Lua 多 key 约束；
- 同时不同 SKU 的 tag 不同，流量自然分散到不同 slot/节点，避免单活动所有 SKU 挤在一个节点；
- 结果键 `seckill:result:{requestId}`、令牌键不参与 Lua，可使用独立 slot；
- 若未来开启“活动级总限购”，需要把活动级计数键同槽，届时所有 key 改用 `{aid}` tag，需评估单节点热点与分桶方案。

### 4.8 Lua 脚本

**扣减脚本（原子：校验销售状态 + 库存 + 购买者 + 写 pending）**

```lua
-- KEYS[1] = seckill:stock:{aid:skuId}
-- KEYS[2] = seckill:buyers:{aid:skuId}
-- KEYS[3] = seckill:pending:{aid:skuId}
-- ARGV[1] = userId
-- ARGV[2] = requestId
-- ARGV[3] = nowMillis
-- 返回：>=0 扣减后剩余库存；-1 售罄；-2 已购买

local stock = tonumber(redis.call('GET', KEYS[1]))
if not stock or stock < 1 then
  return -1
end

if redis.call('SISMEMBER', KEYS[2], ARGV[1]) == 1 then
  return -2
end

redis.call('DECR', KEYS[1])
redis.call('SADD', KEYS[2], ARGV[1])
redis.call('ZADD', KEYS[3], tonumber(ARGV[3]), ARGV[2] .. '|' .. ARGV[1])

return stock - 1
```

**回滚脚本（幂等：仅当购买者存在时恢复库存）**

```lua
-- KEYS[1] = stock  KEYS[2] = buyers  KEYS[3] = pending
-- ARGV[1] = userId  ARGV[2] = requestId
-- 返回：1 已回滚；0 无需回滚（已回滚/未购买）

local removed = redis.call('SREM', KEYS[2], ARGV[1])
if removed == 1 then
  redis.call('INCR', KEYS[1])
end
redis.call('ZREM', KEYS[3], ARGV[2] .. '|' .. ARGV[1])
return removed
```

**一致性要点**：

- `SREM` 返回值作为“是否真正回滚”的依据，避免重复回滚导致库存虚增；
- 扣减脚本同时写 pending，保证“扣减”与“待确认记录”原子，解决应用在扣减与发消息之间宕机的少卖问题；
- 所有写入均为单次 Lua 调用，不存在部分成功。

### 4.9 消息与异步建单

**Topic 设计**

| 项 | 值 |
|---|---|
| Topic | `SECKILL_ORDER_CREATE` |
| Tag | `CREATE` |
| Message Key | `aid:skuId`（便于定位与顺序观察；消费本身依赖幂等，不依赖顺序） |
| 消费组 | `seckill-order-consumer-group` |
| 重试 | 16 次，指数退避；超限进入 `%DLQ%seckill-order-consumer-group` |
| 消息体 | `requestId, activityId, skuId, userId, quantity(=1), priceSnapshot, createdAt` |

**发送与可靠性策略**

1. Lua 成功后：先写 `seckill:result:{requestId}=PENDING`，再发送 MQ；
2. 发送失败：同步重试 3 次；仍失败 → 执行回滚脚本 + 设置结果 FAIL，返回“系统繁忙”；
3. 应用在两步骤之间宕机：pending ZSet 中已有记录，补偿 Job 负责重投或回滚；
4. 不采用 RocketMQ 事务消息直接包裹 Redis 操作（回查无法可靠判定 Redis 事务状态），而采用**“Lua 内原子写 pending + 补偿重投”**，语义更清晰、可观测性更好；
5. 备选方案：Lua 内 `XADD` 到 Redis Stream，与扣减完全原子；但消息最终仍需落 DB，且 Stream 的持久化依赖 Redis AOF，故作为备选而非首选。

### 4.10 消费者处理逻辑

消费者（秒杀服务内独立线程池）伪代码：

```
onMessage(msg):
  // 1. 基础幂等：先查订单
  order = seckillOrderMapper.selectByRequestId(msg.requestId)
  if order != null:
      markSuccess(msg.requestId, order.orderNo)
      zremPending(msg)
      ack()
      return

  // 2. 本地事务
  begin transaction
      // 2.1 DB 条件扣减（兜底防超卖）
      rows = update seckill_stock
             set stock = stock - 1, sold = sold + 1, version = version + 1
             where activity_id = ? and sku_id = ? and stock >= 1
      if rows == 0:
          rollback
          // Redis 与 DB 不一致，属于严重异常：回滚 Redis 并告警
          rollbackRedis(msg)
          markFail(msg.requestId, "SOLD_OUT_INCONSISTENT")
          alert("stock drift detected", msg)
          ack()
          return

      // 2.2 建单（唯一键 uk_aid_sku_user 兜底）
      try:
          insert seckill_order(status=待支付, expire_time=now+payTimeout)
      catch DuplicateKey:
          rollback
          // 同一用户并发/重复消息：已建单即成功
          existing = selectByAidSkuUser(...)
          markSuccess(msg.requestId, existing.orderNo)
          zremPending(msg)
          ack()
          return

      // 2.3 库存流水
      insert stock_flow(biz_no=requestId, biz_type=DEDUCT, qty=1, before, after)
  commit

  // 3. 事务外副作用（失败可重试，不影响一致性）
  markSuccess(msg.requestId, orderNo)
  zremPending(msg)
  publish SeckillOrderCreated 事件（供统一订单视图/CQRS）
  ack()
```

要点：

- **DB 唯一键是最终防线的唯一性来源**，Redis 是性能前置；
- 建单与扣减在**同一本地事务**，天然全成或全败；
- 事务提交后再写 Redis 结果与 ZREM，即使失败，补偿 Job 也能根据 DB 订单修复；
- 队列消费并行度按分区/实例扩展，DB 侧订单量级很小。

### 4.11 结果查询

- 前端拿到 `requestId` 后轮询 `GET /api/v1/seckill/orders/result?requestId=...`，间隔 300ms～1s，最长 30 秒；
- 服务端先查 `seckill:result:{requestId}`，未命中再查 DB 订单（兜底），仍无则返回 `PENDING`；
- 结果结构：`{ status: PENDING | SUCCESS | FAIL, orderNo, failReason, serverTime }`；
- 可选增强：长轮询（服务端 hold 1s）或 WebSocket/SSE 推送，降低轮询压力；
- 结果 TTL 24 小时，用户可凭订单号在订单中心查询。

### 4.12 超时关单与回补

**关单任务**（XXL-Job，每 30 秒，分片执行）：

1. 扫描 `status = 待支付 AND expire_time <= NOW()`，`LIMIT 200`（索引 `idx_status_expire`）；
2. 对每笔订单执行 CAS：`UPDATE seckill_order SET status=已取消 WHERE order_no=? AND status=待支付`；
3. CAS 成功者执行回补：
   - DB：`UPDATE seckill_stock SET stock=stock+1, sold=sold-1 WHERE ...`；
   - 写 `stock_flow(biz_type=ROLLBACK, biz_no=orderNo)`（唯一键幂等）；
   - Redis：执行回滚脚本（`INCR stock` + `SREM buyers` + `ZREM pending`）；
   - 若配置“取消释放名额”，`SREM` 后用户可重新抢；若不释放，仅 `INCR` 库存但不 `SREM`；
4. CAS 失败说明已被支付/取消，跳过。

**支付与关单竞态**：

- 支付回调：`UPDATE seckill_order SET status=已支付 WHERE order_no=? AND status=待支付`；
- 若影响行数为 0 且当前状态为已取消 → 触发自动退款并告警；
- 所有状态流转使用 CAS，保证只成功一次。

### 4.13 对账与补偿

**A. pending 补偿 Job（每 1 分钟）**

扫描 `seckill:pending:{aid:skuId}` 中 score 早于 `now - staleThreshold(120s)` 的成员：

| 情况 | 动作 |
|---|---|
| DB 已存在对应 requestId 订单 | `ZREM` + 结果置 SUCCESS（补偿成功但未清理的记录） |
| 订单不存在、未超最大重投次数 | 重新发送 MQ（幂等），并记录重投次数 |
| 超过 `rollbackThreshold(600s)` 仍无订单 | 默认**仅告警并保持 PENDING**（`auto-rollback-enabled=false`）；确认消息已进死信或人工核查后再回滚。原因：消费者长时间不可用时消息可能仍在队列，先回滚后消费会造成 DB 已建单、Redis 库存已恢复的漂移 |

**B. 库存对账 Job（每 5 分钟，可配置）**

```
期望 Redis 库存 = DB 库存 - 未确认 pending 数量
若 |Redis 库存 - 期望值| > 0：
   若有在途 pending（未超 stale 阈值）→ 仅告警，不自动修复
   否则 → 以 DB 为权威，回写 Redis 库存并记录修复流水 + 告警
```

**C. 订单/流水对账（每小时 + 活动结束后全量）**

- `已售数量 = SUM(订单待支付+已支付数量)` 与 `sold` 字段核对；
- `初始库存 = 当前库存 + 已售`；
- 订单总数 = 成功扣减次数（流水 DEDUCT 数量）；
- 差异 > 0 立即 P0 告警，人工介入前自动冻结活动入口（可配置）。

**D. 活动结束结算**

1. 活动状态置已结束，网关停止接单；
2. 等待在途消息消费完毕（观察 MQ 堆积 = 0 且 pending = 0）；
3. 全量对账；
4. 剩余秒杀库存回收为普通库存（写划拨回收流水）；
5. 输出活动报表：库存、订单、支付、取消、售后；
6. Redis key 依赖 TTL 清理，必要时手动删除。

### 4.14 状态机

**秒杀订单状态**

```
待支付(0) ──支付成功──► 已支付(1) ──退款完成──► 已退款(3)
    │
    ├──超时/用户取消──► 已取消(2)
    │
    └──支付成功但已取消（竞态）──► 自动退款 ──► 已退款(3)
```

**库存流水类型**

| 类型 | 说明 |
|---|---|
| ALLOC_OUT | 普通库存划出 |
| ALLOC_IN | 秒杀库存划入（普通库存回收） |
| DEDUCT | 下单扣减 |
| ROLLBACK | 取消/失败回补 |
| RECONCILE_FIX | 对账修复调整（必须带原因与操作人） |

### 4.15 并发边界分析

| 场景 | 结果 | 依赖机制 |
|---|---|---|
| 同一用户对同一 SKU 并发 N 个请求 | 仅 1 个成功，其余返回“已购买” | Lua 内 `SISMEMBER` + `SADD` 原子 |
| 同一用户使用不同 requestId 重复请求 | 仅 1 个成功 | 同上 + DB `uk_aid_sku_user` |
| 同一 requestId 网络重试 | 返回同一结果 | 结果缓存 + DB `uk_request_id` |
| 同一用户抢不同 SKU | 可各自成功 | 不同 key，互不影响 |
| 多用户抢同一 SKU 最后 1 件 | 仅 1 人成功 | `GET + DECR` 在同一 Lua 内原子 |
| 消费者重复消费 | 不重复建单、不重复扣减 | 先查单 + 唯一键 + 本地事务 |
| 支付回调重复 | 只生效一次 | 支付流水唯一键 + 状态 CAS |
| 关单与支付并发 | 只有一个成功，失败方走退款/跳过 | 状态 CAS |
| 回滚重复执行 | 库存不虚增 | 回滚脚本以 `SREM` 返回值判定 |
| Redis 主从切换丢数据 | 可能丢失最近 1 秒扣减 | AOF everysec + 对账修复 + 活动期禁用故障切换演练 |

---

## 5. 库存与一致性

### 5.1 库存分层模型

| 层 | 角色 | 说明 |
|---|---|---|
| Redis 库存 | 资格层（高性能） | 决定谁有权进入下单队列，可能因故障与 DB 短暂不一致 |
| DB 库存 | 事实层（权威） | 条件扣减兜底，任何情况下不允许为负 |
| stock_flow | 审计层（可追溯） | 每一次增减都有唯一业务号，支持对账与修复 |

### 5.2 超卖防护（四道防线）

1. **Redis Lua 原子扣减**：高并发下唯一入口，库存不会扣成负数；
2. **DB 条件更新**：`WHERE stock >= 1`，即使 Redis 数据错误也不会超卖；
3. **DB 唯一键**：`(activity_id, sku_id, user_id)` 防止重复订单；
4. **对账告警**：任何负库存/差额触发 P0，活动可自动冻结。

### 5.3 少卖治理

少卖根因与对策：

| 根因 | 对策 |
|---|---|
| 扣减成功但消息未发出 | Lua 内写 pending + 补偿重投 |
| 消费者处理失败 | MQ 重试 + 死信 + 补偿 Job |
| 超时未支付未及时回补 | 关单 Job + 回补流水 + 对账 |
| Redis 故障丢失扣减记录 | AOF + 对账以 DB 为准修复；若 Redis 少扣（丢失成功记录），订单已落库则不影响 |
| 用户取消后名额未释放（配置为不释放） | 业务规则明确，报表单独统计“取消未释放”数量 |
| 活动结束过早停止接单 | 以服务端时间为准，网关提前 1 秒停止接收，避免边界误差 |

### 5.4 幂等矩阵

| 操作 | 幂等键 | 实现 |
|---|---|---|
| 秒杀下单 | requestId + (aid, sku, userId) | Redis 结果缓存 + Lua buyers + DB 唯一键 |
| MQ 消费 | requestId | 查单 + `uk_request_id` |
| 订单创建 | requestId | `uk_request_id` |
| 关单 | orderNo | 状态 CAS |
| 库存回补 | orderNo + ROLLBACK | `stock_flow uk_biz` |
| 支付回调 | 渠道交易号 | 支付流水唯一键 + 状态 CAS |
| 库存划拨/回收 | bizNo | 划拨记录唯一键 + 流水唯一键 |
| 对账修复 | 修复批次号 | 修复流水唯一键 |

### 5.5 补偿机制

```
Lua 扣减成功
   └─ 写 pending（原子）
        ├─ 发 MQ 成功 → 消费成功 → ZREM + SUCCESS
        ├─ 发 MQ 失败 → 同步重试 → 仍失败 → 回滚 + FAIL
        └─ 进程宕机 → pending 扫描 → 重投 → 成功 or 回滚
消费者失败
   └─ MQ 重试 → 死信 → 补偿 Job 判定（有单则成功，无单则回滚）
支付超时
   └─ 关单 Job → CAS 取消 → DB 回补 → Redis 回补 → 流水
```

所有补偿动作都必须：有唯一业务号、幂等、可重入、有日志与指标。

### 5.6 一致性等级

| 链路 | 一致性等级 | 说明 |
|---|---|---|
| Redis 扣减 ↔ MQ 投递 | 原子（同脚本写 pending） | 不存在“扣了没记录”的窗口 |
| Redis ↔ DB 库存 | 最终一致（秒级） | pending 与对账兜底 |
| 秒杀订单 ↔ 统一订单视图 | 最终一致（秒级） | 事件驱动 CQRS |
| 支付状态 ↔ 秒杀订单 | 最终一致（秒级） | 支付事件 + CAS + 对账 |
| 普通下单扣库存 ↔ 建单 | 强一致（本地事务）或 AT 事务 | 低并发场景可接受 |

---

## 6. 普通下单设计

### 6.1 流程

```
选品/加购 → 结算页(价格/优惠) → 提交订单
  → 参数与风控校验
  → 库存扣减（DB 条件更新 stock >= qty）
  → 创建订单（本地事务，同一 DB）
  → 发起支付
  → 支付回调 → 订单状态已支付
  → 超时未支付 → 关单 → 库存回补
```

### 6.2 事务方案选型

普通下单并发低，优先简单可靠：

| 方案 | 适用 | 说明 |
|---|---|---|
| **本地事务（推荐基线）** | 订单与库存同库 | 零分布式事务成本。初期可按用户分片将订单、库存放同库 |
| Seata AT | 订单与库存分库、跨服务 | 低并发下可接受；需部署 TC 并关注回滚日志表膨胀 |
| 本地消息表 + MQ | 追求高可用、允许短暂异步 | 下单先建单（待确认），库存异步扣减失败则取消订单；用户体验略差 |
| TCC | 高并发演进后 | 预留能力，本期不引入 |

**推荐**：一期将“订单 + 普通库存”收敛在同一领域服务/同一数据库（按 `user_id` 分片），用本地事务保证强一致；后续拆分时再引入 Seata AT 或 TCC。

### 6.3 防重复提交

1. 前端提交前获取一次性 token（Redis `SETNX`，TTL 5 分钟），提交时校验并删除；
2. 业务幂等键：`user_id + 客户端请求号`，DB 唯一索引；
3. 订单号由发号器生成，重复提交返回已有订单；
4. 网关层限流（单用户 2 QPS）防连点。

### 6.4 与秒杀订单的统一查询

- 秒杀订单写入 `seckill_order` 后发布 `SeckillOrderCreated` 事件；
- 订单中心消费事件写入统一订单视图 `oms_order(source=SECKILL)` 与明细；
- 支付成功的 `PaymentSucceeded` 事件同时驱动秒杀订单与统一视图状态更新；
- 用户“我的订单”查询走订单中心读模型（ES/读库），秒杀结果页在支付前仍直接查秒杀服务；
- 事件延迟窗口（通常 < 1s）内，前端以秒杀服务返回的订单号为准，不影响支付。

---

## 7. 流量治理

### 7.1 分层限流

| 层 | 维度 | 建议阈值（示例，需压测校准） |
|---|---|---|
| Nginx | 单 IP 连接数、请求速率 | 20 req/s |
| 网关 | 全局秒杀接口 QPS | 峰值容量的 1.2 倍，超出直接 429 |
| 网关 | 单用户下单 QPS | 2 req/s |
| 网关 | 单 IP 下单 QPS | 10 req/s |
| 网关 | 单设备指纹 | 2 req/s |
| 秒杀服务 | 全局并发（Sentinel 线程数） | 按实例 CPU 与 RT 压测确定 |
| 秒杀服务 | 单 SKU QPS | 不超过 Redis 单分片 Lua 能力 |
| Redis | 单分片 QPS | 监控热点分片，必要时分桶 |
| 消费者 | 并发消费线程 | 与 DB 连接池匹配，避免打满 |

限流阈值全部放 Nacos，支持活动期间实时调整。

### 7.2 防刷风控

| 手段 | 说明 |
|---|---|
| 动态令牌 | 活动前 60 秒才能获取，绑定用户与 SKU |
| 签名防重放 | HMAC-SHA256 + 时间戳 ±60s + nonce 一次性 |
| 风险评分 | 结合设备指纹与行为特征评分，高风险请求在网关直接拒绝或限流 |
| 设备指纹 | 同设备多账号识别与限流 |
| 黑名单 | 用户/IP/设备，网关拦截 |
| 行为风控 | 毫秒级请求间隔、无页面停留、批量账号特征 |
| 限购 | 每 SKU 1 件，Redis 原子判定 |
| 地址风控 | 同一收货地址/支付账户聚集识别（事后处置） |

### 7.3 降级预案

| 级别 | 触发条件 | 动作 |
|---|---|---|
| L1 限流 | 网关 QPS 超阈值 | 直接 429/排队页，保护后端 |
| L2 关闭非核心 | 秒杀提交 RT 升高、MQ 堆积 | 关闭推荐位、评价、画像等旁路调用 |
| L3 停止接单 | 库存售罄、Redis/DB 异常、对账差异 | 网关直接返回“已抢完/稍后再试”，消费者继续消化 |
| L4 关闭活动 | 数据异常且无法快速定位 | 活动状态置取消，回滚未支付订单，库存回收 |
| L5 主站保护 | 秒杀流量溢出到公共资源 | 物理隔离下通常不触发；预留网关全局熔断 |

降级开关：Nacos 配置 + 管理端一键操作，操作留痕。

### 7.4 熔断与舱壁

- 秒杀服务对 RPC 依赖（用户、商品、风控）设置 200ms 超时 + 熔断降级（本地缓存兜底）；
- 下单、结果查询、补偿、对账使用**独立线程池**；
- 消费者线程池与 Web 请求线程池隔离；
- Redis 客户端连接池按业务隔离，避免一个慢操作占满连接。

### 7.5 容量规划（示例计算，需实测校准）

假设：

- 活动页静态化后，动态请求峰值为 5 万 QPS；
- 网关限流上限 6 万 QPS；
- 单 Redis 分片 Lua 压测能力按 5 万 ops/s 估算；
- 单秒杀 Pod 处理能力按 2000 QPS 估算（4C8G）；
- 单 SKU 热点由同一分片承接。

结论：

| 资源 | 数量建议 | 说明 |
|---|---|---|
| 网关实例 | ≥ 4（2 AZ × 2） | 弹性扩容至 8 |
| 秒杀服务 Pod | 30～40 | HPA 预热扩容，活动前手动预扩 |
| Redis 分片 | 3 主 3 从 | 热点 SKU 单分片 ≤ 5 万 QPS；超出启用库存分桶 |
| MQ Broker | 2 主 2 从 | 消息量 ≈ 订单量，压力极小 |
| MySQL | 主从 + 只读 | 写入仅为订单量级 |
| 消费者 Pod | 2～4 | 按堆积自动扩容 |

**单 SKU 超过单分片能力时**：启用库存分桶（如 4 个桶，各持 1/4 库存），请求按 userId 哈希路由，桶间不共享购买者集合时需额外全局购买者集合（同槽），会增加复杂度，作为二期能力预留。

---

## 8. 高可用与容灾

### 8.1 中间件 HA

| 组件 | 方案 |
|---|---|
| Redis | Cluster 3 主 3 从，跨 AZ；AOF everysec；客户端拓扑自动刷新；活动期间禁止主动故障切换演练 |
| RocketMQ | 2 主 2 从同步复制；DLQ 监控；消费组自动重平衡 |
| MySQL | 云 RDS 高可用版，主备跨 AZ，自动切换；只读实例承接查询 |
| Nacos | 3 节点集群，配置本地快照兜底 |
| Gateway/服务 | 每服务 ≥ 2 实例跨 AZ，K8s 反亲和 |
| 调度 | XXL-Job 集群 + 分片，任务幂等可重入 |

### 8.2 多可用区与容灾

- 所有无状态服务跨 AZ 部署，单 AZ 故障自动摘除；
- Redis 主从跨 AZ，故障切换期间秒杀入口限流或短暂熔断；
- MySQL 主备切换由云平台完成，应用配置重连；
- 活动期间监控 AZ 级指标，单 AZ 故障时手动扩容剩余 AZ。

### 8.3 故障演练

上线前必须完成：

1. 单 Redis 分片宕机/主从切换（活动低峰）；
2. MQ Broker 宕机 1 分钟；
3. 消费者全部宕机后恢复（验证堆积消化与幂等）；
4. DB 主库切换；
5. 秒杀服务单 Pod 故障；
6. 下游用户/商品服务超时（验证熔断与降级）；
7. 管理端一键降级/关闭活动。

### 8.4 数据备份与恢复

- MySQL 每日全备 + binlog 实时，保留 7 天；季度恢复演练；
- Redis 不作为权威数据源，无需精细恢复；
- MQ 消息保留 3 天，死信保留 7 天；
- 活动报表与对账结果归档对象存储。

---

## 9. 数据模型

### 9.1 ER 概览

```
seckill_activity 1 ── N seckill_sku 1 ── 1 seckill_stock
        │                  │
        │                  └── N seckill_order 1 ── N stock_flow
        │
        └── N stock_allocation

oms_order 1 ── N oms_order_item        （统一订单视图，含普通与秒杀来源）
pay_order                              （支付单，按 biz_order_no 关联）
```

### 9.2 核心 DDL（MySQL 8.0）

```sql
-- 秒杀活动
CREATE TABLE `seckill_activity` (
  `id`              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '活动ID',
  `name`            VARCHAR(128)    NOT NULL COMMENT '活动名称',
  `start_time`      DATETIME(3)     NOT NULL COMMENT '开始时间',
  `end_time`        DATETIME(3)     NOT NULL COMMENT '结束时间',
  `status`          TINYINT         NOT NULL DEFAULT 0 COMMENT '0草稿 1待开始 2进行中 3已结束 4已取消',
  `preheat_status`  TINYINT         NOT NULL DEFAULT 0 COMMENT '0未预热 1预热中 2已预热 3预热失败',
  `pay_timeout_sec` INT             NOT NULL DEFAULT 900 COMMENT '支付超时秒数',
  `release_quota_on_cancel` TINYINT NOT NULL DEFAULT 1 COMMENT '取消是否释放名额',
  `version`         INT             NOT NULL DEFAULT 0,
  `created_by`      BIGINT          NOT NULL DEFAULT 0,
  `created_at`      DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at`      DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_status_start` (`status`, `start_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='秒杀活动';

-- 秒杀商品
CREATE TABLE `seckill_sku` (
  `id`             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `activity_id`    BIGINT UNSIGNED NOT NULL,
  `sku_id`         BIGINT UNSIGNED NOT NULL,
  `seckill_price`  DECIMAL(10,2)   NOT NULL,
  `total_stock`    INT             NOT NULL COMMENT '划拨库存',
  `limit_per_user` TINYINT         NOT NULL DEFAULT 1 COMMENT '每人限购，本期固定1',
  `status`         TINYINT         NOT NULL DEFAULT 1 COMMENT '1启用 0停用',
  `created_at`     DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at`     DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_aid_sku` (`activity_id`, `sku_id`),
  KEY `idx_sku` (`sku_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='秒杀商品';

-- 秒杀库存（权威）
CREATE TABLE `seckill_stock` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `activity_id` BIGINT UNSIGNED NOT NULL,
  `sku_id`      BIGINT UNSIGNED NOT NULL,
  `stock`       INT             NOT NULL COMMENT '剩余库存',
  `sold`        INT             NOT NULL DEFAULT 0 COMMENT '已售（含待支付）',
  `version`     INT             NOT NULL DEFAULT 0,
  `updated_at`  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_aid_sku` (`activity_id`, `sku_id`),
  CONSTRAINT `chk_stock_non_negative` CHECK (`stock` >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='秒杀库存';

-- 秒杀订单（单SKU单订单）
CREATE TABLE `seckill_order` (
  `id`            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `order_no`      VARCHAR(32)     NOT NULL COMMENT '订单号',
  `request_id`    VARCHAR(64)     NOT NULL COMMENT '客户端请求ID',
  `activity_id`   BIGINT UNSIGNED NOT NULL,
  `sku_id`        BIGINT UNSIGNED NOT NULL,
  `user_id`       BIGINT UNSIGNED NOT NULL,
  `quantity`      INT             NOT NULL DEFAULT 1,
  `seckill_price` DECIMAL(10,2)   NOT NULL,
  `pay_amount`    DECIMAL(10,2)   NOT NULL,
  `status`        TINYINT         NOT NULL DEFAULT 0 COMMENT '0待支付 1已支付 2已取消 3已退款',
  `expire_time`   DATETIME(3)     NOT NULL,
  `pay_time`      DATETIME(3)     NULL,
  `cancel_time`   DATETIME(3)     NULL,
  `cancel_reason` VARCHAR(64)     NULL,
  `created_at`    DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at`    DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_order_no` (`order_no`),
  UNIQUE KEY `uk_request_id` (`request_id`),
  UNIQUE KEY `uk_aid_sku_user` (`activity_id`, `sku_id`, `user_id`),
  KEY `idx_user_created` (`user_id`, `created_at`),
  KEY `idx_status_expire` (`status`, `expire_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='秒杀订单';

-- 库存流水
CREATE TABLE `stock_flow` (
  `id`           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `activity_id`  BIGINT UNSIGNED NOT NULL,
  `sku_id`       BIGINT UNSIGNED NOT NULL,
  `biz_no`       VARCHAR(64)     NOT NULL COMMENT '业务单号',
  `biz_type`     TINYINT         NOT NULL COMMENT '1扣减 2回补 3划拨入 4划拨出 5对账修复',
  `quantity`     INT             NOT NULL,
  `before_stock` INT             NOT NULL,
  `after_stock`  INT             NOT NULL,
  `remark`       VARCHAR(255)    NULL,
  `created_at`   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_biz_type` (`biz_no`, `biz_type`),
  KEY `idx_aid_sku_created` (`activity_id`, `sku_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='库存流水';

-- 库存划拨记录
CREATE TABLE `stock_allocation` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `activity_id` BIGINT UNSIGNED NOT NULL,
  `sku_id`      BIGINT UNSIGNED NOT NULL,
  `biz_no`      VARCHAR(64)     NOT NULL COMMENT '划拨业务号，幂等键',
  `direction`   TINYINT         NOT NULL COMMENT '1普通→秒杀 2秒杀→普通',
  `quantity`    INT             NOT NULL,
  `status`      TINYINT         NOT NULL DEFAULT 0 COMMENT '0初始化 1成功 2失败',
  `created_at`  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_biz_no` (`biz_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='库存划拨记录';
```

普通业务表（简化）：

```sql
CREATE TABLE `inv_stock` (
  `id`              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `sku_id`          BIGINT UNSIGNED NOT NULL,
  `warehouse_id`    BIGINT UNSIGNED NOT NULL DEFAULT 0,
  `available_stock` INT NOT NULL,
  `locked_stock`    INT NOT NULL DEFAULT 0,
  `version`         INT NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sku_wh` (`sku_id`, `warehouse_id`)
);

CREATE TABLE `oms_order` (
  `id`           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `order_no`     VARCHAR(32)     NOT NULL,
  `user_id`      BIGINT UNSIGNED NOT NULL,
  `source`       TINYINT         NOT NULL COMMENT '1普通 2秒杀',
  `activity_id`  BIGINT UNSIGNED NULL,
  `total_amount` DECIMAL(10,2)   NOT NULL,
  `pay_amount`   DECIMAL(10,2)   NOT NULL,
  `status`       TINYINT         NOT NULL COMMENT '0待支付 1已支付 2已取消 3已退款',
  `expire_time`  DATETIME(3)     NOT NULL,
  `pay_time`     DATETIME(3)     NULL,
  `created_at`   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at`   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_order_no` (`order_no`),
  KEY `idx_user_created` (`user_id`, `created_at`),
  KEY `idx_activity` (`activity_id`)
);

CREATE TABLE `oms_order_item` (
  `id`         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `order_no`   VARCHAR(32)     NOT NULL,
  `sku_id`     BIGINT UNSIGNED NOT NULL,
  `quantity`   INT             NOT NULL,
  `unit_price` DECIMAL(10,2)   NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_order_no` (`order_no`)
);
```

支付相关：

```sql
CREATE TABLE `pay_order` (
  `id`              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `pay_no`          VARCHAR(32)     NOT NULL,
  `biz_type`        TINYINT         NOT NULL COMMENT '1普通订单 2秒杀订单',
  `biz_order_no`    VARCHAR(32)     NOT NULL,
  `user_id`         BIGINT UNSIGNED NOT NULL,
  `amount`          DECIMAL(10,2)   NOT NULL,
  `channel`         VARCHAR(16)     NOT NULL,
  `channel_trade_no` VARCHAR(64)    NULL,
  `status`          TINYINT         NOT NULL COMMENT '0待支付 1已支付 2已关闭 3已退款',
  `created_at`      DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at`      DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_pay_no` (`pay_no`),
  UNIQUE KEY `uk_biz_order_no` (`biz_order_no`),
  UNIQUE KEY `uk_channel_trade_no` (`channel_trade_no`)
);
```

### 9.3 索引与分片策略

| 表 | 现状 | 演进 |
|---|---|---|
| seckill_order | 单库单表，索引 `uk_aid_sku_user`、`uk_request_id`、`idx_status_expire` | 单表 > 5000 万后按 `user_id` 分片或按活动归档 |
| seckill_stock | 行数小（活动 × SKU） | 不分片 |
| stock_flow | 增长快 | 按月份归档；分析走数仓 |
| oms_order | 按 `user_id` 分片 | 二期启用 ShardingSphere |
| 历史数据 | 活动结束 3 个月后归档 | 冷热分离，查询走归档库 |

### 9.4 数据生命周期

- 秒杀订单：在线保留 6 个月，之后归档；
- 库存流水：在线 3 个月，之后进数仓；
- 请求结果（Redis）：24 小时；
- MQ 消息：3 天，死信 7 天；
- 活动报表：永久归档对象存储。

---

## 10. 接口设计

### 10.1 通用约定

**认证**：`Authorization: Bearer <JWT>`，网关统一校验并透传 `X-User-Id`。

**防重放**（秒杀下单必须）：

| Header | 说明 |
|---|---|
| `X-Request-Id` | 客户端生成的 UUID，同一业务重试保持不变 |
| `X-Timestamp` | 毫秒时间戳，与服务器偏差 ≤ 60s |
| `X-Nonce` | 一次性随机串，Redis `SET NX` 5 分钟 |
| `X-Sign` | `HMAC-SHA256(secret, method + path + timestamp + nonce + bodyHash)` |
| `X-Device-Id` | 设备指纹（可选但推荐） |

**统一响应**：

```json
{
  "code": 0,
  "message": "OK",
  "data": {},
  "traceId": "9f1c...",
  "serverTime": 1790000000000
}
```

### 10.2 秒杀接口

**获取动态令牌**

```
POST /api/v1/seckill/token
Body: { "activityId": 1001, "skuId": 2001 }
Resp: { "code":0, "data": { "token":"...", "expireAt":1790000060000 } }
```

**秒杀下单**

```
POST /api/v1/seckill/orders
Headers: Authorization, X-Request-Id, X-Timestamp, X-Nonce, X-Sign, X-Device-Id
Body:
{
  "activityId": 1001,
  "skuId": 2001,
  "quantity": 1,
  "token": "动态令牌"
}
Resp 成功:
{ "code":0, "data": { "requestId":"...", "status":"QUEUING" } }
Resp 售罄: { "code":2001, "message":"已抢完" }
Resp 已购: { "code":2002, "message":"您已购买过该商品" }
```

**结果查询**

```
GET /api/v1/seckill/orders/result?requestId=...
Resp:
{
  "code":0,
  "data":{
    "status":"PENDING|SUCCESS|FAIL",
    "orderNo":"S202611260001",
    "failReason":null,
    "serverTime":1790000000000
  }
}
```

**订单详情 / 取消**

```
GET  /api/v1/seckill/orders/{orderNo}
POST /api/v1/seckill/orders/{orderNo}/cancel
```

### 10.3 普通订单接口

```
POST /api/v1/orders                 # 创建普通订单（需提交 token 防重复）
GET  /api/v1/orders/{orderNo}
GET  /api/v1/orders?status=&page=
POST /api/v1/orders/{orderNo}/cancel
POST /api/v1/payments               # 发起支付（bizType: NORMAL/SECKILL）
GET  /api/v1/payments/{payNo}
POST /api/v1/payments/callback/{channel}   # 渠道回调，验签 + 幂等
```

### 10.4 管理端接口

```
POST /api/v1/admin/seckill/activities                    # 创建活动
PUT  /api/v1/admin/seckill/activities/{id}               # 编辑
POST /api/v1/admin/seckill/activities/{id}/submit        # 提交审核
POST /api/v1/admin/seckill/activities/{id}/preheat       # 手动预热/重试
POST /api/v1/admin/seckill/activities/{id}/start         # 提前开抢（审批）
POST /api/v1/admin/seckill/activities/{id}/stop          # 紧急停止
GET  /api/v1/admin/seckill/activities/{id}/stock         # 库存余量与一致性
POST /api/v1/admin/seckill/activities/{id}/reconcile     # 触发对账
POST /api/v1/admin/seckill/activities/{id}/degrade       # 降级开关
```

管理端所有写操作需 RBAC 鉴权 + 操作审计（谁、何时、改了什么、原因）。

### 10.5 错误码

| 错误码 | 含义 | HTTP |
|---|---|---|
| 0 | 成功 | 200 |
| 1001 | 参数错误 | 400 |
| 1002 | 签名/时间戳/nonce 无效 | 401 |
| 1003 | 活动未开始/已结束/已取消 | 409 |
| 1004 | 令牌无效或过期 | 403 |
| 1005 | 保留（不启用验证码） | — |
| 1006 | 请求过于频繁 | 429 |
| 2001 | 已售罄 | 200 |
| 2002 | 已购买过该商品 | 200 |
| 2003 | 购买数量超过限购 | 200 |
| 2004 | 活动状态异常（熔断/降级中） | 503 |
| 3001 | 排队中（非错误，状态码） | 200 |
| 3002 | 系统繁忙，请稍后重试 | 503 |
| 4001 | 订单不存在 | 404 |
| 4002 | 订单状态不允许该操作 | 409 |
| 5001 | 内部错误 | 500 |

---

## 11. 可观测性

### 11.1 核心指标

| 指标 | 类型 | 说明 |
|---|---|---|
| `seckill_requests_total{activity,sku,result}` | Counter | 请求结果分布（售罄/已购/成功/限流） |
| `seckill_lua_duration_seconds` | Histogram | Lua 耗时 |
| `seckill_order_create_total{status}` | Counter | 建单成功/失败 |
| `seckill_pending_stale_count{activity,sku}` | Gauge | 超时未确认请求数 |
| `seckill_redis_stock{activity,sku}` | Gauge | Redis 库存 |
| `seckill_db_stock{activity,sku}` | Gauge | DB 库存 |
| `seckill_reconcile_diff{activity,sku}` | Gauge | 对账差异 |
| `seckill_result_query_duration_seconds` | Histogram | 结果查询耗时 |
| `rocketmq_consumer_lag{topic,group}` | Gauge | 消费堆积 |
| `http_server_requests_seconds{uri,status}` | Histogram | 接口 RT/成功率 |
| `seckill_order_paid_total` / `cancelled_total` | Counter | 支付与取消 |

### 11.2 日志规范

- 统一 JSON 日志，包含 `traceId, requestId, userId, activityId, skuId, orderNo`；
- 秒杀日志独立索引，活动期间单独调高采集与保留；
- 关键节点固定打点：入口、Lua 结果、消息发送、消费开始/结束、事务提交、补偿动作；
- 敏感信息（手机号、地址）脱敏；
- 禁止在日志中输出完整令牌、签名密钥。

### 11.3 链路追踪

- SkyWalking 全链路，采样率日常 10%，活动期间 100%（或按秒杀路径强制采样）；
- 覆盖网关 → 秒杀服务 → Redis → MQ → 消费者 → MySQL；
- 追踪数据保留 7 天。

### 11.4 告警规则（示例）

| 级别 | 条件 | 动作 |
|---|---|---|
| P0 | Redis 库存 < 0 或 DB `stock < 0` | 电话 + 企微，自动冻结活动入口 |
| P0 | 对账差异 ≠ 0（非在途 pending） | 电话，值班介入 |
| P0 | 超卖告警（订单数 > 初始库存） | 电话，立即停止接单 |
| P1 | MQ 堆积 > 10,000 持续 1 分钟 | 电话 |
| P1 | pending 超时数量 > 100 | 企微 |
| P1 | 下单成功率 < 95%（5 分钟窗口） | 企微 |
| P1 | DB 主从延迟 > 5s | 企微 |
| P1 | Redis 分片 CPU > 80% 持续 3 分钟 | 企微 |
| P2 | 下单 P99 > 500ms | 邮件 |
| P2 | 结果查询 P99 > 200ms | 邮件 |

### 11.5 运营大盘

- 实时 QPS / 成功率 / RT；
- 各活动各 SKU 库存余量、已售、支付率；
- MQ 堆积与消费速率；
- pending 数量与补偿次数；
- 对账差异趋势；
- 限流与降级触发次数。

---

## 12. 安全设计

### 12.1 认证与授权

- 用户侧：JWT 短期 access token + 刷新 token，网关校验；
- 管理端：独立登录体系 + RBAC + 操作审批（开抢、停止、划拨、修复）；
- 服务间：内部调用使用服务身份令牌或 mTLS（视基础设施能力）。

### 12.2 防重放与签名

- 时间戳偏差 ≤ 60 秒；
- nonce 一次性，Redis `SET NX EX 300`；
- 签名密钥按端/版本轮换，密钥存 KMS/Vault，不落配置明文；
- 下单接口强制签名，查询接口可放宽。

### 12.3 数据安全

- 全链路 HTTPS；
- 数据库静态加密（云盘/透明加密）；
- PII 字段加密存储或脱敏展示；
- 日志脱敏；
- 备份加密；
- 权限最小化，生产数据访问审计。

### 12.4 风控与合规

- 实名/账号风险等级接入风控平台；
- 黄牛识别规则（设备聚集、地址聚集、支付账户聚集）；
- 秒杀活动规则公示（限购、支付时限、退款规则），避免客诉；
- 营销活动符合当地广告法与消费者权益保护要求。

---

## 13. 关键架构决策（ADR）

| 编号 | 决策 | 备选 | 理由 |
|---|---|---|---|
| ADR-01 | 秒杀库存用 Redis 预扣，DB 兜底 | 直接 DB 扣减 | 单机 DB 无法承接瞬时高并发；Redis Lua 原子且高性能 |
| ADR-02 | 下单异步化，返回“排队中” | 同步建单后返回 | 削峰、保护 DB；用户可接受秒级等待 |
| ADR-03 | 扣减与 pending 同一 Lua 原子写入 | 先扣减再发 MQ；RocketMQ 事务消息 | 消除“扣了没消息”窗口；事务消息回查无法可靠覆盖 Redis 状态 |
| ADR-04 | 单 SKU 单订单 | 多 SKU 合并订单 | 与“每 SKU 限 1 件”天然匹配；避免多 key 原子扣减；订单链路简单 |
| ADR-05 | 限购用 Set，不用 Hash 计数 | Hash(userId→count) | 限 1 件场景 Set 更直观、更省空间 |
| ADR-06 | Hash tag 用 `{aid:skuId}` | `{aid}` 或 `{skuId}` | 满足 Lua 同槽约束，同时按 SKU 分散热点 |
| ADR-07 | 取消默认释放购买名额 | 不释放 | 公平性优先，减少客诉；通过风控限制恶意占位；可配置切换 |
| ADR-08 | 普通下单同步事务，不异步化 | 复用秒杀异步链路 | 并发低，简单可靠优先；避免不必要的最终一致复杂度 |
| ADR-09 | 秒杀订单自包含在 seckill_db，统一视图异步 | 直接写订单中心库 | 隔离性优先；CQRS 视图满足统一查询 |
| ADR-10 | 关单/对账用 XXL-Job 扫描 | RocketMQ 延迟消息 | 订单量小，扫描更可控、可观测；不依赖延迟消息精度 |
| ADR-11 | 动态令牌短 TTL、不一次性消费 | 一次性令牌 | 兼容用户重试；通过 TTL + 限流控制滥用 |
| ADR-12 | 活动级总限购暂不实现 | 首期实现 | 需求未确认；预留扩展点，避免过早复杂化 |
| ADR-13 | 幂等键改为 `(aid, sku, user)` + 服务端 attempt，ACK 超时不回滚 | requestId + 立即回滚 | ACK 超时无法判断消息是否已投递，立即回滚会与消费者竞争；状态机 + 补偿重投更安全，并支持取消后重抢 |
| ADR-14 | 消费者增加按 `(aid, sku, user)` 的 Redis 锁 | 无锁，仅 DB 仲裁 | 锁用于减少重复消息带来的并发 DB 事务、保证同一用户 SKU 的处理时序；DB 条件更新、active 唯一键和失败回查仍是最终保证，锁失效不破坏正确性 |

---

## 14. 决策与风险

### 14.1 业务决策记录（2026-11-26 已确认）

| 编号 | 事项 | 决策结论 | 落地影响 |
|---|---|---|---|
| Q-01 | 取消/超时后是否释放购买名额 | 释放（`SREM`），保留配置开关 | 关单 Job 回补时执行 `SREM`；报表统计“取消后重新抢购” |
| Q-02 | 是否合并支付多笔秒杀订单 | 不合并，逐单支付 | 支付单与订单一一对应 |
| Q-03 | 支付超时时长 | 15 分钟 | `pay_timeout_sec=900`，关单 Job 按 `expire_time` 扫描 |
| Q-04 | 退款是否回补秒杀库存 | 否；已支付退款只回补普通库存 `inv_stock`，不回补秒杀库存/资格 | 退款与秒杀配额解耦，避免退款后重新抢购 |
| Q-05 | 是否需要活动级总限购 | 不启用 | Lua 仅按 SKU 维度判断，维持 `{aid:skuId}` hash tag |
| Q-06 | 单 SKU 峰值是否超过单 Redis 分片 | 压测（P4-01）后决策，默认不分桶 | 压测 T2/T4 出具单分片水位报告，超阈值启动分桶预案 |
| Q-07 | 活动结束未售罄商品处置 | 自动回收普通库存并通知运营 | 活动结算 Job 执行回收 + 站内通知 |
| Q-08 | 验证码 | **不启用** | 移除验证码相关接口/错误码/流程；防刷依赖动态令牌、签名、多维限流、风险名单 |

### 14.2 技术风险

| 风险 | 概率 | 影响 | 缓解 |
|---|---|---|---|
| 热点 SKU 打满单 Redis 分片 | 中 | 高 | 网关限流；库存分桶预案；提前压测 |
| MQ 重试风暴导致 DB 抖动 | 低 | 中 | 指数退避 + 消费并发上限 + 熔断 |
| Redis 故障切换丢秒级数据 | 低 | 高 | AOF + 对账修复 + 活动期禁切换演练 |
| 消费者代码缺陷导致重复建单 | 中 | 高 | 唯一键 + 幂等测试 + 压测专项 |
| 关单 Job 与支付并发处理错误 | 中 | 高 | 状态 CAS + 竞态测试 + 自动退款兜底 |
| 动态令牌被绕过 | 中 | 中 | 签名 + 限流 + 风控 + 监控异常放量 |
| 运维误操作（误停止/误划拨） | 中 | 高 | RBAC + 审批 + 操作审计 + 二次确认 |
| 对账自动修复误判 | 低 | 高 | 仅在无在途请求时自动修复；修复需留痕可回滚 |
| 不启用验证码导致脚本刷单风险上升 | 中 | 中 | 动态令牌 + 强制签名 + 多维限流 + 设备指纹 + 风险名单 + 异常放量监控；网关支持临时封禁 |
| 消费者长时间不可用时自动回滚 pending | 中 | 高 | 默认关闭自动回滚，仅告警并保持 PENDING；确认死信/人工核查后再回滚，避免“先回滚后消费”造成库存漂移 |
| 状态 Hash TTL 小于 MQ 保留时间 | 低 | 高 | `state.retention-hours=72` 必须大于 MQ 保留时间；上线前校验配置，并监控状态缺失告警 |

---

## 15. 附录

### 15.1 关键配置项（Nacos）

```yaml
seckill:
  order:
    pay-timeout-seconds: 900
  pending:
    stale-seconds: 120
    rollback-seconds: 600
    scan-batch: 200
    auto-rollback-enabled: false   # 默认关闭，避免消费者长时间宕机时“先回滚后消费”
  state:
    retention-hours: 72            # 状态 Hash TTL = 活动结束 + 72h，必须大于 MQ 保留时间
    processed-set-ttl-hours: 168   # processed attempt Set，覆盖 MQ/DLQ 迟到消息
  lock:
    enabled: true                  # 仅作为减少重复 DB 事务的优化
    lease-millis: 5000
    wait-millis: 200
    retry-interval-millis: 20
  preheat:
    ahead-seconds: 600
    verify-ahead-seconds: 60
  reconcile:
    stock-interval-seconds: 300
    order-interval-seconds: 3600
  cancel:
    release-quota: true
  limit:
    global-qps: 60000
    user-qps: 2
    ip-qps: 10
    device-qps: 2
  degrade:
    enabled: false
    stop-accepting: false
```

### 15.2 上线前必须验证的 10 条

1. 库存 1000，10 万并发，最终订单数严格等于 1000，超卖 0；
2. 同一 requestId 重试 100 次，只产生 1 笔订单；
3. 同一用户不同 requestId 并发 100 次，只成功 1 次；
4. Redis 主从切换后对账可修复差异；
5. MQ 停机 1 分钟后恢复，pending 补偿不丢单、不超卖；
6. 消费失败进入死信后，补偿判定正确（有单成功 / 无单回滚）；
7. 支付与关单并发，状态只流转一次，失败方自动退款；
8. 取消回补后 Redis 与 DB 库存一致，名额按配置释放；
9. 一键降级/停止活动后，网关秒级生效，消费者正常消化存量；
10. 活动结束后全量对账差异为 0，剩余库存完成回收。

### 15.3 参考实现要点

- Lua 脚本放在 `resources/lua/`，启动时校验 SHA1，避免热更新导致节点脚本不一致；
- Redis 客户端开启拓扑刷新与超时重试（重试需谨慎，避免重复扣减；重试仅限连接类错误）；
- MQ 生产者同步发送 + 超时 3 秒；消费者手动 ACK；
- 所有 Job 加分布式锁（ShedLock/XXL-Job 分片），保证单实例执行；
- 所有对外接口带 `traceId`，日志与响应一致。

---

*文档结束*
