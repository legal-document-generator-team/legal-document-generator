# T14 / T16-D01 统一接口契约

| 项目 | 内容 |
|---|---|
| 版本与状态 | **v1.0 - Frozen** |
| 冻结日期 | 2026-12-01 |
| 契约与集成负责人 | 吕 |
| 实施负责人 | 徐（正文与审核读取），马（HTTPS、认证接入和 MySQL） |
| 适用范围 | T14 共用模板发布与历史，T16-D01 指定已通过版本的 DOCX 下载，及对应的 T07-D01、T10、T18/T20 验证 |

## 1. 范围与依据

本文冻结团队的 Java 边界、数据约束和 D01 下载行为。T14 对应 SPEC/AC02、03、04、06、10 的模板支撑，T16-D01 对应 SPEC-09 / AC09、S09/S10、D01-N/E、T04 P0-5 和 D-22 的当前权限边界。需求、审核决定和管理动作沿用项目已批准规则。第 11 节保留缺少证据或决定的事项，其影响仅限对应正式启用或验收。接口制定与变更由吕决策，徐、马据此实施。 [任务清单](../tasks.md) · [SRS](../../01-requirements/SRS.md) · [SPEC-09](../../../specs/001-authorized-export/spec.md) · [SPEC-10](../../02-specs/feature-specs/SPEC-10-administration.md) · [追踪矩阵](../../00-project/requirements-traceability.md) · [总体设计](../../03-architecture/high-level-design.md) · [API 契约](../../03-architecture/api-contract.md) · [数据设计](../../03-architecture/data-design.md)

### 1.1 实际代码依据（2026-12-01）

功能工作树为 `feature/lu-template-docx-integration`。`HEAD`、`origin/main` 和 `git ls-remote` 查得的远程 `main` 均为 `61b4515c97243e932572f9f00b3385e6a597b562`，远程未列出同名功能分支。设计同时核对了已有未提交工作；交付需随吕的功能分支后续进入团队共享基线。以下路径从仓库根目录计算。后文 Java 包前缀均为 `com.cceased.legaldocuments`。

| 核查项 | 已有成果与本契约处理 |
|---|---|
| PR [#11](https://github.com/Cceased/legal-document-generator/pull/11)（`8bbdc55`） | 合入 `template/TemplateCatalog`、`TemplateConfigLoader`、`TemplateConfiguration` 及测试。精确查找按类型、模板 ID、版本号。 |
| PR [#12](https://github.com/Cceased/legal-document-generator/pull/12)（`c5e0482`） | 合入 `export/DocxRenderer`、`SpecifiedVersionExport` 及测试。协调器在正文读取前及输出前判权。 |
| PR [#16](https://github.com/Cceased/legal-document-generator/pull/16)（`bf39be3`） | 相对第一父提交的代码增量为 `TemplateCatalog.withNewVersions` 和目录测试。追加拒绝重复键和同模板类型变更，历史版本仍可精确读取。 |
| 功能工作树已有未提交实现 | `TemplatePublications` 提供进程内发布登记、UUID 与组合键精确查找。`D01ExportController`、`JdbcD01ExportSource`、`D01ExportVersions`、`ExportEvent`、`ExportEventRecorder` 提供 HTTP、事务读取和阶段事件骨架，后两者的接口已在组件测试中使用。`D01ExportHttpTest` 的正向配置显式导入控制器，使用真实 JDBC 会话／授权逻辑、H2、受控版本和内存事件；默认应用的另一个用例仍期望 401。 |
| 认证、HTTP 与事务 | `auth/FailClosedAuthenticationFilter` 在正式应用中只放行三个已配置的 HTTPS 会话端点；`SessionConfiguration` 显式启用 JDBC 会话并要求校验 MySQL TLS 主机身份。现行工程使用 Spring Boot、Servlet Filter 和 JDBC；`server/pom.xml` 及服务端配置未见 Spring Security 依赖或 `SecurityFilterChain`。正式生产路径应接入现有过滤器。 |
| 文书与审核 | 已合入 `document/JdbcDocumentStore`、`DocumentVersion`、`TemplateBinding`、`review/JdbcReviewStore`、`JdbcReviewService` 和 `ReviewAudit`。现有版本整行读取包含正文，不能用于初检的元数据投影。审核决定保存到任务，任务绑定到版本；现有 `readDecision` 按任务读。缺少以指定文书／版本为入口、可证明来源的正式导出读适配器。 |
| 数据库 | `server/src/main/resources/db/migration` 仅有正式 `V1__auth_core.sql`。`mysql-document-fixture.sql` 及 `SyntheticDatabase` 提供测试用文书、授权、版本和审核结构。没有正式的模板、文书审核、导出事件迁移可供直接执行。复用数据设计已有逻辑实体和 JDBC/Flyway 流程。 |
| 鸿蒙 | `ApiClient.ets` 已支持 POST 和 `binary: true`；`HarmonyHttpTransport.ets` 支持 ArrayBuffer，返回状态、类型和文件名头，且拒绝重定向。下载页到设备文件保存及实际打开需要单独联测。历史样本打开记录见任务交接。 |

## 2. 职责和依赖

| 成员 | 契约职责 |
|---|---|
| 吕 | 维护 `template`、`export` 的用例和对外签名、版本比较、错误映射、DOCX、整装及兼容。向徐、马发放同一接口和测试夹具。 |
| 徐 | 实现 `D01ExportVersions` 的正式读适配器和 `document` / `review` 的精确投影。保证被审正文、同版决定的持久来源及测试。 |
| 马 | 负责现有过滤器、会话和动作授权装配，模板和事件 JDBC 实现、正式 Flyway 迁移、事务、约束及集成测试。 |
| 陈、陶、王 | 陈按原任务交付规则边界及下载页面。陶按 T31-D01 交付核验后的配置，按 T10 协调鸿蒙联调。王独立复核 S09/S10、正式 HTTPS、下载保存及文件证据。 |

```mermaid
flowchart LR
    App["鸿蒙下载页"] --> Route["FailClosedAuthenticationFilter / D01ExportController"]
    Route --> Use["SpecifiedVersionExport"]
    Use --> Source["JdbcD01ExportSource"]
    Source --> Access["JdbcDocumentAuthorization / JdbcSessionService"]
    Source --> Version["D01ExportVersions"]
    Version --> Docs["JdbcDocumentStore / JdbcReviewStore"]
    Source --> Read["T14 发布存储的 UUID 读取"]
    Use --> Render["DocxRenderer"]
    Use --> Event["ExportEventRecorder"]
    Admin["T14 管理用例 / TemplateBinding 的接入点"] --> Read
    Read --> DB[("MySQL")]
    Event --> DB
    Access --> DB
    Docs --> DB
```

引导装配统一由吕集成，马提供认证和 JDBC 实现。T14 不依赖导出模块，文书／审核存储不调用渲染或 HTTP。徐的适配器实现导出端口并复用自己的 store，导出不读取徐的表结构或绕到公开正文接口。`TemplateBinding` 供新建／编辑使用，适用性与发布读取各自判定。导出只按历史绑定取版式。保留两次业务判权，过滤器的 TLS／路径校验和数据来源一致性检查各有独立职责。

## 3. T14 发布与历史契约

以下 Java 声明分别位于 `template/TemplatePublicationService.java`、`template/TemplatePublicationStore.java`。`Publication` 复用功能工作树中的 `TemplatePublications.Publication`。内存实现可作为测试配套；正式依赖 JDBC 端口。类名与方法为实施依据。

```java
package com.cceased.legaldocuments.template;

import com.cceased.legaldocuments.template.TemplatePublications.Publication;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TemplatePublicationService {
    record PublishRequest(UUID templateVersionId, TemplateConfiguration configuration) {}

    Publication publish(String bearerToken, PublishRequest request);
    Optional<Publication> find(UUID templateVersionId);
    Optional<Publication> find(String documentType, String templateId, int versionNo);
    List<Publication> listHistory(String documentType, String templateId);
}
```

```java
package com.cceased.legaldocuments.template;

import com.cceased.legaldocuments.template.TemplatePublications.Publication;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TemplatePublicationStore {
    void append(Connection connection, Publication publication, UUID requestId)
            throws SQLException, PublicationConflictException;
    Optional<Publication> find(Connection connection, UUID templateVersionId) throws SQLException;
    Optional<Publication> find(Connection connection, String documentType, String templateId, int versionNo)
            throws SQLException;
    List<Publication> listHistory(Connection connection, String documentType, String templateId)
            throws SQLException;

    final class PublicationConflictException extends Exception {
        public PublicationConflictException() {
            super("Template publication conflicts with an existing record");
        }
    }
}
```

| DTO / 字段 | 类型与约束 |
|---|---|
| `PublishRequest.templateVersionId` | 必填 UUID。可信候选版本的预分配标识，或由管理用例的可信入口预分配；对应唯一发布版。 |
| `PublishRequest.configuration` | 必填 `TemplateConfiguration`。管理用例需确认审批／核验证据与 UUID 及本次确切配置匹配。 |
| `Publication` | `templateVersionId: UUID`（发布记录及文书引用共用标识）、`configuration: TemplateConfiguration`、`publishedBy: UUID`、`publishedAt: Instant`，均必填。发布者来自正式会话，时间由服务端 UTC 时钟生成并规范至微秒；两项均由服务端写入。 |
| `TemplateConfiguration` | `templateId: String`、`documentType: String`、`versionNo: int`、`source/applicability: String`、`fields: List<Field>`、`sections: List<String>` 均必填。正式发布在本项目说明中涉及 D01、D09、D10、正整数版本、非空栏目和完整 `layout`；通用加载 API 仍可加载历史无版式输入。 |
| `Field` / `Layout` | `Field(key: String, required: boolean)`；`Layout(title: String, headings: Map<String,String>)`。对象与元素、键和值均非空。字段键和栏目键分别唯一。`headings` 必须覆盖且仅覆盖 `sections`；`sections` 的顺序决定输出。校验与无效文本处理沿用加载器和配置 DTO。 |

模板 ID 采用精确、区分大小写的标识，发布时 UTF-8 至多 255 字节，沿用加载器的去边界空白和控制字符检查规则，不做隐式改写。`find` 的 UUID 或组合键均精确匹配，包含发布元数据；合法键未命中返回 `Optional.empty()`。`listHistory` 按该模板的 `versionNo` 升序，空集合代表无历史。它们是可信内部 API，外部读取须经适用的管理或业务用例判权。参数无效为 `INVALID_REQUEST`；只读数据库故障向上游返回内部故障。现有 `TemplateCatalog.find` 的配置查找语义保持可用。

### 3.1 MySQL 模板发布

| 逻辑实体 | 持久化字段与约束 |
|---|---|
| `TEMPLATE` | `id VARBINARY(255)` 主键，取 `templateId` 的 UTF-8 字节；`document_type CHAR(3)` 存储已发布模板声明的类型。模板类型首次注册后固定，允许同类型存在不同模板 ID。 |
| `TEMPLATE_VERSION` | `id CHAR(36)` 主键，使用规范小写 UUID，并与正式 FK 字符集、排序规则对齐；`template_id` 必填引用 `TEMPLATE.id`；`version_no INT` 必填且为正；`status` 对本接口为 `PUBLISHED`；`source TEXT`、`applicability TEXT`、`fields_json JSON`、`sections_json JSON`、`layout_json JSON` 均非空，数组保留顺序并完整还原配置；`published_by` 必填引用 `USER_ACCOUNT.id`，`published_at` 必填 UTC 微秒。唯一键 `(template_id, version_no)`，同时支持历史排序。 |
| 文书绑定与审计 | `DOCUMENT_VERSION.template_version_id` 引用 `TEMPLATE_VERSION.id`，应用层建立绑定前检查已发布且适用。模板／版本／账户 FK 采用限制删除。`AUDIT_EVENT` 在同一发布事务追加发布动作，至少关联发布 UUID、操作者、请求 ID、时间和结果。 |

`publish` 由吕的管理用例创建事务。用例验证会话、适用管理权限与批准证据，取入口的服务端请求 ID（无入口 ID 时生成 UUID），将发布 DTO 与请求 ID 传给 `append`。权限与批准来源未落实时，真实发布保持关闭。`append` 用同一连接锁定或按唯一键安全建立 `TEMPLATE`、核对原类型、插入发布版并追加审计；调用方提交后才返回发布结果。用例使用 `DocumentCommandException` 映射权限和内部失败，调用方可按 `code()` 处理。UUID 重复、自然键重复（即使配置完全相同）或类型冲突返回 `PublicationConflictException`，经服务映射为 `ILLEGAL_STATE`。仅把可识别的冲突归为冲突，其他约束错误、锁超时或连接故障按 DB 错误处理。并发同版由数据库唯一约束裁决，最多一个成功。并发新版本对同一 `TEMPLATE` 按相同顺序取锁，保留两份成功提交的配置。失败回滚模板标识、版本及发布审计的本次写入。历史版表对普通应用写入入口只允许插入，成功发布后禁止 UPDATE/DELETE 和 upsert 覆盖。重启与多实例从同一数据库读取历史。若其他迁移中出现已有模板表或候选版行，先由吕决定兼容处理。

马使用现有 `database-migration` Flyway profile，版本号从实际合流时的迁移序列分配，先核对已有 DDL、文书 FK 和正式迁移依赖。数据设计已定义上述逻辑实体。测试夹具单独使用；正式迁移不将 H2 或试验库结构直接当作业务模型。每个应用事务的回滚与 MySQL DDL 部署失败的恢复分开验证。 [迁移说明](../../../server/src/main/resources/db/migration/README.md)

```mermaid
sequenceDiagram
    participant Caller as 可信管理入口
    participant Service as TemplatePublicationService
    participant Auth as 正式会话／发布批准
    participant Store as TemplatePublicationStore
    participant DB as MySQL
    Caller->>Service: publish(token, request)
    Service->>Service: 校验配置并开启事务
    Service->>Auth: 核对当前管理权限与同版批准证据
    alt 未获批准或权限不足
        Service-->>Caller: 去敏拒绝
    else 允许发布
        Service->>Store: append(connection, publication, requestId)
        Store->>DB: 锁定模板标识，核对类型并 INSERT 版本
        Store->>DB: 追加发布审计
        alt 版本冲突或写入失败
            Service->>DB: ROLLBACK
            Service-->>Caller: 冲突或内部故障
        else 全部成功
            Service->>DB: COMMIT
            Service-->>Caller: Publication
        end
    end
```

```mermaid
sequenceDiagram
    participant Caller as 已获权的内部用例
    participant Reader as T14 历史读取
    participant Store as TemplatePublicationStore
    participant DB as MySQL
    Caller->>Reader: UUID／类型+模板ID+版本号／历史列表
    Reader->>Store: 在本次读取连接查询发布记录
    Store->>DB: 按指定键精确匹配或按版本号升序
    DB-->>Store: 持久化的配置与发布元数据
    Store-->>Reader: Publication／Optional.empty／列表
    Reader-->>Caller: 指定历史结果
```

## 4. 徐的指定版正文与审核接口

版本唯一标识为 `DOCUMENT_VERSION.id`，每次同时约束 `document_id` 和 D01 类型；`versionNo` 仅用于显示和文件名。冻结两个现有方法的职责。让 `readTarget` 返回带权威版本号和模板 UUID 的 `Target`，保留内部 `DocumentAuthorizationPolicy.ExportTarget` 原类型。这个返回值调整涉及未提交控制器／Source 及测试夹具，由吕统筹。它使正文投影的错误绑定可在走到渲染前独立识别。

```java
package com.cceased.legaldocuments.export;

import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.ExportTarget;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;

public interface D01ExportVersions {
    Target readTarget(Connection connection, UUID documentId, UUID versionId) throws SQLException;

    Content readApprovedContent(Connection connection, UUID documentId, UUID versionId)
            throws SQLException, ApprovedContentException;

    record Target(ExportTarget authorization, int versionNo, UUID templateVersionId) {}

    record Content(UUID documentId, UUID versionId, int versionNo, UUID templateVersionId,
                   Map<String, String> sections) {
        public Content {
            sections = Map.copyOf(sections);
        }

        @Override
        public String toString() {
            return "D01ExportContent[redacted]";
        }
    }

    enum ContentFailure { BODY_NOT_FOUND, VERSION_MISMATCH }

    final class ApprovedContentException extends Exception {
        private final ContentFailure failure;

        public ApprovedContentException(ContentFailure failure) {
            super(failure.name());
            this.failure = failure;
        }

        public ContentFailure failure() {
            return failure;
        }
    }
}
```

在现有 store 上新增以下精确投影方法。`VersionDecision` 是 `JdbcReviewStore` 的嵌套 DTO；使用现有 `ReviewDecisionValue`，原业务审核事务及公开读取保持各自权限。`ExportVersion` 是 `JdbcDocumentStore` 的嵌套 DTO，投影仅含元数据。

```java
// document/JdbcDocumentStore.java
public record ExportVersion(UUID documentId, UUID versionId, int versionNo,
                            UUID templateVersionId, DocumentVersionStatus status) {}

public Optional<ExportVersion> readExportVersion(
        Connection connection, UUID documentId, UUID versionId) throws SQLException;

// review/JdbcReviewStore.java
public record VersionDecision(UUID documentId, UUID versionId, UUID reviewTaskId,
                              UUID decisionId, ReviewDecisionValue decision) {}

public Optional<VersionDecision> readDecisionForVersion(
        Connection connection, UUID documentId, UUID versionId) throws SQLException;
```

| 结果 | 字段与语义 |
|---|---|
| `ExportVersion` | 五个字段必填；UUID 来自真实行，版本号为正，状态沿用 `DocumentVersionStatus`。合法目标未命中返回空。 |
| `VersionDecision` | 四个 UUID 均来自 `DOCUMENT_VERSION → REVIEW_TASK → REVIEW_DECISION` 的真实关联。「通过」为 `APPROVED`，「退回」为 `REJECTED`；无同版决定返回空。查询按文书、指定版本及 D01 限定，任务须已决定。禁止用请求 ID 填充实际关联字段，禁止投影审核意见。 |
| `Target` | 返回 `null` 表示不存在、归属不符或目标不属 D01。非空时三项必填，版本号为正。`authorization.approved` 取自版本当前状态。其 `approvedDecisionVersionId` 仅在同版通过且归属一致时填真实版本 UUID，否则为 `null`。缺决定、未通过或关联错版按缺少同版通过处理。遇到无法可信读取的损坏（例如重复行）抛 `SQLException` 并去敏记录。 |
| `Content` | 五个字段必填。`sections` 是审核时固定的栏目键与文本的不可变映射，文本非 null，允许已审的空字符串。键集合必须和指定发布版的 `sections` 完全一致；排序由模板决定。正文必须出自该审批版本的持久事实。 |

业务读取在 `JdbcD01ExportSource` 提供的同一 JDBC 连接上执行，按现有锁顺序在账户／会话和文书后读取版本／任务。徐的适配器不接收 HTTP 令牌，不独立开连接、提交、回滚或关闭连接。两个事务各读一次无正文的 `Target`；初检通过后才在第一次事务读正文。使用 `(documentId, versionId)` 的精确谓词，不按版本序号、父版本、最新版本、最新决定、当前草稿或「最近一次生成」选数据。`JdbcD01ExportSource` 比较独立投影里的文书 ID、版本 ID、正版本号和 `templateVersionId`，之后按该 UUID 读取 D01 发布版。缺失固定正文抛 `BODY_NOT_FOUND`，文书／版本／模板、来源关联或栏目键不一致用 `VERSION_MISMATCH`，SQL 与连接错误保留 `SQLException`。文件写出前不重复读取正文，只重取身份、当前授权、精确目标和决定，并验证仍为同一操作者和版本绑定。

人工直送审使用审核时固定的同版确认快照，需证明和审查所见的一致；生成使用送审事务固定在该版本的已审结果，不能把生成输入快照当成结果。现有 `manual_body` 是字符串，现有代码与测试 DDL 尚不能证明两条路径均提供按配置栏目拆分的不可变结果。徐可立即用已固定的同版结构化夹具完成投影；正式来源／无损栏目映射无法证明时拒绝导出该版，提交第 11 节问题给吕。`DocumentContentDigest` 的确认输入摘要与本契约的 DOCX 字节摘要用途各自独立。

## 5. 正式 HTTPS 下载契约

| 项目 | 冻结约定 |
|---|---|
| 请求 | `POST /api/v1/documents/{documentId}/versions/{versionId}/exports`。两个必填路径 UUID 采用 8-4-4-4-12 十六进制格式，大小写均可；无业务请求体、查询参数及幂等键。 |
| 认证 | 必须为可信 HTTPS，恰好一个 `Authorization: Bearer <现有不透明会话令牌>`。不使用调用方自报的转发头判定 TLS，不将令牌或正文传到日志、事件、响应。 |
| 请求 ID | 导出入口为每次请求生成一个 UUID，写入请求属性供过滤器／控制器共享；所有导出响应回传 `X-Request-Id`，错误 JSON 的 `requestId`、去敏日志和获准尝试的事件复用同一值。客户端提供的 ID 不覆盖它。重置未提交响应后保持同一 ID。 |
| 成功 | `200`，二进制字节，`Content-Type: application/vnd.openxmlformats-officedocument.wordprocessingml.document`，`Content-Disposition: attachment; filename="D01-v<versionNo>.docx"`，`Content-Length` 与字节数一致，`Cache-Control: no-store`。文件名只取固定类型和权威正版本号。 |
| 失败 | 提交响应前返回状态与 UTF-8 JSON，结构为 `{"requestId":"<uuid>","error":{"code":"<code>","message":"<安全消息>","details":{}}}`，使用 `no-store`；401 带 `WWW-Authenticate: Bearer`。开始写出后发生故障，按已知结果记账；已提交的状态和文件体无法改写为 JSON。 |
| 重试 | 客户端只允许用户触发独立的新尝试，重新判权和记录，不自动重放或跟随重定向。 |

内部 MVC 入口继续使用 `D01ExportController.download(String documentId, String versionId, HttpServletRequest request, HttpServletResponse response) throws IOException`。吕将现有 `Backend` 的 `TemplatePublications` 依赖替换为 `TemplatePublicationStore`。保留 `Connections`、`JdbcDocumentAuthorization`、`D01ExportVersions`、`ExportEventRecorder`。马装配唯一且完整的后端实例，默认关闭导出，直到正式装配及适用门禁满足；缺失或多重依赖应在启用时失败，保留其他既有路径规则。仅为该 POST 路径片段添加同一过滤器内的精确 HTTPS 路由识别，并与 MVC 匹配规则一致。匹配测试须覆盖方法、路径规范性及转发边界。正常请求由第一次业务事务实时认证，过滤器筛掉传输、路由和令牌形状不合规的请求。对已识别下载路由、参数无效的请求，用正式会话认证后才返回 400。依赖尚未装配时维持默认拒绝。任何已接入入口出现临时不可用，按 `503 SERVICE_UNAVAILABLE` 的去敏响应处理。

两次事务均复用 `JdbcDocumentAuthorization.readCurrentExportAccess` 与 `DocumentAuthorizationPolicy.authorizeExport`，第二次在 `FILE_READY` 提交后、打开响应流前执行。依次判定：无有效会话 401；文书／版本不存在、归属错误或同时缺少 `VIEW` 和 `EXPORT`，返回同形 404；目标可见且无 `EXPORT` 返回 403；有 `EXPORT` 但缺该版通过，有 `VIEW` 时 409，其余同形 404。仅有 `EXPORT` 可按已知 ID 下载合格版本。文书管理权不隐含查看或导出权。复查同一账户、当前会话和授权、目标版本及同版决定，检查失败时零 DOCX 字节。渲染、写网和发送后结果记录不占用授权读取事务。流开始后撤权按 Q-19 的业务决定处理。

### 5.1 鸿蒙兼容与证据

沿现有 `ApiClient` 发送无正文 POST，设 `binary: true`。保留原 HTTPS 证书校验和重定向策略。按 HTTP 状态及 MIME 区分成功文件与 JSON，错误体若由传输层返回 ArrayBuffer 则先按 UTF-8 解码，再解析既有信封。只接受合法、完整 DOCX 响应，按服务端固定文件名规则校验附件名；处理截断、取消保存和写入异常，避免把 JSON 或不完整字节当作可用文件。现有传输已读取类型与文件名，若页面需成功请求 ID／长度供展示或检查，由陈、陶沿同一 TransportResponse 接入相应响应头。保存使用设备可用的原生文档保存流程，真机记录 HAP、OS/SDK、证书信任、二进制字节、文件名及 WPS／Word 兼容程序打开结果。以实际设备能力为准。 [华为 Network Kit](https://developer.huawei.com/consumer/cn/doc/harmonyOS-guides/http-request/) · [原生保存文件](https://developer.huawei.com/consumer/cn/doc/HarmonyOS-Guides/save-user-file/)

## 6. 导出事件与异常

### 6.1 已有 Java 端口及 DTO

`export/ExportEventRecorder.java` 和 `export/ExportEvent.java` 由吕维护签名，马提供 JDBC 实现。以下声明展示现有公共形状，保留工作树 record 内部的状态构造方法。

```java
package com.cceased.legaldocuments.export;

import java.io.IOException;

public interface ExportEventRecorder {
    void create(ExportEvent event) throws IOException;
    void update(ExportEvent expected, ExportEvent next) throws IOException;
}
```

```java
package com.cceased.legaldocuments.export;

import java.time.Instant;
import java.util.UUID;

public record ExportEvent(UUID id, UUID versionId, UUID actorId, UUID requestId,
                          Status status, String docxDigest, Instant requestedAt,
                          Instant writtenAt, Failure failure) {
    public enum Status { REQUESTED, GENERATION_FAILED, FILE_READY, WRITE_COMPLETED, WRITE_FAILED }
    public enum Failure { INPUT_UNAVAILABLE, RENDER_FAILED, WRITE_DENIED, WRITE_CHECK_FAILED, OUTPUT_FAILED }
}
```

| 字段 | 约束 |
|---|---|
| `id/versionId/actorId/requestId: UUID` | 全部非空，事件 ID 服务端生成。事件唯一身份为 `id`；D01 每请求至多一条尝试，另用 `request_id` 唯一键防止重复。版本与操作者使用真实 FK。初判拒绝或无可信版本时不创建 `EXPORT_EVENT`，按现有入口记录去敏拒绝。 |
| `status: Status`、`requestedAt: Instant` | 非空；请求时间来自服务端 UTC 时钟，各阶段另在追加审计记录真实发生时间。SQL 时间使用 UTC 微秒。 |
| `docxDigest: String?` | `REQUESTED`、`GENERATION_FAILED` 为空；从 `FILE_READY` 起必填，为实际将发送的 DOCX 字节的 64 位小写十六进制 SHA-256，此后固定。 |
| `writtenAt: Instant?` | 写出完成时必填。`OUTPUT_FAILED` 存已知失败发生时间；其余为空。表示服务端时间，不证明接收或保存。 |
| `failure: Failure?` | 仅失败状态必填。`GENERATION_FAILED` 取 `INPUT_UNAVAILABLE` 或 `RENDER_FAILED`。`WRITE_FAILED` 取 `WRITE_DENIED`、`WRITE_CHECK_FAILED` 或 `OUTPUT_FAILED`。 |

### 6.2 MySQL 与失败策略

| 逻辑实体 | 持久化字段与约束 |
|---|---|
| `EXPORT_EVENT` | `id CHAR(36)` PK，`version_id CHAR(36)` FK 至 `DOCUMENT_VERSION.id`，`actor_id CHAR(36)` FK 至 `USER_ACCOUNT.id`，`request_id CHAR(36)` UNIQUE，四项非空且遵循正式 UUID 物理定义。`status`、`requested_at` 非空；`docx_digest CHAR(64)`（ASCII 小写十六进制）、`written_at`、`failure` 可空且遵循上表。外键限制删除，按 `(version_id, requested_at)` 支持追踪。 |
| `AUDIT_EVENT` | 复用数据设计的追加审计实体。每次创建或合法推进在同一事务追加记录，独立事件 UUID、操作者、目标类型与 `exportId`、动作／状态、请求 ID、服务器 UTC 阶段发生时间、最小去敏元数据（版本 ID、失败类别、已有摘要）。按导出目标与时间追踪；只读须有独立审计权。 |

获准尝试由吕协调器调用 `create(REQUESTED)`，每阶段由马的 recorder 在独立短事务提交。`create` 只插入一次。`update` 核对 `expected` 与数据库当前快照完全一致（含同样的 UTC 微秒规范化），再以锁内比较或 CAS 原子推进。唯一允许的边为 `REQUESTED → GENERATION_FAILED`、`REQUESTED → FILE_READY`、`FILE_READY → WRITE_COMPLETED`、`FILE_READY → WRITE_FAILED`。不可改身份、请求时间和既有摘要；禁止跳步、终态改写、删除或覆盖。冲突、非法推进及 SQL 失败通过 `IOException` 返回，去敏原因区分争用与存储故障，回滚本轮快照和对应审计；应用入口仅允许白名单推进。无可证实结果时保留最后提交的事实，不从网络结果推定事件后续状态。普通应用账户不获得删除、审计表 UPDATE 或 DDL 权限。

以下故障建议沿用现有协调器的安全走向，可先按此做测试；生产故障恢复和审计承诺由吕确认（第 11 节）。

- 输入或渲染失败，已创建的尝试从 `REQUESTED` 进入 `GENERATION_FAILED`；无文件写出，返回去敏 500。若记录该失败也失败，保留最后提交的状态并用同一请求 ID 记录两个安全故障类别。
- 生成成功但 `REQUESTED` 或 `FILE_READY` 的保存失败、回滚或提交结果不明时，停止发送，返回去敏 500。复查拒绝即使记账失败也不得写出，当前联调基线沿用现有控制器的去敏 500，并记录审计故障。正式策略建议保留原去敏权限响应，另记录审计异常；是否切换由吕按第 11 节决定。
- 响应写出后事件落库失败，保留已提交响应和最后可确认的数据库状态，记录关联故障供核查。不得假记为成功、把未核实的状态补记为失败或自动重复发送。写出 I/O 故障尽力记 `WRITE_FAILED`，网络中的半成品由客户端作为下载失败处理。

### 6.3 异常、原因与响应匹配

Java 层用底表返回的缺失／状态表达预期分支，用特定异常区分非预期故障。HTTP 仅采用主 [API 契约 §3.3 和 §6](../../03-architecture/api-contract.md)，原内部分类仅用于追踪。入口和复查使用同一判权映射。

| 条件 | Java 层 | HTTP 对应 |
|---|---|---|
| 参数不合法 | `IllegalArgumentException` 或用例 `INVALID_REQUEST` | 400 `INVALID_REQUEST`（认证优先） |
| 未认证／停用／会话撤销 | 会话 `Rejected` 或策略 `UNAUTHENTICATED` | 401 `UNAUTHENTICATED` |
| 文书／指定版本缺失、路径版本归属不符、缺可见性 | 空目标／策略 `NOT_FOUND` | 404 `NOT_FOUND`，同形 |
| 版本可见但无导出权 | 策略 `ACTION_FORBIDDEN` | 403 `ACTION_FORBIDDEN` |
| 无同版通过、关联错版、审核未通过 | `Optional.empty`、`REJECTED` 或同版决议失配，统一无合格决定 | 有 `VIEW` 且 `EXPORT` 为 409 `ILLEGAL_STATE`；仅 `EXPORT` 为同形 404 |
| 判权通过但正文不存在／输入版本或模板绑定不匹配 | `ApprovedContentException(BODY_NOT_FOUND / VERSION_MISMATCH)`；已发布模板 UUID 查找缺失归入输入不可用 | 500 `INTERNAL_ERROR`，拒发文件 |
| 重复发布或类型冲突 | `PublicationConflictException`，管理用例映射 `DocumentCommandException.Code.ILLEGAL_STATE` | 本轮为内部发布契约；未来管理路由沿用 409 `ILLEGAL_STATE` |
| JDBC 读取／保存失败 | `SQLException`，Source 适配成保留内部原因的 `IOException`，发布用例映射 `INTERNAL_ERROR` | 500 `INTERNAL_ERROR` |
| 文件构造失败 | 渲染的 `IOException` 或 `IllegalArgumentException`，协调器分类 `RENDER_FAILED` | 500 `INTERNAL_ERROR` |
| 审计持久化或推进失败 | recorder `IOException`，发布审计 `SQLException`；记录去敏原因 | 写出前 500 `INTERNAL_ERROR`，复查拒绝例外的建议见 §6.2；已提交后沿既有响应 |
| 正式后端暂不可用 | 已接入路由的装配／运行可用性错误 | 503 `SERVICE_UNAVAILABLE`；默认关闭使用现行 401 |

```mermaid
sequenceDiagram
    participant H as 鸿蒙客户端
    participant F as HTTPS 过滤器／控制器
    participant E as SpecifiedVersionExport
    participant S as JDBC Source（授权／徐的版本读取）
    participant T as T14 版本存储
    participant A as ExportEventRecorder
    H->>F: POST 指定 documentId / versionId
    F->>E: 关联请求 ID，进入导出用例
    E->>S: 事务 1，读当前会话、动作权、目标及同版决定
    alt 初判拒绝
        S-->>E: 去敏策略决定
        E-->>F: 拒绝
        F-->>H: JSON，零 DOCX 字节
    else 初判获准
        E->>S: 同一事务，读不可变指定版正文
        S->>T: 以绑定 UUID 读已发布配置
        S-->>E: 对齐输入或失败原因，结束事务 1
        E->>A: create REQUESTED（提交）
        alt 正文不可用或渲染失败
            E->>A: update GENERATION_FAILED（提交）
            F-->>H: 500 JSON
        else 渲染成功
            E->>E: 计算 DOCX SHA-256
            E->>A: update FILE_READY（提交）
            E->>S: 事务 2，复查身份、当前授权和指定版决定
            alt 复查拒绝
                E->>A: update WRITE_FAILED
                F-->>H: 去敏拒绝，零 DOCX 字节
            else 复查允许
                S-->>E: 事务 2 已完成
                E->>F: 事务外写二进制
                F-->>H: DOCX 字节
                F-->>E: 服务端输出结果
                E->>A: update WRITE_COMPLETED 或 WRITE_FAILED
            end
        end
    end
```

上图按事件提交成功展示主时序。任一步提交失败按 §6.2 处理。复查异常可记录 `WRITE_CHECK_FAILED`；输出异常可记录 `OUTPUT_FAILED`。初次读取的 SQL 故障须先结束并回滚读取事务。若已取得可信的获准身份及对应版本，随后输入读取失败按 `INPUT_UNAVAILABLE` 记入独立事件事务。若身份或精确目标尚未确认，只记去敏运维日志。

## 7. 徐的实施任务书

**入口与交付。** 在 `server/src/main/java/com/cceased/legaldocuments` 下实现 `export/JdbcD01ExportVersions.java`，对 `document/JdbcDocumentStore.java` 和 `review/JdbcReviewStore.java` 增加 §4 投影。用例输入为调用方事务的 `Connection` 和两个 UUID，输出为 `Target`、`Content` 及约定的失败。使用 `REVIEW_TASK.version_id` 与 `REVIEW_DECISION.review_task_id` 的真实关联验证决定归属。

1. 先用现有 `SyntheticDatabase`、发布 UUID 和虚构栏目夹具，实现元数据查询和决定映射。覆盖 v1 通过／v2 待审或退回、查错文书、查错类型、错误关联、SQL 失败与元数据阶段零正文访问。
2. 实现固定结果读取，交付人工直送审和生成后的具体 JDBC 来源、同版依据、模板 UUID、无损栏目映射与调用方事务证明。先以固定结构完成 Mock 契约。没有来源证明的真实路径按 §4 拒绝，提交冲突的代码位置和解决建议给吕。
3. 将投影及失败路径加入 `document`、`review` 或 `export` 对应测试目录。供吕集成的交接为实现类、测试夹具和断言运行证据；逐项对照 X01–X04 和 E01–E04（§9）。

**验收。** 元数据和正文均使用同一精确版本键，正文只在授权后读取一次，v2 的任何状态都不改变已审 v1 的内容。通过自己的单元／契约检查即可交付适配器；正式 MySQL 阶段再与马一起提供真实数据证据。模板发布、渲染、路由、账户授权实现、导出事件和鸿蒙页面由其负责人实施。

## 8. 马的实施任务书

**入口与交付。** 在 `server/src/main/java/com/cceased/legaldocuments` 下实现 `template/JdbcTemplatePublicationStore.java`、`export/JdbcExportEventRecorder.java`，在 `auth/FailClosedAuthenticationFilter.java`、`auth/SessionConfiguration.java` 和正式装配配置接入 §5。以当前主分支迁移目录为依据分配 Flyway 版本，与既有认证 DDL、文书标识、审核及 T13 审计模型衔接。

1. 先用 `D01ExportVersions` 的固定替身、可追踪事件和虚构 D01 配置跑正式 Spring Boot 装配测试。启用前拒绝保留；启用后只允许契约定义的 HTTPS POST 进入，身份和动作权限使用正式服务。验证默认拒绝、真实会话、请求 ID、同形错误和写出前失效；不把移除全局过滤器的测试当成正式路由测试。
2. 同步完成模板追加、历史查询及发布审计的事务实现。验证 UUID 与组合键、类型固定、并发、回滚、重启和多实例读取。先用数据夹具开发 JDBC 实现；合入正式迁移前核对目标模式和权限，现有业务身份和历史按原模型衔接。
3. 同步完成导出事件创建、CAS 与追加审计，用失败注入覆盖记录、生成、写出前及写出后路径；确保无覆盖、无敏感数据、无未授权 MySQL 和事件重放。将隔离 MySQL 的执行命令、事务结果和 schema 版本交付吕。验收映射为 T01–T07、H01–H05、P01–P04（§9）。

**验收。** 正式过滤器、有效及失效会话、授权与撤权复查同场生效；模板与导出事件分别满足相应事务约束。先用受控版本完成独立 HTTP 和 JDBC 测试，再替换为徐的实现。文书内容的语义、同版审核关系的实现、模板审批、DOCX 渲染和客户端逻辑各归现有负责人。

### 8.1 并行执行顺序

1. 吕将冻结契约和同版夹具作为共同基线，负责 `Target` 和 `Backend` 装配过渡、错误映射及参考 Mock。徐、马可直接使用 §3、§4、§6 签名与现有替身开展各自实现。Mock 的 `Connection` 由各自测试注入，禁止启用生产替身。
2. 徐推进固定版本、审核投影。马并行推进路由和 JDBC。互依的读／写端用虚构 v1/v2、错误关联、重复发布、撤权和写入故障用例替代。陈、陶沿原任务交接规则、专业核验模板和下载客户端。
3. 吕整装徐的读适配器、马的正式路由和持久化，替换测试替身。在已获准的隔离 MySQL 上执行真实 Flyway 迁移和 T07-D01；用正式会话、动作权限和持久化业务数据重验 H/P。仅满足对应业务条件时启用真实发布。
4. 陶组织 T10 鸿蒙下载保存；王独立执行 S09/S10、DOCX 实际打开与设备验收，登记对应环境和缺陷，再由吕汇总证据。

## 9. 自动化测试与独立验收门禁

表内 `拟测试` 是实施标准。已有类和历史记录仅供定位。所有夹具用虚构数据。每项记录基线、环境、命令、用例、退出码和证据，分别标记 `PASS`、`FAIL`、`BLOCKED` 或 `NOT_RUN`。

### 9.1 单元与 Mock 契约测试

| 用例 | 类型／负责人 | 必须断言 |
|---|---|---|
| T01 正常发布 | 单元、Mock／吕、马 | 返回同一 UUID 和完整配置，发布者来自会话、时间由服务端注入。 |
| T02 重复发布／类型冲突 | 单元、Mock／吕、马 | 相同 UUID、相同自然键、跨类型重用模板 ID 都失败，旧记录完全一致。 |
| T03 历史精确读取 | 单元、Mock／吕、马 | UUID 和组合键命中同一历史版；列表有序，非法输入有明确错误且无记录时为空。 |
| T04 配置隔离 | 单元／吕 | 至少两个虚构类型，同模板两版栏目／字段不同，发布 v2 后 v1 仍一致。扩展加载校验，覆盖缺版式与无效类型。 |
| X01 审核关联 | Mock 契约／徐 | v1 通过时 v2 未审核或退回均不能导出；注入 v1 决定不得让 v2 变为通过。 |
| X02 精确正文 | Mock 契约／徐 | v2 通过后仍能读取原 v1；正文只来自该版本已审事实；错误文书、类型或版本无数据。 |
| X03 读取失败 | 单元、Mock／徐 | 缺正文为 `BODY_NOT_FOUND`；错误正文／模板绑定为 `VERSION_MISMATCH`；SQL 故障独立传递。无回落读取且不自行开事务。 |
| X04 投影最小化 | Mock 契约／徐 | 两次目标投影没有正文；批准前和复查不调用正文方法。决定来源 ID 属于精确任务。 |
| E01 指定版和正文 | Mock、渲染单元／吕 | v1/v2 通过样本按指定 UUID；对比 DOCX XML 的栏目顺序、正文版本、签署位置，并校验摘要。 |
| E02 授权时序 | Mock／吕 | 第一次失败零正文和文件；复查撤权、会话撤销、账户或决定失配零文件，录制相应结果。 |
| E03 输入不一致 | Mock／吕 | 缺正文、未知模板 UUID、同类型但另一已发布 UUID、栏目错配均拒绝并记录失败；禁止改用最新模板。 |
| E04 文件／记录错误 | Mock／吕、马 | 渲染失败阶段及摘要符合矩阵；输出前记录故障零 DOCX 字节；部分写出及事后记录失败保留可证实状态。 |

### 9.2 正式装配 HTTP 集成测试

| 用例 | 负责人 | 必须断言 |
|---|---|---|
| H01 Spring 安全入口 | 马 | 加载实际应用和实际安全配置。未装配仍拒绝；非 HTTPS、错误方法、路由变体、可信边界外转发头、无效会话或多个 Bearer 均不能取得文件；既有会话路由回归通过。 |
| H02 指定版下载 | 马、吕 | 使用真实会话服务和正式过滤器。版本两个均通过时下载 v1，检查 200、DOCX MIME、safe attachment、长度、no-store 和请求 ID，字节哈希对上审计。 |
| H03 去敏矩阵 | 马、吕 | 验证 400/401/403/404/409/500 与缺后端处理；404 不可区分，401 含挑战头；仅导出权的合格版可下载，`VIEW` 所需接口不被放宽。 |
| H04 生成后撤权 | 马、吕 | 在 `FILE_READY` 与复查间以确定性测试钩子撤权、注销或停用；零 DOCX 字节且新事务看到变化。 |
| H05 故障与请求关联 | 马、吕 | 同一 `X-Request-Id` 贯穿过滤器／控制器、JSON 和事件；测试记录失败与输出中断，已提交响应不追加 JSON，避免伪终态。 |

HTTP 可先接 H2 或固定版本来校验接线，证据写明替身。若未来项目采用 Spring Security，应以既有安全语义迁移并重验这些用例。当前门禁针对实际 Servlet 安全配置。

### 9.3 隔离 MySQL 集成测试

| 用例 | 负责人 | 必须断言 |
|---|---|---|
| T05 同版并发 | 马 | 两独立连接竞争相同 UUID 或自然键仅一成功。不同版本可保留两条；跨类并发不能改模板类型。 |
| T06 回滚 | 马 | 在模板注册、版本及发布审计之间注入故障，事务无本次残留，既有历史不变。 |
| T07 重启和多实例 | 马 | 应用重启、替换连接、使用第二实例仍精确查询旧版与历史发布元数据。 |
| P01 迁移与约束 | 马 | 以获准空专库部署正式 Flyway 迁移，复跑与 validate；检查引用、唯一约束、禁止级联删除、UTC 微秒往返及生产账户权限。 |
| P02 审核与一致性 | 徐、马、吕 | 真实表保存 v1/v2、审核、模板和撤权状态，验证相同事务读、复查新事务、无最新版本回落，复用真实版本和审核门禁。 |
| P03 导出事件事务 | 马 | 检查各阶段、审计、时间和 SHA-256；重复创建、并发 CAS、非法迁移、终态改写均拒绝；任一 SQL 出错两张表本阶段一起回滚。 |
| P04 真实故障路径 | 马、吕 | 记录失败不会放出未审计文件；测试前后阶段事务失效与最终状态诚实呈现，确认输出期间数据库锁已释放。 |

现有命令 `mvn -o -B -ntp -Pcoverage -f server/pom.xml verify` 及 `python scripts/check-java-reports.py` 用于通常测试和报告核对。后续 `*IT` 须显式纳入运行选择并检查 Surefire 或项目指定报告；命令、专库和数据范围按迁移说明执行。H2、测试夹具或单个真实 JDBC 测试不足以证明首类成功集成。

### 9.4 王的独立验收

| 用例 | 必须留存 |
|---|---|
| A01 S09 指定通过版、D01-N/E | 用经核验的配置和真实后端。v2 未审／未通过不能借用 v1。v2 通过后重新下载 v1，与人工审核看到的 v1 内容一致。用 Word 或项目认可的兼容程序实际打开，核对布局、栏目、签署位置、版本与 SHA-256。 |
| A02 S10 历史通过版及撤权 | 真实指定版先成功，再撤权验证历史版拒绝；验证只有导出权的成功边界。记录会话、请求 ID、安全响应和服务端事件，复查写出前阻断证据。 |
| A03 真机下载与保存 | 记录机型、系统、签名构建、证书及服务基线，使用原生客户端 POST 下载、保存、重开并找回用户文件；二进制长度、摘要、文件名与服务端一致。覆盖取消、截断、JSON 错误和证书失败。 |

## 10. 接入差异与冻结变更

| 现有差异 | 实施影响与处理 |
|---|---|
| 进程内发布只覆盖内存，按自然键仅返回配置 | 吕提供统一发布用例和发布元数据返回，马实现同事务存储；用 UUID 查数据库历史。 |
| 当前 `readTarget` 仅返回鉴权投影；内存 Source 只查正文提供的模板 UUID | 徐提供权威版本/模板投影，吕更新 Source 对照两个来源并保留公共鉴权方法与两次判权。 |
| 正式过滤器拦截业务路由；组件单独启动可以响应 | 马增加已完整装配的精确 HTTPS 入口，保持默认拒绝和正式数据库认证。 |
| 事件工作树只有测试记录器；没有正式模板、业务版本、审核与事件 DDL | 马按既有数据设计对齐真实 Flyway 序列，徐提供业务写入结构证据；不重复引入业务实体。 |
| 现有客户端传输可收二进制；实际保存未验 | 陈、陶按 §5.1 接入，王执行独立验收。 |

接口使用者不得自行修改对外签名、字段或行为。遇架构冲突、安全或一致性问题，实施人提交给吕，注明代码依据、影响范围和可行解法；继续不依赖该问题的任务。契约变更必须同时记录原因、影响范围、兼容和迁移方案，由吕决定，随后更新版本、示例、测试及变更记录。徐、马可自主选择内部实现。

## 11. 提交吕决策的业务事项

| 事项 | 需补的决定／事实 | 实施与启用边界 |
|---|---|---|
| T14 正式权限与审批证据 | 管理角色和批准流程、专业核验凭证的受信来源，以及既有候选状态是否形成预登记。管理 HTTP 方向见主 API §3.4。 | 马可用已批准／拒绝的替身实现持久化、吕可开发发布用例；真实发布保持关闭，由吕组织既有责任方补证。 |
| D01 固定正文与规则来源 | 徐提交人工／生成两条来源的具体字段、完整性及版本证据；陈按职责给出字段键与要素或栏目子规则的映射边界，陶交配置和专业核验证据。吕裁定源与兼容，禁止按猜测切分平面正文。 | 用同版结构化虚构数据开发；来源或映射无法证明时真实版本不导出。 |
| 审计故障恢复与保留 | 吕决定生产恢复、提交不明的核对方式、审计存储瞬态故障时复查拒绝是否保留原状态、是否允许经证实补记及 Q-18 保留期。§6.2 记录当前行为与建议。 | CAS 和两阶段写出门禁可实施。练习环境沿组件已知行为，未知阶段保持最后可证实状态；正式验收前补故障策略决定与证据。 |
| 文件流开始后的撤权 | 补录 D-26/Q-19 的实际处置决定。 | 两次判权和写出前阻断立即实施；流开始后的主动中断范围另按决定验收。 |

## 12. 变更记录与交付状态

| 日期 | 版本 | 记录 |
|---|---|---|
| 2026-12-01 | v1.0 - Frozen | 吕统一约定模板发布与历史、精确正文／审核适配、D01 HTTPS、MySQL 约束、事件 CAS、并行任务和验收门禁。 |

本次交付为冻结契约与任务引用。生产适配器、正式迁移、真实 HTTPS/MySQL 导出、鸿蒙保存和独立验收需按 §7–§9 继续执行。任务清单原有 230 项、H2 HTTPS 及虚构 DOCX 打开记录属于此前工作树验证，正式环境门禁以各阶段实际结果为准。
