# D01 LAN HTTPS 联调入口

日期 2026-12-01，负责人马。范围：T07-D01 服务装配、认证入口、数据库与审计。本入口只用于虚构 / 脱敏数据的联调，不代表正式验收、真机或法律核验已通过。

## 1. 基线与外部状态

- 本地基线 `272328a`（`feature/ma-t14-t16-infrastructure`），包含已合入的 V4、模板发布存储、导出事件记录器、`JdbcD01ExportVersions` 与唯一 `D01ExportController.Backend` 装配。
- 本轮 `git fetch origin` 被网络中断，未能核对任务书所述远端 `main@36686d2` / PR #33；以本地已合入状态为准，待网络恢复后复核。
- 联调数据库为隔离实例 `127.0.0.1:13306`，MySQL 8.4.13，TLS `sslMode=VERIFY_IDENTITY`，`require_secure_transport=ON`。

## 2. 入口地址与证书

| 项目 | 实际值 |
|---|---|
| HTTPS 地址 | `https://10.133.125.198:8443`，备用网卡 `https://192.168.31.224:8443` |
| 服务监听 | 仅绑定 `10.133.125.198:8443`（`LEGAL_LAN_ADDRESS` / `LEGAL_LAN_PORT`） |
| 服务端证书 | `G:/mysql/legal-document-8.4.13-instance/tls/lan-d01.p12`（PKCS12，30 天自签名） |
| 客户端信任链 | `G:/mysql/legal-document-8.4.13-instance/tls/lan-d01.pem` |
| 证书 SAN | `ip:10.133.125.198`、`ip:192.168.31.224`、`dns:localhost` |

证书和私钥在仓库外，已被 `.gitignore` 的 `*.p12` / `*.pem` 规则覆盖，不提交。当前是自签名证书，仅用于局域网联调；陶的设备需显式信任 `lan-d01.pem`。Windows 防火墙的 8443 入站规则**未修改**，跨设备可达性需在获得防火墙变更授权后验证；目前只验证了本机经 LAN 地址的 HTTPS 访问，不等同于陶的设备已连通。

## 3. 已开放端点

`FailClosedAuthenticationFilter` 只在 `legal.auth.enabled=true` 且请求为 HTTPS 时放行以下路由；其他业务路由继续返回 `401 UNAUTHENTICATED`。

| 方法 | 路径 | 当前状态 |
|---|---|---|
| `POST` | `/api/v1/sessions` | 可登录；返回 `accessToken`、`tokenType`、`expiresAt=null` |
| `GET` | `/api/v1/me` | 可校验当前会话，返回 `userId`、`roles` |
| `DELETE` | `/api/v1/sessions/current` | 可注销，`204` |
| `POST` | `/api/v1/documents/{documentId}/versions/{versionId}/exports` | 路由已开放；Business schema 缺 V4 表，当前返回去敏 `500 INTERNAL_ERROR` |
| 其他 | `/api/v1/**` | 默认拒绝；`401 UNAUTHENTICATED` |

未开放的创建、草稿保存、确认、生成任务、审核与修订路由目前没有对应 HTTP 控制器，仍由过滤器拒绝；不把这些路由称为已接通。

## 4. 启动方式

构建产物：`server/target/legal-document-generator-0.0.1-SNAPSHOT.jar`。在仓库根目录设置以下环境变量后运行启动脚本；密码、令牌和私钥不写入仓库或日志。

```powershell
$env:LEGAL_DB_URL = 'jdbc:mysql://127.0.0.1:13306/legal_document_verify_20261201?sslMode=VERIFY_IDENTITY&serverTimezone=UTC'
$env:LEGAL_DB_USER = 'legal_document_test'
$env:LEGAL_DB_PASSWORD = '<隔离库测试账号密码，私密配置>'
$env:LEGAL_TLS_KEYSTORE = 'G:/mysql/legal-document-8.4.13-instance/tls/lan-d01.p12'
$env:LEGAL_TLS_KEYSTORE_PASSWORD = '<读取 G:/mysql/legal-document-8.4.13-instance/tls/lan-d01.password>'
$env:LEGAL_TLS_TRUSTSTORE = 'G:/mysql/legal-document-8.4.13-instance/tls/maven-trust.p12'
$env:LEGAL_TLS_TRUSTSTORE_PASSWORD = 'changeit'
$env:LEGAL_LAN_ADDRESS = '10.133.125.198'
$env:LEGAL_LAN_PORT = '8443'
pwsh -NoProfile -File scripts/run-lan-d01.ps1
```

`server/src/main/resources/application-lan.properties` 只包含非秘密的 LAN 开关和环境变量占位；`legal.auth.enabled=true` 在该 profile 中启用。`SessionConfiguration` 仍会校验数据库 URL 必须是带 `sslMode=VERIFY_IDENTITY` 的 MySQL TLS 地址。

## 5. 测试账户配置方式

当前可直接用于登录的账号来自 `BusinessDatabaseIT` 的虚构夹具，例如：

- `loginName`：`fixture-actor-ec1c1cc5-5945-4534-b098-f9a087d24a58`
- 密码：`synthetic-business-database-fixture`（代码中的虚构测试常量，不是真实用户凭据）
- 该账号在 `legal_document_verify_20261201` 中拥有 `fixture-actor-...` 的虚构角色与文档授权。

新增专用演示账号时，由数据库负责人在隔离库执行：

1. 用项目 `PasswordHash.create(char[])` 生成 `pbkdf2-sha256$...` 哈希；
2. 在 `USER_ACCOUNT` 插入 `id`、`login_name`、`password_hash`、`status='ENABLED'`；
3. 在 `USER_ROLE` 关联符合部署核定范围的 `ROLE`；
4. 若需要创建 / 审核动作，把对应角色代码配置到 `legal.auth.input-roles` / `legal.auth.reviewer-roles`。

当前角色的精确映射未在部署中批准，因而不自动授予创建或审核资格；登录、`/me` 和已存在文书的 `DOCUMENT_GRANT` 导出检查不依赖这两个角色集合。

## 6. 请求 ID 与错误

- 登录、`/me` 的 JSON 响应包含服务端生成的 `requestId`。
- 导出成功或失败响应带 `X-Request-Id`，JSON 信封同样包含 `requestId`。
- 错误统一为按序去敏的 `{"requestId","error":{"code","message","details"}}`；401 附 `WWW-Authenticate: Bearer`。

## 7. 2026-12-01 实测记录

验证方式：本机经 `https://10.133.125.198:8443`，使用 `curl --cacert G:/.../lan-d01.pem` 校验服务端证书；真实隔离 MySQL；全部为虚构数据。

| 场景 | 实际结果 | 请求 ID 示例 |
|---|---|---|
| 正确账号登录 | `200`，返回 43 字符 `accessToken` | `a55d09ec-18b2-4d68-8a3d-29527a13f01d` |
| 当前会话 `/me` | `200`，返回 `userId` / `roles` | `0a93d2b5-23c2-43a7-b5f6-d9bb4a3e410c` |
| 错误密码 | `401 UNAUTHENTICATED` | — |
| 无令牌 `/me` | `401 UNAUTHENTICATED` | — |
| 其他业务路由 | `401 UNAUTHENTICATED` | — |
| 注销 | `204` | — |
| 注销后再次 `/me` | `401 UNAUTHENTICATED` | — |
| 未知文书/版本导出 | `404 NOT_FOUND`，无文件字节 | — |
| 有 `EXPORT` 且 `APPROVED` 的指定版本导出 | `500 INTERNAL_ERROR` | `1c073a0a-ff96-41c7-b8d7-b4e5f2a9ac10` |
| 撤销该文书的 `VIEW` / `EXPORT` 后导出 | `404 NOT_FOUND`，无文件字节 | `7adc77bc-0a67-4277-a85f-bf3daef31037` |
| 恢复授权后数据库状态 | `EDIT`/`EXPORT`/`GENERATE`/`VIEW` 均恢复为 `active=1` | — |

导出 `500` 的已确认原因：`legal_document_verify_20261201` 中 `TEMPLATE`、`TEMPLATE_VERSION`、`EXPORT_EVENT` 表数量为 **0**（V4 未应用到该业务联调库）。`JdbcD01ExportVersions.readTarget` 在授权后读取模板发布记录时遇到缺表，按去敏 `500` 返回，未写出 DOCX 字节。撤权场景在模板读取之前返回 `404`，符合不泄露存在性与不返回正文的要求；但“有查看权、无导出权”的 `403` 分支因缺表未能单独验证。

## 8. 缺失组件与责任人

| 缺口 | 影响 | 需要谁提供 |
|---|---|---|
| 业务联调库未应用 V4（`TEMPLATE` / `TEMPLATE_VERSION` / `EXPORT_EVENT`） | 导出成功路径返回 `500`；审计回滚无法在业务库验证 | 吕确认迁移范围，马执行并留证；需评估 V4 外键与现有 fixture 的冲突，优先在空联调 schema 或已迁移的 infra schema 上准备 |
| D01 已发布模板及 `sections` 配置（T14 / T31-D01） | 导出成功路径需要 `TEMPLATE_VERSION` 与栏目键完全匹配 | 吕 / 陶 |
| 同版审核决定、快照与正文来源（T06-D01 / T12-D01） | 成功路径需要 `APPROVED` 版本 + 同版通过决定 + 不可变正文 | 徐，陈确认生成任务数据依赖 |
| 可登录演示账号与角色映射 | 当前只有测试夹具账号；创建 / 审核动作无获批角色映射 | 马 / 吕 |
| 8443 防火墙入站与设备信任 | 陶的设备跨设备可达性未验证 | 马 / 陶，需防火墙变更授权 |

## 9. 复跑命令

```bash
# 1. 启动（环境变量见第 4 节）
pwsh -NoProfile -File scripts/run-lan-d01.ps1

# 2. 登录（虚构账号）
curl --cacert G:/mysql/legal-document-8.4.13-instance/tls/lan-d01.pem \
  -H 'Content-Type: application/json' \
  -d '{"loginName":"fixture-actor-ec1c1cc5-5945-4534-b098-f9a087d24a58","password":"synthetic-business-database-fixture"}' \
  https://10.133.125.198:8443/api/v1/sessions

# 3. 当前会话
curl --cacert G:/mysql/legal-document-8.4.13-instance/tls/lan-d01.pem \
  -H "Authorization: Bearer <accessToken>" https://10.133.125.198:8443/api/v1/me
```

本轮临时验证脚本位于工作区 `.scratch/`，不提交；服务进程和证书均在本机隔离目录，未修改仓库外的系统配置。
