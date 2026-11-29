# Git、分支与版本管理规范

- 2026-11-29 按 D-28、D-29 对齐现行流程。正式业务开发已授权；成员实际能力、工时及其各自权限仍待核实。
- 输入：[Agent 协作规范](agent-collaboration.md)、[六人职责](team-roles.md)、[需求追踪](../00-project/requirements-traceability.md)、[待决事项](../00-project/decisions-pending.md)。课程材料指向 Azure DevOps Server 2022；D-21 已确定 GitHub 作为主仓库，课程平台按教师要求提交。实际工作目录、仓库权限及提交记录见 Q-23。
- 2026-11-29 只读核查：[GitHub 私有主仓库](https://github.com/Cceased/legal-document-generator) 默认 `main` 为 `2fe1699`，PR #1–#5 已合并，Actions 暂无运行；`main` 的分支查询返回 `protected: false`。保护详情对当前连接不可读，rulesets 查询提示私有仓库需要升级或公开才能启用，不能推断所有规则集状态。仓库保持私有，不因此购买服务或修改安全设置。

## 1. 范围与基线

主仓库使用 **Git + 功能分支 + PR**，以一个稳定集成分支承载已审查成果；以下将其称为 `main`，若教师指定其他名称，以实际课程规定为准并更新文档。无需预设 `develop`、多仓库或微服务仓库。D-29 已满足项目级正式业务开发授权；各任务仍须符合其已确认的需求 / 设计、适用环境条件和专业核验要求。

工作副本包含项目代码、根 AGENTS.md、项目 docs、共享 .specify 骨架及单功能 specs。课程原件、报告、Wiki 和图源按[资料索引](../00-project/source-inventory.md)定位。暂存和上传前核对变更范围及敏感信息。

## 2. 分支约定

| 分支 / 引用 | 作用 | 规则与示例 |
|---|---|---|
| `main` | 稳定集成基线。 | 禁止团队成员直接向 `main` 提交业务代码；通过人工门禁及适用验证的 PR 才可合并。平台保护状态见上，策略和权限变动须另获授权。 |
| `feature/<简短主题>` | 一个需求或可独立验收的功能增量。 | 如 `feature/fr05-generation`；有真实任务 ID 时可纳入名称，不伪称平台已有工作项。 |
| `fix/<简短主题>` | 一个明确的缺陷修复。 | 如 `fix/auth-revocation`；关联实际缺陷和回归用例。 |
| `docs/<简短主题>` | 文档 / 规格的经授权变更。 | 如 `docs/spec-review`；不能用文档分支绕开已批准需求的变更审批。 |
| `test/<简短主题>` 或 `chore/<简短主题>` | 测试改进或必要工程配置。 | 如 `test/export-permission`；配置、依赖和安全策略变动仍按授权规则执行。 |

主题建议小写字母、数字与连字符；不放姓名、文书正文或秘密。一个分支集中一个可审查目的。需要并行写入时先确定文件所有权；仓库存在且用户授权、隔离确有必要时优先使用独立工作树。不假定多个 Agent 自动互相隔离。

## 3. 提交约定

建议使用 `type(scope): 简短说明`，类型包括 `feat`、`fix`、`docs`、`test`、`refactor`、`chore`；`scope` 与说明反映实际改动，可用团队容易理解的中文或英文。例如 `fix(auth): 拒绝已撤销授权的导出`。如有真实任务 / 缺陷 ID，在提交说明或 PR 中引用；计划中的 PBI 和示例编号不能冒充已创建的平台工作项。

提交前由作者检查具体文件的差异和暂存范围，执行该变更需要的检查；只暂存明确批准的路径。不得提交模型密钥、令牌、真实客户正文、私人配置或无意纳入的资料。若发现秘密已进入暂存或历史，停止推送并通知用户；由凭证持有人决定失效 / 轮换，未经授权不重写历史或删除文件。

**Agent 未经用户明确要求不得执行提交、推送、合并、重写历史或重置。** 文中提交格式是未来团队规范，不是现在执行的授权。

## 4. PR、评审与合并

1. 作者准备关联需求、Spec / AC、变更范围、风险、证据和未执行项；只引用真实存在的任务 / 缺陷。模板与评审门禁见[评审流程](review-process.md)。
2. 按 D-28 由吕统一审查代码、配置及测试记录；吕为作者或共同作者时记为自审，另请非作者人类完成课程所需评审。授权、版本 / 事务、模型结果校验、法律模板和导出等高风险变更，还需对应技术、测试或专业领域人员参与。Agent 审查不能代替规定的人类评审。
3. 在提交评审和合并前，对当前源分支最新提交及目标分支基线检查冲突和适用验证；记录源 / 目标版本、执行环境和结果。源或目标变化使证据失效时重新验证，实质变更重新评审，不能沿用旧结论。
4. 必需检查失败、未执行或无法获得人工批准时不合并；课程要求代码 PR 的非作者评审人在自己的电脑拉取待审分支，运行经授权的一键构建脚本，并将结果截图或复制到 PR 评论。作者的本地结果仅为补充；没有 CI 也不能省略该人工构建。纯文档检查按风险选择，不要求为文档编写业务测试。不能将人工查看冒充 CI 或将未运行的脚本标为通过。
5. 拟默认采用 **Squash merge** 合并一个完整 PR，便于稳定分支追踪；若课程要求保留提交历史或平台不支持，先评审后调整。记录 PR、合并后提交和关联任务 / Spec；不自动删除源分支。

Microsoft 的 [Azure DevOps Server 2022 分支策略说明](https://learn.microsoft.com/en-us/azure/devops/repos/git/branch-policies?view=azure-devops-2022)支持评审与构建验证等策略；[Squash merge 说明](https://learn.microsoft.com/en-us/azure/devops/repos/git/merging-with-squash?view=azure-devops-2022)适用于该产品线。具体服务器版本、权限及选项以实际平台为准，当前未验证。

### 平台状态与人工合并门禁

- 在平台未可靠强制门禁时，由合并人逐项核对 D-28 审查、适用的非作者人类评审与独立构建、冲突、检查结果、真实任务关联及必要审批；任一必需项缺失不得合并。禁止以管理员权限绕过。若后续拟启用服务端策略，须核实可用性并另获授权。
- 工作流仅在 `ENABLE_PR_CI=true` 时为 PR 启动验证；负责人须先核实私有仓库费用与权限。GitHub 对跳过作业可能显示成功状态，合并人必须核对该作业确实执行且通过，不能把“跳过”当作验证；实际验证结果以 PR 作业记录为准。
- 按课程任务书，PR 应说明 AI 辅助比例与验证方式；未使用时如实说明。课程要求的评审人独立构建及其 PR 证据仍须执行；以实际脚本与执行结果为准。
- 构建验证需要已有流水线；没有流水线时只能使用可复核的本地检查，**不能描述成分支策略或自动 CI 已生效**。修改服务器策略、权限或启用远程服务须单独获用户授权，并由有权限的人按课程要求操作；仓库内工作流文件按任务授权处理。
- 具有策略绕过权限的人仍须遵守团队门禁；不假设平台会自动阻止所有越权或绕过。按需复核权限和策略，未经授权不改安全设置。[官方权限说明](https://learn.microsoft.com/en-us/azure/devops/repos/git/branch-permissions?view=azure-devops-2022)。
- Microsoft 文档指出 Azure DevOps CLI 命令不支持 Azure DevOps Server；后续如确认为课程本地服务器，优先由获授权的管理员在实际服务器界面核对可用功能，不照搬云服务的 CLI 命令。[官方分支策略说明](https://learn.microsoft.com/en-us/azure/devops/repos/git/branch-policies?view=azure-devops-2022)。

## 5. 冲突与并行协作

1. 发现同一文件并行修改或 PR 冲突时，暂停受影响合并；先确认各方的未提交 / 未合并内容、文件所有权、原始基线和实际权限，不覆盖、删除或重置任何工作。
2. 由文件负责人和相关作者共同理解两边的 Spec / AC 语义；公共 API、数据库契约、需求或 ADR 产生实质冲突时，马、吕协调并按要求请用户评审。
3. 需要同步目标分支或创建合并提交时，先按用户授权和实际仓库流程操作；默认保留共享历史，不使用强推或重写历史。不得机械选择一边覆盖另一边。
4. 冲突解决后检查最终差异，重新运行受影响检查并请相关人复审；如有无法恢复或不明的用户修改，停止并报告，不以重建仓库掩盖问题。

## 6. 版本与交付记录

建议以 `v主版本.次版本.修订号` 命名未来交付，如 `v0.1.0` 表示早期增量；具体编号和是否标记由团队及课程要求评审后确定。里程碑记录应包含实际基线提交、需求 / 模板版本、构建环境、已执行与未执行测试、已知问题和用户 / 教师验收状态。不存在的分支、提交、标签、PR 和验收证据不得预填为真实记录。

需求或架构变更按[评审流程](review-process.md)处理；任务、排期与里程碑随实际进度更新。

### 首次检出的规范验证

从主仓库检出后，在仓库根目录运行下列 PowerShell 命令。试点路径通过当前进程传给 Spec Kit；本机功能指针 `.specify/feature.json` 继续由 Git 忽略。

```powershell
$env:SPECIFY_FEATURE_DIRECTORY = 'specs/001-authorized-export'
$env:SPECIFY_FEATURE_NO_PERSIST = '1'
try {
    pwsh -NoProfile -File .specify/scripts/powershell/check-prerequisites.ps1 -Json -RequireSpec -RequireTasks -IncludeTasks
} finally {
    Remove-Item Env:SPECIFY_FEATURE_DIRECTORY, Env:SPECIFY_FEATURE_NO_PERSIST -ErrorAction SilentlyContinue
}
```

课程工作项 #61781 的规格摘要以 Git 存储的文件字节为准。Git 在部分 Windows 工作副本会将 LF 检出为 CRLF。可以对 Git 版本的字节核验 SHA-256，以下命令不会改工作副本。需核对其他基线时，将 `HEAD` 换成该基线的提交号。

```powershell
python -c "import hashlib, subprocess; print(hashlib.sha256(subprocess.check_output(['git', 'show', 'HEAD:specs/001-authorized-export/spec.md'])).hexdigest())"
```
