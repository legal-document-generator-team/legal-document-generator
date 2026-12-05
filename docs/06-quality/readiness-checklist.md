# 项目开发准备检查报告

更新日期：2026-11-29。第 1～4 节已按当前证据修订；第 5～10 节为历次阶段记录，当前验收以第 11 节为准。

## 1. 检查目的与结论

本报告检查法律文书辅助生成系统的需求、分工、进度、环境和验收准备情况，为开发启动与阶段评审提供依据。相关需求为 SPEC-01–10 / AC01–10，现行首期基础测试范围为三类各七项，共 21 项。下方早期检查结果按原检查时点保留。

**当前结论：D-29 已授权正式业务开发，团队可按已确认范围分工推进；全员端到端开发和验收条件尚未全部满足。** 已有本地工程构建与测试入口，真实登录、权限、业务链路、六人与仓库账号逐一对应及实际访问、专业模板证据、设备及真实模型条件仍需落实。详细证据和范围见[第 11 节](#11-2026-11-29-协作开发修复与验收)。

2026-11-18 的 [E 阶段验收结果](#10-e-阶段开发准备验收)为历史记录；SPEC-09 已按 D-26 完成当时范围的用户评审，D-29 已满足项目级业务开发授权。未决细节和真实验收不随授权自动完成。

依据：[成员职责](../04-collaboration/team-roles.md)、[开发任务清单](../05-planning/tasks.md)、[里程碑安排](../05-planning/milestones.md)及[决策记录](../00-project/decisions-pending.md)。

## 2. 准备情况

| 检查项目 | 当前状态 | 已有基础与待完成工作 | 负责人及协作成员 |
|---|---|---|---|
| 课程要求与资料 | 团队已核实，待留证 | 用户确认团队已核实教师认可六人团队、自拟选题和跨设备演示。后续登记确认记录，验证实际演示条件，见 Q-03、Q-10。 | 吕、王 |
| 需求、字段与指标 | 待评审 | 按 D-36、D-38 已明确 D01/D09/D10 和 21 项基础覆盖；具体 Spec / AC、字段与非功能统计口径需逐项评审。 | 吕组织，马、王及相关模块成员参与 |
| 技术方案 | 待验证 | 沿用方案 A、鸿蒙原生、Java 后端和 MySQL 8.4.13 LTS；依赖、迁移、事务及 POI 组合尚未完成实际验证。 | 马统筹，吕、陈、王协作 |
| 成员分工 | 已形成 | 使用吕、马、陶、徐、陈、王六个姓氏；协作组合、主要负责人、两类文书登记及交叉检查明确。 | 吕协调，全员落实 |
| 实际工时与能力 | 待核实 | 每人每周最多 5 小时，五周合计上限 150 人时；技术能力、实际可用时间和调整后工时仍待核实。 | 吕、王汇总，全员填报 |
| 任务与依赖 | 待复核 | 保留 T01–T37，已拆分页面、测量、D01 功能及类型配置子任务；新方案尚未完成资源排程验证。 | 马复核，吕、王组织 |
| 接口与权限 | 已确认并同步规范 | D-22 初始授权及 D-23 改派信息查询已获用户和团队确认，已同步规格、契约与测试计划。T-CR-09 / 10 待运行。 | 吕、马组织，徐、陶、陈、王对接 |
| 文件协作与版本管理 | 工作副本就位，成员访问待核实 | 公共文件负责人及协作要求已明确。六名成员各自的访问和独立构建能力仍待验证。 | 马、吕统筹，陶维护客户端公共文件 |
| 课程及代码仓库 | 已克隆，课程证据待补 | D-21、D-25 已登记 GitHub 主仓库、课程提交组合及正式工作根。课程项目地址及成员访问仍由 Q-23 跟踪。 | 吕、王 |
| 鸿蒙设备与网络 | 部分完成 | 本机 SDK 可构建未签名 HAP；未发现连接设备，签名、安装、LAN HTTPS、下载及 API 22 的 PATCH 行为待验证。 | 陶、马准备，王、陈联调 |
| 项目数据库与后端环境 | 部分完成 | 11-27 的 T05 专库探针及事务回滚有历史记录；本次未连接数据库，项目迁移 SQL 与真实业务集成尚未验证。 | 马、吕准备，徐、陶参与集成 |
| 模型及额度 | 待确认 | 账号、免费额度、费用保护、样本和测量口径尚未核实；未执行真实调用。 | 陈、王 |
| 法律模板专业核验 | 待核验 | 十二类文书已有配置负责人，来源、栏目和适用范围仍需逐类专业核验。 | 吕组织，各类型负责人提供材料 |
| 构建、测试与演示 | 部分完成 | 组件、隔离部署及设备分段成果见[集成报告](t07-d01-integration-report.md)，首期真实三路径、独立构建与课程证据按验收项跟踪。[CQ-01～CQ-05](test-plan.md#7-课程证据检查)继续留证。 | 王、陈组织，全员实施 |
| 开发启动确认 | G2 已满足 | D-29 已授权正式业务开发；环境操作、真实模型、需求评审和法律专业核验仍分别判断。 | 吕协调，全员按职责执行 |

## 3. 文档一致性检查

检查内容包括人员与协作引用、十二类文书分配、任务编号及依赖、84 项覆盖、日期与工时数据、Markdown 表格和内部链接，并核对公共 API、数据设计及项目规则未受表述修改影响。

2026-11-16 已完成前一版文档结构检查。2026-11-17 对当时的十份文档执行一致性检查，结果为 **通过**：人员简称和协作组合一致，T01–T37、五个页面与测量子任务、九个 D01 功能子任务及十二个类型配置子任务完整；十二类文书与 84 项基础覆盖、五周日期和 150 人时上限保持一致，68 个内部链接和 22 个表格检查通过。

上述 11-17 检查同时核对了审核与管理查询条款，业务用户的权限规则和未决状态保持原意。该次检查涵盖文档结构与一致性。11-18 的本次检查范围见第 5 节。

## 4. 后续安排

1. 吕、王收集成员实际投入，各任务负责人和协作人员重新估算工时；马复核依赖及个人周负载。
2. 吕组织需求、课程口径和专业模板核验。马与相关成员按已同步的 D-22 / D-23 契约复核开发任务、工时与 T-CR-09 / 10 的执行条件。
3. 已满足 D-29 开发授权；按项目管理规定分别确认软件与依赖、数据库、设备证书及真实模型调用条件，凭证由持有人配置。
4. 依据当前剩余容量，优先推进 D01 业务流程，再按实际结果安排其他类型、测试和回归，记录偏差与调整结果。

各项结果须有实际记录支撑。阶段材料应同时列明完成情况、未完成事项及影响，避免将准备工作与业务实现、文档检查与系统验收混同。

## 5. SDD 接入基线与文件边界

2026-11-18 按 [D-20](../00-project/decisions-pending.md) 执行接入 A 阶段。基线是当前资料目录编辑前的 470 个文件及 SHA-256。原始资料和历史版本见[资料索引](../00-project/source-inventory.md)。当时的资料目录没有 Git 工作树。正式工作副本的接入见第 8 节。

### 规范来源与维护责任

| 内容 | 来源与维护方式 |
|---|---|
| 操作范围与已确认决定 | [AGENTS.md](../../AGENTS.md)指向本项目各规范。[决策记录](../00-project/decisions-pending.md)登记批准范围、未决项及阶段证据。 |
| 课程约束 | 以[资料索引](../00-project/source-inventory.md)指向的原任务书及教师确认记录为准。课程报告、课件、Wiki 和图源保留为来源或提交快照。有出入时登记并请相应负责人核对。 |
| 项目范围与功能行为 | [SRS](../01-requirements/SRS.md)维护全局范围和需求索引，[功能 Spec](../02-specs/README.md)维护各条业务行为、边界与 AC。现有草稿标签和 D-17 的单独批准范围继续有效。以后经评审迁移单个 Spec 正文时，旧路径改作导航，引用同一份正文。 |
| 技术与公共契约 | [架构设计](../03-architecture/high-level-design.md)、[API 契约](../03-architecture/api-contract.md)、[数据设计](../03-architecture/data-design.md)和 ADR 分别维护各自内容。按成员职责由马协调公共契约。后续功能 Plan 只引用相关公共定义并记录功能特有的工作。 |
| 任务与证据 | [任务清单](../05-planning/tasks.md)继续维护 T01–T37 及依赖，[追踪矩阵](../00-project/requirements-traceability.md)将 FR / SPEC / AC 与设计、场景和后续执行证据关联。平台工作项拥有认领、迭代和缺陷状态，真实建项后双向链接，按课程要求展示批准版本的 AC。 |
| 人员与工具 | [成员职责](../04-collaboration/team-roles.md)维护分工和交叉检查，[Agent 协作规范](../04-collaboration/agent-collaboration.md)维护工具无关的工作边界。后续宪章提炼共享原则，工具入口引用这些规范。 |

### 文件白名单

| 范围 | A 阶段 |
|---|---|
| 项目入口 | [AGENTS.md](../../AGENTS.md) |
| 基线、来源与追踪 | [决策记录](../00-project/decisions-pending.md)、[资料索引](../00-project/source-inventory.md)、[追踪矩阵](../00-project/requirements-traceability.md) |
| 职责与工程门禁 | [Git 工作流](../04-collaboration/git-workflow.md)、[编码规范](../04-collaboration/coding-standards.md)、[评审流程](../04-collaboration/review-process.md) |
| 进度、任务与验证 | [开发计划](../05-planning/development-plan.md)、[任务清单](../05-planning/tasks.md)、[测试计划](test-plan.md)、本报告 |
| 环境与部署的职责表述 | [环境准备指南](../07-environment/setup-guide.md)、[部署计划](../07-environment/deployment-plan.md) |

后续接入副本候选输入为根 `AGENTS.md` 和 `docs/` 的项目 Markdown。现有文档中的 Word 来源链接仍需解析，确定课程仓库及其入库规则后，再逐件确认所需报告的可读访问方式和许可。课程原件、报告、Wiki、Visio、`.diagram_review/`、本机配置、凭证及数据不默认纳入复制或上传清单。根 README、`.specify/`、官方功能目录和工程目录留到相应获准阶段。

### A 阶段交接时的待办

| 待办 | 影响及跟踪 |
|---|---|
| 实际根目录、权限、拟复制的文件及可回退位置 | 主仓库方向见 D-21。B 阶段已在独立样板验证完成。正式工作副本、拟纳入材料和迁移范围按 Q-23、T02 确认。 |
| 教师确认留证、两轮冲刺映射、新工时与容量 | 吕、王补录已核实的教师认可与提交要求，收集成员实际工时，马复核依赖。Q-03、Q-04、Q-10、Q-21、Q-23、Q-27、T02 / T36。 |
| 需求、权限和模板评审 | Q-17、Q-31 已确认并同步规范，待实现与测试。Q-02、Q-16、Q-18、Q-19 仍待评审。SPEC-09 / AC09 仍是单功能试点建议。 |
| 工具链、数据库、设备、模型与课程验证 | Q-07、Q-08、Q-14、Q-24～Q-26 对应验证仍待落实，费用另行确认。 |

### 本次文档验证

2026-11-18 比对修改前后 470 个文件的 SHA-256，变更限于白名单内 13 份 Markdown，其他 457 个文件一致，文件清单无增删。修改前副本与差异留在本机临时备份目录，原始资料可按文件核对。

使用本机脚本检查 46 份 Markdown 的 373 个本地链接、新增链接的 13 处标题锚点，以及变更文档内的 37 个表格，未发现路径、锚点或列数错误。核对了 D-01～D-20、Q-01～Q-31、T01～T37 及现有子任务编号，84 个基础用例编号和 5 项课程证据检查分别统计。SRS、10 份 Spec、公共 API、数据设计和现有 D-17 业务决定通过逐文件或逐条比对。

当前状态为 A 阶段文档整理完成。正式开发、构建、业务测试、设备及模型验证继续按第 2 节跟踪。B 阶段已完成本地工具安装及样板验证。执行记录见[环境准备指南](../07-environment/setup-guide.md#sdd-接入-b-阶段隔离验证)。

## 6. 已确认事项同步记录

2026-11-18 按用户确认同步 D-21～D-23。Q-17 / Q-31 已从决策追踪到相关 Spec / AC、API、数据设计、任务及 T-CR-09 / 10。实际工程、业务测试与课程演示继续按第 2 节记录。

文档检查通过：470 个文件进行前后 SHA-256 比对，23 份 Markdown 有修改，其余 447 个文件一致。核对 228 个本地链接、56 个表格、84 个基础场景、10 个变更专项以及开放待审任务的四项响应字段。此次检查覆盖文档和追踪关系，T-CR-09 / 10 仍待执行。

## 7. Spec Kit 隔离验证记录

2026-11-18 按 D-24 使用本机 Python 3.13.0，在软件目录的专用虚拟环境安装 Spec Kit 1.4.1。独立样板的初始化、集成状态和 PowerShell 脚本入口验证通过。初始化及检查前后，资料目录的 470 个文件 SHA-256 一致；随后仅更新决策、环境与准备记录。下一阶段在确认的 Git 工作副本内评审迁入范围与试点计划。

## 8. C 阶段正式工作副本与单功能试点

2026-11-18 按 D-25 从私有主仓库克隆到 `D:\Code_Space\legal-document-generator`。GitHub 元数据显示默认分支名 main，分支查询为空。资料目录和 B 阶段样板作为回退依据，本地工作副本维护当前规范。

本次迁入根 AGENTS.md、38 份项目 Markdown 和 B 阶段的 20 个共享骨架文件。在工作副本中定制[宪章](../../.specify/memory/constitution.md)，将 SPEC-09 的唯一正文迁入[试点目录](../../specs/001-authorized-export/spec.md)。旧路径保留导航。课程原件按[资料索引](../00-project/source-inventory.md)中的相对路径和编号查阅。

吕组织 AC09 与命名、失败提示的评审。马复核授权与写出边界，徐核对同版通过记录，王、陈核对鸿蒙下载及保存证据。Q-02、Q-16、Q-18、Q-19 保留原状态。下一阶段关联真实课程工作项、认领和证据。业务开发和测试继续按原门禁执行。

### 本机验证记录

| 检查 | 2026-11-18 结果 |
|---|---|
| 输入与工作副本范围 | SHA-256 比对覆盖全部 39 个项目 Markdown 输入及 20 个 B 阶段骨架输入。工作副本含批准清单内 64 个文件，其中一个为 Spec Kit 自动忽略的本机功能目录指针。 |
| 规格与导航 | 对照原始 SPEC-09，去除链接地址后的正文与三条 AC 逐字一致。44 份项目 Markdown 中的 347 个本地链接、41 个锚点引用和 77 个表格检查通过，原 84 个基础场景编号保持唯一。 |
| Spec Kit | `specify check` 成功，`specify integration status` 显示默认集成为 none，受管理文件缺失数为零。PowerShell 入口 `check-prerequisites.ps1 -Json -RequireSpec -RequireTasks -IncludeTasks` 识别试点目录和任务文件。 |
| Git | 已核对 origin 地址、工作树路径和状态，暂存区为空，本机没有提交或分支引用。课程提交、PR、业务测试与设备证据待后续产生。 |

## 9. D 阶段团队与课程关联

2026-11-18 用户确认 C 阶段已审核。D-26 记录本次确认及待补录的评审细节。吕主责的 T16-D01 用于贯通 FR09 / SPEC-09 / AC09、三条验收标准、分工、课程冲刺和后续证据。[试点任务与交接](../../specs/001-authorized-export/tasks.md#d-阶段工作项与交接)收录工作项标题、规格路径、每项验证的证据及负责人；[两轮冲刺映射](../05-planning/development-plan.md#课程冲刺映射)记录拟议安排。

已从课程平台操作指南第 3 页定位 ScrumPractice 入口，并从 Chrome 已打开的「摘要 - 概述」标签核对[本组课程项目](http://10.130.4.137:10000/scrumpractice/%E5%BD%AD%E4%BC%9F%E6%B0%91-%E5%90%95%E6%99%93%E9%B9%8F-%E5%9F%BA%E4%BA%8E%E8%87%AA%E7%84%B6%E8%AF%AD%E8%A8%80%E5%A4%84%E7%90%86%E7%9A%84%E6%B3%95%E5%BE%8B%E6%96%87%E4%B9%A6%E8%87%AA%E5%8A%A8%E7%94%9F%E6%88%90%E7%B3%BB%E7%BB%9F%E8%AE%BE%E8%AE%A1%E4%B8%8E%20%E5%AE%9E%E7%8E%B0)。初次匿名只读请求返回 HTTP 401。用户随后授权建项，经已登录的 Chrome 核对本组产品积压列表后，已创建[课程工作项 #61781](http://10.130.4.137:10000/scrumpractice/%E5%BD%AD%E4%BC%9F%E6%B0%91-%E5%90%95%E6%99%93%E9%B9%8F-%E5%9F%BA%E4%BA%8E%E8%87%AA%E7%84%B6%E8%AF%AD%E8%A8%80%E5%A4%84%E7%90%86%E7%9A%84%E6%B3%95%E5%BE%8B%E6%96%87%E4%B9%A6%E8%87%AA%E5%8A%A8%E7%94%9F%E6%88%90%E7%B3%BB%E7%BB%9F%E8%AE%BE%E8%AE%A1%E4%B8%8E%20%E5%AE%9E%E7%8E%B0/_workitems/edit/61781)。在新的详情标签页回读，编号、标题、规格正文 SHA-256 及 AC09 三条原文均与工作副本一致。工作项说明指向规格、计划与任务的仓库路径，本地追踪矩阵和试点任务已登记可打开的平台链接。团队按 T02 / T36 核对平台迭代与成员认领。实际代码 PR、构建、设备测试与冲刺活动随执行留证。

本轮本机检查覆盖 44 份项目 Markdown 的 354 个本地链接、47 个锚点引用及 78 个表格。三条 AC 与来源逐条一致，84 个基础场景编号保持唯一。Spec Kit 的 `check-prerequisites.ps1 -Json -RequireSpec -RequireTasks -IncludeTasks` 可定位本试点。

## 10. E 阶段开发准备验收

2026-11-18 在正式工作副本复核 D01 民事起诉状导出试点。**试点的文档追踪与课程关联检查通过，正式开发启动条件尚未满足。** 本节供用户审阅。

### 从需求到验收证据

[SRS 的 FR09](../01-requirements/SRS.md)和[追踪矩阵](../00-project/requirements-traceability.md)均指向同一份 [SPEC-09 / AC09](../../specs/001-authorized-export/spec.md)。[技术计划](../../specs/001-authorized-export/plan.md)引用[指定版本导出接口](../03-architecture/api-contract.md)及[审核、导出与撤权的数据设计](../03-architecture/data-design.md#54-审核导出与授权撤销)。[试点任务](../../specs/001-authorized-export/tasks.md#d-阶段工作项与交接)登记工作项、交接人和预期证据。

| 验收对象 | 设计与负责人 | 实现后应取得的证据 |
|---|---|---|
| AC09 第 1 条：当前有权导出已通过的 v1 | 马提供当前权限，徐提供 v1 的通过记录，吕按 v1 和对应模板生成 DOCX | T16-D01、D01-N/E 核对文件名、版本内容和导出事件。王、陈在鸿蒙端核对保存与打开结果。 |
| AC09 第 2 条：v1 已通过，派生的 v2 待审 | 徐交接两个版本的审核状态，吕按请求中的版本号校验 | S09 记录请求 v2 时的拒绝结果，核对 v1 的通过记录仍属于 v1。 |
| AC09 第 3 条：历史通过版 v1 的导出权被撤销 | 马交接撤权状态，吕核验当前文书导出权 | S10 记录撤权前后对同一版本的请求，核对撤权后无正文、无文件。创建人初始授权另按 T-CR-09 验证。 |
| 生成失败、写出前撤权、流中断、设备保存失败 | 吕核对生成、写出前授权和服务端写出结果，王、陈核对设备本地结果 | 按 T16-D01、T09.2-D01、T10 分别记录响应开始前的错误、服务端可观察到的写出状态及设备保存结果。 |

### 本轮检查与启动条件

- **通过。** 运行 `check-prerequisites.ps1 -Json -RequireSpec -RequireTasks -IncludeTasks`，退出码为 0，返回试点目录及任务文件。用 `Get-FileHash` 计算规格 SHA-256，再从课程工作项 #61781 的说明和验收条件字段逐项回读。规格路径、计划和任务文件名、摘要及三条 AC 原文均一致。规格摘要为 `09b9750c99e0b0d2e538811f890400de32a88b2755df36aae3fdcbda12258b8e`。
- **平台实际状态。** #61781 显示“新建”“未指派”，迭代路径为课程项目根。吕是计划中的 T16-D01 负责人。吕、王按 T02 / T36 核对实际认领、冲刺和六人可用工时，马按 Q-04 / Q-21 复核依赖与容量。
- **当时的阻塞（2026-11-18）。** 按[总任务表的 G1～G4](../05-planning/tasks.md)和[决策记录 D-26](../00-project/decisions-pending.md)，吕组织补录 D01 模板专业核验来源、文件名与失败提示、导出记录保留期和传输中撤权的具体处置。当时正式业务开发需用户单独批准；此项已由后续 D-29 满足。数据库、鸿蒙设备及模型操作按相应任务另行确认范围。
- **未运行。** 三条 AC 的业务用例、真实 MySQL 集成、鸿蒙保存、DOCX 打开、独立构建和模型调用均待执行。十二类文书的 84 项基础场景仍为计划数。
- **失败项。** 本轮已执行的试点文档与工作项一致性检查未发现失败项。项目级启动条件仍未齐备，待补证据和责任人见上两项及第 2 节。

### E 阶段后开工条件复核

2026-11-18 收到继续推进指令后，按[任务清单的 G1～G4](../05-planning/tasks.md#0-实施条件与任务管理)复核 D01 导出试点。原 SDD 接入计划以 E 阶段验收为终点。T16-D01 仍待开工，开工依据和未满足条件如下。

| 条件 | 本次状态 | 解锁所需证据与责任 |
|---|---|---|
| G1 需求与契约评审 | SPEC-09 / AC09 的 C 阶段审核已确认。D-26 的导出细节待补录，T04 相关契约和交接仍待复核。 | 吕登记评审原文中的文件名、失败提示及导出事件保留期。马与徐核对传输中撤权的处置和同版通过记录，必要时走契约变更评审。对应 Q-16、Q-18、Q-19。 |
| G2 正式业务开发确认 | 2026-11-18 当时待批准；2026-11-29 已由 D-29 满足。 | 按当前任务边界推进；不重复申请项目级业务开发授权。 |
| G3 环境与操作授权 | 本机 Java / Maven 可运行。隔离 MySQL、鸿蒙环境及真实模型调用条件待落实。 | 马、吕按 T05 核验独立实例版本、数据目录、端口和迁移；陶、马按 T08 核验 SDK、设备、签名和 LAN TLS；陈、王按 T19 落实获准的模型测量条件。具体操作范围按[环境准备指南](../07-environment/setup-guide.md)确认。 |
| G4 D01 模板专业核验 | 用户确认已评审。核验来源和记录位置待补，T31-D01 缺少可追溯输入。 | 吕组织 T03，陶为 T31-D01 登记版式和栏目对应的来源、适用范围、许可、核验人及记录位置。对应 Q-02。 |

本机只读核对显示，`java --version`、`javac --version` 均报告 21.0.10，`mvn -v` 报告 Maven 3.9.9 且运行于该 JDK；`mysql --version`、`mysqld --version` 均报告 8.0.40。环境指南的两个 8.4.13 候选目录未创建，抽样端口 13306 无监听。在 PATH 和两个抽样安装位置未找到 DevEco Studio 或鸿蒙工具入口，实际 SDK、设备和签名仍待核实。此次检查覆盖版本、路径和监听情况。

团队侧继续由吕、王按 T02 / T36 补录课程工作项 #61781 的实际认领和迭代，汇总六人可用工时，由马核对依赖和个人周负载。AC09 三项业务用例、独立构建、真实数据库、鸿蒙下载及 DOCX 打开检查均待具备执行条件后记录。

## 11. 2026-11-29 协作开发修复与验收

本节最初检查针对从历史 `main` 基线建立的工作树；其后 PR #6、#7 已合并。历史快照保留时间与来源，当前状态见 PR #7 补充及 R01–R28。`PASS` 为已验证或有充分证据，`PARTIAL` 为部分完成，`FAIL` 为已执行但失败，`BLOCKED` 为依赖权限、设备、人工确认等条件，`NOT_RUN` 为尚未执行，`NOT_APPLICABLE` 为不适用。历史记录、静态检查、测试夹具和本机单人结果不代替真实业务验收。

### 实际检查

- `pwsh -NoProfile -File scripts/build.ps1 -Module all`：服务端离线编译、JUnit 测试和打包成功；鸿蒙 ArkTS 编译与 HAP 构建成功，跳过签名。编译器对 `PATCH` 的兼容版本发出警告。
- `pwsh -NoProfile -File scripts/test.ps1 -Module all`：服务端 10 项、客户端纯逻辑 12 项通过。`python -m unittest discover -s scripts -p 'test_*.py'`：9 项通过；`python scripts/scan-secrets.py`：有限范围检查通过。脚本的缺失工具、Maven 错误 JAVA_HOME 和模拟构建失败退出码也已检查。
- `mvn -o -B -ntp -Pcoverage -f server/pom.xml clean verify`：本轮在用户授权下载 JaCoCo 0.8.13 及必要测试依赖后，清理本机生成目录并离线重新编译、测试和生成报告，执行通过；`python scripts/check-java-reports.py` 核验 Surefire 及 JaCoCo 报告。当前工程测得 65 行中 61 行覆盖，不能代表未实现业务的覆盖率。此前缺少插件缓存导致的失败为历史记录，未抹去。
- `mvn -o -B -ntp -Pdatabase-migration -f server/pom.xml validate`：配置解析通过但没有执行 Flyway 或 SQL；默认启动测试确认无 DataSource。本轮未连接真实数据库，此检查不能替代真实隔离库迁移 / 事务测试。
- `hdc list targets`：无连接目标；未签名、安装或运行 HAP。未连接或迁移数据库，未调用真实模型。CI YAML 只做本地语法检查，GitHub Actions 未运行。
- 课程平台入口的本次 HTTP 只读探测超时，未能回读或更新工作项；#61781 的“新建、未指派”仅是 2026-11-18 的历史记录，当前状态未知。
- 2026-11-29 远程只读核查：仓库 private，PR #1～#5 已合并、无开放 PR，Actions 无运行；`main` 分支查询为 `protected: false`，rulesets 详情受权限 / 套餐限制不能完整读取。当前账号和马的权限分别查得 admin、write，其余四人未核实。PR #1～#5 无正式 review 记录；现有材料不足以证明一次合并前的跨成员非作者独立构建。后续 Git CLI 直连超时；通过仅本次进程使用的本机回环 CONNECT 隧道，在保留 Git 原有 TLS 证书验证的情况下成功读取远端 main，无全局代理修改。GitHub 只读接口确认 `main` 为 `2fe1699`、Actions 允许且此前运行数为 0；仓库变量列表为空，账号所有者为个人，因此当前 `ENABLE_PR_CI` 未设置。免费额度无法核实，不主动触发计费作业。

### PR #6 合并后流程偏差与补救（2026-11-29 的历史快照）

- 只读核查 [PR #6](https://github.com/Cceased/legal-document-generator/pull/6)：源提交 `d4152d2c248c4c46146aa3487be2bda28ed814b4`，2026-11-29 17:42:12（北京时间）合并，合并提交为 `51d89afd5b51c29f5f9f81bc151802db61dacabd`，该时点核实的远程 `main` 亦为此提交。随后 PR #7 已合并，最新核实基线见下文。
- **流程偏差：**GitHub 返回 PR #6 的正式 Review 列表为空、讨论 / 评审评论列表为空；PR 描述中的人工审查与独立构建检查项未勾选。现有可查材料不足以证明合并前 D-28 人工审查、课程非作者人类评审或非作者在自己电脑的独立构建已完成；不能据此断言线下未发生，但门禁完成证据缺失。作者本机结果及 AI 技术复核均不能替代。后续成员复核只能记作**合并后补充验证**，不能回填或虚构合并前 Review。
- **当时的纠正措施：**吕按当时的 D-28 负责审查并区分自审。2026-12-02 起按 D-30 由各负责人自查。王组织真实非作者人类评审及适用代码 PR 的非作者自己电脑构建，记录 PR、实际源 / 目标 SHA、环境、命令、结果与证据。后续适用 PR 的合并人逐项执行既有[人工门禁](../04-collaboration/git-workflow.md#平台状态与人工合并门禁)，缺项不合并；跨人分模块验证须先确认符合课程与项目规定。PR #7 已合并，其实际记录与缺口见下文。
- GitHub Actions [运行 #46247576756](https://github.com/Cceased/legal-document-generator/actions/runs/46247576756) 已完成但结论为 `skipped`，不算远程 CI 通过。仓库协作者接口本轮返回 5 个已具权限的账号：`Cceased` 为 admin，`ma374208327-debug`、`123chendragon123`、`taoking0630`、`Younddy` 为 write；另有 1 项待接受邀请。除马的账号已有对应记录外，其他成员与账号的对应及本人实际访问仍须确认；待接受邀请不等于权限已生效。
- 本补救分支本机执行 `pwsh -NoProfile -File scripts/build.ps1 -Module all`：server / harmony 均 PASS，Java 离线构建和 10 项测试通过，ArkTS / HAP 构建成功但未签名，SDK 对 API 22 的 PATCH 兼容发出警告。`pwsh -NoProfile -File scripts/test.ps1 -Module all`：服务端 10 项、客户端纯逻辑 12 项通过，两个模块均 PASS。客户端纯逻辑不等于设备测试。
- `python -m unittest discover -s scripts -p 'test_*.py' -v`：24 项通过，其中 15 项为入口隔离回归；缺失工具、单模块、双失败及非零码为模拟工具链行为，不是其他成员独立构建。修复前已观察到缺少 Hvigor 时 Java 的 `verify` 未执行。`mvn -o -B -ntp -Pcoverage -f server/pom.xml verify` 和 `python scripts/check-java-reports.py` 通过，10 项测试、61/65 行覆盖当前工程代码。本机补救结果不代表真实数据库、设备、真实模型或业务验收。

### PR #7 合并及任务书候选复核（2026-11-29）

- 只读核查：[PR #6](https://github.com/Cceased/legal-document-generator/pull/6) 于 17:42:12 合并；[PR #7](https://github.com/Cceased/legal-document-generator/pull/7) 于 19:41:29 合并，源提交为 `48335e23094e3756e08594ace29c4387bc136d9b`，合并提交及本次通过 GitHub 和 `git ls-remote` 核实的远程 `main` 均为 `0525ddf12a6a9c8c2bceaf5d486d4cb1b86ce9ed`（北京时间）。构建入口分模块结果汇总及首次依赖准备说明已进入该基线。
- 用户确认 [PR #7 的普通评论“评审通过”](https://github.com/Cceased/legal-document-generator/pull/7#issuecomment-7255284806)就是该 PR 的评审记录；该评论由 PR 作者账号 `Cceased` 于 19:41:34 发布，晚于合并。GitHub 返回的正式 Review 列表为空。此记录不证明非作者评审、合并前评审或非作者独立构建已完成；PR #6 的正式 Review 和评论列表为空。不能由此断言线下活动未发生，仍应补充可追溯证据。
- PR #6 [Actions #46247576756](https://github.com/Cceased/legal-document-generator/actions/runs/46247576756) 与 PR #7 [Actions #46257993448](https://github.com/Cceased/legal-document-generator/actions/runs/46257993448) 均为 `skipped`；不是远程 CI 通过。本轮只核查记录，未触发工作流。
- 本次对五个已知 GitHub 账号逐一查得 `Cceased` 为 admin、`ma374208327-debug`、`123chendragon123`、`taoking0630` 和 `Younddy` 为 write；已有马与 `ma374208327-debug` 的对应记录，其余对应及第六人的账号 / 权限未确认。此前待接受邀请为历史快照；本次可用接口不能读取当前邀请列表。账号权限不代替本人实际访问。
- 用户指定本轮任务书发布复核**仅需吕**；马、王不作为必需发布复核人，原技术及测试职责不变。2026-11-29 用户在本次对话明确授权正式发布，并确认吕对六份候选“已复核”“复核通过”；具体复核完成时间及其他原始记录位置未提供。编制时本发布 PR 尚未合并，实际下发和六名成员本人认领尚无证据；本轮修订不属于上述发布前远端 SHA。状态及所需人工操作见[团队总览](../05-planning/member-assignments/README.md#发布状态与成员认领)。

### R01–R28 验收矩阵

A：影响全员共享协作或相应发布 / 合并门禁；B：可随正式开发完成；C：需真实成员、设备、专业人员或外部服务；D：最终业务验收 / 交付条件。一项可同时属于多类；分类不改变原验收标准。缺项限制受影响的协作、发布或验收活动，不撤销 D-29，也不阻止各自前提已满足的独立开发。

| 编号 | 状态 | 未通过分类 | 当前证据与缺口 |
|---|---|---|---|
| R01 | PASS | — | D-29 与 G2 已同步至当前工作树的指令、宪章及任务记录。 |
| R02 | PASS | — | 根指令和宪章均以 D-29 为现行授权；G1、G3、G4 分别保留。 |
| R03 | PARTIAL | B/C | 已沿用需求 / Spec / API / ADR 引用及 D01 已确认契约；全部未决规则和跨文件行为尚未逐项评审或实现。 |
| R04 | PASS | — | 六人首轮 T 编号、Spec / AC、协作和验收边界已登记；不代表本人已认领。 |
| R05 | PARTIAL | A/C | 本次逐一查得五个已知账号为 1 admin、4 write；仅马有既有账号对应记录，其他对应、第六人权限和本人访问未齐。历史待接受邀请的当前状态未核实。 |
| R06 | PASS | — | [成员职责](../04-collaboration/team-roles.md#首轮并行任务与文件所有权2026-11-29)定义公共文件负责人和拟议模块边界；部分业务目录尚未创建。 |
| R07 | PASS | — | Java 21 / Maven 离线 `verify` 成功。 |
| R08 | PASS | — | 自动测试启动本机回环 Spring 应用并核验 401；默认拒绝包括登录在内的所有请求，不表示认证已实现。 |
| R09 | PARTIAL | B/C | Flyway 显式 profile 和外部变量入口已配置；尚无业务迁移 SQL，未做当前项目数据库连接或迁移。 |
| R10 | PASS | — | 本机 ArkTS 编译及未签名 HAP 构建成功；存在 PATCH 兼容警告。 |
| R11 | PARTIAL | B/C | HTTPS 请求、受限响应头、临时会话和纯逻辑测试已提供；安全持久化、设备行为、公共页面及 API 22～25 的 PATCH 支持未完成。 |
| R12 | BLOCKED | C/D | 无连接设备、签名配置及安装运行证据。 |
| R13 | PARTIAL | A/C | 原 `all` 遮蔽模块的问题及入口修复随 PR #7 合入；作者本机双模块构建与隔离回归有记录，成员本人环境的独立复验待完成。 |
| R14 | PASS | — | PR #7 合并前作者本机记录服务端 10 项、客户端纯逻辑 12 项及验证脚本 24 项（含入口控制流回归 15 项）通过；不是非作者独立构建，也不代表真实业务、设备或数据库验收。 |
| R15 | PASS | — | 本机 Surefire 和 JaCoCo 报告均已生成并检查；覆盖范围仅为当前工程代码。 |
| R16 | PARTIAL | B/C | 工作流已随 PR #6 合入；实际 PR 作业被预算变量门控而跳过，尚无成功执行的远程验证作业。 |
| R17 | BLOCKED | C | PR #6 的 #46247576756 与 PR #7 的 #46257993448 均为 `skipped`，不是 PASS；尚无成功执行的远程验证作业，额度及授权待核实。 |
| R18 | PARTIAL | A/C | PR 模板和协作规则已合入；PR #7 的作者合并后普通评论经用户确认是评审记录，但跨成员非作者评审和构建尚无充分证据。 |
| R19 | PARTIAL | A/C | 人工门禁已写入，PR #6 / #7 已合并；PR #6 合并前人类审查缺证，PR #7 有用户确认的作者合并后评审评论；两者合并前非作者独立构建缺少可追溯证据。后续 PR 按适用门禁执行。 |
| R20 | PASS | — | 当时的 D-28 审查安排和课程独立评审及构建流程已写明，实际证据见 R28。现行协作安排见 D-30。 |
| R21 | PARTIAL | B | 本地忽略规则、外部环境变量和有限秘密扫描已配置，覆盖常见签名文件及部分项目凭据赋值；扫描不覆盖忽略文件、二进制内容或 Git 历史，也非完整凭证审计。 |
| R22 | PASS | — | D01 首轮权限、版本、任务、审核和导出依赖与交接已登记；实现和联调尚未完成。 |
| R23 | PARTIAL | B | 服务端固定测试夹具明确标识 SIMULATED；尚无符合契约的可查询模拟生成任务接口。 |
| R24 | PARTIAL | C/D | D-26 记录用户确认完成 D01 试点评审；这不足以证明具相应能力人员已完成专业核验。来源、核验人和原始记录位置仍需补录；其他类型分别跟踪。 |
| R25 | PARTIAL | C | 剩余理论容量、旧估算和关键路径已复核；六人实际可投入时间、当前剩余估时和已用工时仍未知。 |
| R26 | PARTIAL | A/C | 首次联网准备和独立复核说明已随 PR #7 合入；入口默认 Maven 离线，新成员本人环境验证仍待完成。 |
| R27 | PARTIAL | C/D | 课程任务、#61781、CQ-01～CQ-05 可追踪；真实成员认领、非作者独立构建、漏洞扫描及业务验收证据未齐。 |
| R28 | BLOCKED | A/C | PR #6 / #7 合并前均缺少可追溯非作者独立电脑构建；尚无满足规定的真实跨成员 PR 构建证据。合并后补证须标明实际时间，不能追认合并前通过。 |

### 三项独立结论

1. **工程协作基线**：PR #6 / #7 已合并，2026-11-29 核实的 `main` 为 `0525ddf`。PR #7 的作者合并后评论经用户确认是评审记录；PR #6 / #7 的合并前非作者独立构建缺证，不能追认。
2. **六人并行开发与任务书发布**：D-29 已满足；用户已授权任务书发布并确认吕复核通过。本发布 PR 合并后任务书版本正式生效；六人账号映射、本人访问、实际下发与本人认领尚未核齐，不能断言全员协作条件均已落实。
3. **D01 闭环**：未验收。真实认证、文书数据 / 事务、生成、审核、导出、设备、模板及模型证据仍按原任务完成。

### 人工交接与剩余关键路径

1. 吕协调六名成员本人逐一确认账号对应、仓库访问及实际权限；王组织适用的非作者独立构建证据。用户已转达吕的本轮任务书发布复核通过；需要邀请或权限调整时由有权人员按授权操作，只反馈非敏感结果。
2. 陶、马落实兼容设备、签名和 LAN HTTPS，验证安全存储、重定向及 API 22 的 PATCH 路径；不要以未签名 HAP 或纯逻辑测试替代设备证据。
3. 吕组织补录 D01 模板来源、适用范围、许可、专业核验人和原始记录；Q-16 / Q-18 / Q-19 中已评审但缺原文的结论按原记录补证，不由模型代定。
4. 马交接 T05 / T11-D01 后，徐推进 T12-D01 与依赖它的 T06-D01；陈可并行准备 T15，T30-D01 须接收 T12-D01、T15-D01 和 T06-D01 的交接。吕的 T16-D01 接收权限、版本及审核记录；T30 / T16 等就绪后由马组织 T07-D01，再由陶组织 T10。陶、陈可并行准备页面和模拟对接；真实数据库、模型和导出验收在各自条件满足后执行。
5. 吕、王收集六人实际可用与已用工时，各负责人重新估算剩余任务；11-30～12-18 的三个周段最多 90 人时，若每周六人各开 15 分钟会议则至多剩 85.5 人时用于其他工作。11-29 当周剩余额度未知；旧估算 127～211 人时与当前工作不能直接相减，整体按期完成风险高，仍保留十二类目标，不擅自删减。

### 上一轮本地变更文件清单（本轮新增内容以 Git 状态为准）

以下只列工作树中的仓库文件；构建产物和未改动的其他工作树不在清单内。

**修改的已有文件**

- `.gitignore`
- `.specify/memory/constitution.md`
- `AGENTS.md`
- `client-harmony/entry/src/main/ets/entryability/EntryAbility.ets`
- `client-harmony/entry/src/main/module.json5`
- `docs/00-project/decisions-pending.md`
- `docs/03-architecture/data-design.md`
- `docs/03-architecture/high-level-design.md`
- `docs/04-collaboration/agent-collaboration.md`
- `docs/04-collaboration/coding-standards.md`
- `docs/04-collaboration/git-workflow.md`
- `docs/04-collaboration/review-process.md`
- `docs/04-collaboration/team-roles.md`
- `docs/05-planning/development-plan.md`
- `docs/05-planning/milestones.md`
- `docs/05-planning/risk-register.md`
- `docs/05-planning/tasks.md`
- `docs/06-quality/readiness-checklist.md`
- `docs/06-quality/test-plan.md`
- `docs/07-environment/deployment-plan.md`
- `docs/07-environment/setup-guide.md`
- `server/pom.xml`
- `specs/001-authorized-export/tasks.md`

**新增、尚未暂存的文件**

- `.github/pull_request_template.md`
- `.github/workflows/ci.yml`
- `README.md`
- `client-harmony/entry/src/main/ets/common/network/ApiClient.ets`
- `client-harmony/entry/src/main/ets/common/network/AppServices.ets`
- `client-harmony/entry/src/main/ets/common/network/HarmonyHttpTransport.ets`
- `client-harmony/entry/src/main/ets/common/network/RequestPolicy.ets`
- `client-harmony/tests/request-policy.test.mjs`
- `scripts/build.ps1`
- `scripts/check-env.ps1`
- `scripts/scan-secrets.py`
- `scripts/test.ps1`
- `scripts/test_secret_scan.py`
- `server/README.md`
- `server/src/main/java/com/cceased/legaldocuments/auth/FailClosedAuthenticationFilter.java`
- `server/src/main/java/com/cceased/legaldocuments/common/IdempotencyKey.java`
- `server/src/main/java/com/cceased/legaldocuments/document/DraftPatchMerger.java`
- `server/src/main/java/com/cceased/legaldocuments/model/SimulatedModelAdapter.java`
- `server/src/main/resources/application.properties`
- `server/src/main/resources/db/migration/README.md`
- `server/src/test/java/com/cceased/legaldocuments/FailClosedHttpTest.java`
- `server/src/test/java/com/cceased/legaldocuments/IdempotencyKeyValidationTest.java`
- `server/src/test/java/com/cceased/legaldocuments/SimulatedModelAdapterTest.java`
- `server/src/test/java/com/cceased/legaldocuments/document/DraftPatchMergerTest.java`


## 12. 2026-11-29 共享基线发布前记录（历史）

以下是 PR #6 合并前的计划与当时状态；实际合并和证据缺口见第 11 节的合并后补充记录。

- 原始 main：`2fe1699ae05dfcf2326a41b7e0af6517b01280cd`；工程候选提交：`42f251c4fbc4aa0a0c971a06300baa1285e5ae22`，分支 `chore/team-development-readiness`。本节与成员任务书属于候选后的文档变更，不能把工程提交误称为包含自身后续文档。实际文档提交及 PR 合并提交以 Git 记录为准。
- 已以本机回环临时 CONNECT 隧道验证 Git 读取远端，保留 TLS 证书验证且未修改全局网络配置。2026-11-29 仓库 Actions 权限允许，个人私有仓库变量 `ENABLE_PR_CI` 未设置；额度未核实，不主动触发计费作业。跳过、取消或未运行均不计通过，最新状态以 PR 实际作业为准。
- 候选须经非作者真实人类评审、非作者在自己电脑独立构建并记录，以及明确合并授权；R05 其余四人的访问、R18/R19 的共享流程与 R28 独立构建均按实际证据更新。此处不是对评审、合并或业务验收的虚构确认。
- 六份任务书和团队总览同指工程候选，仍为未分发草稿；合并后依据实际 main SHA 核对任务状态、路径与命令，再通过正常工作流更新正式分发版。CI、真实数据库、鸿蒙设备、模型和法律专业核验分别保留实际状态。
