# 本地开发、测试与演示部署计划

先核对当前服务端、签名 HAP、HTTPS、目标数据库和同一批次的模板资源。结项时的隔离版本为 D01 v7、D09 v5、D10 v4，实机或共享环境使用其自身的完成证据。

## Mmz 项目共享环境

首期 12 月 18 日交付 D01、D09、D10。8446 / V8 的 D01 法院版 v2 发布为隔离测试记录。正式服务切换前核对固定 JAR、项目专用 MySQL 备份及恢复、三类模板可信登记、HTTPS 和退回至已验证版本的步骤。设备导出及旧版回归以各自实测回执为准。

按 D-35，沿用马维护的 Mmz 和现有项目 HTTPS 地址。D01、D09、D10使用项目 MySQL 专库中的同一个业务账号。Flyway 仅在有新迁移时由现有迁移账号执行，在独立进程中注入迁移凭据。日常联调、重启和发布复用既有账号；首次设置或重置时可用符合 MySQL 策略的随机短语。本节是共享环境的实施口径。下文保留早期规划及独立开发、测试环境的说明。

### 一次性配置

1. 马在 Mmz 核对现有专库、业务账号、HTTPS 证书和服务启动参数，由六名成员分别使用本人 Windows 身份加入项目操作组。再建立独立的 JEA 执行组，供 JEA 虚拟身份使用。操作组通过项目端点发起操作。执行组仅读取任务定义及运行项目任务，持有下文明确列出的目录权限。继续使用现有获准的远程访问及加密交接通道。 [JEA 会话与执行身份](https://learn.microsoft.com/en-us/powershell/scripting/security/remoting/jea/session-configurations)
2. 在受保护的 `%ProgramData%\LegalDocumentGenerator` 中准备下表文件。目录和脚本的写入权交给部署配置维护人员。Windows 计划任务身份读取运行所需文件，JEA 执行组读取连接及发布所需文件。操作员通过固定命令使用能力。选择拟部署的 JAR 前记录当前运行提交、启动方式和配置备份。

   | 路径 | 配置 |
   | --- | --- |
   | `operations.psd1` | PowerShell 数据文件，包含 `Origin`（现有 HTTPS 源地址）和 `JavaExe`（Mmz 已有 Java 21 的绝对路径）。 |
   | `runtime\server.jar`、`runtime\mmz-backend.ps1` | 放入经核对的服务端可执行 JAR 和仓库脚本。 |
   | `private\database.ps1` | 复用现有受控注入方式，给子进程配置 `LEGAL_DB_URL`、`LEGAL_DB_USER`、`LEGAL_DB_PASSWORD` 及数据库 CA 信任。JDBC URL 启用 `sslMode=VERIFY_IDENTITY`。法院版另设置 `PROJECT_COURT_ASSETS` 为现有受控资产目录。 |
   | `private\runtime.ps1` | 注入现有 HTTPS、当前模板版本、业务角色及其他启动参数。 |
   | `private\publisher.ps1` | 注入固定的获准应用发布账号 `PROJECT_PUBLISHER_LOGIN`、`PROJECT_PUBLISHER_PASSWORD`。保留凭据在 Mmz 的私密存储，日志中仅记录版本、校验摘要和请求 ID。 |
   | `control\backend.lock` | 预先创建空文件，仅授予 JEA 执行组文件读写权限，用于串行执行启动和重启。 |
   | `logs` | 预先创建目录，供计划任务身份写入受保护的后端日志。 |
   | `approved-releases\<模板 UUID>\registration.json` | 受信发布登记。通过固定加密取件入口交接，核对后由担任批准登记职责的项目成员放入对应版本目录。存放获准法院版 DOCX 时，沿用以 SHA-256 命名的资产路径。 |
   | `transcripts` | JEA 会话记录目录，由主机维护人员保护。保留实际连接身份和发布请求 ID，与数据库审计关联。 |

3. 注册名为 `LegalDocumentGenerator-Mmz` 的**按需运行任务**，动作使用 Windows PowerShell 5.1 的绝对路径和参数 `-NoProfile -NonInteractive -File "<项目目录>\runtime\mmz-backend.ps1" -Action Serve`。采用专用项目运行身份、允许按需启动、执行时限设为零、重复实例策略为 `IgnoreNew`，触发器留空。通过 Task Scheduler 的任务安全描述符向 JEA 执行组授予该任务的读取和执行权，保留原有 SYSTEM 和维护权限。现有后端若仍由其他方式运行，由马按已记录的回退方式完成首次交接，再由此任务接管现有 HTTPS 端口。 [任务权限](https://learn.microsoft.com/en-us/windows/win32/taskschd/security-contexts-for-running-tasks) · [按需任务](https://learn.microsoft.com/en-us/powershell/module/scheduledtasks/new-scheduledtask)
4. 将 `scripts/MmzProjectOperations` 放到 Mmz 受管理员控制的 Windows PowerShell 模块目录。在现有获准 WinRM HTTPS 通道上注册 `LegalDocumentGenerator-Mmz` JEA 端点。将六人所在操作组映射到 `LegalDocumentGeneratorOperator` 角色，设置上述执行组为 `RunAsVirtualAccountGroups`，并启用受保护的会话记录。使用主机已获准的证书和访问范围。

   ```powershell
   $projectRoot = Join-Path $env:ProgramData 'LegalDocumentGenerator'
   $roles = @{}
   $roles[$operatorGroup] = @{ RoleCapabilities = 'LegalDocumentGeneratorOperator' }
   $configuration = Join-Path $projectRoot 'LegalDocumentGenerator-Mmz.pssc'
   New-PSSessionConfigurationFile -Path $configuration -SessionType RestrictedRemoteServer `
       -RunAsVirtualAccount -RunAsVirtualAccountGroups $executionGroup -RoleDefinitions $roles `
       -TranscriptDirectory (Join-Path $projectRoot 'transcripts')
   if (-not (Test-PSSessionConfigurationFile -Path $configuration)) { throw 'Invalid Mmz JEA session configuration.' }
   Register-PSSessionConfiguration -Name 'LegalDocumentGenerator-Mmz' -Path $configuration
   ```

### 日常操作和验收

- 六名成员在现有获准通道上各用本人账号连接。Windows PowerShell 5.1 可执行 `Enter-PSSession -ComputerName <Mmz 主机名> -UseSSL -ConfigurationName LegalDocumentGenerator-Mmz`，端口沿用已配置值。连接后执行 `Get-MmzProjectStatus`、`Start-MmzProject` 或 `Restart-MmzProject`。启动先在既有 TLS 与业务账号配置下检查数据库，再启动后端并核对 HTTPS。健康检查确认项目会话入口预期的匿名 401。已运行的任务保持运行。重启前再次核对数据库，仅操作项目任务。
- 固定沿用 Mmz 已有的加密取件方式供六人提交或领取各自获准的材料。各轮直接提交版本 UUID、依据和校验摘要。操作员用 `Get-MmzReleaseReceipt -Version <UUID>` 核对可信登记的文件摘要，再用 `Publish-MmzTemplate -Version <UUID>` 执行。发布用例复算规范化配置及法院资源摘要，校验获准应用身份并事务写入发布和审计。D01、D09、D10 非商业发布按 D-37 登记项目批准，D01 已获准轮次可引用 D-33。其他类型沿用专业核验依据。模板选择、切换及回退沿用已批准的部署配置和历史资产。 [现有加密交接](https://github.com/legal-document-generator-team/legal-document-generator/issues/60#issuecomment-7386955020) · [JEA 审计](https://learn.microsoft.com/en-us/powershell/scripting/security/remoting/jea/audit-and-report)
- 先核对六名成员可见的命令及身份。由两名成员分别用本人账号验证启动、重复启动和发布，按同一请求 ID 核对 Mmz 会话记录与数据库审计。用虚构材料复测 MatePad 登录、录入、审核及 Word 下载，覆盖 D01 和一个具备发布条件的其他类型。核验失败时记录对应步骤、运行提交、脱敏请求 ID 和回退情况，回填[集成报告](../06-quality/t07-d01-integration-report.md#mmz-共享运维入口验收)。

## 早期部署准备基线

- 日期：2026-11-10；2026-11-18 按 D-19 对齐证据记录负责人。状态：**用户于 2026-11-13 通过阶段 7 准备方案，未部署、未进行端到端验证**。
- 来源：[技术选型](../03-architecture/technology-selection.md)、[总体设计](../03-architecture/high-level-design.md)、[数据设计](../03-architecture/data-design.md)、[环境准备指南](setup-guide.md)和 [待决事项 Q-07、Q-10、Q-14、Q-23～Q-26](../00-project/decisions-pending.md)。
- 用户已确定服务端运行于开发电脑、局域网连接；客户端必须是鸿蒙原生应用。设备、SDK、证书、模型服务和演示实测仍待落实；数据仅用虚构或脱敏样本。

## 1. 目标拓扑

```mermaid
flowchart LR
    H["鸿蒙真机或兼容模拟器<br/>ArkTS / ArkUI / Stage"] -->|"局域网 HTTPS；端口候选 8443"| S["开发电脑<br/>Spring Boot 服务"]
    S -->|"仅本机 TCP；候选 127.0.0.1:13306"| D[("独立 MySQL 8.4.13 实例")]
    S -. "仅获授权、确认免费额度后 HTTPS" .-> M["外部模型服务"]
    S --> O["指定版本 DOCX 输出"]
```

这是目标关系，不代表实际工程、网络、数据库、外部模型或设备已经存在。开发电脑不以公网暴露数据库；不把测试替身称为真实模型验收。现有 MySQL 服务的连接方式未核实，任何部署不得覆盖其程序、数据或配置。

## 2. 环境分层

| 环境 | 用途和隔离 | 当前状态 / 进入前提 |
|---|---|---|
| 开发 | 每名成员使用自身工作区和经授权的专用数据库实例 / 库；秘密独立保存，模型默认关闭。 | 工作区、配置模板和专用数据库尚未建立；禁止使用现有非项目数据。 |
| 集成测试 | 在独立库、虚构测试数据和明确可回退范围内检查事务、并发、迁移与 API；外部模型默认使用受控替身。 | 数据库、测试账号、自动化测试和权限均未准备；实际网络与数据副作用须先评估。 |
| 鸿蒙端到端 | 兼容真机或模拟器连接开发电脑服务，验证签名、证书信任、交互和 DOCX 下载。 | 设备、系统、SDK、签名与路由均未知；不能以网页或静态检查替代。 |
| 课程演示 | 拟使用开发电脑服务、局域网及鸿蒙设备；按教师要求准备不带开发环境的演示条件。 | 据用户确认，团队已核实跨设备演示组合的课程认可。设备配置、非作者干净构建及无开发环境演示待实测。 |
| CI | 经授权的代码构建与检查，必要时使用隔离测试数据库；秘密和日志按最小范围管理。 | 本地工作流支持手动及预算门控的 PR 触发，尚未推送或运行；额度、费用与真实执行器结果须核实，跳过不等于通过。 |

## 3. 网络、证书与账号

1. 服务端地址和 `8443` 是候选，启动前检查实际可用端口；仅绑定经确认的局域网网卡地址，服务不默认绑定全部网络接口。MySQL 拟仅监听 `127.0.0.1:13306`，不允许鸿蒙端直接连接数据库。
2. 使用 HTTPS，证书的 SAN 必须匹配实际使用的主机名或 IP，鸿蒙设备需信任相应证书链；签发、存放、导入信任、客户端访问权限与防火墙变更均需单独说明并取得授权。不关闭 TLS 证书校验，不在证书中放秘密。
3. 开发电脑实际局域网地址、路由、模拟器如何访问宿主机、应用网络许可和设备的信任能力应以实测为准；这些因素不能由拓扑图证明。网络不通时记录设备、地址类型、端口与脱敏错误，逐项诊断。
4. 数据库账号与服务账号遵循最小权限；用户自行输入和保管密码 / 密钥。配置、测试结果和日志不得包含密码、令牌、敏感文书正文或真实当事人信息。

## 4. 获批后的启动与验证顺序

1. 确认运行范围、用户授权和当前端口；按[隔离步骤](setup-guide.md#4-隔离-mysql-8413-的候选步骤)由用户初始化并启动专用数据库，核对版本、端口和数据目录。失败则停止后续数据库操作，不触碰现有实例。
2. 在项目工程、依赖与启动操作分别获准且存在后，使用虚构数据启动后端，记录实际应用版本和监听地址。当前没有后端工程，不能提供已验证的一键启动命令。
3. 在鸿蒙工程、SDK、签名和设备准备完成且操作获准后，安装并启动 HAP；先验证设备到服务端的 HTTPS 信任和连通，再依批准 Spec / AC 进行端到端测试。
4. 授权模型调用前单独核对免费资格、使用上限、数据条件与费用；未授权或额度不可用时保持关闭并记录对应验证未执行。
5. 在 Word 兼容应用中打开经授权生成的虚构 DOCX，检查指定版本、可打开性和版式；法律模板与依据由具备相应能力的人核验。
6. 王组织对应负责人保存非敏感证据，陈协作：日期、设备与系统、SDK / JDK / 数据库版本、服务版本、数据范围、检查项、结果和未执行项。端到端通过须有真实鸿蒙设备或兼容模拟器的执行记录。

## 5. 停止、回退与故障

- 只停止能明确识别为本项目的新服务和新数据库进程；不停止系统中原有 `MySQL` 服务。停止、保留目录和数据不等于删除或回滚数据库结构。
- 端口冲突时更换经评审的项目端口并重新核验配置；不强行结束占用端口的进程。证书错误先排查地址与信任链；不关闭校验。
- 迁移失败时停止应用写入，保留不含秘密的错误和迁移状态；MySQL 部分 DDL 会隐式提交，不能假设事务回滚即可恢复。恢复步骤及备份须提前评审；不得自动清库、覆盖或删除数据。
- 清理项目实例、数据目录、证书或工作区前分别核实绝对路径、所有权、保留期限和用户授权；不得跟随链接触及项目范围外的资料。

## 6. 验收边界

现在可以评审拓扑、环境分层、授权和回退方案；运行结果、真实设备、实际模型、课程演示及可复现构建均为**未验证**。按 Q-10 的已认可组合落实测试人员无开发环境的演示，完成干净构建和现场链路验证后记录结果。
