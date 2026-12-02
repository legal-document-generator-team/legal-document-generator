# 法律文书辅助生成系统开发宪章

2026-11-18 用户确认 C 阶段宪章与单功能试点已审核，进入团队与课程关联阶段。各条约束的批准范围以[决策记录](../../docs/00-project/decisions-pending.md)为准。

## 一、按规格和批准范围工作

每项任务关联 FR、SPEC 和 AC。SRS 维护全局范围，功能 Spec 维护业务行为，API、数据设计和 ADR 维护公共契约。变更已确认的规则时，由负责人列出影响，经人工评审后同步规格、设计、任务与测试。2026-11-29 的 D-29 已授权全部正式业务开发，项目进入正式开发阶段；G2 已满足。需求、公共契约、环境操作及模板专业核验仍分别满足适用条件。[需求追踪](../../docs/00-project/requirements-traceability.md)

## 二、架构与数据边界

客户端使用鸿蒙原生 ArkTS / ArkUI Stage。服务端沿用方案 A 和 MySQL 8.4.13 LTS 基线。十二类文书共享流程，各自维护模板配置。文书字段、适用范围与法律依据由具备相应能力的人员核验。开发与验证使用虚构或脱敏数据，日志只保留定位问题所需的元数据。[总体设计](../../docs/03-architecture/high-level-design.md) · [数据设计](../../docs/03-architecture/data-design.md)

## 三、模块责任与 Agent 协作

任务认领写明负责人、依赖、可改文件和验证方式。马协调公共契约，陶协调鸿蒙公共组件，各模块复用既有接口。成员自行选择工具；Agent 遵循根目录工作约定。发现文件所有权重叠或契约冲突时，先交协调者处理。[成员职责](../../docs/04-collaboration/team-roles.md) · [Agent 协作规范](../../docs/04-collaboration/agent-collaboration.md)

## 四、质量与交付证据

沿用功能分支和 PR 流程。按 D-30 由任务负责人核对代码、配置和测试记录。课程要求的非作者人类审查及代码 PR 在非作者自己电脑独立构建另行留证。检查覆盖正常、权限拒绝、失败与恢复路径。记录版本、命令、环境、预期、实际结果及未运行原因，使用真实结果判断 DoD。代码质量、测试与课程留证分别按既有规范执行。[编码规范](../../docs/04-collaboration/coding-standards.md) · [Git 工作流](../../docs/04-collaboration/git-workflow.md) · [评审流程](../../docs/04-collaboration/review-process.md) · [测试计划](../../docs/06-quality/test-plan.md)

## 五、维护与评审

吕汇总原则变更，涉及的模块负责人复核影响。批准记录附日期和来源，再更新宪章及关联文件。Spec Kit 共享骨架服务于同一份规范正文；工具初始化、文档核对、业务验收分别留证。
