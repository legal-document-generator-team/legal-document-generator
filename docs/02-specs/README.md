# 功能 Spec 目录

本目录定位 D01、D09、D10 的共用 SPEC 与对应 AC。现行实现见[三类文书系统说明](../current.md)。

MVP-3 V3 以 D01、D09、D10 为首期，沿用 SPEC-01～10。普通与 AI 预览共用编辑、保存、显式送审、版本历史与同版 DOCX 导出。详见 [V3 验收映射](../00-project/requirements-traceability.md#v3-项目验收映射)。

状态：阶段 1 待评审草稿。[D-17、D-22 和 D-23](../00-project/decisions-pending.md) 中单独确认的规则已同步到对应 Spec。SPEC-09 / AC09 的 C 阶段试点评审已按 D-26 登记，整体需求基线和其余业务行为依各自记录继续评审。每份文件的存在不代表功能已经实现或测试已经执行。

业务范围和原验收由 [SRS](../01-requirements/SRS.md) 统筹；跨需求和场景的映射见 [追踪矩阵](../00-project/requirements-traceability.md)，待人工决定的问题见 [待决事项](../00-project/decisions-pending.md)。

| Spec | 功能 | 需求 / 原验收 |
|---|---|---|
| [SPEC-01](feature-specs/SPEC-01-auth.md) | 认证与授权 | FR01 / AC01 |
| [SPEC-02](feature-specs/SPEC-02-draft.md) | 文书录入与保存 | FR02 / AC02 |
| [SPEC-03](feature-specs/SPEC-03-elements.md) | 要素提取与确认 | FR03 / AC03 |
| [SPEC-04](feature-specs/SPEC-04-validation.md) | 必填缺项和冲突 | FR04 / AC04 |
| [SPEC-05](feature-specs/SPEC-05-generation-task.md) | 生成任务与恢复 | FR05 / AC05 |
| [SPEC-06](feature-specs/SPEC-06-generated-draft.md) | 生成与待审核版本 | FR06 / AC06 |
| [SPEC-07](feature-specs/SPEC-07-review.md) | 审核通过或退回 | FR07 / AC07 |
| [SPEC-08](feature-specs/SPEC-08-version-history.md) | 修订与历史 | FR08 / AC08 |
| [SPEC-09](../../specs/001-authorized-export/spec.md) | 授权导出 | FR09 / AC09 |
| [SPEC-10](feature-specs/SPEC-10-administration.md) | 账户、模板与审计 | FR10 / AC10 |

## 评审与维护规则

1. 产品负责人和相关成员先核对来源、范围、业务规则、异常与验收，不能把 AI 草稿直接当成批准结论。
2. 文书字段、适用范围、模板和法律依据由具备相应专业能力的人员核验；未知项保留待决，不凭空补全。
3. 批准后如需调整已确认的行为或验收口径，先记录变更与影响，经批准后同步 SRS、Spec、设计、任务及测试。
4. 技术栈、接口协议、数据结构和部署方案在后续设计阶段确定；此处只描述需要观察到的业务行为。
