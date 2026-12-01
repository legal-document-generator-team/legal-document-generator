# T07-D01 集成报告与交接

日期 2026-12-01，负责人吕。T14 对应 SPEC/AC02、03、04、06、10。T16-D01 与 T07-D01 对应 SPEC-09 / AC09、S09 / S10、D01-N/E。 [冻结接口契约](../05-planning/integration-contracts/T14-T16-D01-interface-contract.md) · [ADR-003](../03-architecture/adr/ADR-003-t14-t16-d01-integration.md)

## 合并后复核与本轮交接

### 2026-12-01 马侧基础设施与唯一装配

- `bcd394b` 提交 V4 迁移（`TEMPLATE`、`TEMPLATE_VERSION`、`DOCUMENT_VERSION` 模板外键、`EXPORT_EVENT` 与前向审计扩展）、`JdbcTemplatePublicationStore`、`JdbcExportEventRecorder`，以及仅放行 D01 导出路由的过滤器分支。
- 本工作副本接入徐在 `origin/feature/t07-d01-export-versions@1b5fc6b` 的 `JdbcD01ExportVersions`、`JdbcDocumentStore.readExportVersion`、`JdbcReviewStore.readDecisionForVersion` 及其组件测试；`D01ExportVersions` 接口保留本分支冻结契约版本。
- 新增 `D01ExportConfiguration`：仅在 `legal.auth.enabled=true` 时装配唯一的 `D01ExportController.Backend`，并复用 `SessionConfiguration` 的共享 `Connections`。录入 / 审核角色映射由 `legal.auth.input-roles` 与 `legal.auth.reviewer-roles` 显式提供，缺省为空，不自动授予角色。
- 新增装配测试与 HTTPS 路由测试：启用认证后只有导出路由进入真实 Backend，其他业务路由仍返回 401；未启用时不装配 Backend。
- 验证：离线 `verify` 通过 273 项单元测试，零失败、零错误、零跳过。真实隔离 MySQL 8.4.13（`127.0.0.1:13306`，`sslMode=VERIFY_IDENTITY`）上 `BusinessDatabaseIT` 12 项、`PublicationAndExportIT` 4 项、`TemplateExportSchemaIT` 6 项全部通过，零失败、零错误、零跳过；`python scripts/check-java-reports.py` 通过，JaCoCo 覆盖 2116 / 2317 行。
- 未执行：跨设备 HTTPS 部署、鸿蒙设备保存 / 打开、服务重启后的持久化读回与非作者人工评审。
- LAN HTTPS 本机会话入口已实测，详见 [D01 LAN HTTPS 联调入口](../07-environment/d01-lan-https.md)；跨设备防火墙放行与设备证书信任仍未验证。

### 实际基线与状态

2026-12-01 从 `origin/main@531cf21ead79f03e641214baa63838ff93b94951` 建立 `feature/lu-t14-publication-integration`。PR #31 已合并，原始共享实现为 `41542412d4eba8c71fae5568963310b478777ff5`。相对第一父提交共 23 个文件，冻结契约已由 PR #29 合入。GitHub 上 PR #31 无已提交 Review 或评论，原共享提交的 Actions 为 skipped，合并提交未查到 PR Actions 运行。本轮是在新 worktree 对合并提交单独重建，由 Codex 执行，非作者人工独立评审仍待取得。 [PR #31](https://github.com/Cceased/legal-document-generator/pull/31) · [上一轮 Actions](https://github.com/Cceased/legal-document-generator/actions/runs/46640959012)

| 状态 | 范围 | 证据与门禁 |
|---|---|---|
| READY | 共享 Java 端口与组件交接 | `TemplatePublicationService`、`TemplatePublicationStore`、`JdbcTemplatePublicationService`、`D01ExportVersions`、`D01ExportController.Backend` 和 `ExportEventRecorder` 已合并，可供正式实现接入。 |
| IN_PROGRESS | T14 / T16-D01 正式集成准备 | 发布拒绝装配和边界组件测试已具备。本轮文档提供 T09.3 管理接口评审稿，正式启用仍按下列门禁。 |
| BLOCKED | T14 正式发布 | 未查到获批的发布资格映射和可信审批登记。D01 配置仍为开发候选，缺完整 Layout 和真实专业核验引用。 |
| IN_PROGRESS | T07-D01 与 T16-D01 正式下载 | 徐的精确版本适配器与马的 V4、存储、事件记录器和唯一 Backend 装配已在本工作副本到齐，组件与 HTTPS 路由测试通过。仍待获准隔离 MySQL 的真实事务 / 并发 / 回滚验证、实际 HTTPS 部署、D01 专业核验与设备验收；默认应用继续拒绝导出。 |
| PARTIAL | 真实环境与人工验收 | 隔离 MySQL 上的业务、发布、导出事件与 schema 并发 / 回滚 / 审计已由 22 项 IT 覆盖；LAN HTTPS 本机会话端点已实测。服务重启读回、跨设备防火墙 / 证书信任、鸿蒙真机保存与打开、非作者人工验收待执行。 |

### 发布权限及审批证据接入

现有 `JdbcSessionService.Principal` 提供经当前数据库会话验证的账户 UUID 和角色，可供未来获批映射使用。文书授权集合及 `RoleMapping` 中的录入／审核角色均不授予模板发布资格。目前无获批映射。需要接入内部历史读取时，可使用 `JdbcTemplatePublicationService.withoutApprovalPolicy(connections, sessions, store, clock)`。有效会话的发布请求返回 `ACTION_FORBIDDEN`，不查询审批或追加发布；无效会话维持 `UNAUTHENTICATED`。具备正式资格映射和可信审批登记后，由部署显式传入 `ApprovalPolicy`。本轮未注册生产策略或开放管理路由。

`ApprovalPolicy.mayPublish` 在 `JdbcSessionService.authenticate(Connection, token)` 后检查确切 `documentType` 与区分大小写的 `templateId` 范围。`findApproval` 通过同一事务按候选 UUID 读取可信登记。服务复核 UUID、类型、模板 ID、版本号及配置摘要。适配器须核验实际批准人、时间、不变配置引用和专业核验引用，并保证登记在事务内不可变或加锁。缺证据或错配返回 `ILLEGAL_STATE`，读取故障返回去敏 `INTERNAL_ERROR`。马的 `append` 要用该事务内的同一登记写发布及对应审计，审计记录仅存可追溯引用和摘要。DTO 对引用的非空校验不能证明来源真实，缺原件时继续拒绝发布。

### T09.3 管理接口评审稿

现行 API §3.4 给出发布方向，历史读取尚无管理 HTTP 契约。T09.3 当前可核查到审核管理原型，模板管理对接仍待马协调。以下为最小方案，待权限与字段评审。

| 接口提案 | 请求、授权和响应 |
|---|---|
| `POST /api/v1/admin/template-versions/{templateVersionId}/publications` | 路径使用 UUID。客户端不提交配置、批准人或审批记录。正式会话认证后按候选元数据验证明确的发布资格，再由服务端取得可信登记和对应的不可变候选配置，调用发布用例进行事务内复核。成功建议 `201`，返回版本 UUID、类型、模板 ID、版本号和发布时间。 |
| `GET /api/v1/admin/templates/{templateId}/versions?documentType=D01` | 正式会话及独立、明确的模板历史读取范围，按区分大小写的模板 ID 和类型精确查询。建议 `200` 返回按版本号升序的发布摘要列表，合法授权范围内无记录返回空列表。 |

沿用现有 HTTPS Bearer 认证和 JSON 信封，服务端生成请求 ID 并在 `X-Request-Id`、信封及去敏审计关联。无效请求 `400 INVALID_REQUEST`，会话无效 `401 UNAUTHENTICATED` 并返回 Bearer 挑战，范围未授权 `403 ACTION_FORBIDDEN`，获权范围内候选不存在 `404 NOT_FOUND`，已发布或审批缺失／错配 `409 ILLEGAL_STATE`，存储故障 `500 INTERNAL_ERROR`。返回摘要不包含凭据、审批原件、堆栈或业务正文。管理历史保持可信内部查询，待马与吕确认外部授权和响应后再接页面。 [API 契约 §3.4](../03-architecture/api-contract.md#34-管理与审计)

### 成员接入清单

| 成员 | 已可核对的成果 | 待提供及核对点 |
|---|---|---|
| 徐 | PR #26 的文书版本、确认快照及审核存储，`JdbcReviewStore.readDecision` 和 `GenerationHandoff` 边界；`1b5fc6b` 的 `JdbcD01ExportVersions` 已在本工作副本接入。 | 已提供同文书同版本精确查询、通过决定、实际 `templateVersionId` 及人工 / 生成送审各自固定的正文来源。剩余在获准隔离 MySQL 复核真实数据与错配拒绝。 |
| 马 | 正式会话及当前文书授权，PR #27 的 V1–V3 基线和现有类型化审计；`bcd394b` 交付 V4、`JdbcTemplatePublicationStore`、`JdbcExportEventRecorder` 与过滤器分支；`D01ExportConfiguration` 完成唯一装配。 | 剩余用获准隔离 MySQL 证明并发、回滚、重启读回，完成实际 HTTPS 部署，并在 D01 专业核验后执行设备验收。 |
| 陶 | PR #28 的待核验 D01 候选及 PR #30 的下载长度检查、系统保存入口。仓库候选已有 `title`、`parties`、`claims`、`facts`、`evidence`、`signature` 六个 sections。 | 提交六键对应的完整 Layout、不可变候选引用及取得后的真实专业核验证据；正式接线后提供设备经 HTTPS 下载、保存和打开证据。 |
| 陈 | 可核对模拟模型适配以及徐的生成审核交接入口。 | 提供 D01 字段与栏目规则、生成结果同待审版本与任务的持久关联及无损栏目映射，以 `D01ExportVersions.Content.sections` 的精确键集合验收。 |

### 本轮验证证据

| 执行对象 | 命令与结果 |
|---|---|
| 合并提交 `531cf21` | `mvn -o -B -ntp -Pcoverage -f server/pom.xml clean verify` 通过 245 项，零失败、零错误、零跳过。`python scripts/check-java-reports.py` 通过，JaCoCo 覆盖 1,729 / 1,905 行。 |
| 本轮分支 | 相同干净构建与报告校验通过 248 项，零失败、零错误、零跳过，JaCoCo 覆盖 1,733 / 1,910 行。确认历史配置兼容、范围隔离、审批错配与读取故障拒绝、发布冲突及回滚。通过精确段落比较验证历史模板、栏目顺序、中文及 XML 特殊字符和已审空栏目，验证缺版、缺栏、多栏及错 UUID 拒发。 |
| 本轮马侧装配 | `mvn -o -B -ntp --activate-profiles coverage -f server/pom.xml verify` 通过 273 项，零失败、零错误、零跳过；`python scripts/check-java-reports.py` 通过，JaCoCo 覆盖 2,116 / 2,317 行。 |
| 真实隔离 MySQL | MySQL 8.4.13 `127.0.0.1:13306`，`sslMode=VERIFY_IDENTITY`。`BusinessDatabaseIT` 12 项（`legal_document_verify_20261201`）、`PublicationAndExportIT` 4 项与 `TemplateExportSchemaIT` 6 项（`legal_infra_verify_20261201`）全部通过，零失败、零错误、零跳过。 |
| LAN HTTPS 本机会话 | `https://10.133.125.198:8443`，证书 SAN 匹配并由 `lan-d01.pem` 校验。登录 `/me`、注销、错误密码、无令牌、其他业务路由默认拒绝均符合预期；指定版导出因业务联调库缺 V4 表返回去敏 `500`，撤权后返回 `404`。详见 [入口文档](../07-environment/d01-lan-https.md)。 |
| 授权、审计与客户端 | 组件环境复核读取正文前与写出前判权、审计故障零 DOCX 字节及写后终态。测试使用 H2、虚构正文和事件端口替身。`node --disable-warning=ExperimentalWarning --test client-harmony/tests/export-download.test.mjs` 通过 14 项，覆盖下载长度与保存流程。 |

此前两次 Java 构建均为 Windows、Java 21.0.10、Maven 3.9.9 下的本机离线执行；2026-12-01 马侧装配在 Windows、Java 21.0.8、Maven 3.8.6 下离线执行，并已用 MySQL profile 在真实隔离实例运行 22 项 IT。未运行鸿蒙设备验收。仓库秘密扫描、差异检查及构建日志的选定测试异常／审批引用检查通过。

### 未决事项

Q-02 的发布资格映射、审批登记来源及专业核验分别待证。Q-18 的审计保留期限、备份及恢复责任仍待业务决定。D-26 / Q-19 的历史及在途撤权原评审结论待补录。ADR-003 已确定写出前复判、首轮流开始后不主动中断、审计状态不确定时保留最后可证实状态且不自动清理的技术边界。 [待决事项](../00-project/decisions-pending.md)

## 上一轮基线与现状

从 `origin/main@4329fc1fe8eecf90773524625f46e97e176eef95` 建立独立集成分支 `feature/lu-d01-shared-integration`。其中包含已合并的 PR #23、#25、#26、#27、#28。冻结契约从 `a5c9486119c1965c2dc2218f94226745f669475e` 按原文件导入。PR #27 提供 V1–V3 基线中的文书／审核和类型化审计基础，PR #28 提供仍待专业核验的 D01 配置和客户端下载保存代码。

| 范围 | 状态 | 证据或后续依赖 |
|---|---|---|
| T14 Layout、发布事务用例与历史查询 | 共享实现完成 | 历史无 Layout 配置仍可加载。发布要求正式会话、显式发布资格、候选 UUID 和配置摘要匹配的审批。马实现模板发布与审计的原子持久化。 |
| T16-D01 指定版本导出 | 共享实现完成 | 参考控制器及 JDBC 组合检查精确正文与模板 UUID，复用现有授权和 DOCX 渲染。默认应用继续拒绝导出路由。 |
| T07-D01 正式集成 | **BLOCKED** | 需要徐的 `JdbcD01ExportVersions`、马的 `JdbcTemplatePublicationStore` 和 `JdbcExportEventRecorder`、正式过滤器和唯一 Backend 装配、相应 Flyway 扩展，以及获准的隔离 MySQL 验证。 |
| D01 正式模板发布 | **BLOCKED** | 缺部署批准的资格映射、可信审批来源和陶提供的该版本专业核验记录。 |
| 真库持久化与设备验收 | **NOT_RUN** | 正式 MySQL 链路、并发 / 回滚 / 服务重启读回、鸿蒙 HTTPS 下载与真机保存 / 打开、归档所需的独立验收均未执行。王的工作暂缓。陶可推进自己的设备开发和测试。 |

## 马、徐接入示例

从 `origin/feature/lu-d01-shared-integration` 获取共同基线。下例变量分别由负责模块提供，`bearerToken` 来自可信认证入口，`requestId` 由服务端生成。

```java
var templates = new JdbcTemplatePublicationService(
        connections, sessions, publicationStore, approvalPolicy, Clock.systemUTC());
var approvalDigest = JdbcTemplatePublicationService.configurationDigest(approvedConfiguration);
var publication = templates.publish(bearerToken,
        new TemplatePublicationService.PublishRequest(candidateVersionId, approvedConfiguration), requestId);
var exactVersion = templates.find(publication.templateVersionId());
var history = templates.listHistory("D01", approvedConfiguration.templateId());

var backend = new D01ExportController.Backend(
        connections, documentAuthorization, exportVersions, publicationStore, exportEvents);
```

- 马实现 `TemplatePublicationStore` 时使用调用方连接。`append` 在同一事务写发布版及审计，通过发布 UUID 取得与 `ApprovalPolicy` 同一份、不可变或事务内锁定的可信批准登记。批准登记保存不可变配置引用及专业核验引用。审计保存可追踪引用和经校验的配置摘要。摘要取已解析配置的紧凑 UTF-8 JSON，按 Java 字符串顺序排序所有对象属性及 headings 键，保留字段与栏目数组顺序，再做 SHA-256。该摘要覆盖配置语义，受审原件通过不可变引用追溯。
- 马的 `ExportEventRecorder` 在独立短事务内提交事件快照与追加审计，校验同一请求的唯一尝试、合法状态边和完整快照 CAS。正式 HTTPS 入口复用现有过滤器。匹配后使用 `D01ExportController.requestId(request)` 与控制器共享服务端 UUID，通过 `REQUEST_ID_HEADER` 回传；按契约在启用时检查唯一且完整的 Backend。
- 徐的 `readTarget` 返回无正文的 `new D01ExportVersions.Target(exportTarget, versionNo, templateVersionId)`，`exportTarget` 的决定版本 ID 取真实同版通过关系。首次判权后，`readApprovedContent` 在传入连接返回同版正文与模板 UUID，缺正文或错关联分别抛 `BODY_NOT_FOUND` 或 `VERSION_MISMATCH`。人工快照和生成结果须有当时提交给审核所见版本的持久证据，栏目缺乏无损映射时拒绝导出。

## 验证与恢复边界

Windows、Java 21.0.10、Maven 3.9.9。基线离线 `test` 通过 220 项。本分支执行 `mvn -o -B -ntp -Pcoverage -f server/pom.xml clean verify`，245 项通过，零失败、零错误、零跳过。`python scripts/check-java-reports.py` 核对报告通过，JaCoCo 覆盖 1,729 / 1,905 行。3 项 HTTPS 组件测试包含在 245 项内。

离线构建涵盖现有回归、新增 Layout 校验、审批绑定、模板追加失败后的事务回滚、独立 HTTPS 组件和导出事件状态切换。HTTPS 正向测试使用真实容器 TLS、现有会话和授权逻辑、进程内 H2、固定正文与模板接口及测试事件记录器。默认应用另测真实过滤器下路由拒绝。正式 MySQL 验收须完成冻结契约 H01–H05、P01–P04，并记录实际 Flyway 版本、连接与时间证据、命令及执行结果。

写出前审计故障按 ADR-003 返回去敏 500，零 DOCX 字节。写出后终态记录无法确认时，保留已提交响应和最后可证实状态，按 `requestId` 与 `eventId` 查验。首轮不自动重发、补写或清理。从首次业务判权至写出各阶段以服务端证据为准。设备保存及可打开性由后续真机验收记录。

- 审计保留期限 **未决**（Q-18），待补录期限与保留规则。
- 审计恢复责任 **未决**（Q-18），待确定可执行核查的人员、备份与责任交接。
- 历史和在途撤权的原评审处置结论 **未决**（D-26 / Q-19），待补录。首轮按 ADR-003 在打开文件流前复判，流开始后不主动中断。

[项目待决事项](../00-project/decisions-pending.md) · [任务清单](../05-planning/tasks.md)
