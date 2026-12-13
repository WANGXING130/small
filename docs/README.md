# 文档索引

> 状态：当前实现文档入口
> 最后更新：2026-12-12
> 根 README 负责快速启动、接口和配置总览；本目录只放设计细节。

## 当前实现

| 文档 | 内容 |
|---|---|
| [architecture.md](architecture.md) | 当前模块、数据模型、核心不变量 |
| [seckill.md](seckill.md) | DCL 秒杀链路：预占、消费者、attempt 仲裁、恢复 Job |
| [trade.md](trade.md) | 普通下单、库存、库存划拨 |
| [payment.md](payment.md) | mock 支付、退款、支付对账 |
| [close.md](close.md) | 普通/秒杀超时关单、活动取消与库存回收 |
| [operations.md](operations.md) | Job 调度、指标告警、交易/库存对账 |
| [auth.md](auth.md) | JWT、USER/ADMIN 角色与 Actuator 授权 |

## 版本演进

| 文档 | 内容 |
|---|---|
| [seckill-evolution.md](seckill-evolution.md) | 秒杀链路 V1 → V2 → DCL 的版本演进与替换原因 |

## 历史归档

历史文档只用于理解演进和设计取舍，**不代表当前实现**：

| 文档 | 内容 |
|---|---|
| [history/initial-design.md](history/initial-design.md) | 初始系统设计文档（含未来微服务规划） |
| [history/implementation-plan.md](history/implementation-plan.md) | 初始实施排期 |
| [history/scheme-a.md](history/scheme-a.md) | 方案 A：无 requestId 的状态机版本 |
| [history/p0-04-technical-validation.md](history/p0-04-technical-validation.md) | P0-04 Lua/MQ 技术验证 |
| [history/p0-04-mq-drill.md](history/p0-04-mq-drill.md) | 早期 MQ 可靠性演练手册 |
| [history/v1-v2-design.excalidraw](history/v1-v2-design.excalidraw) | V1 缺陷与 V2 设计图 |

## 维护约定

1. **当前实现只维护本目录第一组文档**；历史文档不再随代码更新。
2. 测试数量、完整配置、接口表只在根 `README.md` 维护，主题文档只写增量或链接。
3. 秒杀状态机以 `seckill.md` 为准，关单/回收以 `close.md` 为准，支付/退款以 `payment.md` 为准。
4. 新增设计先改当前文档；旧方案移入 `history/` 并加历史横幅。
