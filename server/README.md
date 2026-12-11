# 服务端开发入口

服务端使用 Java 21 / Spring Boot 4.1.2。D01 提供会话、文书授权、普通表单、模型任务、审核与指定版本 DOCX 导出，按部署配置启用。默认仅监听 `127.0.0.1`；局域网使用前必须完成 HTTPS、证书信任和安全评审。

## 构建与测试

在仓库根目录执行 `pwsh -NoProfile -File scripts/build.ps1 -Module server`；该命令使用离线 Maven。测试会在本机回环地址短暂启动服务，不连接数据库或外部模型。Surefire XML 报告位于 `target/surefire-reports/`。JUnit 5.13.4 与 Surefire 3.5.4 为测试工具组合；本工程未使用依赖 JUnit 6 的 Spring Test 扩展。

可选 `coverage` profile 使用 JaCoCo 0.8.13：在仓库根目录运行 `mvn -o -B -ntp -Pcoverage -f server/pom.xml verify`。本机已按授权准备依赖并成功生成 `target/site/jacoco/`；其他电脑须各自准备缓存。根目录的 `python scripts/check-java-reports.py` 检查 Surefire 确有执行及覆盖率报告非空；报告范围只是当前工程代码，不代表业务验收。

JaCoCo 报告记录 Surefire 的覆盖率。联合启用 `coverage,mysql-integration` 时，Failsafe 的结果另见 `target/failsafe-reports/`，不会覆盖普通测试的执行数据。

## 当前安全边界

`FailClosedAuthenticationFilter` 仅允许显式启用的 HTTPS 会话、导出和 D01 业务路径。各业务服务在短事务内检查会话及当前动作权限。

`IdempotencyKey.isValid` 仅检查契约要求的键格式，不实现持久化幂等、权限或事务。`SimulatedModelAdapter` 是必须显式实例化的本地固定样本，不接收文书正文、不访问网络、不创建任务，其输出和各情形均标识为模拟。它不能证明真实模型效果，也不能直接当作业务任务成功结果。

`DraftPatchMerger` 按 D01 契约区分字段省略与显式空值、整体替换 `elements` 并报告内容是否变化；它只处理内存值及防御性复制。调用者必须要求至少一个可修改字段、验证字段是否允许清空及 `manualBody` 是否适用，并在数据库事务内复核当前身份、权限、归属、修订与状态，在真实内容变化时处理确认失效。本组件不是保存接口、事务或业务验收通过的证据。

## 数据库迁移边界

服务正常启动不配置数据库、不自动连接或迁移。Maven 的 `database-migration` profile 定义了 Flyway 12.4.0 和 MySQL 驱动入口，未绑定到默认生命周期。需要专用数据库、权限和明确操作授权后，成员才可在私密环境注入 `LEGAL_DB_URL`、`LEGAL_DB_USER`、`LEGAL_DB_PASSWORD` 并由负责人评审、执行迁移。URL 不含凭证，密码不写入命令行、仓库或日志。`clean` 默认禁用，不自动创建 schema 或对已有库执行 baseline。


## D01 业务接线

- 确认隔离 MySQL 已依序应用 V5、V6、V7 并通过 Flyway 校验，再复用原有数据库 TLS、应用 HTTPS 和角色配置。启用 `legal.auth.enabled=true` 后，额外配置 `legal.d01.flow.enabled=true` 和 `legal.d01.template-version-id`。后者为完成可信登记并正式发布的确切 UUID。普通新建仅接收该发布版本。

### D01 民间借贷法院版

1. 核对 [法院原件与 SHA-256](../docs/00-project/source-inventory.md#d01-法院公开模板)，在 Word 或 WPS 中将旧式 DOC 另存为 DOCX。用已有 Python 和 lxml 运行 `python scripts/prepare-d01-court-template.py "<原件.doc>" "<转换件.docx>" "<本地候选目录>"`。候选目录产生配置 JSON 和以 SHA-256 命名的 DOCX。每次确认的是这一份派生文件及其配置，二者均要留存。 法院版 v2 在制作命令中加上 `--layout-v2`，使每位当事人在出件中保留自然人和法人两种原表行，仅填适用的一行，并让具状人和日期分行。用 v2 各自的版本 UUID、配置摘要和 DOCX 摘要登记。未选择该选项的历史法院版沿用其既有渲染规则。
2. 使用虚构数据验证 `D01CourtDocxTest,D01ExportHttpTest`。将 `D01_COURT_CANDIDATE` 指向候选目录，运行 `mvn -o -B -ntp -f server/pom.xml "-Dtest=D01CourtDocxTest,D01ExportHttpTest" test`。候选目录会生成短件、长件和 HTTPS 下载样例。
3. 在获准隔离库评审并执行 V7。核对模板来源与适用范围，并按下文准备可信发布登记。按既有发布流程为 `d01-private-loan-court-form` 申请独立版本 UUID。部署设置 `legal.d01.court-template-directory` 指向受控资产目录，并把 `legal.d01.template-version-id` 切到该发布 UUID。将历史已发法院版资产继续保留在此目录。回退时把新建选择切至获准的既有模板。
- 账号须分别具备已配置的录入角色和审核角色。经现有授权流程取得指定文书管理权的人员通过既有授权 API 为审核人设置该文书的 `VIEW` 与 `REVIEW` 权。创建人继续使用 D-22 的四项初始权。
- 真实模型开关与预算沿用 [MVP-3 V3 部署配置](#mvp-3-v3-部署配置)。每次调用前持久预留一次额度，超时和结果未知也计入额度。
- 鸿蒙首页连接项目 HTTPS，确保当前运行环境支持传输层的 PATCH 实现，并具备系统保存及 DOCX 打开应用。待办通过后，回到该版本刷新状态并下载。 [当前落地与验收状态](../docs/06-quality/t07-d01-integration-report.md#2026-12-02-d01-滚动进度与普通表单)

#鸿蒙包可在发行时为 `default_service_origin` 字符串资源配置项目 HTTPS 地址。保留空值时，首次从登录页的「服务设置」录入部署地址。设备须信任服务端证书。旧版未绑定地址的会话更新后重新登录。授权管理员使用对方实际登录使用的账号名称。部署及联调仍使用虚构或脱敏数据。

#### 法院版 v3 精简填写

- 运行 `python scripts/prepare-d01-compact-template.py "<已归档的 v2 候选目录>" "<新的本地 v3 候选目录>"`。脚本核对 v2 Word 资源摘要后复用原文件，生成 v3 配置和相同摘要的 DOCX。v3 需分配独立发布 UUID，并按 D-33／D-37 登记新的配置摘要和原资源摘要。
- 在已批准的隔离库依序执行并核对 [V10](src/main/resources/db/migration/V10__d01_compact_draft_copy.sql)，再更新后端。以 `D01_COURT_CANDIDATE` 指向 v2 临时副本、`D01_COURT_COMPACT_CANDIDATE` 指向 v3 候选，运行 D01 复制和导出回归。v3 发布后用 `D01_TEMPLATE_VERSION_ID` 切换新建选择，保留 v2 发布记录和资源。回退可切回 v2，已绑定 v3 的版本继续按 v3 读取。

### 公开原版 DOCX 候选

- D01 v7 保留法院署名栏标题及独立日期行，签署人姓名后省去签署方式。使用 `scripts/prepare-d01-compact-template.py` 的 `--signature-name-only <法院原件.doc>` 生成候选，验收时设置 `D01_COURT_V7_CANDIDATE`。
- 合同候选命令附加 `--polished-display` 生成 D09 v5 与 D10 v4。D09 将已填写的交付批次段落保留在同一页，D10 仅清除两处独立的「（示范文本）」字样。

- D01 v6 在既有 v5 字段基础上恢复日期独立成行。用同一份归档 v2 配置和公开法院原件运行 `scripts/prepare-d01-compact-template.py`，选项为 `--narratives-with-signature-date-line <法院原件.doc>`。生成文件保存在受控模板目录。配置摘要需与 `d01-v5-field-spec.json` 中 v6 的登记绑定核对。将 `D01_COURT_V6_CANDIDATE` 指向候选目录可运行提取和签署回归。
- D09 v4 沿用已核验的 WPS 原件和 Word 转换基准。使用下述合同候选命令并附加 `--preserve-d09-pagination` 可重建 D09 v4，D10 继续生成原版 v3。

- D01 v4 沿用 v3 精简字段及受控法院版资源。运行 `python scripts/prepare-d01-compact-template.py "<已归档的 v2 候选目录>" "<新候选目录>" --original-signature`，生成 v4 配置及带原版署名段落的 DOCX。环境变量 `D01_COURT_SIGNATURE_CANDIDATE` 可指向该目录运行字号、双具状人及 HTTPS 下载回归。
- D09、D10 v3 的候选配置和摘要绑定的 DOCX 随服务端打包。D09 基准是公示 WPS 原件的已归档 Word 转换件，D10 基准是公开 DOCX 原件。可用 `python scripts/prepare-original-contracts.py "<D09 原件.wps>" "<D09 归档转换件.docx>" "<D10 原件.docx>" "<新候选目录>"` 重建。D09 原表保留两行标的物空位，支持逐格填写最多 25 行。D10 交割单保留全部原表行。
- 送审前显示固定条文及确认后的逐项值。普通预览及 AI 预览沿用当前确认快照，AI 预览只处理补充约定。指定版本导出仍使用 DOCX MIME 类型和已发布的模板摘要。
- 按 D-37 为三个候选分别登记新 UUID、配置及资源摘要，再切换对应的 `D01_TEMPLATE_VERSION_ID`、`D09_TEMPLATE_VERSION_ID`、`D10_TEMPLATE_VERSION_ID`。保留旧发布记录和资源。回退时恢复原选用 UUID。模板切换后用 Word 和 MatePad WPS 逐页复核虚构短件和长件。遇到阅读器替换原字体时，记录字体和位置，补齐获准使用的字体再验收。

## 马到徐的迁移与 HTTPS 配置

部署前由获准的迁移账号在目标隔离库核对 Flyway 历史，按现有历史依序应用 [V5 任务迁移](src/main/resources/db/migration/V5__d01_model_tasks.sql) 和 [V6 审核正文迁移](src/main/resources/db/migration/V6__review_body.sql)，完成后运行 Flyway 校验。先检查 `DOCUMENT_VERSION.active_generation_task_id` 无悬空记录。旧的正文冻结实验分支也曾使用 V5，两个迁移文件有相同编号。部署包使用此处链接的 V5 和 V6，已执行脚本保持原样。迁移账号与应用的 DML 账号分别配置。 [迁移入口](src/main/resources/db/migration/README.md)

获准启用候选服务时可选择 `d01-backend` profile。通过既有受控方式配置 `LEGAL_DB_URL`、`LEGAL_DB_USER`、`LEGAL_DB_PASSWORD`。连接字符串使用 `sslMode=VERIFY_IDENTITY`，JVM 需信任数据库 CA。候选监听地址和端口由 `D01_HTTPS_ADDRESS`、`D01_HTTPS_PORT` 提供。证书 PKCS12 路径与密码分别使用 `D01_HTTPS_KEYSTORE`、`D01_HTTPS_KEYSTORE_PASSWORD`。设置 `D01_TEMPLATE_VERSION_ID` 为确切发布 UUID，并用 `D01_INPUT_ROLES`、`D01_REVIEWER_ROLES` 指定对应的部署角色。该 profile 默认关闭模板发布。

D01 授权审计按需设置 `D01_GRANT_AUDIT_ROLE`，例如为隔离测试设置 `D01_GRANT_AUDITOR`。通过已有角色登记给获准账号单独分配该角色。查询同时要求该账号持有目标 D01 文书当前有效的 `MANAGE_GRANTS`，并复用已有 V3 审计表，部署无需变更迁移脚本。

由部署方通过受控文件提供每个版本的登记。登记 JSON 包含 `templateVersionId`、`publisherAccountId`、`approvedBy`、`approvedAt`（ISO 8601）、`configurationDigest`、`configurationReference` 和完整的 `configuration`。配置摘要使用 `JdbcTemplatePublicationService.configurationDigest`。证据引用必须在 `professionalReviewReference`（同版专业核验）和 `projectApprovalReference`（适用的项目批准）中选填一项。D01、D09、D10 按 [D-37](../docs/00-project/decisions-pending.md#已确认事项) 在本课程项目非商业发布时，D09、D10 使用受控的项目发布命令，D01 已获准轮次可引用 D-33。采用项目批准时，`projectApprovalReference` 引用真实决策记录，审计保存 `PROJECT_APPROVAL:` 加该引用。审计中的完整引用限 255 个可见 ASCII 字符。各版发布仍须绑定本版 UUID、摘要及获准发布账号，登记文件和批准材料保留在受控目录。

批准后通过 `legal.d01.publication.enabled=true` 和 `legal.d01.publication.registration-file` 装配受信 Java 发布用例。内部调用用 `D01PublicationRegistration.request(templateVersionId)` 取得登记的候选，再以发布账号的有效会话调用 `JdbcTemplatePublicationService.publish`。发布与带对应证据引用、配置摘要和请求 ID 的审计同事务写入。本阶段的发布入口为 Java 用例。


## MVP-3 V3 部署配置

- 在项目专库先备份并演练恢复，验证 V7 至 V8 的 Flyway 迁移。V8 只增加可编辑正文栏目和预览任务类型约束。回退到 V7 兼容服务前，停止 V3 服务接收新模型任务并确认无未终结的预览任务，再按共享维护流程恢复上一版 JAR 和配置。保留备份供获准恢复操作使用。
- `D09_TEMPLATE_VERSION_ID`、`D10_TEMPLATE_VERSION_ID` 填写各自已发布的模板 UUID。内置候选 JSON 用于工程验证，公开示范文本的正式映射和 Word 版式须按同版本检查后登记发布，非商业发布证据按 D-37。
- 注册接口只写入停用账号和密码哈希。授权账号维护人核对申请，在一次受控数据库事务中启用账号并绑定现有录入角色。高级角色遵循现有项目权限维护流程。注册请求、响应和日志均无需携带管理凭据。
- 按 [D-39](../docs/00-project/decisions-pending.md#已确认事项)，`d01-backend` 默认在读取到受控 `LEGAL_D01_DEEPSEEK_API_KEY` 和 `D01_MODEL_DEPLOYMENT_ID` 后启用官方 DeepSeek `deepseek-flash`。默认模式缺少凭据或部署标识时，普通预览、人工审核和导出仍可使用。设置 `D01_MODEL_ENABLED=false` 可显式关闭三类真实调用。输入字符数、输出 token 和超时可用 `D01_MODEL_MAX_INPUT_CHARACTERS`、`D01_MODEL_MAX_OUTPUT_TOKENS`、`D01_MODEL_TIMEOUT_SECONDS` 配置。
- 按 [D-40](../docs/00-project/decisions-pending.md#已确认事项)，应用按原部署标识记录各类型调用尝试。重试继续计数，调用由供应商按实际用量计费。D09、D10 可分别通过 `D09_MODEL_ENABLED`、`D10_MODEL_ENABLED` 开关。旧的成对配置只用于推断原启用状态，正数配对启用，零值配对关闭。真实模型测试只使用虚构或脱敏数据。 [DeepSeek 定价](https://api-docs.deepseek.com/zh-cn/quick_start/pricing/)

## 文书永久删除

D01、D09 和 D10 使用同一删除入口。创建人或当前持有该文书管理权的用户可以永久删除单件文书。所有版本状态均适用。源文书仍被派生件引用，或生成、导出仍在进行时，接口返回可区分的冲突。删除在一个事务内清除文书、全部版本、任务、业务记录和该文书的审计。系统没有恢复入口，已有备份和已下载文件按原规则管理。

部署前先在独立专库演练现有备份的恢复，再由获准的迁移账号应用 V9 并运行 Flyway 校验。V9 的四个历史删除触发器和删除过程需要有效的数据库定义者。运行账号保留既有业务表的必要按表访问权限，对 `purge_document` 单独授予 `EXECUTE`，禁止给运行账号授予 `DOCUMENT_PURGE_GUARD` 的读写权限或库级 DML。启用时服务会拒绝能访问保护表的账号。所有共享同一专库的服务实例必须一起切换到带导出锁的版本。

`d01-backend` 默认开启永久删除。需要停用时设置 `D01_PERMANENT_DELETE_ENABLED=false`。回退服务时先关闭该开关，再恢复上一版 JAR。已删除文书无法由应用恢复。

## 隔离环境自动授权

在获准的真机测试环境可设置 LEGAL_DOCUMENTS_AUTO_GRANT_ADMIN_ID，值为已登记应用账号的 UUID。普通新建和法院版独立派生成功后，该账号即持有全部六项文书权限，新增授权随文书同事务记录审计。创建人本身或默认审核人也是该账号时，仅补齐缺少的权限。默认不配置。已有文书仍使用已登记的授权，审核决定仍校验当前任务指派和审核角色。
