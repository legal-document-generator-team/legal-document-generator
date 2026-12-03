# 法律文书辅助生成系统

六人课程项目：鸿蒙原生 ArkTS / ArkUI Stage 客户端、Java 21 / Spring Boot 服务端，数据库方案为 MySQL 8.4.13。十二类文书均保留在目标范围内，首轮优先完成 D01 民事起诉状。D-29 已授权正式业务开发；具体未决规则、法律模板、外部操作和验收仍按各自条件处理。

## 当前状态

本仓库目前提供可构建的工程基础，并非完整业务系统。服务端在真实认证与授权实现前默认拒绝所有 HTTP 请求，包括登录；不得移除此限制以便演示。D01 草稿部分更新的纯逻辑组件已提供，尚未连接授权、数据库或保存接口。模型夹具是显式调用的固定模拟数据，不是可查询的生成任务。鸿蒙端的请求和临时内存会话可供模块对接，但尚无安全持久化、页面闭环或设备联调。

## 快速开始

从 GitHub 私有仓库检出后，在仓库根目录运行下列 PowerShell 7 命令。先准备 JDK 21、Maven 和配套 DevEco / Hvigor / SDK；客户端纯逻辑测试还需要支持 `stripTypeScriptTypes` 的 Node.js（本机使用 Node 24）。缺少工具时脚本会报错，不自动安装或更改全局配置。

```powershell
pwsh -NoProfile -File scripts/check-env.ps1 -Module all
pwsh -NoProfile -File scripts/build.ps1 -Module all
pwsh -NoProfile -File scripts/test.ps1 -Module all
```

将 `all` 换成 `server` 或 `harmony` 可分别检查、构建或测试。服务端构建默认使用 Maven 离线模式，所需工件须事先按项目授权准备；缺少缓存会明确失败。鸿蒙构建生成 HAP，但是否签名、安装和运行须从实际日志和设备结果分别确认。客户端 Node 测试只检查可移植请求逻辑，并非鸿蒙设备测试。

服务端默认只监听本机回环地址，测试会短暂启动本机服务；局域网部署前须完成 HTTPS、证书信任及安全检查。请求层要求调用方提供 HTTPS 服务源，不自动重试写请求，并把临时令牌绑定到该源。设备重启后的安全存储和会话恢复尚未实现；本机 SDK 将 `PATCH` 标为 26.0.0 起可用，低版本设备的草稿保存目前被拒绝，必须由陶、马验证 API 22 的可行实现。

## 数据、测试报告和安全

- 只使用虚构或脱敏数据。不要提交令牌、密码、签名材料、数据库文件或真实文书。服务端正常启动不连接数据库。Flyway 入口只在显式 profile 下配置，执行迁移前须确认专用数据库、权限、迁移脚本和操作授权；详见 [server/README.md](server/README.md)。
- Java 测试报告位于 `server/target/surefire-reports/`。JaCoCo 覆盖率 profile 已在本机经授权准备依赖并运行，报告位于 `server/target/site/jacoco/`；它只反映已测工程代码，不能代表业务验收。其他成员仍须准备各自的依赖缓存。
- `python scripts/scan-secrets.py` 对当前 Git 跟踪、未忽略的新文本文件及暂存变更内容做有限模式检查，并阻止常见签名材料文件名；**不**检查忽略文件、二进制内容或 Git 历史，也不能替代完整安全审查。
- [GitHub Actions 工作流](.github/workflows/ci.yml)提供手动触发及受控的 PR 触发：负责人核实私有仓库额度、费用和所需授权后，才能设置仓库变量 `ENABLE_PR_CI=true`。变量未启用时 PR 作业会跳过；**跳过不是通过**，不得作为合并证据。2026-11-29 本机复验时工作流尚未推送或实际运行，也没有依赖漏洞扫描结果；发布后的情况以实际 PR 为准。

## 协作与追踪

按 [六人任务和文件所有权](docs/04-collaboration/team-roles.md#首轮并行任务与文件所有权2026-11-29) 建立功能分支；公共接口、数据和共享文件由对应负责人协调。PR 使用现有模板，按 D-30、D-31 由负责人检查并留证。适用的课程代码 PR 由非作者评审，并在评审人自己的电脑独立构建和留证。`main` 当前没有已核实的平台分支保护，合并人须执行[人工门禁](docs/04-collaboration/git-workflow.md#平台状态与人工合并门禁)。

当前真实证据、R01–R28 和剩余阻塞见[开发准备检查报告](docs/06-quality/readiness-checklist.md#11-2026-11-29-协作开发修复与验收)。任务编号及 D01 依赖见[任务清单](docs/05-planning/tasks.md)。

成员接入与环境回报见[开发环境指南](docs/07-environment/setup-guide.md#10-成员首次依赖准备与独立复核)。项目历史报告、Wiki 和图源见[团队资料索引](docs/00-project/source-inventory.md#2026-12-02-github-团队共享资料)。
