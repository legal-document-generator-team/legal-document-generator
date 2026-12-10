# 服务端 API 契约（阶段 3 评审草稿）

状态：用户已通过阶段 3 总体设计，并单独批准 [D-17](../00-project/decisions-pending.md) 的三项接口 / 审核修订；D-22 / D-23 的授权与查询规则已由用户和团队确认，已同步至本文。**实现及联调待执行。**面向鸿蒙原生客户端，依据 [SPEC-01–10](../02-specs/README.md)、[模块设计](module-design.md)和[数据设计](data-design.md)。D01 会话、动作权限、草稿保存、确认快照与导出规则按 2026-11-27 T04 P0-1～P0-5 的用户确认同步。账号完整生命周期、模板字段及模型等其他待决项继续按各任务评审。

## 1. 通用约定

- 基础路径建议为 `/api/v1`；所有 API 经 HTTPS，实际局域网地址、证书及鸿蒙设备信任链待验证，不关闭证书校验。客户端采用 ArkTS / ArkUI 原生应用。
- 除登录外，使用 `Authorization: Bearer <不透明令牌>`；令牌只通过受保护连接传输，不放 URL、客户端日志或业务数据。服务端每次检查账户、会话和当前权限；认证失败时返回适当的 `WWW-Authenticate: Bearer`。此处采用 Bearer 传递形式，**不表示已接入 OAuth 身份提供商**。
- 路径中的 `documentId`、`versionId`、`taskId` 等为不透明 UUID 字符串；服务端必须检查层级归属。时间使用 UTC ISO 8601 格式。
- JSON 请求使用 `Content-Type: application/json`。除 DOCX 流和无正文的 `204` 外，成功响应为 `{"requestId":"...","data":{...}}`，失败为 `{"requestId":"...","error":{"code":"...","message":"...","details":{...}}}`；`204` 不带响应正文，客户端不得尝试解析 JSON。`details` 可为空，不返回凭据、完整正文、堆栈或上游原始响应。请求 ID 只用于安全关联日志。
- 版本资源含 `versionNo`、`status`、`revision`；写入采用请求体 `expectedRevision`，与服务端当前 `revision` 不符返回 `409 REVISION_CONFLICT`。`versionNo` 是历史版本序号，`revision` 是单个版本内并发控制数值；状态变化也会使 `revision` 增加。
- 对任务创建要求 `Idempotency-Key` 请求头：1–128 个可见 ASCII 字符，按字节区分大小写。范围为当前请求人 + 任务类型；服务端对有效参数、操作及路径资源生成语义摘要。同键同请求返回原任务；同键不同内容返回 `409 IDEMPOTENCY_KEY_REUSED`。幂等记录与任务共同保留；密钥和摘要不输出到日志。
- 任务首次受理返回 `202`；相同键重放时活动任务返回 `202`，终态任务返回 `200`，都返回同一个 `taskId`。服务端先检查当前读取权和幂等记录，再对新请求检查 `expectedRevision`；因此原请求成功后的修订号变化不会让相同重放误报冲突。已撤销读取权时不返回原任务。**仅任务创建具备上述幂等保证**；客户端不要自动重放创建文书、派生版本、审核决定、改派或导出等其他有副作用的请求，响应不确定时经授权查询当前状态。
- 列表只返回请求人当前可见的数据；分页采用 `limit` 和服务端返回的 `nextCursor`，游标不应暴露正文。默认值与最大值待联调确认。

## 2. 状态和数据对象

| 对象 | 字段与语义 |
|---|---|
| 文书版本 | `documentId`、`versionId`、`versionNo`、`revision`、`status`、`templateVersionId`、可选 `parentVersionId` 和 `currentSnapshotId`。状态：`DRAFT`、`CONFIRMED`、`PENDING_REVIEW`、`APPROVED`、`REJECTED`。 |
| 候选要素 | `code`、`value`、`source`；`source.kind` 为 `INPUT`、`MANUAL` 或 `UNKNOWN`。`INPUT` 可含输入快照摘要及 `startUtf16` / `endUtf16`，0 起、左闭右开；`MANUAL` 不伪造原文偏移。具体模板字段和展示口径待核验。 |
| 模型任务 | `taskId`、`kind`（`EXTRACT` / `GENERATE`）、`status`（`QUEUED` / `RUNNING` / `SUCCEEDED` / `FAILED` / `TIMED_OUT`）、`documentId`、`versionId`、可选 `failureCode`、可选 `result`。生成任务关联 `snapshotId`；提取结果绑定 `sourceRevision`。 |
| 审核任务 | `reviewTaskId`、`versionId`、当前 `reviewerId`、`status`（`OPEN` / `DECIDED`）；决定为 `APPROVED` 或 `REJECTED`，退回必须填写非空意见。一个版本最多一个任务，一个任务最多一个决定；待审且任务开放时可按授权改派同一任务，改派递增版本 `revision`。 |
| 导出事件 | `exportId`、`versionId`、生成和服务端写出状态、文件摘要（生成后）。不将服务器写出成功解释为客户端已保存。 |

原文、要素和正文只允许虚构或脱敏数据。`result`、审核意见及版本正文只有当前具备该文书查看权的用户可获取；拒绝响应不能泄露内容或未授权文书是否存在。

## 3. 接口清单

所有路径均以 `/api/v1` 开头。`REV` 表示需要 `expectedRevision`；`IDEM` 表示需要 `Idempotency-Key`。表中响应字段为主要输出；精确权限以当前角色、文书授权、操作和审核分配共同判定。

### D01 法院版接口增量（待项目契约评审）

- 仍通过指定版 `GET /documents/{documentId}/versions/{versionId}` 读取文书，`courtForm` 指示该版是否绑定民间借贷法院版。`GET .../court-form-fields` 需目标文书的 `VIEW`，提供发布版字段、条件、选项及当前可编辑值。草稿保存仍通过 `PATCH .../draft` 整组提交 `elements`。法院版以单个组为一个 `code/value/source` 元素，`value` 保留结构及十进制金额。
- 法院版提取按摘录、独立查漏、匹配表单三阶段运行。前两阶段只接收案情及已校验原文，最后一阶段使用该版绑定的字段定义。`GET /ai-tasks/{taskId}` 的 `result.sourceFacts` 保存带编号的原文摘录及 UTF-16 证据区间，`coverage` 标明原文分段的 `FACTS`、`NO_FACTS` 或 `PENDING` 状态。`complete` 表示该任务已完成查漏和匹配。中断任务可读取同修订的已有摘录，用户可显式提交新提取任务重试。
- `result.elements` 与 `result.courtPrefillElements` 继续提供表单候选。每条新候选以 `factIds` 引用已校验的事实，保留原文和来源区间。缺少确定匹配的事实在核对页保留，可由用户勾选追加进补充事实。采用建议时按原修订号保存，仍须显式校验确认。

#### D01 派生与缺项提示影响评估（FIX-3 / FIX-4，契约评审草案）

- 影响 `GET /ai-tasks/{taskId}` 的法院版成功提取结果，以及鸿蒙核对页。拟增加两个可选数组 `result.derivedElements` 和 `result.gaps`。旧客户端的 `readTask` 使用 `JSON.parse` 后按属性读取，能继续读取既有结构。新客户端对缺少这两个数组的历史结果使用空数组。权限、修订一致性、任务状态和保存格式沿用既有契约。
- `derivedElements` 项包含发布表单 `code`、规范化字符串 `value`、固定 `origin: "DERIVED"`、规则名 `rule` 及 `basedOn` 原文事实编号数组。时点规则附带 ISO 日期 `asOf`。期限起始日附带 `inferred: true`。核对页展示依据，候选初始不勾选。原文候选的 `INPUT` 和 UTF-16 证据校验继续独立使用。
- `gaps` 项包含已适用的发布字段 `path`、`label` 和 `reason`。`REQUIRED_MISSING` 按绑定模板的必填条件判断。`CONFIRM_DEFAULT` 仅用于名单中的可选是/否选择，并带 `defaultValue: "否"` 与 `origin: "DEFAULT"`，用户点选才采用。若诉讼费用或调解意愿在绑定版本标为选填，使用 `NOT_MENTIONED` 提醒人工填写。涉及必填与人工询问的项不带默认值。
- v2、v3 模板配置均有上述派生目标路径。借款日由已验原文引用与相应借款表述确定。v2 没有“是否主张利息”栏，金额规则可用明确表述“不主张利息”的已验事实。v3 诉讼费用和调解意愿为选填，管辖约定选项为“有、无”，因此管辖约定不提供固定值“否”。旧客户端忽略新增数组时，仍可核对原文事实，角色推导建议由新客户端显示。
- V5 的 `AI_TASK.result_json` 为 MySQL 原生 `JSON`。任务存储使用参数绑定写入 JSON，当前无应用层列长度限制或迁移需求，部署仍受 MySQL 文档／包大小配置约束。新增派生条目受规则数限制，缺项条目受绑定字段和每组最多 25 行的既有约束。部署库大结果写入和历史客户端设备联调待验证。
- 关联 SPEC-03 / AC03、SPEC-04 / AC04 与 T04、T15-D01。按 T14/T16-D01 的兼容责任由吕确认模板及契约影响，马协调 T04，陈和陶核对任务与客户端。此节及候选分支保留供评审，确认后才合并。
- `POST .../court-form-drafts` 针对旧模板绑定的指定已通过版本，需录入角色、来源 `VIEW` 及同版通过决定和冻结正文，请求体为 `templateVersionId`，请求头需 `Idempotency-Key`。201 返回普通新建草稿回执。同一操作者使用同键及同一源和目标重试会取得原回执，换源或目标时返回 `409 IDEMPOTENCY_KEY_REUSED`。目标须为当前开放的法院版发布模板。
- 此入口也支持把已保存草稿复制到精简版。请求额外提交 `expectedRevision`，要求来源为同一法院模板的旧发布版可编辑草稿、没有活动生成，且操作者具备创建权和来源 `VIEW`、`EDIT`。目标必须是当前已发布并选用的精简版。同键和同修订重放返回原创建回执，换源、目标或修订返回 `409 IDEMPOTENCY_KEY_REUSED`。新键指定旧修订返回 `409 REVISION_CONFLICT`。案情、有效字段及来源关联原子写入，复制后以新草稿的修订号重新校验和确认。
- 精简版以法院字段表中的 `claims.interest.requested` 标识。明确选择「是」才要求利息计算详情。未决定时可以保存旧稿带入的利息值，确认必须给出明确选择。低频开关允许留空，有条件明细按发布版规则检查。
- `GET .../court-form-source` 在生成来源关联的法院草稿指定版本上读取旧版核对资料，需新旧两份文书当前的 `VIEW`。200 返回旧版 `versionId`、`versionNo` 及冻结正文 `body`。不存在关联或可见性不足时返回 404。旧文仅存来源关联，法院出件使用新文书自己的同版审核结果。


#### D01、D09、D10 共用提取结果（待评审）

新任务沿用 `POST extraction-tasks`、`GET /ai-tasks/{taskId}`、任务状态及 `sourceRevision` 校验。已存储的历史结果保持可读。以下属性均通过现有 `result_json` 存储，无数据库迁移。

| 属性 | 含义 |
| --- | --- |
| `sourceFacts`、`coverage`、`complete` | 可核验的事实摘录与 UTF-16 区间、原文分段覆盖和任务完成标记。待处理段落仍为 `PENDING`。 |
| `elements`、`courtPrefillElements`、`derivedElements`、`gaps` | 分别保留合同及简表候选、法院字段候选、显式采用的派生建议和字段提示。候选 `factIds` 引用同一结果的事实。多个原文片段组成的合同文本可附带 `parts`。 |
| `fieldConflicts` | 每项包含字段 `path` 和带独立原文证据的 `candidates`，用户择一采用。 |
| `unmappedFactIds`、`pendingFactIds`、`narrativePath` | 未映射事实、尚未完成匹配的事实，以及绑定模板中可追加正文的字段。客户端逐条核验引文后供用户查看。尚待匹配的事实在本次结果中仅展示。 |
| `phase` | 任务检查点阶段，值为 `EXTRACT`、`AUDIT` 或 `MAP`。 |

部分失败时，且草稿修订及权限仍然有效，任务可返回已有检查点。客户端用现有草稿接口保存用户选择，之后按原流程校验并显式确认。新提取响应不再生成 D01 V3 账本，旧账本格式见下节历史记录。上线门槛见关联验收记录。

#### D01 V3 账本契约（历史 v1 响应）

定稿依据为项目负责人 2026-12-09 的指示，未经契约负责人评审。任何非测试环境开启开关之前，若字段还有变动须重新确认。三项新属性只在启用的 v3 法院版提取成功时返回。

| 已定稿 v1 的可选结果属性 | 结构与兼容行为 |
| --- | --- |
| `result.ledger` | 按绑定模板的具体字段路径记录唯一终态 `EXTRACTED`、`DERIVED`、`DEFAULT`、`ASK`、`CONFLICT` 或 `NOT_APPLICABLE`。适用行受模板和既有行上限控制，系统 ID 与引用结构由应用保留。证据应复用 `sourceFacts` 的事实编号，派生另存规则名、字段依赖和适用时点。未确认的派生和默认继续要求点选。 |
| `result.unusedEntities` | 日期、金额、币种、利率的值级去重结果以及真实原文区间。重复提及共用同一实体标识。冲突中的实体保留各自引用，用户核对前无自动填写值。 |
| `result.rejections` | 受控字段路径或组标识和拒绝原因码。日志只允许原因码计数。异常响应继续使用现有 `failureCode` 和状态，避免把原文或模型候选串入错误日志。 |

旧端读取 `elements`、`courtPrefillElements`、`sourceFacts`、`coverage`、`derivedElements`、`gaps` 等已知属性。兼容路径需继续投影现有数组，`derivedElements[].basedOn` 必须能在返回的 `sourceFacts` 中解析，`gaps` 沿用现有原因码。新字段缺失的历史结果沿用旧数组。关闭开关或使用 v1 响应模式时，读取曾由 v3 生成的任务也只展示现行字段，数据库原记录保持可读。旧端仍可通过现有缺项与候选数组核对，冲突值不进入可采用候选。

`ledger` 对象包含 `schemaVersion`、`templateVersion`、`templateDigest`、`asOfDate`、`summary` 及 `entries`。`schemaVersion` 固定为数字 1，`templateVersion` 固定为 `v3`，`asOfDate` 为 ISO 日期或 null。`summary` 分别统计 `extracted`、`derived`、`defaultPending`、`needsInput` 和 `conflict`，不适用字段不计入这五类。

每条 `entries` 记录包含 `path`、`state`、`value`、`needsConfirmation`、`evidence`、`basedOnFacts`、`basedOnPaths`、`rule`、`askKey`、`reasonCode` 和 `candidates`。存在冲突时 `candidates` 为不同的已核验候选值数组，对应证据仍在条目的 `evidence`。证据是由数字 `factId`、`start`、`end` 组成的对象，区间沿用原文 UTF-16 偏移。数字 ID 对应同一结果 `sourceFacts` 中的字符串 `F<编号>`，既有 `derivedElements[].basedOn` 继续使用这个字符串编号。`basedOnFacts` 是数字事实编号数组，`basedOnPaths` 是字段路径数组。`needsConfirmation` 仅对派生和默认建议为 true。`askKey` 指向对应 `gaps[].path`，仅对有兼容缺项条目的 `ASK` 填写。没有值、规则、追问键、原因或冲突候选时对应属性为 null，证据及依赖始终为数组。

`unusedEntities` 的各项包含 `type`、`normalized` 和单个 `evidence`。金额可带由原文支持的 `currency`。`rejections` 的各项包含 `path`、`stage`、`reasonCode` 和 `repaired`。日志记录数量和受控原因码，原文与字段值只存在于获授权的任务结果内。

`AI_TASK.result_json` 当前使用 MySQL 原生 JSON。v3 规格包含 80 个固定路径和 68 个重复项路径。按每组最多 25 行估算，账本最多 1,780 个具体路径，引用和实体提及随输入长度增长。如果在响应中同时内联 `sourceFacts`、账本引文和实体原文，最坏情况会重复保存同一案情。评审时需决定引用复用、序列化字节上限、超限降级方式，并在获准的 MySQL 与鸿蒙测试环境验证最坏情况。V3-6 将 1 MiB 作为 v3 结果 JSON 的 UTF-8 序列化上限。超出上限返回 `RESULT_VALIDATION_FAILED`，记录 `RESULT_TOO_LARGE` 原因码，不写入半成品。旧任务读取和 v1 链路沿用原行为。无需数据库迁移。

### 3.1 身份、模板与文书

| 方法与路径 | 请求 / 主要响应 | 权限与规则 | 追踪 |
|---|---|---|---|
| `POST /sessions` | 输入 `loginName`、`password`；返回 `accessToken`、`tokenType`、`expiresAt`。D01 首批部署的 `expiresAt` 固定返回 JSON `null`，表示会话无自动到期时间。 | 仅启用账户可登录；密码只经 HTTPS 发送，错误不区分敏感账号细节。 | SPEC-01 / AC01 |
| `DELETE /sessions/current` | 撤销当前会话；`204`。 | 只撤销当前会话。收到 `204` 后客户端清除该会话的安全存储记录，后续使用同一令牌返回 `401`。 | SPEC-01 / AC01 |
| `GET /me` | 返回当前用户 ID、可展示角色。 | 身份有效；不作为文书授权的替代。 | SPEC-01 / AC01 |
| `GET /templates` | 返回可选择的已发布模板及其版本、适用范围。 | 仅提供当前允许查看与使用的模板，具体适用性须人工核验。 | SPEC-02 / AC02 |
| `POST /documents` | 输入 `templateVersionId`；返回 `documentId` 与新 `versionId`、`versionNo`、`revision`、`DRAFT`。 | 需要创建权，模板须已发布且适用。D01 的 `CREATE` 要求有效账号具备录入角色。创建时同事务建立文书、首个草稿及创建人的查看、编辑、生成、导出四项授权。授权管理权单独授予，审核和导出继续受各自资格及版本状态约束。 | SPEC-01/02 / AC01/02；D-22 |
| `GET /documents` | 查询获授权文书列表、分页游标。 | 服务端过滤当前可见文书。 | SPEC-01/02 / AC01/02 |
| `GET /documents/{documentId}/versions` | 返回获授权的版本摘要列表。 | 无权者不返回历史正文或版本清单。 | SPEC-08 / AC08 |
| `GET /documents/{documentId}/versions/{versionId}` | 返回指定版本、当前 `revision` 及授权范围内内容。 | 文书查看权；核验版本属于文书。 | SPEC-01/02/08 / AC01/02/08 |
| `GET /documents/{documentId}/versions/{versionId}/form-fields` | 返回指定版本绑定的 `templateVersionId` 和按模板排序的 `fields`。每项包含 `code`、`required`，可带有 `label`、`hint`。D09、D10 公开原版字段可带 `group` 和 `options`，勾选字段沿用字符串值并校验是否属于选项。 | D01 须同时具备当前 `VIEW` 与 `EDIT`；按文书与版本归属校验，从版本绑定的已发布模板读取。 | SPEC-02/03 / AC02/03 |
| `GET /documents/{documentId}/versions/{versionId}/trace` | 返回该版本的模板版本、审核结果 / 意见和关联任务的非密钥配置；任务可分页。 | 当前文书查看权；核验版本归属。无记录时如实返回空值 / 空列表，不开放独立的管理审计。 | SPEC-07/08 / AC07/08；D-17 |
| `GET /documents/{documentId}/eligible-reviewers` | 返回该文书合格审核人的最小识别信息，支持分页。 | 向当前获准发起生成或送审者，以及具有该文书授权管理权的有效用户开放。候选账户须有效，具审核角色与必要文书权限，D01 候选须有该文书的 `VIEW` 与 `REVIEW`。提交时重新检查资格。 | SPEC-07 / AC07；D-17、D-23 |
| `PATCH /documents/{documentId}/versions/{versionId}/draft` | **REV**；可含 `factText`、`elements`、`manualBody`；返回新版本状态与 `revision`。 | 有编辑权、可编辑且无活动生成。D01 须同时具有当前 `VIEW` 与 `EDIT`。事实或要素/正文变更使既有确认失效并转 `DRAFT`。`manualBody` 仅用于终态版本派生的新草稿。 | SPEC-02/03/08 / AC02/03/08 |

D01 每次登录建立独立会话，鸿蒙端用平台安全存储保存令牌。应用重开后以当前会话校验结果决定能否恢复登录。账号停用使该账号已签发的全部会话失效，重新启用后须重新登录。应用收到 `401` 时清除相应令牌。 若注销响应超时，客户端可清除令牌并退出本地会话，服务端撤销结果须按未知处理。

`PATCH` 中省略的字段保持不变；`elements` 出现时替换该版本的整个要素集合，显式 `null` 仅在字段允许清空时有效。服务端不因一次部分更新清除其他内容。保存冲突时客户端保留本地编辑，不自动覆盖服务端内容。D01 随编辑触发自动保存，同一版本串行发送保存请求并使用当前 `expectedRevision`。仅本次成功提交的内容可标为已保存，保存期间的新编辑仍待保存。断网、超时或 `409 REVISION_CONFLICT` 时在当前进程按账号和版本保留输入，先获权读回最新服务器内容和修订号，必要时由用户合并后再提交。确认和生成等待所需内容保存成功。其他类型的触发方式按 Q-12 跟踪。

#### D01 鸿蒙工作台显示数据

- 正式 D01 流的 `POST /documents` 可选接收 `title`。标题去除首尾空白，空字符串或 JSON `null` 存为 `NULL`，最多 80 个 Unicode 字符。允许重名，拒绝控制字符。标题仅供应用内识别。创建结果、`GET /documents` 及 `GET /review-tasks` 增加 `title` 和 UTC `createdAt`。查询待办同时增加 `versionStatus`，原 `status` 继续表示审核任务状态。缺少标题时按文书类型和创建时间展示。
- `GET /documents` 的 `canEdit`、`canGenerate`、`canExport` 和 `canManageGrants` 按当前文书授权提供，用于展示操作。提交时各业务接口仍独立判权。指定版本读取附带可空 `activeGenerationTaskId`，便于返回文书时继续查询当前任务。
- `GET /admin/documents` 按既有 `limit`、`cursor` 返回当前持有 `MANAGE_GRANTS` 的 D01 文书。每项仅含 `documentId`、`title`、`createdAt`，只有同时持有 `VIEW` 才返回标题。响应还包含 `nextCursor` 和当前账号是否具备审计角色的 `canReadAudit`。
- `PUT /admin/documents/{documentId}/grants/by-login/{action}` 接收精确的 `loginName` 和布尔值 `active`，返回实际确认的 `active` 与是否发生变化的 `changed`。账号名称只放在请求正文。服务端先判定文书管理权，精确匹配后以现有顺序锁定双方账号并复查，向已停用账号授予时返回通用 404，已停用账号仍可被撤权。已有授权状态的重复提交不产生新审计。原 UUID 路径继续供旧客户端使用。
- 已授权的文书授权审计响应增加 `actorLoginName` 和 `accountLoginName`，沿用独立审计角色及同文书 `MANAGE_GRANTS` 的交集。相关 T09、T11-D01、T13 与 SPEC-01/02/05/07/09/10、AC01/02/05/07/09/10。

### 3.2 提取、确认与模型任务

| 方法与路径 | 请求 / 主要响应 | 权限与规则 | 追踪 |
|---|---|---|---|
| `POST /documents/{documentId}/versions/{versionId}/extraction-tasks` | **REV + IDEM**；返回 `taskId`、`EXTRACT`、状态、`sourceRevision`。 | D01 新建提取任务须有当前 `VIEW` 与 `GENERATE`；同键同请求重放按第 1 节。提取从已保存输入建立快照；结果为候选，不能自动覆盖现有确认信息。输入改变时旧结果不可采用。 | SPEC-03 / AC03 |
| `POST /documents/{documentId}/versions/{versionId}/validations` | **REV**；返回 `valid` 与缺项 / 已识别冲突的字段代码、位置和提示。 | D01 检查须有当前 `VIEW` 与 `EDIT`。按绑定的已发布模板检查；不声称发现所有事实或法律问题。 | SPEC-04 / AC04 |
| `POST /documents/{documentId}/versions/{versionId}/confirmations` | **REV**；返回 `snapshotId`、`CONFIRMED`、新 `revision`。 | 必须已保存且检查通过。D01 须有当前 `VIEW` 与 `EDIT`，目标为 `DRAFT` 且无活动生成。短事务复查会话、权限、归属、`expectedRevision`、状态和绑定模板规则，写入不可变确认快照、当前指针、`CONFIRMED` 与新 `revision` 后提交。以当前修订号重复确认已确认版本返回 `409 ILLEGAL_STATE`。 | SPEC-03/04 / AC03/04 |
| `POST /documents/{documentId}/versions/{versionId}/generation-tasks` | **REV + IDEM**；输入 `snapshotId`、`reviewerId`，返回 `taskId`。 | D01 新建任务须有当前 `VIEW` 与 `GENERATE`；同键同请求重放按第 1 节。确认快照须是当前有效指针且无活动生成，提交时重新检查指定审核人当前账户、角色和文书权限；成功后系统事务内创建待审版本和审核任务。 | SPEC-05/06/07 / AC05/06/07 |
| `POST /documents/{documentId}/versions/{versionId}/generation-tasks/{taskId}/retries` | **REV + 新 IDEM**；输入当前 `snapshotId`、`reviewerId`；返回新 `taskId`。 | D01 新建重试任务须有当前 `VIEW` 与 `GENERATE`；重复提交同一重试请求按第 1 节。原任务为失败或超时，快照未变且无活动生成；新任务关联原任务。费用和外部重复调用风险须在真实调用前确认。 | SPEC-05 / AC05 |
| `GET /ai-tasks/{taskId}` | 返回当前状态、必要的非敏感错误；获权者可获取提取候选或生成结果摘要。 | 重新检查任务所属文书的当前权限；仅请求人不自动获得已撤销的文书访问权。 | SPEC-03/05/06 / AC03/05/06 |

模型调用被禁用时，不应创建假成功结果。生成结果违反绑定模板的栏目约束时，任务持久化为 `FAILED`，查询返回 `422 RESULT_VALIDATION_FAILED`。其他受理后的失败和超时通过任务状态反映。真实模型默认不启用，是否允许调用由用户单独决定；已领取任务崩溃后不自动重发。

### 3.3 人工直送审、审核、修订与导出

| 方法与路径 | 请求 / 主要响应 | 权限与规则 | 追踪 |
|---|---|---|---|
| `POST /documents/{documentId}/versions/{versionId}/review-submissions` | **REV**；输入 `snapshotId`、`reviewerId`；返回 `reviewTaskId`、`versionId`、`PENDING_REVIEW` 和新 `revision`。 | D01 须有当前 `VIEW`、`EDIT` 与 `GENERATE`。接受首稿及派生草稿的当前已确认快照，按绑定模板及已确认要素冻结正文，并在同一事务核验审核资格、创建任务。版本读回中的 `reviewTaskId` 对应已冻结的审核任务。`manualBody` 仍仅允许终态派生草稿写入。模型生成成功时由后台事务创建审核任务。 | SPEC-06/07/08 / AC06/07/08 |
| `GET /documents/{documentId}/review-management/open-tasks` | 分页返回同一文书开放待审任务的最小信息。 | 仅当前有效且具有该文书授权管理权的用户可查询。只返回 `OPEN` 任务且版本为 `PENDING_REVIEW`，正文及独立审计权仍需分别授予。 | SPEC-07/10 / AC07/10；D-23 |
| `GET /review-tasks` | 查询当前用户获授权的分配任务，支持状态和分页。 | 不显示他人的任务；撤销文书权后不返回正文。 | SPEC-07 / AC07 |
| `POST /review-tasks/{reviewTaskId}/decisions` | **REV**；输入 `decision`、`opinion`；返回绑定版本的结论与新 `revision`。 | 版本待审、用户具有审核角色及该文书所需权限且本人被分配。D01 须有当前 `VIEW` 与 `REVIEW`；`REJECTED` 时 `opinion` 非空。 | SPEC-07 / AC07 |
| `POST /review-tasks/{reviewTaskId}/reassignments` | **REV**；输入新 `reviewerId`、非空 `reason`；返回同一任务 / 版本、当前审核人和新 `revision`。 | 有效账户且具有该文书授权管理权；版本 `PENDING_REVIEW`、任务 `OPEN` 且尚无决定；目标账户有效、有审核角色及必要文书权限。改派、版本修订号及去敏审计同事务；不自动授权或赋予正文权。 | SPEC-07/08 / AC07/08；D-17 |
| `POST /documents/{documentId}/versions/{versionId}/revisions` | **REV**；返回新 `versionId`、新 `versionNo`、`DRAFT`、`revision`。 | D01 须有当前 `VIEW` 与 `EDIT`。从已通过或已退回版本派生；新版本不继承审核结论，原版本和意见不变。 | SPEC-08 / AC08 |
| `POST /documents/{documentId}/versions/{versionId}/exports` | 成功返回 DOCX 二进制流；失败在响应开始前返回 JSON 错误。 | 检查当前导出权，以及**该版本**的 `APPROVED` 状态和同版通过决定；开始写出前再次检查。D01 按下表执行独立导出判定；文件名包含类型和版本号。 | SPEC-09 / AC09 |

DOCX 的 `Content-Type` 为 `application/vnd.openxmlformats-officedocument.wordprocessingml.document`；使用安全的 `Content-Disposition` 文件名和 `Cache-Control: no-store`。服务端生成和服务端写出记录不能证明客户端已保存；流开始后出错不能再改写 HTTP 状态，客户端应提示失败并允许经授权重试。

#### D01 导出判定顺序

导出路由按下列顺序处理，适用于请求入口；写出前复查失败时也用同一规则。仅持有 `EXPORT` 可按已知 ID 导出合格的指定版本。列表、版本正文与追踪各自校验 `VIEW`。

| 顺序 | 条件 | 响应 |
|---|---|---|
| 1 | 会话无效 | `401 UNAUTHENTICATED` |
| 2 | 文书或版本不存在、版本归属不符，或对该文书同时缺少 `VIEW` 和 `EXPORT` | 同形去敏 `404 NOT_FOUND`，仅有文书授权管理权时同样如此 |
| 3 | 指定版本可见且缺 `EXPORT` | `403 ACTION_FORBIDDEN` |
| 4 | 有 `EXPORT`，但指定版本未通过或缺同版通过决定 | 仅有 `EXPORT` 返回同形去敏 `404 NOT_FOUND`；同时有 `VIEW` 返回 `409 ILLEGAL_STATE` |
| 5 | 有 `EXPORT`，且指定版本已通过并有同版通过决定 | 允许该版 DOCX，写出前核验仍有效后才发送文件字节 |

拒绝响应只返回去敏 JSON。文件流开始后的撤权处置按 Q-19 和 T04 P1 / 8 跟踪。

### 3.4 管理与审计

下列是 FR10 的接口方向，字段、账户完整生命周期及模板发布审批尚未定稿，不能据此增加未经评审的注册、重置密码或通知流程。

| 方法与路径 | 主要用途 | 权限与边界 |
|---|---|---|
| `GET /admin/accounts`、`PATCH /admin/accounts/{accountId}` | 查看授权范围内账户，拟支持经确认的状态 / 角色维护。 | 单独账户管理权；不得返回密码哈希或令牌；细节待 Q-11。 |
| `PUT /admin/documents/{documentId}/grants/{accountId}/{action}` | 设置该文书的动作授权 `active` 状态。 | 需要文书授权管理权；写入和撤销后记录审计，撤权保留历史，创建人已撤销的权限不会因其创建人身份自动恢复。 |
| `POST /admin/templates/{templateId}/versions` | 为模板创建新版本，提交来源、适用范围、字段规则和栏目定义。 | 模板管理权；已发布或已被引用的旧版本不可覆盖，专业内容仍需核验。 |
| `POST /admin/template-versions/{templateVersionId}/publications` | 发布经评审的模板版本。 | 模板发布权限与审批过程待确认；发布操作留审计。 |
| `GET /admin/audit-events` | D01 试点按单份文书查询授权变更。必填 `documentId`，可选 UTC `from`（包含）、`to`（排除）、`limit`（1–100，默认 20）和 `cursor`。 | 需要独立的审计读取角色和该文书当前有效的 `MANAGE_GRANTS`。只返回 `DOCUMENT_GRANT_CHANGED` 元数据，不返回凭据、正文或其他文书的审计。 |

D01 授权审计的 `data` 包含 `events` 和 `nextCursor`。记录含 `eventId`、`actorId`、`documentId`、`accountId`、`grantAction`、`previousActive`（可空）、`newActive`、`result`、`occurredAt` 和 `requestId`（可空）。按时间和事件 ID 倒序分页。后续分页使用同一文书及时间范围，每页重新校验当前会话、角色和文书授权。

## 4. 关键请求与响应字段

以下为核心业务的字段契约；所有 ID 均为 UUID 字符串，`revision` / `expectedRevision` 为非负整数。表外的模型参数、模板专业字段和管理操作细则仍需评审。

| 操作 | 请求体中的必需字段 | `data` 中的主要响应字段 |
|---|---|---|
| 登录 | `loginName`、`password` | `accessToken`、`tokenType`、`expiresAt`。D01 首批部署保留 `expiresAt` 键，值为 `null`。 |
| 创建文书 | `templateVersionId` | `documentId`、`versionId`、`versionNo`、`status`、`revision`；成功 `201`。 |
| 读取版本 | 无请求体 | `documentId`、`versionId`、`versionNo`、`revision`、`status`、`templateVersionId`、`parentVersionId`（可空）、`currentSnapshotId`（可空），以及获权时的 `factText`、`elements`、`body`。`body` 可以为空。 |
| 读取版本追踪 | 无请求体；关联任务可使用 `limit` / `cursor` 分页。 | `documentId`、`versionId`、`templateVersionId`、`review`、`tasks`、`nextCursor`。`review` 在无任务时为 `null`；否则含 `reviewTaskId`、任务 `status` 和可空 `decision`，后者含 `decisionId`、`decision`、`opinion`、`decidedAt`。`tasks` 为该版本关联模型任务数组，每项含 `taskId`、`kind`、`status` 和可空 `modelConfig`；其非空配置只含实际记录的服务商、模型 ID 及安全参数，不含密钥、提示词、完整正文或上游原始响应。无任务返回空数组；每页重复版本 / 模板 / 审核摘要，`nextCursor` 为空表示结束。 |
| 查询合格审核人 | 无请求体；可使用 `limit` / `cursor` 分页。 | `reviewers` 数组，每项仅含 `reviewerId` 和用于选择的 `displayName`；`nextCursor` 为空表示结束。候选结果可能过期，不代替提交时的服务端资格检查。 |
| 查询开放待审任务 | 无请求体；可使用 `limit` / `cursor` 分页。 | `tasks` 数组，每项仅含 `reviewTaskId`、`versionNo`、当前 `reviewerId` 和当前版本的 `revision`。无记录时返回空数组，`nextCursor` 为空表示结束。结果排除 `versionId`、正文、事实、审核意见、模型配置及独立审计记录。 |
| 保存草稿 | `expectedRevision`；另需至少一个允许修改的字段 `factText`、`elements` 或 `manualBody`。 | `versionId`、`status`、新的 `revision`；只有来源为终态版本的新草稿可输入 `manualBody`。 |
| 创建提取任务 | `expectedRevision`，以及请求头 `Idempotency-Key`。 | `taskId`、`kind=EXTRACT`、`status`、`sourceRevision`。 |
| 检查 / 确认 | 均需 `expectedRevision`。 | 检查返回布尔 `valid` 和 `issues` 数组；每项含 `code`、`fieldCode`（可空）、`message`，可含安全的位置。确认成功返回 `snapshotId`、`status=CONFIRMED`、新的 `revision`。 |
| 创建 / 重试生成 | `expectedRevision`、`snapshotId`、`reviewerId`，以及请求头 `Idempotency-Key`；重试路径还包含来源 `taskId`。 | `taskId`、`kind=GENERATE`、`status`；重试返回的新任务还应能追溯 `previousTaskId`。 |
| 查询任务 | 无请求体。 | 公共字段见第 2 节。成功的 `EXTRACT` 在 `result` 中返回 `sourceRevision` 和 `elements`；成功的 `GENERATE` 返回 `versionId` 和 `reviewTaskId`，正文经版本读取接口取得。失败或超时返回安全的 `failureCode`。领取令牌和密钥永不返回。 |
| 人工直送审 | `expectedRevision`、`snapshotId`、`reviewerId`。 | `reviewTaskId`、`versionId`、`status=PENDING_REVIEW`、新的 `revision`。 |
| 审核决定 | `expectedRevision`、`decision`；`REJECTED` 时 `opinion` 必需且非空。此处 `expectedRevision` 是待审**版本**的修订号。 | `reviewTaskId`、`decisionId`、`versionId`、与决定相同的版本 `status`、新的 `revision`。 |
| 改派待审任务 | 待审版本的 `expectedRevision`、新 `reviewerId`、非空 `reason`；原因不得包含秘密或完整文书正文。 | `reviewTaskId`、`versionId`、当前 `reviewerId`、`taskStatus=OPEN`、`status=PENDING_REVIEW`、新的 `revision`；不返回正文。 |
| 派生版本 | 来源终态版本的 `expectedRevision`。 | `documentId`、新 `versionId`、`parentVersionId`、新 `versionNo`、`status=DRAFT`、新版本的 `revision`；成功 `201`。 |

字段内容须做长度、类型、模板和权限校验；暂定的字符上限和意见长度须待 Q-05 及需求评审，不在此伪定数值。对于需要机器读取的 `code`，客户端依赖稳定代码而不匹配可变化的提示文字。

改派不改变正文、`versionNo` 或任务标识；当前审核人、版本 `revision` 与包含原 / 新审核人、操作者、时间和原因的去敏审计在同一事务中更新。审核决定与改派按同一版本修订号及锁顺序竞争；相同原始修订号的并发写入最多一个成功。改派后原审核人不再满足本人分配条件。管理端通过同一文书的受限查询获取候选及开放任务信息，再以查询到的 `revision` 提交 `expectedRevision`。查询按当前权限和文书 ID 过滤，每次分页继续判权，游标绑定所查询的文书。已有查询结果或游标不代表当前授权。具体拒绝响应沿用第 6 节。

## 5. 端到端示例（格式演示，字段均为虚构）

### 5.1 保存草稿

`PATCH /api/v1/documents/{documentId}/versions/{versionId}/draft`

```json
{
  "expectedRevision": 3,
  "factText": "示例事实：甲方在约定日期向乙方交付物品。",
  "elements": [{"code": "example_field", "value": "示例值", "source": {"kind": "MANUAL"}}]
}
```

`200`：`{"requestId":"req-demo-01","data":{"versionId":"<version-uuid>","status":"DRAFT","revision":4}}`。字段 `example_field` 仅用于说明 JSON 形状，并不是任何法律文书的已确认字段。

### 5.2 确认后创建生成任务

确认接口请求 `{"expectedRevision":4}`；检查通过后示例响应为 `{"requestId":"req-demo-02","data":{"snapshotId":"<snapshot-uuid>","status":"CONFIRMED","revision":5}}`。

`POST /api/v1/documents/{documentId}/versions/{versionId}/generation-tasks`，请求头示例 `Idempotency-Key: demo-generate-001`：

```json
{
  "expectedRevision": 5,
  "snapshotId": "<snapshot-uuid>",
  "reviewerId": "<reviewer-uuid>"
}
```

`202`：`{"requestId":"req-demo-03","data":{"taskId":"<task-uuid>","kind":"GENERATE","status":"QUEUED"}}`。重复同一请求与键返回同一任务；若同一版本已有其他活动生成，则返回冲突。随后通过 `GET /ai-tasks/{taskId}` 查询，成功时再读取指定版本及审核任务；不能把 `202` 当作生成已成功。

### 5.3 审核退回

`POST /api/v1/review-tasks/{reviewTaskId}/decisions`：

```json
{"expectedRevision": 7, "decision": "REJECTED", "opinion": "示例意见：请核对事实描述。"}
```

有审核角色、当前文书授权且被分配的审核人才可执行；响应返回同一版本的 `REJECTED`、结论标识和更新后的 `revision`。需修改时另派生新版本。

## 6. 错误、冲突和重试

| HTTP | `error.code` / 任务 `failureCode` 示例 | 客户端建议处理 |
|---|---|---|
| 400 | `INVALID_REQUEST`、`IDEMPOTENCY_KEY_REQUIRED` | 检查必填字段、数据形状与幂等键，不自动重复提交。 |
| 401 | `UNAUTHENTICATED` | 清理失效会话并重新认证；不保存密码或令牌到日志。 |
| 403 | `ACTION_FORBIDDEN` | 已能确认可见但无该动作权限时提示无权；不返回正文。 |
| 404 | `NOT_FOUND` | 资源不存在或请求人既无该资源所需查看权、也无本次操作所需管理权限时统一处理，避免泄露存在性；持文书授权管理权不自动获得正文查看权。D01 导出按 [§3.3 的导出判定顺序](#d01-导出判定顺序)处理。 |
| 409 | `REVISION_CONFLICT`、`ACTIVE_TASK_EXISTS`、`IDEMPOTENCY_KEY_REUSED`、`ILLEGAL_STATE` | 保留本地输入；获权后刷新状态并由用户处理。只有当前有查看权时才返回安全的当前修订号或活动任务 ID。 |
| 422 | `VALIDATION_FAILED`、`TEMPLATE_NOT_APPLICABLE`、`REJECTION_REASON_REQUIRED`、`REVIEWER_INELIGIBLE`、`RESULT_VALIDATION_FAILED` | 显示安全提示；生成任务查询遇到 `RESULT_VALIDATION_FAILED` 时按失败终态处理。对不存在及不合格的候选人使用相同资格错误，不泄露其他账号信息。 |
| 429 | `RATE_LIMITED` | 如限流启用，按响应的安全提示延后；不能自动重发可能计费的模型请求。 |
| 503 | `MODEL_DISABLED`、`SERVICE_UNAVAILABLE` | 真实模型未授权、费用保护未落实或服务不可用时提示并保留输入；不启用付费兜底。 |
| 500 | `INTERNAL_ERROR` | 展示请求 ID，记录去敏日志；不返回堆栈或上游原始内容。 |
| 任务终态 | `STALE_INPUT`、`MODEL_TIMEOUT`、`PROVIDER_ERROR`、`OUTCOME_UNKNOWN`、`RESULT_VALIDATION_FAILED`、`PERMISSION_REVOKED`、`REVIEWER_INELIGIBLE` | 查询任务并显示可理解的失败；提交待审结果前审核人不再合格时不创建待审成品。生成失败后只有在确认快照未变、无活动任务且用户决定重试时才创建新任务。 |

一个模型调用已经在途时，本地超时、撤权或网络断开不能保证外部服务停止处理或不计费。超时后的迟到结果不改变本系统终态；对于输出流，无法收回已发出的字节。

## 7. 版本兼容和契约验证

`/v1` 内允许经评审新增可选响应字段；客户端应忽略未知字段，并对未知状态显示安全的通用提示而非误判通过。删除或改变既有字段语义、权限、状态含义属于破坏性变更，需更新 Spec / ADR 并评审，必要时使用新主版本；旧版本何时退役由团队决定。

联调前按本清单形成 OpenAPI 或等价可机器验证的契约，并验证：状态 / 字段与[数据设计](data-design.md)一致；FR01–FR10 均可追踪；所有请求在不同权限、冲突与失败条件下符合 Spec；示例不包含真实信息。契约测试、鸿蒙联调和模型调用目前均**未执行**。


## MVP-3 V3 增量

以下路由沿用 HTTPS、统一响应包及文书授权。版本路由前缀为 `/api/v1/documents/{documentId}/versions/{versionId}`。旧客户端带 `reviewerId` 的生成送审请求继续按原契约处理。

| 路由 | 请求 | 结果 |
|---|---|---|
| `POST /api/v1/accounts` | `loginName`、`password` | `202` 与 `PENDING_ACTIVATION`。新账号停用且无角色，重复提交不修改原账号 |
| `POST …/generation-previews` | `expectedRevision`、`snapshotId` | `200`，以确认快照投影模板栏目并读回已保存的正文编辑，零模型调用 |
| `POST …/generation-tasks` | `expectedRevision`、`snapshotId`、`mode: PREVIEW`，带幂等键 | 受预算控制的预览任务。由 `GET /api/v1/ai-tasks/{taskId}` 读取候选，无审核任务副作用 |
| `PATCH …/draft` | `expectedRevision`、`draftSnapshotId`、`draftSections` | 保存模板允许编辑的栏目，修订号前进，复用有效的确认快照。事实变动通过原草稿字段保存并重新确认 |
| `POST …/review-submissions` | 最新 `expectedRevision`、`snapshotId`、`reviewerId` | 事务中冻结同版正文并进入待审核 |
| `GET /api/v1/documents/{documentId}/versions` | 可选 `beforeVersion` | 按版本号倒序返回最多 20 个版本及其审核意见 |
| `POST …/revisions` | 终态来源的 `expectedRevision` | 从最新通过或退回版派生草稿。重复请求读取已派生的可编辑版本 |

两种预览结果包含 `snapshotId`、`sourceRevision` 以及有序的 `sections`，每项含 `code`、`title`、`text` 和 `editable`。过期预览拒绝读取，草稿写入仍须通过修订号、快照和可编辑栏目的检查。D01 法院版的结构化字段来自确认快照，AI 只改写该版式允许的其他事项。D09、D10 按绑定的发布配置渲染文本栏目。

## 文书永久删除

启用永久删除后，普通文书和授权管理列表返回 canDelete。删除入口为 DELETE /api/v1/documents/{documentId}，无需请求体。服务使用当前会话确认创建人或文书级 MANAGE_GRANTS，当前只有其他权限且可见的调用方返回 403，不可见或不存在返回 404。

成功返回无正文的 204。源文书仍有独立派生件时返回 409 DOCUMENT_HAS_DERIVATIVES；正在执行生成或导出时返回 409 DOCUMENT_BUSY。提交后，目标的全部版本、审核、导出、任务和文书审计均不可读取。删除失败不提交部分业务变更。
