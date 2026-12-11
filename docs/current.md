# 三类文书系统说明
适用代码基线 [47ebf15](https://github.com/legal-document-generator-team/legal-document-generator/commit/47ebf1507e215e38439461574ca2b37cb560aea9)。

## 模块、表单和出件
|代码|名称|表单要点|本机隔离登记|
|---|---|---|---|
|D01|民间借贷纠纷民事起诉状|法院版的主体、诉请、借贷事实和证据，区分事实日期与签署日期|v7|
|D09|工业品买卖合同|货品行、付款安排、交付与验收|v5|
|D10|城镇住房租赁合同|租赁物、期限、租金、押金、修缮与交割|v4|

类型、模板 ID 和模板版本共同决定字段与出件资源。上表是结项时本机隔离 MySQL 与 HTTPS 回读的登记批次。发布与验收按各实际环境验证。 [结项记录](05-planning/milestones.md#2026-12-11-结项与交付)

## 鸿蒙端使用
打开「服务设置」并保存获准的测试 HTTPS 地址。登录后点「新建文书」，选择类型。保存叙述后可提取并核对来源，也可以直接手工填写。按模板补齐后用「检查并确认信息」，打开「普通模板预览」或「AI 生成预览」。按需要编辑并「保存正文」，选合格审核人后「提交审核」。

审核人从「审核待办」打开版本，通过或填写意见退回。录入人刷新结果，必要时派生新修订。已获当前导出权限的人打开指定通过版，使用「下载 Word 文书（.docx）」及「保存文件」。

## 数据和实现
鸿蒙端由 ArkTS / ArkUI Stage 应用发起 HTTPS 请求。服务端由 Java 21、Spring Boot、MySQL 及 Flyway 支撑。文书版本固定模板版本，草稿通过修订号保护，确认后形成快照。AI 任务和处理后的候选随任务留存，录入人须显式采用或补录。审核任务绑定版本与保存正文。导出按动作授权、审核决定和目标版本核对，在相应导出事件记录摘要。 [总体设计](03-architecture/high-level-design.md) · [数据设计](03-architecture/data-design.md) · [接口](03-architecture/api-contract.md)

## 复核
从 [仓库入口](../README.md#快速开始) 获取离线构建方法。使用 [环境说明](07-environment/setup-guide.md) 和 [部署说明](07-environment/deployment-plan.md) 查验 HTTPS、受控模板与回退点。按 [测试计划](06-quality/test-plan.md) 和 [课程材料](00-project/source-materials/课程材料/README.md) 使用脚本、台账和假数据。
