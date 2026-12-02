# 交陈：D01 字段、状态与生成结果原子进入待审约定

日期：2026-12-02
基线：`740dcc0`（含 PR #37）；开发分支：`feature/d01-generation-review`；工作副本 `D:\SoftwarEngineer-pr37`。
对应：T12-D01、T15-D01、T06-D01、T30-D01、T07-D01；SPEC-02/03/05/06/07/08/09；AC02/03/05/06/07/08/09。

本文只描述已实现并能由当前代码/测试复核的边界；未连接真实 MySQL，不把组件测试写成实库通过。

## 0. 交付位置与迁移依赖

- `REVIEW_BODY` SQL 在本分支交付：`server/src/main/resources/db/migration/V6__review_body.sql`（徐维护）。
- 共享候选中的 `V5__d01_model_tasks.sql` 不在 `main`，位于 `origin/feature/d01-formal-flow` 的
  `96297ce`（D01 正式流提交）。可读引用：
  `git show 96297ce:server/src/main/resources/db/migration/V5__d01_model_tasks.sql`。
- 依赖顺序：`V1 → V2 → V3 → V4 → V5（正式流 AI_TASK/额度/审计） → V6（审核冻结正文）`。
  `V6` 的外键只引用 `DOCUMENT_VERSION`、`REVIEW_TASK`、`TEMPLATE_VERSION`，不引用 `AI_TASK`；
  但 Flyway 默认 `outOfOrder=false`，若先在目标库应用 `V6`，之后才出现 `V5`，`V5` 会被拒绝。
  因此目标库必须先具备 `V5` 的 `flyway_schema_history` 记录，再应用 `V6`。
- 该顺序和冲突交马核对目标库 Flyway 历史；若任一验证库已误按 V4→V6 应用，保留现场，
  不执行 `clean`/`repair`，先核对实际表与历史再协调恢复。


## 1. 字段结构

### 1.1 版本内容（`DOCUMENT_VERSION`）

| 列 | 含义 |
|---|---|
| `id` | 文书版本 UUID。生成结果、审核、导出都按这个 UUID 精确绑定。 |
| `document_id` | 文书 UUID。 |
| `version_no` | 文书内版本号，从 1 开始，同文书唯一。 |
| `template_version_id` | 该版本绑定的已发布模板版本 UUID；版本创建后不由生成/审核改写。 |
| `status` | `DRAFT` / `CONFIRMED` / `PENDING_REVIEW` / `APPROVED` / `REJECTED`。 |
| `revision` | 乐观并发修订号，非负；每次成功推进 +1。 |
| `fact_text` | 事实文本，可为空。 |
| `elements_json` | 候选要素 JSON 数组，可为空；保存时整组替换。 |
| `manual_body` | 人工正文，可为空；仅终态版本派生的新草稿可使用。 |
| `current_snapshot_id` | 最近一次确认快照 UUID；生成送审时仍指向**输入**确认快照。 |
| `active_generation_task_id` | 当前活动生成尝试 UUID；生成结果进入待审时按尝试令牌清除。 |

### 1.2 候选要素

普通客户端与生成结果共用：

```json
{"code":"plaintiffName","value":"虚构原告张三","source":{"kind":"MANUAL"}}
```

- `code`：稳定字段代码，非空。
- `value`：字符串，可为空字符串。
- `source.kind`：`INPUT` / `MANUAL` / `UNKNOWN`。
- `source.startUtf16` / `endUtf16`：可选，非负整数，0 起、左闭右开；`start <= end`。
- 同一集合内 `code` 不得重复。
- 已确认的 D01 代码到六栏目映射见第 2 节；**未列出的 code 不做猜测**。

### 1.3 确认快照（`CONFIRMED_SNAPSHOT`）

- `id`、`version_id`、`source_revision`、`fact_text`、`elements_json`、`manual_body`、
  `template_version_id`、`content_digest`、`confirmer_id`、`confirmed_at`。
- 追加-only；更新/删除由数据库触发器拒绝。
- 确认时把当前 `DRAFT` 内容复制为不可变快照，并把 `DOCUMENT_VERSION.current_snapshot_id`
  指向它，状态转 `CONFIRMED`，`revision +1`。

### 1.4 审核冻结正文（`REVIEW_BODY`，V6 迁移）

| 列 | 含义 |
|---|---|
| `id` | 冻结正文 UUID。 |
| `document_id` / `version_id` | 精确文书版本绑定。 |
| `review_task_id` | 对应审核任务；唯一。 |
| `template_version_id` | 该版本绑定的模板版本；必须与版本行一致。 |
| `source_revision` | 生成结果/确认快照被固定时的版本 `revision`。 |
| `sections_json` | 六栏目数组：`[{"section":"parties","value":"..."}]`。 |
| `content_digest` | `sections_json` 的 SHA-256。 |
| `created_at` | 固定时间。 |

`REVIEW_BODY` 追加-only（更新/删除触发器拒绝），并且外键绑定
`(document_id, version_id)`、`(version_id, template_version_id)`、`(review_task_id, version_id)`。
V6 必须先由 Flyway 应用（且目标库已先应用 V5），再启动新代码；历史已通过但没有 `REVIEW_BODY` 的版本不能由新生产导出路径导出。

## 2. 六栏目映射（徐 2026-12-02 已确认）

| code | 栏目 |
|---|---|
| `party`、`plaintiff`、`plaintiffName`、`defendant`、`defendantName` | `parties` |
| `claim`、`claims`、`claimAmount` | `claims` |
| `facts` | `facts` |
| `evidence` | `evidence` |
| —（来自发布版 `layout.title`，不从要素猜测） | `title` |
| —（固定空字符串） | `signature` |

- 多个 code 进入同一栏目时按输入顺序用 `；` 合并；原告、被告分别进入 `parties` 不再被误判为重复栏目。
- 未知 code、未知 section、非字符串 `value`、空要素集合 → `VALIDATION_FAILED`（HTTP 422）。
- 已审空栏目保留空字符串，导出仍保留栏目与空段。
- `title` 取该版本绑定的**已发布**模板的 `layout.title`；不借用其他模板或版本。

### 关于 `courtName` / 法院字段

`courtName` 目前**不在**已确认的 D01 六栏目和代码映射内，模板 `fields` 中也没有该键。
当前行为是：保存/确认按结构校验可以通过；送审时因无法无损映射到六栏目，返回
`VALIDATION_FAILED`（422），版本保持 `CONFIRMED`，不创建审核任务、不写 `REVIEW_BODY`。
若业务确需把法院名称作为独立栏目，需要模板所有者先补经专业核验的模板栏目/字段和映射，
再按新模板版本送审；不得在生成或审核代码里临时猜测栏目归属。

## 3. 状态与修订号

| 操作 | 前状态 | 后状态 | revision |
|---|---|---|---|
| 创建文书 | — | `DRAFT` | 0 |
| 保存草稿 | `DRAFT` / `CONFIRMED`（可编辑） | 内容变更转 `DRAFT`；未变更保持 | +1 |
| 确认 | `DRAFT` | `CONFIRMED`，新增快照并更新指针 | +1 |
| 生成结果进入待审 | `CONFIRMED`（正常）；`PENDING_REVIEW`（恢复且无任务） | `PENDING_REVIEW`，新增 `REVIEW_TASK` + `REVIEW_BODY`，清活动生成指针 | `CONFIRMED` 时 +1 |
| 人工直送审 | `CONFIRMED` | `PENDING_REVIEW`，新增任务 + 冻结正文 | +1 |
| 审核决定 | `PENDING_REVIEW` | `APPROVED` / `REJECTED`，写决定与审计 | +1 |
| 导出 | `APPROVED` 且有同版通过决定 | 不变 | 不变 |

- `expectedRevision` 一律使用操作前读到的版本 `revision`；不匹配返回 `REVISION_CONFLICT`（409）。
- 生成结果写入正文本身**不**改变 `status` / `revision` / `current_snapshot_id` / `template_version_id`；
  这些由随后的审核交接一次性推进。
- 终态版本只读，后续修订必须派生新版本，不继承审核结论。

## 4. 生成结果原子进入待审（陈的调用契约）

在陈的同一个数据库事务中，按以下顺序调用；任何异常全部回滚：

```java
Connection connection = connections.open();
connection.setAutoCommit(false);
try {
    // 1. 陈自行确认：AI_TASK 仍是当前尝试、未超时、允许提交。
    // 2. 只写生成结果正文，不改状态/修订号/快照指针/模板 UUID。
    new JdbcDocumentStore().writeGeneratedContent(
            connection, versionId, generatedFactText, generatedElements, generatedManualBody);

    // 3. 由徐的审核服务固定正文、创建任务并推进状态。
    JdbcReviewService.OpenedReviewTask opened = reviewService.openReviewTask(
            connection,
            new JdbcReviewService.GenerationHandoff(
                    documentId, versionId, snapshotId, generationTaskId,
                    expectedRevision, reviewerId));

    connection.commit();
    // opened.reviewTaskId() / opened.versionId() / opened.status() / opened.revision()
} catch (Exception failure) {
    connection.rollback();
    throw failure;
} finally {
    connection.close();
}
```

`GenerationHandoff` 字段：

| 字段 | 必须等于 |
|---|---|
| `documentId` | 目标文书 UUID |
| `versionId` | 目标版本 UUID；审核、导出、`REVIEW_BODY` 都用它 |
| `snapshotId` | 版本行当前的 `current_snapshot_id`（输入确认快照） |
| `generationTaskId` | 版本行当前的 `active_generation_task_id`；不匹配视为迟到/过期结果 |
| `expectedRevision` | 调用前版本行的 `revision`（正文写入不改变它） |
| `reviewerId` | 当前有效、具审核角色且对该文书有 `VIEW + REVIEW` 的指定审核人 |

`openReviewTask` 在调用方连接和事务内完成：

1. 锁审核候选账号/角色，校验审核人资格（有效账户、审核角色、`VIEW + REVIEW`）。
2. 锁 `DOCUMENT_VERSION`，校验版本归属、状态为 `CONFIRMED` 或 `PENDING_REVIEW`、无既有审核任务。
3. 校验 `expectedRevision`、`snapshotId`、`generationTaskId` 三者与版本行一致。
4. 校验 `elements_json` 非空且可映射（生成结果必须有可映射正文）。
5. `CONFIRMED` 时推进为 `PENDING_REVIEW` 且 `revision +1`；按尝试令牌清除
   `active_generation_task_id`（CAS，指针已变则失败关闭）。
6. 插入 `REVIEW_TASK`（`OPEN`，指定审核人）。
7. 用**版本行的 `template_version_id`** 和刚写入的 `elements_json` 映射六栏目，
   插入 `REVIEW_BODY`：
   - `document_id` = 目标文书
   - `version_id` = 目标版本
   - `template_version_id` = 版本行绑定的模板 UUID
   - `review_task_id` = 新任务
   - `source_revision` = 推进前的版本 `revision`
   - `sections_json` = 六栏目冻结正文
8. 返回 `OpenedReviewTask`；**不提交**，由陈提交或回滚。

失败语义：修订/快照/尝试不匹配 → `REVISION_CONFLICT` / `ILLEGAL_STATE`（409）；
不可映射或空正文 → `VALIDATION_FAILED`（422）；审核人不合格 → `REVIEWER_INELIGIBLE`（422）；
任何失败都不留下审核任务、`REVIEW_BODY` 或半写正文，版本仍为 `CONFIRMED`，活动生成指针保持原值。

陈不要直接写 `REVIEW_TASK` / `REVIEW_BODY`，不要改 `status` / `revision` /
`current_snapshot_id` / `template_version_id`，也不要把输入快照当成被审正文。

## 5. 审核读取与 DOCX 导出的同版约定

### 5.1 版本读回

- 组件：`JdbcDraftService.readVersion(token, documentId, versionId)`，要求当前 `VIEW`。
- HTTP：`GET /api/v1/documents/{documentId}/versions/{versionId}`（HTTPS + Bearer，仅认证开启时放行）。
- 返回：`documentId`、`versionId`、`versionNo`、`revision`、`status`、`templateVersionId`、
  `parentVersionId`、`currentSnapshotId`、`factText`、`elements`、`body`。
- 送审后版本为 `PENDING_REVIEW`，版本行内容不可再编辑；审核预览可据此读取同一版本内容。

### 5.2 审核冻结正文读取

- `JdbcReviewService.readReviewBody(token, reviewTaskId)`，要求当前 `VIEW`。
- 按审核任务读取 `REVIEW_BODY`，并校验任务所属 `documentId` / `versionId` 与正文行一致。
- 返回的六栏目就是审核决定覆盖的正文，也是导出将读取的同一行。

### 5.3 DOCX 导出

- `JdbcD01ExportVersions.readTarget`：只读版本元数据与同版通过决定，不读正文。
- `JdbcD01ExportVersions.readApprovedContent`：在授权后的同一事务内按
  `(document_id, version_id)` 读取 `REVIEW_BODY`，并校验：
  - `document_id` / `version_id` 一致；
  - `template_version_id` 与版本行一致；
  - `review_task_id` 与同版本通过决定的任务一致；
  - 栏目键集合与发布模板六栏目完全一致。
- 满足后直接把冻结正文交给渲染器；**不重新拼装、不回退版本行/快照、不借用其他版本**。
- `REVIEW_BODY` 缺失 → `BODY_NOT_FOUND`（HTTP 500 `INTERNAL_ERROR`）；绑定/栏目不一致 →
  `VERSION_MISMATCH`。两种情况都不写出 DOCX、不泄露正文。

### 5.4 版本绑定汇总

审核读取和 DOCX 导出共同使用：

```text
(document_id, version_id, review_task_id, template_version_id)
```

- 版本 UUID 与模板 UUID 来自 `DOCUMENT_VERSION`，在生成/确认后不可被审核路径改写。
- `REVIEW_BODY` 的唯一键是 `review_task_id`；同一版本只有一个审核任务（否则拒绝）。
- 导出另需该版本 `status = APPROVED` 且同版 `APPROVED` 决定；缺一不可。

## 6. 本轮验证证据

工作副本 `D:\SoftwarEngineer-pr37\server`，Java 21.0.8，Maven 3.9.9，离线执行：

```powershell
mvn -o -DskipTests test-compile
mvn -o '-Dtest=JdbcReviewServiceTest,DocumentCommandHttpTest,FailClosedHttpTest,JdbcD01ExportVersionsTest,D01ExportHttpTest,JdbcTemplateBindingTest,JdbcDraftServiceTest' test
mvn -o test
```

结果：定向 **58 tests，0 failures，0 errors，0 skipped**；全量 **284 tests，0 failures，0 errors，0 skipped，BUILD SUCCESS**（2026-12-02 15:04–15:07 +08:00）。

新增/覆盖的关键断言：

- `JdbcReviewServiceTest.generationHandoffFreezesTheSameVersionBodyUsedByReviewAndExport`：
  用真实 `D01ReviewBodyMapper` + `JdbcTemplatePublicationStore`，先 `writeGeneratedContent`，
  再 `openReviewTask(GenerationHandoff)`；断言 `REVIEW_BODY` 的 `document_id`、`version_id`、
  `template_version_id`、`review_task_id`、`source_revision`、六栏目内容；
  `readReviewBody` 与 `readApprovedContent` 返回同一六栏目；审核通过后导出读取同一行。
- `DocumentCommandHttpTest.readsBackTheSavedVersionSurvivingConfirmAndKeepsFailedReadsClosed`：
  保存后 GET 版本读回 `revision=1`、`DRAFT`、5 个要素；确认后 `revision=2`、`CONFIRMED`、
  `currentSnapshotId`；无令牌 401、错文书 404。
- 既有用例继续覆盖：普通表单送审/通过/导出 DOCX 与冻结正文逐栏一致；未通过 409；
  错版 404；不可映射 code 422 且版本保持 `CONFIRMED`；重复 code 422；无权限 403；不存在 404。

## 7. 阻塞与未执行项

- 马的隔离 MySQL `127.0.0.1:13306` 当前不可达；本轮未执行真实 HTTP + V5/V6 迁移 + 实库事务验证。
- V6 `REVIEW_BODY` 必须在 V5 之后由 Flyway 应用；V6 之前的历史通过版本不能由新生产路径导出。
- 共享正式流 `V5__d01_model_tasks.sql` 与本分支 `V6__review_body.sql` 的合并顺序、目标库
  `flyway_schema_history` 由马核对；`V5` 尚未在获准隔离 MySQL 应用。
- 本分支与 `origin/feature/d01-formal-flow` 同时修改 `FailClosedAuthenticationFilter.java` 和
  `D01ExportConfiguration.java`，合并时由双方负责人按语义解决，不机械覆盖。
- `courtName` 若需成为被审栏目，需模板所有者补经专业核验的模板字段/栏目与映射；本轮按失败关闭处理。
- 模板发布资格、可信审批登记和专业核验仍按 T14 / T31-D01 的独立门禁，不由本交接视为通过。
