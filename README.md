# 法律文书辅助生成系统

六人课程项目采用鸿蒙原生 ArkTS / ArkUI Stage、Java 21 / Spring Boot 和 MySQL 8.4.13 LTS。MVP-3 V3 的课程首期范围已确认，目标为 2026-12-18 交付 D01 民间借贷纠纷民事起诉状、D09 工业品买卖合同和 D10 城镇住房租赁合同。原有编号和配置框架用于后续扩展。

## 当前状态

主线已接入三类配置驱动的普通和 AI 预览、人工编辑保存、显式审核、历史及同版 DOCX 导出。D01 法院版 v2 隔离发布与真机分段验证，以及 D09/D10 正式版式、受控登记和三类完整验收的状态见[集成报告](docs/06-quality/t07-d01-integration-report.md)。

## 快速开始

从 GitHub 私有仓库检出后，在仓库根目录运行下列 PowerShell 7 命令。先准备 JDK 21、Maven 和配套 DevEco / Hvigor / SDK；客户端纯逻辑测试还需要支持 `stripTypeScriptTypes` 的 Node.js（本机使用 Node 24）。缺少工具时脚本会报错，不自动安装或更改全局配置。

```powershell
pwsh -NoProfile -File scripts/check-env.ps1 -Module all
pwsh -NoProfile -File scripts/build.ps1 -Module all
pwsh -NoProfile -File scripts/test.ps1 -Module all
```

将 `all` 换成 `server` 或 `harmony` 可分别检查、构建或测试。服务端构建默认使用 Maven 离线模式，所需工件须事先按项目授权准备；缺少缓存会明确失败。鸿蒙构建生成 HAP，但是否签名、安装和运行须从实际日志和设备结果分别确认。客户端 Node 测试只检查可移植请求逻辑，并非鸿蒙设备测试。

## D01 法院版 v3 本地演示

使用已批准的本地或测试数据库、测试账号和模型，输入虚构案情。数据库须完成当前版本所需的迁移和模板发布。设置 D01 模板 UUID 时，选用已发布且配置摘要与 [v3 字段规格](server/src/main/resources/templates/d01-v3-field-spec.json)绑定一致的法院版。保留对应的受控 DOCX 资产供导出。部署和发布细节见[服务端说明](server/README.md)及[部署计划](docs/07-environment/deployment-plan.md)。

在启动服务端的终端，通过现有受控方式注入以下环境变量。密钥、密码和签名材料保存在仓库外。

| 用途 | 环境变量 | 配置 |
| --- | --- | --- |
| 本地数据库 | `LEGAL_DB_URL`、`LEGAL_DB_USER`、`LEGAL_DB_PASSWORD` | 项目测试库连接和应用账号。MySQL TLS 使用 `sslMode=VERIFY_IDENTITY`，JVM 信任测试库 CA。 |
| HTTPS | `D01_HTTPS_ADDRESS`、`D01_HTTPS_PORT`、`D01_HTTPS_KEYSTORE`、`D01_HTTPS_KEYSTORE_PASSWORD` | 监听地址、端口和 PKCS12 证书。设备须能访问该地址并信任匹配域名或 IP 的证书。 |
| 发布模板 | `D01_TEMPLATE_VERSION_ID`；可选 `D09_TEMPLATE_VERSION_ID`、`D10_TEMPLATE_VERSION_ID` | 已正式发布的版本 UUID。独立法院版 DOCX 目录通过 Spring 配置 `legal.d01.court-template-directory` 指定。 |
| 账号与角色 | `D01_INPUT_ROLES`、`D01_REVIEWER_ROLES` | 已启用录入账号和审核账号的角色。已有授权人按项目流程给审核人授予目标文书的查看与审核权。 |
| 可选测试账号配置 | `D01_DEFAULT_REVIEW_INPUT_ID`、`D01_DEFAULT_REVIEWER_ID`、`LEGAL_DOCUMENTS_AUTO_GRANT_ADMIN_ID`、`D01_GRANT_AUDIT_ROLE` | 前两项配对填写测试账号 UUID。其余分别指定获准的自动授权管理员 UUID 和审计角色，用不到可留空。 |
| 模型 | `LEGAL_D01_DEEPSEEK_API_KEY`、`D01_MODEL_DEPLOYMENT_ID`、`D01_MODEL_ID`、`D01_MODEL_ENDPOINT`、`D01_MODEL_ENABLED` | 默认 `auto`，密钥和部署标识齐备才启用。模型默认 `deepseek-flash`，端点默认官方 DeepSeek HTTPS。已配置的其他兼容端点使用 `LEGAL_D01_MODEL_API_KEY`。显式设 `false` 关闭模型。 |
| 模型限额 | `D01_MODEL_MAX_INPUT_CHARACTERS`、`D01_MODEL_MAX_OUTPUT_TOKENS`、`D01_MODEL_TIMEOUT_SECONDS` | 默认依次为 12000、4096、45。 |
| 提取链路 | `D01_PIPELINE`、`D01_PIPELINE_MAX_CALLS`、`D01_PIPELINE_COMPARE_V1` | 默认依次为 `v3`、6、`false`。对照验证时让 v1 和 v3 分别运行。保持旁路对照关闭。 |

在仓库根目录构建并启动服务端。示例中的路径指向已批准的法院版资产目录。

```powershell
pwsh -NoProfile -File scripts/build.ps1 -Module server
java -jar server/target/legal-document-generator-0.0.1-SNAPSHOT.jar --spring.profiles.active=d01-backend '--legal.d01.court-template-directory=<本地法院版资产目录>'
```

用配套 DevEco Studio 打开 `client-harmony`，为测试设备配置本地调试签名。回到仓库根目录构建 HAP，确认使用签名产物，并通过 HDC 安装到目标设备。

```powershell
pwsh -NoProfile -File scripts/build.ps1 -Module harmony
hdc list targets
hdc -t '<设备标识>' install -r '<签名的 HAP 路径>'
```

HAP 位于 `client-harmony/entry/build/default/outputs/default/`。在登录页打开「服务设置」，填写测试服务 HTTPS 地址。使用录入账号新建 D01，保存虚构案情并提取，核对账本、补齐表单、保存预览并送审。审核账号处理同一版本后，刷新并下载 DOCX。

回退时，在同一启动环境设置 `$env:D01_PIPELINE = 'v1'` 并重启服务，继续使用同一已发布模板 UUID。移除此环境变量后重启，恢复默认 v3。该开关控制提取链路，v1 和 v3 可以在同一测试模板上对照。

## 数据、测试报告和安全

- 只使用虚构或脱敏数据。不要提交令牌、密码、签名材料、数据库文件或真实文书。服务端正常启动不连接数据库。Flyway 入口只在显式 profile 下配置，执行迁移前须确认专用数据库、权限、迁移脚本和操作授权；详见 [server/README.md](server/README.md)。
- Java 测试报告位于 `server/target/surefire-reports/`。JaCoCo 覆盖率 profile 已在本机经授权准备依赖并运行，报告位于 `server/target/site/jacoco/`；它只反映已测工程代码，不能代表业务验收。其他成员仍须准备各自的依赖缓存。
- `python scripts/scan-secrets.py` 对当前 Git 跟踪、未忽略的新文本文件及暂存变更内容做有限模式检查，并阻止常见签名材料文件名；**不**检查忽略文件、二进制内容或 Git 历史，也不能替代完整安全审查。
- [GitHub Actions 工作流](.github/workflows/ci.yml)提供手动触发及受控的 PR 触发：负责人核实私有仓库额度、费用和所需授权后，才能设置仓库变量 `ENABLE_PR_CI=true`。变量未启用时 PR 作业会跳过；**跳过不是通过**，不得作为合并证据。2026-11-29 本机复验时工作流尚未推送或实际运行，也没有依赖漏洞扫描结果；发布后的情况以实际 PR 为准。

## 协作与追踪

查看[开发计划](docs/05-planning/development-plan.md)、[里程碑](docs/05-planning/milestones.md)、[软件需求规格](docs/01-requirements/SRS.md)和[验收标准](docs/06-quality/acceptance-criteria.md)。

按 [六人任务和文件所有权](docs/04-collaboration/team-roles.md#首轮并行任务与文件所有权2026-11-29) 建立功能分支；公共接口、数据和共享文件由对应负责人协调。PR 使用现有模板，按 D-30、D-31 由负责人检查并留证。适用的课程代码 PR 由非作者评审，并在评审人自己的电脑独立构建和留证。`main` 当前没有已核实的平台分支保护，合并人须执行[人工门禁](docs/04-collaboration/git-workflow.md#平台状态与人工合并门禁)。

当前真实证据、R01–R28 和剩余阻塞见[开发准备检查报告](docs/06-quality/readiness-checklist.md#11-2026-11-29-协作开发修复与验收)。任务编号及 D01 依赖见[任务清单](docs/05-planning/tasks.md)。

成员接入与环境回报见[开发环境指南](docs/07-environment/setup-guide.md#10-成员首次依赖准备与独立复核)。项目历史报告、Wiki 和图源见[团队资料索引](docs/00-project/source-inventory.md#2026-12-02-github-团队共享资料)。
