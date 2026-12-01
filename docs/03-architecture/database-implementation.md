> 2026-12-01 最终实施结果见第8节；此前章节保留审查时的历史状态。

# T05 / T07-D01 / T13 数据库审查与集成报告

日期：2026-12-01（Asia/Shanghai）。状态：**现状审查与待审批迁移候选；V2/V3 未批准、未执行，真实业务集成尚未验收。**

## 1. 范围与证据

- 正式仓库基线：`656b33ab4f115ae09e81d3df6573b516e160a0fd`。
- 徐的交接：[PR #26](https://github.com/Cceased/legal-document-generator/pull/26)，读取的源提交为 `e85791be00748cb835f46d861fb9cdf6fc7cbc50`；审查时仍为未合并 Draft PR，不能当作 main 已交付功能。
- 规格来源：该基线的 [API 契约](https://github.com/Cceased/legal-document-generator/blob/656b33ab4f115ae09e81d3df6573b516e160a0fd/docs/03-architecture/api-contract.md)、[数据设计](https://github.com/Cceased/legal-document-generator/blob/656b33ab4f115ae09e81d3df6573b516e160a0fd/docs/03-architecture/data-design.md)、SPEC-01/07/08/10、D-17/22/23 及马的个人任务书。
- 实例现状来源：[database-current-schema.tsv](database-current-schema.tsv)，主流程只读采集文件的本机写入时间为 2026-12-01 09:51:52。该证据记录实例参数、三专库表列、索引、外键及 Flyway 历史，不包含密码、令牌或业务正文。
- 本文审查没有连接或修改数据库；迁移候选只保存在 `outputs/`，尚未纳入正式 Flyway 目录，没有修改已执行 V1。

## 2. 已有实例、隔离库和正式迁移

现状证据为 MySQL `8.4.13`，端口 `13306`，数据目录 `G:\mysql\legal-document-8.4.13-data\`，`require_secure_transport=1`。旧 `3306` 实例不属于本轮结构变更目标。强制加密本身不证明客户端已验证服务器身份，连接仍须使用准确拼写的 `sslMode=VERIFY_IDENTITY` 和对应 CA。

| 已有专库 | 已有内容 | 本轮处理边界 |
|---|---|---|
| `legal_auth_dev` | 四张认证表及 `flyway_schema_history`，共五表 | 保留，不把它改成未经批准的业务集成库 |
| `legal_auth_verify_20261130` | 四张认证表、文书/授权最小测试夹具、Flyway 历史，共七表 | 保留已有虚构样本；夹具不是正式文书迁移 |
| `legal_auth_restore_20261130` | 四张认证表及 Flyway 历史，共五表 | 保留既有恢复演练结果，不重复覆盖恢复 |

三库的证据均显示 Flyway `version=1 / success=1`。表名在该 Windows 实例的元数据中呈小写；候选沿用工程 SQL 的大写标识符，不把平台大小写表现当作新增业务契约。

main 的正式迁移目录仅有 `V1__auth_core.sql` 和 README。V1 建立下列四表；普通 Maven 构建不自动执行 Flyway。`cleanDisabled=true`、`createSchemas=false`、`baselineOnMigrate=false` 是现有迁移边界，后续保持有效。

| V1 表 | 字段与已有约束 |
|---|---|
| `USER_ACCOUNT` | `id CHAR(36)` 主键；唯一 `login_name VARCHAR(255)`，`utf8mb4_bin` 区分大小写；`password_hash VARCHAR(512)`；`status` 仅 `ENABLED/DISABLED`；创建/更新时间 |
| `ROLE` | UUID 主键；唯一 `code VARCHAR(64)`；创建/更新时间；不提供默认部署角色映射 |
| `USER_ROLE` | `(user_id,role_id)` 联合主键；用户和角色外键；创建/更新时间 |
| `LOGIN_SESSION` | UUID 主键；用户外键；唯一 `token_hash CHAR(64)`；可空 `expires_at/revoked_at`；`(user_id,revoked_at)` 索引；创建/更新时间 |

V1 的 UUID、令牌摘要、角色代码使用 ASCII / `ascii_bin`；表为 InnoDB / `utf8mb4_bin`；外键阻止静默级联删除。令牌摘要算法、账户启停与会话撤销的事务逻辑仍由服务端实现，单靠这些字段不能证明已认证。

## 3. PR #26 的实际持久化依赖

`JdbcDocumentStore`、`JdbcReviewStore` 的 Javadoc 给出了拟交接表结构；实际 SQL 已使用下列列名，但 PR 没有提供正式业务迁移。不能把其 H2 测试结构或旧最小 MySQL 夹具当作已批准生产结构。

| Java / API 名称 | SQL 名称或来源 | 对接说明 |
|---|---|---|
| `documentId`、`createdBy` | `DOCUMENT.id/created_by` | 当前 INSERT 仅传两列；本候选不擅自增加必填 `document_type` 阻断现有 INSERT |
| `versionId`、`versionNo`、`parentVersionId` | `DOCUMENT_VERSION.id/version_no/parent_version_id` | 同文书版本号唯一；父版本须同文书；新版本重审保留旧版本 |
| `templateVersionId` | `template_version_id` | 保留 UUID；吕尚未交付正式 `TEMPLATE_VERSION` 物理表，不创建占位模板表 |
| `factText`、`elements`、`manualBody` | `fact_text/elements_json/manual_body` | JDBC 将 JSON 数组序列化为字符串；读取视图的 `body` 当前来自 `manual_body`，本候选不另造 `body` 列 |
| `revision`、`expectedRevision` | `revision` 与请求前置条件 | 非负 BIGINT；变更、确认、审核等由事务核对并递增，SQL 不凭客户端声明改状态 |
| `currentSnapshotId` | `current_snapshot_id` | 指向本版本快照；通过最后添加的复合外键处理循环引用 |
| `activeGenerationTaskId` | `active_generation_task_id` | 保留指针；陈的 `AI_TASK` / attempt / deadline 契约未交付，暂不建虚假外键 |
| `snapshotId/sourceRevision/contentDigest` | `CONFIRMED_SNAPSHOT.id/source_revision/content_digest` | 不可变确认记录；来源修订号是确认前修订号，不要求等于确认后版本修订号 |
| `reviewTaskId/reviewerId/taskStatus` | `REVIEW_TASK.id/reviewer_id/status` | 当前枚举 `OPEN/DECIDED`；同版本一个任务，改派复用任务 |
| `decisionId/decision/opinion/decidedBy/decidedAt` | `REVIEW_DECISION.id/decision/opinion/decided_by/decided_at` | 每任务一个决定；`REJECTED` 意见非空白；决定人资格由当前会话和授权复核 |
| `ReviewAudit.Event` | 待接入 `AUDIT_EVENT` | 携带 actor/document/version/task/decision/outcome/time，没有 `requestId`；写入时请求 ID 如实为 SQL NULL |

PR #26 的 `JdbcDraftService` 使用调用事务完成创建、保存和确认；`JdbcReviewService.decide` 在写入决定、任务终态和版本状态后、提交前调用 `ReviewAudit.record(connection,event)`。持久化审计必须复用这个 Connection，不能另外开连接提交，也不能捕获审计失败后继续提交业务。

`GenerationHandoff` 仅检查当前版本修订、快照和活动任务指针；它不是完整 `AI_TASK` 执行校验。陈仍须在同一事务内证明当前 attempt、截止时间、任务状态及当前权限，并原子固定正文、任务终态和待审任务。

## 4. 候选迁移与 ER 图

待审附件：[V2__document_review_core.sql](V2__document_review_core.sql)、[V3__audit_events.sql](V3__audit_events.sql)。所有结构和物理约束仍须用户及相应负责人评审；文件存在不代表已批准或执行。

```mermaid
erDiagram
    USER_ACCOUNT ||--o{ USER_ROLE : has
    ROLE ||--o{ USER_ROLE : includes
    USER_ACCOUNT ||--o{ LOGIN_SESSION : owns
    USER_ACCOUNT ||--o{ DOCUMENT : creates
    USER_ACCOUNT ||--o{ DOCUMENT_GRANT : receives
    DOCUMENT ||--o{ DOCUMENT_GRANT : controls
    DOCUMENT ||--o{ DOCUMENT_VERSION : contains
    DOCUMENT_VERSION o|--o{ DOCUMENT_VERSION : parent
    DOCUMENT_VERSION ||--o{ CONFIRMED_SNAPSHOT : confirms
    CONFIRMED_SNAPSHOT o|--o| DOCUMENT_VERSION : current_pointer
    DOCUMENT_VERSION ||--o| REVIEW_TASK : reviewed_by
    USER_ACCOUNT ||--o{ REVIEW_TASK : assigned_to
    REVIEW_TASK ||--o| REVIEW_DECISION : concludes
    USER_ACCOUNT ||--o{ AUDIT_EVENT : acts
    DOCUMENT ||--o{ AUDIT_EVENT : audited
    REVIEW_TASK o|--o{ AUDIT_EVENT : review_context
```

ER 图包括 V1 和候选表，不表示全部已存在。`TEMPLATE_VERSION` 和 `AI_TASK` 不在候选 DDL 中，其物理外键及完整业务依赖留待吕、陈交接。D01 逻辑版本属于文书；首次创建必须同事务存在版本和四项授权，图中的零个下界不替代这一用例事务要求。

### 4.1 V2 数据字典

通用约定：UUID 为 `CHAR(36) CHARACTER SET ascii COLLATE ascii_bin`；内容为 `utf8mb4_bin`；全部 InnoDB。时间列均为 `TIMESTAMP(6)`，应用/连接以 UTC 处理。普通可变实体有默认创建时间和自动更新时间；不可变快照只有创建时间及实际确认时间，不伪装可更新历史。

| 表 | 列及类型 | 键、检查和职责 |
|---|---|---|
| `DOCUMENT` | `id UUID`；`created_by UUID`；`created_at/updated_at TIMESTAMP(6)` | 主键 id；创建人外键；创建人/创建时间索引；身份是追踪信息，不会恢复撤销的授权 |
| `DOCUMENT_GRANT` | `document_id/user_id/granted_by UUID`；`action VARCHAR(32)`；`active BOOLEAN`；创建/更新时间 | 三列 PK `(document_id,user_id,action)`；动作仅六种；active 限 0/1；文书、受权人、授权人各有外键；保留被撤销记录 |
| `DOCUMENT_VERSION` | `id/document_id/template_version_id UUID` 非空；`parent_version_id/current_snapshot_id/active_generation_task_id UUID` 可空；`version_no INT`；`revision BIGINT`；`status VARCHAR(32)`；可空 `fact_text/elements_json/manual_body LONGTEXT`；创建/更新时间 | id PK；文书内 version_no 唯一且大于 0；revision 非负；五种现有状态；父版本复合 FK 保证同文书且不能指向自身；模板/AI_TASK FK 暂缺 |
| `CONFIRMED_SNAPSHOT` | `id/version_id/template_version_id/confirmer_id UUID`；`source_revision BIGINT`；可空 `fact_text/elements_json/manual_body LONGTEXT`；`content_digest CHAR(64)`；`confirmed_at/created_at TIMESTAMP(6)` | id PK；非负来源修订号；版本+模板复合 FK 保证匹配；确认人 FK；一个版本可有多条快照；历史查询索引；BEFORE UPDATE/DELETE 触发器拒绝改删 |
| `REVIEW_TASK` | `id/version_id/reviewer_id UUID`；`status VARCHAR(16)`；创建/更新时间 | id PK；version_id 唯一；状态只 `OPEN/DECIDED`；版本/审核人 FK；审核人+状态索引；资格和当前分配仍由服务端核对 |
| `REVIEW_DECISION` | `id/review_task_id/decided_by UUID`；`decision VARCHAR(16)`；可空 `opinion LONGTEXT`；`decided_at/created_at/updated_at TIMESTAMP(6)` | id PK；每 task 一个决定；`APPROVED/REJECTED`；退回要求包含非空白字符；任务/决定人 FK；决定后历史不可由普通业务覆盖 |

`DOCUMENT_VERSION(document_id,id)`、`DOCUMENT_VERSION(id,template_version_id)`、`CONFIRMED_SNAPSHOT(version_id,id)`、`REVIEW_TASK(id,version_id)` 的唯一键服务于复合外键，避免依赖 MySQL 非标准非唯一被引用键。所有外键为 RESTRICT，不级联删除历史。

`elements_json` 使用 LONGTEXT 加 `JSON_VALID` 和 ARRAY 类型 CHECK，保留 JDBC 写入时的字符序列。`DocumentContentDigest` 的摘要输入包含数组序列化文本；直接改成 MySQL JSON 并被其规范化可能改变对象键顺序。摘要正确性、内容字段的业务规则及快照不可变性不是一个 JSON 类型检查能够替代的。LONGTEXT 不是已批准的 API 无限长度，接口长度上限仍按 Q-05 评审。

创建顺序为文书→授权→版本→快照，再补版本的 current_snapshot 复合 FK，最后建审核任务与决定。实际创建用例先插入 current_snapshot=NULL 的版本，再插入快照并更新指针；两步必须同事务。

### 4.2 关于同版本唯一性和合法重审

当前数据设计第 48/65/132 行、SPEC-07 第 19 行明确同一版本最多一个审核任务。SPEC-08 和 API 的派生接口要求退回/通过后的修订创建新 `versionId`。候选因此保留 `REVIEW_TASK(version_id)` 唯一和 `REVIEW_DECISION(review_task_id)` 唯一，既有任务和决定不被覆盖。

“合法重审”若是修改后产生新版本，现有唯一性并不阻止；若要求对同一个 versionId 重新启动第二个审核任务，则与现行契约冲突，必须由徐、陈、吕确认并评审后再调整。此候选不擅自删除唯一键、覆盖旧决定或增加审核轮次状态。该唯一性没有扩展到快照、模型任务或导出事件的 version_id。

### 4.3 V3 审计字典与白名单

| 字段 | 类型/可空 | 用途 |
|---|---|---|
| `id` | UUID，非空 PK | 单条事件标识，不冒充 HTTP 请求标识 |
| `actor_id` | UUID，非空 FK USER_ACCOUNT | 已认证成功操作的实际操作人；本切片不处理未知账号登录失败 |
| `action/target_type/target_id/result` | `VARCHAR(32)/VARCHAR(32)/UUID/VARCHAR(16)`，非空 | 仅两种动作、两种目标类型和 `SUCCESS`，由组合 CHECK 限制 |
| `request_id` | UUID，可空 | 当前 ReviewAudit 未传递该值，写 NULL；不能用新随机 UUID 假装链路关联已完成 |
| `occurred_at/created_at` | TIMESTAMP(6)，非空 | 原事件发生时刻/入库创建时刻 |
| `document_id` | UUID，非空 FK DOCUMENT | 按文书授权隔离审计上下文 |
| `version_id/review_task_id/decision` | UUID/UUID/VARCHAR(16)，可空 | 只用于审核决定，且该动作三项都必须存在；复合 FK 校验文书、版本和任务归属 |
| `account_id/grant_action/previous_active/new_active` | UUID/VARCHAR(32)/BOOLEAN/BOOLEAN，可空 | 只用于授权变更；目标账号、动作及新状态必填，previous_active 可空表示此前无该行 |

| action | target | 必需上下文 | 必须为空的上下文 |
|---|---|---|---|
| `REVIEW_DECISION` | `REVIEW_TASK`，target_id=review_task_id | version_id、review_task_id、APPROVED/REJECTED | account_id、grant_action、previous_active、new_active |
| `DOCUMENT_GRANT_CHANGED` | `DOCUMENT`，target_id=document_id | account_id、六种 grant_action 之一、new_active | version_id、review_task_id、decision |

审计没有自由格式 JSON/TEXT 元数据列，也没有审核意见、改派原因、正文、口令、会话令牌、模型密钥或原始错误列。`actor/time`、`document/time`、`target/time`、request_id 建索引。追加触发器在 BEFORE UPDATE/DELETE 直接 SIGNAL SQLSTATE 45000，避免普通 schema DML 权限隐含 UPDATE/DELETE 时改删记录；具备 DDL 权限的迁移管理员仍是可信管理边界，触发器不抵御管理员删除触发器或关掉机制。

本候选仅两个成功动作，不代表登录、改派、模板、生成、导出、失败事件或审计查询接口全部实现。审计查询需独立授权，文书管理者的最小查询或正文读取权都不自动包含审计读取权。审计保留/清理策略未批准，本轮不删除历史。

## 5. 发现的问题与代码交接

| 项目 | 已识别问题或依赖 | 本轮处理方向/负责人 |
|---|---|---|
| 正式业务表缺失 | V1 无文书/版本/审核/审计，PR26 SQL 目前没有正式部署结构 | 马准备 V2/V3 候选；结构及数据库写入批准后才进入新隔离库验证 |
| 多账户加锁 | PR26 先认证并锁操作人，再锁候选人，没有统一按账户 ID 排序；A 指派 B 与 B 指派 A 可形成交叉等待 | 马与徐共用按 ID 字符串序的锁辅助边界；既有持锁不能靠事后排序补救；失败须整事务回滚并用真实 MySQL 验证 |
| RR 下角色读取 | ReviewerEligibility 的写前检查先锁 USER_ROLE，后普通 SELECT JOIN ROLE 读取角色代码；已有 REPEATABLE READ 快照时该普通读仍可能过时 | 徐在写前路径消费当前锁定读取的角色结果；锁 ROLE 代码与映射的变更也须统一；马提供真实 MySQL 复现证据 |
| TLS URL 拼写 | 基线验证器将参数名转小写再比较，不能保证传给驱动的原始参数确为规范 `sslMode` | 马统一精确参数/URL处理并验证大小写、重复/冲突和编码变体；不能只看 `require_secure_transport=1` 就认为主机身份已核验 |
| 审计 requestId | ReviewAudit.Event 没有 requestId，SQL adapter 不得编造 | 当前可空写 NULL；完整请求关联需徐与调用入口交接并评审，不声称已具备 |
| 模板物理表 | template_version_id 目前只能由 TemplateBinding 受控确认，未有正式模板版本 FK | 吕确认表键、类型、发布不可变性；当前留缺口，不建假表 |
| 任务物理表 | active_generation_task_id 没有 AI_TASK 外键与完整 attempt/deadline 证明 | 陈提供持久化任务契约并与徐共享原子提交边界；不能把指针一致当完整领取校验 |
| 同版本重审 | 用户本轮警告与既有“一版本一审核任务”需要区分新版本重审/同版本重开 | 徐、陈、吕确认；待明确前保持本候选现行唯一性 |

以上为读取所列基线/PR的发现，不宣称都已修复或已通过真实数据库测试。其他成员专属文件由各自负责人接入；马的 T13 adapter 不能因此代替徐的完整审核模块或陈的任务执行器。

## 6. 尚未批准的验证与交付步骤

1. 用户及相关负责人评审两份候选的字段、约束、触发器、同版本重审解释和未接模板/任务外键；明确每个待决项。
2. 独立批准数据库操作范围、拟新增隔离库名称、迁移/应用/测试账号权限及备份恢复目标。旧三专库和旧 3306 数据不作为覆盖目标。
3. 在获准的新空专库执行原始 V1→候选 V2→候选 V3，重复 migrate、执行 validate，核对真实列、CHECK、索引、复合 FK 和四个追加保护触发器。不对旧夹具库使用 IF NOT EXISTS、baseline、repair 或 clean 掩盖差异。
4. 用虚构 UUID 样本验证创建+四授权原子提交、确认快照+指针、审核决定+版本状态+审计原子提交、撤权+审计、拒绝/回滚和并发竞争。审计失败应让本次业务全部回滚；不可变记录改删应实际失败。
5. 检查跨文书父版本/快照/审核/审计引用、非法状态、缺退回意见、重复决定及第二个同版本任务被拒绝；新版本仍可独立送审。
6. 用受限账号及 VERIFY_IDENTITY 执行真实 MySQL 测试；H2 只作组件证据，不能替代外键、RR、死锁、DDL或触发器验证。之后在另一个已批准空库恢复备份并核对 Flyway 与样本记录，不覆盖旧恢复库。
7. 主流程将实际命令、退出码、测试数、未运行项及恢复结果回填到本报告；未取得执行证据前不把本节计划标为通过。
8. 获得对应文件范围提交授权后，另建分支/Draft PR，注明 AI 辅助和快照验证范围；待人工评审及非作者独立电脑构建，不自行合并 main。

主流程补充核对：13306 已使用既有启动脚本启动，旧 3306 进程 PID `7772` 保持运行；该次检查显示 `log_bin=1`、`log_bin_trust_function_creators=0`。按照 [MySQL 8.4 存储程序与二进制日志说明](https://dev.mysql.com/doc/refman/8.4/en/stored-programs-logging.html)，这一配置下 CREATE TRIGGER 还涉及管理员权限，不能仅凭专库 TRIGGER 权限假定 Flyway 一定可建触发器。

拟审批执行方式：由 root 管理员仅对另行批准的三个新 schema 运行固定 V1/V2/V3 Flyway 迁移，脚本限制目标 schema 及脚本范围；root 本身具有管理员权限，不把它称为受限应用账号。应用与测试账号仍只拥有各自获准专库的必要 DML，不授予全局权限，不修改 `log_bin_trust_function_creators` 或其他 GLOBAL 配置。此方式及新库名称/账号范围仍待本轮用户批准，尚未执行候选迁移。

备份恢复需保留触发器；恢复到独立空库，DDL 失败时保留实际现场，不假设 MySQL DDL 能随整段事务自动回滚。参考 [MySQL 8.4 外键说明](https://dev.mysql.com/doc/refman/8.4/en/create-table-foreign-keys.html)、[CHECK 约束说明](https://dev.mysql.com/doc/refman/8.4/en/create-table-check-constraints.html)；静态查阅不等于本机候选 SQL 已执行通过。

## 7. 当前结果与剩余工作

| 检查/交付 | 结果 |
|---|---|
| 固定 main / PR26、JDBC列和审计调用点审查 | 已完成只读审查；PR26 尚未合并 |
| 三旧专库物理结构证据 | 已有主流程采集 TSV；本报告引用该次快照，不持续代表实例未来状态 |
| V2/V3 候选、ER与字典 | 已准备，仅供审批 |
| V2/V3 的真实 MySQL/Flyway 语法、约束、触发器与恢复 | **未执行，等待明确结构及隔离库操作批准** |
| T13 持久化 adapter 与授权变更事务 | 待主流程实现、测试并回填证据；本报告不将候选表算作已实现能力 |
| 徐的多账户锁/RR角色修复、完整版本派生及审核改派 | 继续交接，不能因首个切片存在而关闭完整 T06/T12 |
| 吕模板/导出、陈任务、鸿蒙设备端到端 | 各自依赖仍待接入，T07/T10/个人任务均未全部完成 |

本轮没有把既有 V1 迁移、组件测试或恢复演练重复写成新业务验收，也没有新增未经确认的账户生命周期、同版本审核轮次或外部调用。

## 8. 本轮实际实施与验收（2026-12-01）

用户已批准V2/V3结构、3个隔离库和Failsafe3.5.4。PR26现已合并；交付基线main61b4515c97243e932572f9f00b3385e6a597b562。

- 已在13306创建legal_document_dev_20261201、legal_document_verify_20261201、legal_document_restore_20261201。每库11业务/认证表+Flyway历史，V1/V2/V3均成功，4个追加保护触发器。旧认证库与3306未变更。
- 首次V2因MySQL错误3812在JSON CHECK失败，保留现场；用户另行批准仅清理新dev库两张空表并repair失败V2。修复CASE外层布尔比较后重迁成功，不修改V1。
- dev和verify重复migrate无变更、validate成功；V1合成账号升级后保留。备份dev（含合成认证记录）恢复到空restore库，再validate成功。备份位于受限实例目录，不入仓库。
- 新增JdbcAuditStore，实现PR26 ReviewAudit.record及typed授权变更事件；同一Connection内追加，不自行提交，无正文/意见/凭据或任意metadata。request_id=NULL。
- 新增JdbcAccountLocks：canonical UUID字符串排序，须在首次账户/会话/文书锁之前调用；其结果不能代替authenticate。尚未修改徐服务接线。
- 普通离线coverage clean verify：217单元测试通过，未连接真实DB。mysql-integration专用Failsafe profile：217单元+12真实MySQL测试全部通过，0失败/错误/跳过。模板资格仍为受控替身，不算真实模板或法律验收。
- 真实测试覆盖审核通过/退回审计、实际FK/CHECK写审计失败回滚决定/任务/版本及已写审计、授权变更前后值/回滚、snapshot/audit禁止UPDATE/DELETE、组合FK、唯一性、新version可另建task、同revision并发保存/决定、排序锁助手并发。
- 应用账号仅dev范围表级DML，AUDIT_EVENT仅INSERT、快照/决定仅SELECT/INSERT；测试账号仅verify库DML，无DDL或全局权限。

### 仍未完成

TEMPLATE_VERSION/AI_TASK正式外键、DOCUMENT类型字段与模板目录映射；徐ReviewerEligibility角色当前锁定读与多账户锁接线；陈任务终结事务；真实模板资格；审核改派审计、登录失败/模板/生成/导出等其他审计动作；授权变更正式接口接线；requestId上下文；真实HTTP/鸿蒙端到端仍待各负责人实现。现有RealMySqlDraftReviewIT小写sslmode检查已在PR26交接评论指出，未擅自修改。

### 交付文件

V1保持原SHA256 86f988de8aa9886fe45bb8f4da181ccca23ff263c99eae8f6bf429a06d351d52；新增V2__document_review_core.sql、V3__audit_events.sql。ER、字典、FK/唯一键/索引及锁顺序见前文。SQL头部的候选标记保留审批版本来源，以本节批准和执行证据为准。
