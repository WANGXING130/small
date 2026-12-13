# 鉴权

> 状态：当前实现
> 最后更新：2026-12-13
> 关联代码：`mall-seckill-service`（Spring Security）、`mall-api-auth`
> 关联文档：[architecture.md](architecture.md)、[operations.md](operations.md)

---

## 1. 总体设计

```text
POST /api/v1/auth/login
        ↓
BCrypt 校验密码
        ↓
HS256 JWT（sub=userId, role=USER/ADMIN）
        ↓
┌──────────────────────────────────────────┐
│ gateway：校验 JWT，剥离伪造身份头         │
│ 注入 X-User-Id / X-Username / X-Role      │
│      X-Gateway-Token                     │
└──────────────────────────────────────────┘
        ↓
JwtAuthenticationFilter
  1. 信任网关身份头（开关 + 内部 token 匹配）
  2. 否则回落 Authorization: Bearer JWT
        ↓
SecurityContext（ROLE_USER / ROLE_ADMIN）
        ↓
接口授权
```

- 使用 Spring Security，`SessionCreationPolicy.STATELESS`；
- 默认不信任 `X-User-Id`，身份只从 JWT 解析；
- 开启 `seckill.auth.trust-gateway-headers` 后，只有同时匹配 `X-Gateway-Token` 才采信网关身份头，JWT 作为直连/回滚兜底；
- `/api/v1/admin/**` 要求 `ADMIN`；
- 其余 `/api/**` 要求登录；
- **应用层不做限流**；后续拆微服务时统一在网关实现。

---

## 2. 用户与密码

V3 迁移新增 `app_user`：

```sql
CREATE TABLE app_user (
    id BIGINT UNSIGNED NOT NULL,
    username VARCHAR(64) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    role VARCHAR(16) NOT NULL,
    status TINYINT NOT NULL DEFAULT 1,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_username (username)
);
```

- 密码使用 BCrypt；
- V3 迁移只负责建表并历史性地写入过演示账号；V5 迁移会按“id + username + 原密码哈希”精确删除这两条种子数据，避免生产环境出现已知密码；
- `local` profile 启动时由 `LocalDemoUserInitializer` 按需创建演示账号（用户名已存在则不覆盖）：
  - `demo / demo123`，角色 `USER`
  - `admin / admin123`，角色 `ADMIN`
- 非 local 环境不会自动创建任何账号；生产管理员必须通过独立运维流程创建，并通过 `JWT_SECRET` 注入密钥。

---

## 3. 登录与 token

```http
POST /api/v1/auth/login
Content-Type: application/json

{"username":"demo","password":"demo123"}
```

响应：

```json
{
  "code": 0,
  "data": {
    "token": "<jwt>",
    "tokenType": "Bearer",
    "expiresIn": 3600,
    "userId": 1,
    "username": "demo",
    "role": "USER"
  }
}
```

后续请求：

```http
Authorization: Bearer <jwt>
```

当前用户：

```http
GET /api/v1/auth/me
```

---

## 4. 授权规则

`SecurityConfig`：

```text
/api/v1/auth/login        permitAll
/actuator/health(/**)     permitAll（仅健康检查，详情受 show-details 控制）
/actuator/**              local: permitAll；非 local: hasRole("ADMIN")
/error                    permitAll
/api/v1/admin/**          hasRole("ADMIN")
/api/**                   authenticated
其他                       permitAll
```

- `seckill.auth.actuator-public=true` 只在 `application-local.yml` 开启，方便本地 Prometheus 抓取；
- 非 local 环境下 Prometheus 需要携带管理员权限，或把 Actuator 放到独立监控网络。

- 用户 token 访问管理端返回 HTTP 403；
- 无 token / 非法 token 返回 HTTP 401；
- 响应体仍是统一 `Result` 结构。

控制器通过 `@AuthenticationPrincipal AuthUser user` 获取当前用户，service 层继续按 `userId` 做归属校验。

---

## 4.1 网关透传身份

启用条件（两个都要满足）：

```bash
TRUST_GATEWAY_HEADERS=true
GATEWAY_INTERNAL_TOKEN=<至少 32 字节的共享随机值>
```

- gateway 校验 JWT 后注入 `X-User-Id`、`X-Username`、`X-Role`，并在配置
  `gateway.auth.internal-token` 时附加 `X-Gateway-Token`；
- gateway 会先剥离客户端传入的同名头，再写入自己的值；
- 单体仅在 `X-Gateway-Token` 与 `seckill.auth.gateway-token` 常量时间比较一致时采信身份头；
- 身份头校验项：userId 为正数、username 非空且不超过 64 字符、role 仅 `USER`/`ADMIN`；
- 身份头合法时优先于 JWT；不合法/未开启时回落到 Bearer JWT，便于回滚；
- `trust-gateway-headers=true` 但未配置 `gateway-token` 时服务启动失败，避免端口暴露后被伪造；
- 生产必须同时用网络策略保证单体端口不能被公网直连，内部 token 只是纵深防御。

---

## 5. 配置

```yaml
# application.yml（所有环境）
seckill:
  auth:
    jwt-secret: ${JWT_SECRET:}
    token-ttl-seconds: 3600
    trust-gateway-headers: ${TRUST_GATEWAY_HEADERS:false}
    gateway-token: ${GATEWAY_INTERNAL_TOKEN:}
    actuator-public: false

# application-local.yml（仅本机/联调）
seckill:
  auth:
    jwt-secret: dev-secret-change-me-please-32-bytes!!
    actuator-public: true
```

- 非 local 环境必须设置 `JWT_SECRET`；为空时 `JwtService` 启动失败；
- `jwt-secret` 至少 32 字节；
- `trust-gateway-headers` 默认 `false`；开启时必须注入 `GATEWAY_INTERNAL_TOKEN`，且与 gateway 同值；
- 本地脚本 `scripts/auth.mjs` 默认使用同一开发密钥；设置 `JWT_SECRET` 时服务与脚本必须一致；
- 限流后续在网关统一实现，当前单体不再提供应用层限流配置。

---

## 6. 测试

单元测试：

- `JwtServiceTest`：签发/解析、篡改 token、短密钥；
- `AuthServiceTest`：正确密码、错误密码、禁用用户；
- `JwtAuthenticationFilterTest`：身份头信任/内部 token 校验、伪造头拒绝、JWT 兜底、信任开关关闭；
- `LocalDemoUserInitializerTest`：缺失账号创建、已有账号不覆盖。

运行脚本：

```bash
node scripts/auth-test.mjs
```

覆盖：

- 用户/管理员登录；
- 无 token 401、非法 token 401；
- 用户 token 访问管理端 403；
- 管理员访问管理端通过。

---

## 7. 已知边界

1. 没有 refresh token、登出黑名单和密钥轮换；token 中的 role/status 在 TTL 内不会回查 DB；
2. V5 会删除 V3 中已知密码的种子账号；生产管理员需要通过独立流程创建，不能依赖迁移；
3. `JWT_SECRET` 仍是单密钥 HS256，未接非对称签名/KMS；非 local 未注入时启动失败；
4. `GATEWAY_INTERNAL_TOKEN` 也是单共享密钥，没有轮换/多版本机制；生产需配合网络隔离，并纳入密钥管理；
5. Actuator 非 local 默认仅 ADMIN 可访问；job/consumer 两个进程没有 Spring Security，仍需网络层隔离；
6. 本地脚本可用共享密钥直接签发测试 token，真实客户端必须走登录接口；
7. 应用层不做限流（含登录失败次数限制），后续在网关统一实现。

---

*文档结束*
