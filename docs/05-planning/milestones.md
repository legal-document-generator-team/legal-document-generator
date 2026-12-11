# MVP-3 V3 里程碑与工时安排

更新日期：2026-12-11。首期目标为 **2026-12-18**，交付 D01、D09、D10。任务、负责人及依赖见[开发计划](development-plan.md)和[任务清单](tasks.md)。

## 2026-12-11 结项与交付

按项目负责人指示，以当前进度结束首期开发。交付范围为 D01 民间借贷纠纷民事起诉状、D09 工业品买卖合同、D10 城镇住房租赁合同。构建与复核的代码基线是 [`47ebf15`](https://github.com/legal-document-generator-team/legal-document-generator/commit/47ebf1507e215e38439461574ca2b37cb560aea9)，已合入 [PR #100](https://github.com/legal-document-generator-team/legal-document-generator/pull/100)。原计划窗口保留在下方供回溯。

| 验收范围 | 已核实的交付证据 | 结项时待验收 |
|---|---|---|
| 草稿、提取、确认、预览、审核和同版 DOCX 导出（SPEC-02–07、SPEC-09） | 主线涵盖三类文书共用流程。PR #100 记录本机隔离 MySQL 已登记 D01 v7、D09 v5、D10 v4，HTTPS 回读一致。PR #99 对上一轮三版使用模型替身，覆盖短件、长件、审批、下载和审计。 | 三类当前版本在同一目标环境完成签名 HAP、真机 WPS 打开、下载文件与同次审计摘要核对，以及切换和回退。 |
| AI 提取与辅助预览（SPEC-03 / AC03） | PR #94 留有 D01 真实模型黄金集及 API 26 模拟器流程证据，含人工补录、普通与 AI 预览、审核与系统保存。黄金集中 v3 召回低于当时 v1。 | 基于当前主线和三类当前模板的真实模型回归、课程最终验收。 |

- **本次主线复验。** `mvn -o -B -ntp -f server/pom.xml verify` 打包成功。451 项测试中 438 项通过、13 项因未注入受控 D01 模板测试资产跳过，零失败、零错误。`node --disable-warning=ExperimentalWarning --test client-harmony/tests/*.test.mjs` 通过 225 项，零失败、零跳过。PR #100 留有 1.0.8 HAP 构建记录。本次复验使用离线工程测试，沿用既有 HAP 构建及隔离接线证据。
- **演示与恢复入口。** 从该基线按[仓库快速开始](../../README.md#快速开始)构建，使用获准的测试库、测试账号和虚构数据。按[服务端说明](../../server/README.md)核对模板并配置本地 HTTPS，按[部署计划](../07-environment/deployment-plan.md)检查备份、模板资源和回退点。历史模板与真机证据见[集成报告](../06-quality/t07-d01-integration-report.md)、[PR #94](https://github.com/legal-document-generator-team/legal-document-generator/pull/94)、[PR #99](https://github.com/legal-document-generator-team/legal-document-generator/pull/99)。
- **未完事项及归属。** 王负责汇总设备、真实模型和课程验收证据，马负责隔离环境发布、回退和共享运维核验。D01 受控交接沿用 [Issue #60](https://github.com/legal-document-generator-team/legal-document-generator/issues/60) 与 [Issue #43](https://github.com/legal-document-generator-team/legal-document-generator/issues/43)。本次结项状态为代码和证据归档。团队环境的正式切换、课程及用户最终验收待签收。

## 1. 阶段安排

| 窗口 | 目标 | 阶段检查 |
|---|---|---|
| 12-05～12-06 | 同步三类范围与验收口径，接续 D01 法院版 v2 隔离环境及设备联调，平行准备 D09/D10 配置、公开示范文本栏目和版式 | 范围及课程确认已登记；发布版本、环境和已做步骤均能定位；缺口进入现有任务 |
| 12-07～12-13 | 优先闭合 D01 设备、导出与真实模型证据，推进 D09/D10 各版模板登记及三路径验证 | 按类型记录受控发布、显式审核、指定版本导出、WPS 打开和实际模型验证；跟踪基础场景和专项缺陷 |
| 12-14～12-18 | 修复阻塞缺陷，进行三类回归、部署和回退验证，整理签名 HAP、构建记录与课程材料 | 王组织最终验收，逐项关联 21 项基础场景、V3-AC01～14、课程 CQ 证据及仍未完成事项 |

## 2. 工时上限与登记

每人每周最多 5 小时，六人每个周段合计上限 30 人时。12 月 5 日当周仅可使用个人本周未用额度。12 月 7 日与 12 月 14 日开始的两个周段合计理论上限 60 人时。实际可投入时间、已用工时、前置条件和设备使用确认后再排具体工作。会议、评审、故障处理、回归与课程材料均计入个人上限。

各成员按任务编号记录负责人、协作人、已用与剩余工时、阻塞和成果位置。吕、王汇总，马核对依赖。主任务与子任务的工时合计一次。

## 3. 任务依赖与并行安排

D01 优先验证已登记法院版、确认快照、正文预览、显式审核和同版导出。D09/D10 模板资源、字段与版式可同时准备，具备对应版本与环境条件后即联调。按 D-34 直接认领、自测和留证。隔离环境、真机、模型、发布和回退证据见[集成报告](../06-quality/t07-d01-integration-report.md)及[部署计划](../07-environment/deployment-plan.md)。

## 4. 估算依据与进度风险

由吕、王根据实际工时和外部等待更新安排。发布或设备阻塞时推进可独立验证的工作，在对应 Issue 或 PR 登记影响。影响目标日期或验收的缺口进入[风险登记](risk-register.md)，以核实的结果和剩余工作量评估交付。
