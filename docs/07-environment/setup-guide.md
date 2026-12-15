# 开发环境与仓库准备指南

从交付代码或指定待测提交准备鸿蒙和服务端环境。三类型共享一套构建命令及 API 服务。配置测试地址、数据库和模板后再开展相应设备测试。

V3 首期环境验证覆盖 D01、D09、D10。签名 HAP、MatePad、MySQL 迁移与真实模型分别记录，模型连接参数仅在服务端配置。

- 原方案日期：2026-11-10；2026-11-29 按当前证据更新。D-29 已授权正式业务开发；本机已有 Java / Maven、DevEco 工具与 SDK，构建证据见第 9 节。历史盘点和候选操作按原日期保留，不能证明其他成员环境或真实业务集成。下载、数据库、凭证、设备和费用仍按各自操作所需授权执行。
- 输入：[技术选型](../03-architecture/technology-selection.md)、[总体设计](../03-architecture/high-level-design.md)、[Git 工作流](../04-collaboration/git-workflow.md)、[测试计划](../06-quality/test-plan.md)、[待决事项](../00-project/decisions-pending.md)。追踪：客户端服务于 SPEC-01～SPEC-10 的鸿蒙交互，服务端与数据库服务于相应 API、权限和数据一致性检查；具体 AC 仍以已评审 Spec 为准。
- 已确认：客户端必须为鸿蒙原生 ArkTS / ArkUI、Stage 模型；服务端按方案 A，数据库选型基线为 MySQL 8.4.13 LTS；演示方向为开发电脑运行服务，通过局域网连接。只使用虚构或脱敏数据，费用和实际模型调用另行批准。
- 十二类目标范围已经 D-16 确认，正式业务开发已由 D-29 授权；具体 SRS / Spec、模板效力和未单独授权的环境操作不因此获批。2026-11-18 的 SDD A 阶段历史边界见[准备检查报告第 5 节](../06-quality/readiness-checklist.md#5-sdd-接入基线与文件边界)，后续接入和工程骨架见第 8 节。

## 1. 本机只读盘点

以下为 2026-11-10 一次抽样，路径、监听和进程状态会变化；其他成员电脑未盘点。

| 项目 | 本次观察 | 后续处理 |
|---|---|---|
| Git | Git 2.54.0.windows.1 可用；当前资料目录不是 Git 工作树。 | 主仓库与课程提交分工见 D-21。Git 工作目录使用经确认的独立克隆路径。 |
| Java / Maven | Oracle JDK / `javac` 21.0.10；Maven 3.9.9 使用该 JDK。 | 版本输出满足已选 Spring Boot 的最低要求，但未构建项目。团队目标为 Temurin 21.0.13+9；是否安装另行授权，不修改全局 PATH。 |
| MySQL | PATH 中 `mysql` 和 `mysqld` 均报告 8.0.40；注册程序含 MySQL Server 8.0.40；名为 `MySQL` 的 Windows 服务显示运行。 | 抽样未看到该服务 PID 的 TCP 监听；服务实际二进制版本、监听方式及数据未核验，不能判断失效，也不能据此认定可作为项目库。保留现有服务和数据。 |
| 鸿蒙工具 | PATH、注册程序列表和两个常见目录未发现 DevEco Studio；指定用户 SDK 目录未发现。 | 不能排除装在其他位置。先由用户确认；未安装时以华为官方 DevEco Studio 26.0.0 Release 为候选，SDK 版本以设备和兼容性验证为准。 |
| Docker / Node | PATH 中未发现 Docker 命令；Node.js v24.11.0 可用。 | Docker 是可选项，不预先安装；DevEco 随附工具以安装后版本为准，不用系统 Node 版本推断鸿蒙构建可用。 |
| 主机资源 | Windows 11 x64；可用物理内存约 15.7 GiB；C 盘空闲约 279.7 GiB、D 盘约 589.8 GiB。 | 与华为安装条件逐项核对；15.7 GiB 是本机报告的可用值，不能单凭它判定名义内存是否满足要求。 |
| 虚拟化 | 系统分别报告固件虚拟化 `False` 和检测到 Hypervisor；两项不能直接等同。 | 不推断 BIOS 状态；模拟器能否运行需实际验证，也可使用兼容鸿蒙真机。 |
| 端口 | 抽样未发现 TCP 3306、13306、8080、8443 处于监听；该信息只代表检查时刻。 | 使用前重新查询。端口未监听不代表已有 MySQL 没有其他连接方式或数据。 |

盘点使用过 `git --version`、`java -version`、`javac -version`、`mvn -version`、`mysql --version`、`mysqld --version`、Windows 服务 / 进程与 TCP 监听查询；没有连接数据库、读取秘密或改动服务。后续验证须记录日期、范围、结果和未运行项，不把命令存在、模拟或文档说明记作集成通过。

## 2. GitHub 与课程仓库

1. 按 D-21 使用 GitHub 私有仓库作为主仓库，课程平台依教师要求提交。用户确认团队已核实这一组合。课程项目地址、实际访问权限和提交证据按 Q-23 记录。
2. 2026-11-12 已按用户授权在 `Cceased` 下创建 [legal-document-generator](https://github.com/Cceased/legal-document-generator) 私有空仓库。创建表单中 README 为 Off、`.gitignore` 和许可证为 None；没有上传本地资料、邀请成员或启用付费功能。GitHub 页面显示 Private 和空仓库快速设置；连接器返回 `visibility=private`、`size=0` 和下方 HTTPS 克隆地址。返回的 `default_branch=main` 是仓库元数据，空仓库尚无提交，不据此声称已有分支引用。
3. 浏览器连接恢复记录：2026-11-12 初次控制超时；只读诊断发现应用自带插件源 `26.1106.51428` 与启用的 Browser / Chrome `26.1103.60933` 不一致，且有近期复制失败记录。用户授权备份、同步缓存及更新插件；脚本报告两插件更新至 `26.1106.51428`，重查确认源和缓存均为 846 个文件且摘要一致。用户重启后，内置浏览器已完成标签枚举、临时页创建、测试页导航、正文读取、截图和关闭，并实际完成本次建库；AX 读取曾超时，不能据此断言所有浏览器功能正常。备份与结果保存在用户级 Codex 目录，配置备份可能包含私密信息，不得上传。GitHub Free 私有仓库可用情况见 [GitHub 官方方案说明](https://docs.github.com/en/get-started/learning-about-github/githubs-plans)；后续 Actions 或其他资源的额度与费用需另查，不能推定无限免费。
4. 本次已核对所属账号、Private 可见性、空仓库和实际 HTTPS 地址；六人协作所需邀请、权限与课程要求仍须单独确认。
5. 2026-11-18 按 D-25 将正式主仓库克隆到 `D:\Code_Space\legal-document-generator`。目标检查时不存在。Git 直连超时后，单次命令沿用已启用的系统代理并成功克隆。核验所用命令如下。

   ```powershell
   git clone -- 'https://github.com/Cceased/legal-document-generator.git' 'D:\Code_Space\legal-document-generator'
   git -C 'D:\Code_Space\legal-document-generator' status --short --branch
   ```

   本地 origin 已核对。远端为空，本地 main 尚无提交。用户批准的迁入清单和后续未决项见 D-25、Q-23。

### SDD 接入 B 阶段隔离验证

2026-11-18 用户指定代码目录 `D:\Code_Space` 和软件目录 `D:\DevlopmentTools`，并要求使用本机 Python。使用 `D:\Python\Python313\python.exe` 3.13.0 创建 `D:\DevlopmentTools\SpecKit\venv`。GitHub 源码克隆长时间没有返回，停止后改从 [官方 PyPI 发行包](https://pypi.org/project/specify-cli/1.4.1/) 安装固定版本 `specify-cli==1.4.1`。

以 `D:\DevlopmentTools\SpecKit\venv\Scripts\specify.exe` 运行命令。独立样板位于 `D:\Code_Space\legal-document-generator-sdd-b`。

| 检查 | 实际结果 |
|---|---|
| `pip check`、`specify version --json` | 依赖检查通过。CLI 为 1.4.1，Python 为 3.13.0。 |
| `specify init --here --non-interactive --integration none --script ps` | 退出码 0。在空样板中生成 `.specify/` 下 20 个文件，含共享模板、宪章模板、PowerShell 脚本和工作流。 |
| `specify check`、`specify integration status` | 退出码 0，默认集成为 `none`，受管理文件无缺失或修改。 |
| `check-prerequisites.ps1 -Help`、样板 Git 状态 | PowerShell 脚本可启动并输出帮助。样板目录仍非 Git 仓库。 |

版本、命令输出与文件哈希保存在 `D:\DevlopmentTools\SpecKit\stage-b-evidence`。样板可供下一阶段比对生成路径；正式克隆、初始化、宪章和功能迁移仍需确认。本次验证未涉及业务工程。

### 2.1 拟议仓库目录，待团队评审

以下仅用于讨论，不在本阶段创建这些目录或文件；具体名称须兼容实际课程仓库，鸿蒙工程和服务端工程必须分别按实际工具生成与管理。

```text
legal-document-generator/     # 独立克隆目录；不等于当前资料目录
├── client-harmony/           # 拟放鸿蒙原生 ArkTS / ArkUI Stage 工程
├── server/                   # 拟放 Java / Spring Boot 服务端工程
├── docs/                     # 仅放逐项审阅后获准纳入的项目文档
├── .github/                  # 可选：GitHub 审阅模板或 CI 配置，需另行授权
├── .gitignore                # 按实际工具和秘密保护要求评审
└── README.md                 # 后续填写经过验证的初始化与运行步骤
```

课程仓库若规定不同结构，以其实际规则与团队评审为准。原始 `资料/`、`项目报告/` 和本机 `.local/` 不自动复制或上传；上述结构不授权创建工程、移动源资料或提交内容。

## 3. 鸿蒙原生环境

1. 陶、马与用户先确定是否已有 DevEco Studio 的非标准安装路径、可用鸿蒙设备 / 模拟器、系统版本、课程签名与账号条件；不要求在聊天中发送任何账号秘密。
2. 若确需安装，候选为华为官方 DevEco Studio 26.0.0 Release 及其提供的 HarmonyOS SDK、构建工具和必要模拟器组件。按[华为安装说明](https://developer.huawei.com/consumer/en/doc/harmonyos-guides/ide-software-install)确认版本、磁盘和系统条件；实际下载、安装、账号登录、签名、系统权限以及可能的模拟器组件下载须逐项说明并获得所需授权。登录由用户完成。
3. 不预先指定设备系统、SDK API Level、签名证书或模拟器类型；陶记录实际 IDE / SDK / 设备型号或模拟器版本，马协作，并在获准后验证创建与构建一个项目所需的条件。此步骤不等于现在创建业务工程。
4. 演示链路必须最终在兼容鸿蒙真机或模拟器上验证，包括 HAP 构建 / 签名 / 安装、局域网路由及 HTTPS 证书信任。没有设备或 SDK 时标记阻塞；网页、普通浏览器或模拟截图不能替代鸿蒙验证。
5. 如模拟器提示虚拟化或驱动问题，先保留无敏感信息的错误和环境信息；任何 BIOS、Hyper-V、驱动或安全设置调整先说明影响并获得授权，不为了启动而关闭系统保护。

## 4. 隔离 MySQL 8.4.13 的候选步骤

**2026-11-27 T05 补充（本机开发电脑实测）：** 经用户批准，本机已将原 Windows `MySQL` 服务升级为 **MySQL 8.4.13.1 LTS**（`127.0.0.1:3306`），并在独立专库 `legal_document_t05`、受限账号 `t05_migrate@127.0.0.1` / `t05_app@127.0.0.1` 及仓库外探针上完成 TLS 连接、Flyway 12.4.0 首次与重复迁移、Connector/J 26.10.0 与 InnoDB 事务回滚验证（保留的空探针表在正式迁移前清理或另用新空专库）。以下 `13306` 独立实例步骤保留，供其他未升级本地服务的成员电脑按需选用；马、吕负责，徐、陶参与集成，未经用户批准不得改动或覆盖原有实例与数据。

1. 从 [MySQL 官方 8.4 下载页](https://dev.mysql.com/downloads/mysql/8.4.html)选择 Windows ZIP，核对发布版本、来源及官方提供的校验信息。若缺运行库或其他系统组件，先报告，再分别取得安装授权；不自动安装。
2. 再次确认以下路径均不存在，确认足够空间后在项目下新建：程序目录 `D:\Code_Space\Software Engineering\.local\mysql-8.4.13-winx64`，数据目录 `D:\Code_Space\Software Engineering\.local\mysql-8.4.13-data`。只向新程序目录解压 ZIP；如任一路径已有内容，停止并核实，不覆盖、不删除。不得将 `.local` 或数据库文件上传到仓库。
3. 再次确认候选 TCP 端口 13306 没有被监听；选用 `127.0.0.1`、禁用 MySQL X 协议，且不注册 Windows 服务、不调整 PATH 或防火墙。检查仅是瞬时结果，启动前仍需判断冲突。[X 协议禁用说明](https://dev.mysql.com/doc/refman/8.4/en/x-plugin-disabling.html)。
4. 初始化会生成临时 root 密码，可能出现在控制台或错误日志。按照[官方初始化说明](https://dev.mysql.com/doc/refman/8.4/en/data-directory-initialization.html)，**由用户在私密终端亲自执行**以下拟议命令并自行安全保管 / 更改密码；不要发送、截图、上传或粘贴命令输出，Agent 不捕获密码或日志。禁止以无密码 root 的 `--initialize-insecure` 作为捷径。

   ```powershell
   & 'D:\Code_Space\Software Engineering\.local\mysql-8.4.13-winx64\bin\mysqld.exe' --no-defaults '--basedir=D:\Code_Space\Software Engineering\.local\mysql-8.4.13-winx64' '--datadir=D:\Code_Space\Software Engineering\.local\mysql-8.4.13-data' --initialize --console
   ```

5. 初始化完成并经用户同意后，可在用户控制的终端使用下列候选命令启动该新实例，然后再修改初始密码；关闭终端可能终止该进程。`--no-defaults` 必须紧跟程序名，避免读取其他实例的配置文件；再次核对程序、数据路径及端口，启动失败时保留不含秘密的错误，不修改原服务。

   ```powershell
   & 'D:\Code_Space\Software Engineering\.local\mysql-8.4.13-winx64\bin\mysqld.exe' --no-defaults '--basedir=D:\Code_Space\Software Engineering\.local\mysql-8.4.13-winx64' '--datadir=D:\Code_Space\Software Engineering\.local\mysql-8.4.13-data' --port=13306 --bind-address=127.0.0.1 --mysqlx=0 --console
   ```

6. 用户在独立私密终端使用新实例自带客户端，通过交互式密码提示输入初始化时生成的临时密码，不把密码放在命令行；候选命令如下。首次登录后由用户按[官方初始化说明](https://dev.mysql.com/doc/refman/8.4/en/data-directory-initialization.html)私下更改已过期的临时密码，再执行 `SELECT VERSION(), @@port, @@datadir, @@bind_address;` 核对实例。注意 `--no-defaults` 本身不会禁止读取登录路径，故同时使用 `--no-login-paths`。[官方选项说明](https://dev.mysql.com/doc/refman/8.4/en/option-file-options.html)。只反馈版本、端口、路径是否匹配和成功 / 失败，不反馈秘密、密码修改语句或完整日志。

   ```powershell
   & 'D:\Code_Space\Software Engineering\.local\mysql-8.4.13-winx64\bin\mysql.exe' --no-defaults --no-login-paths --protocol=TCP --host=127.0.0.1 --port=13306 --user=root --password --connect-expired-password
   ```

   2026-11-10 的只读版本参数检查显示，现有 PATH 中的 MySQL 8.0.40 客户端对 `--no-login-paths` 报未知选项；上例必须使用单独下载的 8.4 客户端，不得替换成 PATH 中的旧版。该选项由 MySQL 8.2 引入，见[官方说明](https://dev.mysql.com/blog-archive/new-client-option-no-login-paths-turn-off-login-path-file-processing/)；8.4.13 在本机尚未安装，命令组合仍待实测。
7. 仅在另行批准数据库创建及权限后准备专用项目库与最小权限账号；模式迁移及测试需另行核对副作用。停止新实例时只停止经路径、端口及进程身份核实的该实例；保留新目录和数据，清理 / 删除须另获授权。绝不停止或改动现有 `MySQL` Windows 服务。

## 5. 配置与团队初始化

下表为早期候选名称，并非当前已实现的 Spring 数据源绑定。当前服务默认不连数据库；显式 Flyway profile 使用 `LEGAL_DB_URL`、`LEGAL_DB_USER`、`LEGAL_DB_PASSWORD`，详见[服务端说明](../../server/README.md)。不要将以下候选名称误当作已生效配置。

| 名称示例 | 用途 | 示例 / 保管方式 |
|---|---|---|
| `DB_HOST`, `DB_PORT` | 服务端连接专用数据库。 | 默认候选 `127.0.0.1` / `13306`；以实际授权实例为准。 |
| `DB_NAME`, `DB_USER` | 专用库与最小权限用户。 | 在项目数据库获得授权后确定；不借用现有服务账号。 |
| `DB_PASSWORD` | 专用用户密码。 | 用户私下设置，使用本机安全的注入方式；不得进入聊天、仓库、日志或命令行。 |
| `MODEL_ENABLED` | 控制是否启用模型适配。 | 拟默认关闭；真实调用、账号、免费额度和费用另行授权。 |

后续需要配置模板时先确认与实际工程配置机制一致，模板只含非秘密占位；忽略规则不能清除已提交的秘密。每名成员先确认仓库访问权限、IDE / SDK / JDK 版本、独立数据库和虚构数据，再按实际仓库说明初始化；所有下载与账号动作分别按本项目授权要求执行。吕协调外部验收与模板，马、吕准备数据库与后端，徐、陶参与集成，陶、马准备鸿蒙环境，陈核验模型边界，王组织测试与环境证据（陈协作）。分工依据 D-19、资料第三版 D-25 及[成员职责](../04-collaboration/team-roles.md)，实际能力与工时仍待核实。

## 6. 检查、CI 与费用边界

- 2026-11-18 按 D-27 创建前后端骨架，2026-11-29 本机基础单元和拒绝请求检查见第 9 节。真实业务 API、专用 MySQL 集成、鸿蒙设备、DOCX、课程独立构建及远程流水线仍待执行。
- 仅当真实 Maven 工程和所需缓存均存在时，可评估 `mvn -o -B verify`。`-o` 只限制 Maven 工件解析，**不能阻止测试自身访问网络、数据库或文件**；检查测试代码、配置及数据权限后才能运行。
- [GitHub Actions 工作流](../../.github/workflows/ci.yml)已随 PR #6 合入，支持手动及预算门控的 PR 触发；该 PR 的 Java 作业实际结论为 `skipped`，不是验证通过。负责人核实额度及授权前不主动启用计费作业；鸿蒙签名、设备及真实数据库集成单独核实。
- Docker Compose 仅作为以后可选的可复现环境，不是当前前提；镜像下载、容器运行、持久卷和可能的网络 / 数据影响须单独评审与授权。模型调用保持关闭，免费额度不可用时不自动切换付费。

## 7. 验收与阻塞

| 验收项 | 当前状态 | 需要的证据 |
|---|---|---|
| 环境、隔离和回退方案 | 已形成草案，待团队复核。 | 本文、[部署计划](deployment-plan.md)与相应用户授权。 |
| GitHub 私有仓库 | **共享规范已发布**，本地与远端 main 的提交号一致。 | 共享版本见第 8 节；六名成员的实际权限和课程适用性仍待核对。 |
| 课程仓库及提交规则 | **方向已确认，实际接入待验证**。 | 记录课程平台项目、仓库权限及提交证据。 |
| 鸿蒙设备 / SDK / 签名 | **SDK 可构建未签名 HAP；设备、签名和运行未验证**。 | 第 9 节及实际设备 / 模拟器、签名和运行记录。 |
| MySQL 8.4.13 环境 | **本机 3306 专库探针已通过；其他成员环境待确认**。 | 本机为 MySQL 8.4.13.1（`127.0.0.1:3306`）`legal_document_t05` 探针与日志；未升级环境按第 4 节留证。 |
| 构建、CI 与真实模型 | 骨架构建有记录。独立构建门禁、业务验证、CI 和模型调用仍待核对。 | 第 8 节骨架证据、非作者复验输出及适用授权。 |

阶段 7 的环境方案可以供用户审阅；以上阻塞和未验证项不会因文档存在自动变成通过。阶段 8 的任务计划与最终开发就绪结论另按用户指令开展。

## 8. 共享规范与工程骨架

2026-11-18 按 D-27 完成首个共享规范基线。GitHub 私有仓库的 `main` 指向 `7afdfae77faf9563b7fd1e1fa3b84a0ffa9aed6b`，该次提交含 63 个规范与 Spec Kit 文件。用本机已授权账号从 GitHub 克隆到临时目录，复核了提交号、SPEC-09 摘要和 Spec Kit 试点入口。成员可按[Git 工作流](../04-collaboration/git-workflow.md#首次检出的规范验证)复核试点。六名成员各自的仓库读写权限仍待核验。

### 2026-11-18 骨架准备记录

| 本地工程 | 构建入口 | 当日结果 |
|---|---|---|
| [Java / Maven 服务端](../../server/pom.xml) | 在仓库根目录运行 `mvn -B -ntp -f server/pom.xml verify`。运行生成的 JAR 时可加 `--server.address=127.0.0.1 --server.port=0` 进行本机启动检查。 | Java 21.0.10、Maven 3.9.9 和 Spring Boot 4.1.2 编译打包成功，JAR 可启动并响应本机 HTTP 请求，已用下载的依赖在独立目录离线重建。业务测试、数据库依赖与接口均待对应任务实施。 |
| [鸿蒙原生客户端](../../client-harmony/AppScope/app.json5) | 将 `client-harmony` 作为工程根目录，在配套 DevEco Studio 导入；使用配套 Hvigor 时，在该目录运行 `hvigorw assembleHap --mode module -p product=default --no-daemon`。 | 华为 DevEco CLI 1.3.0-stable 生成 ArkTS / ArkUI Stage 的 Empty Ability 骨架。生成器在欠缺 SDK 时以 API 22 写入临时兼容和目标配置。实际运行设备与最终兼容版本由 T08 验证确认。清单、ArkTS 页面入口与资源引用通过静态一致性检查。CLI 构建在检测 DevEco Studio 时停止，未产生 HAP。 |

### 2026-11-19 至 2026-11-20 骨架构建记录

2026-11-19 对评审提交 `cb9b31049fa89437735b52b2272e28aaf030947b` 完成 Java 离线构建与鸿蒙原生打包，历史来源为 2026-11-19《团队协作与开发环境指南》第三节。2026-11-20 在新的独立目录复验同一提交。Java 21.0.10、Maven 3.9.9、Spring Boot 4.1.2 生成 JAR。鸿蒙使用 Command Line Tools 26.0.0.865、Hvigor 6.26.9 与编译 SDK 26.0.0.105，项目兼容与目标 API 均为 22。ArkTS 编译和 HAP 打包通过，构建日志记录跳过签名。

| 工作目录 | 2026-11-20 实际命令 | 产物 |
|---|---|---|
| 仓库根目录 | `mvn -o -B -ntp -f server/pom.xml verify` | `server/target/legal-document-generator-0.0.1-SNAPSHOT.jar` |
| `client-harmony/` | `hvigorw assembleHap --mode module -p product=default -p buildMode=debug --no-daemon` | `entry/build/default/outputs/default/entry-default-unsigned.hap` |

以上为本机骨架证据。由非作者另在其电脑复验并留证。签名、安装、真机或模拟器运行、LAN TLS 与业务测试仍待验证。

骨架在本地工作副本中验证，代码共享、成员权限与首轮任务认领继续由 T02 跟踪。首次集成前，马协调服务端构建和迁移入口，陶协调鸿蒙工程及公共路由。成员从共享工程基线建立各自任务分支，按[首类依赖与验收](../05-planning/tasks.md#d01-首类功能子任务依赖)逐项确认开工。当前授权范围见[决策记录](../00-project/decisions-pending.md)。

## 9. 2026-11-29 本机复核与团队入口

### D01 鸿蒙联调包的 HTTPS 信任配置

从部署交接取得候选服务的完整 HTTPS origin（含端口）和公用 PEM，并按交接指纹核验。在专用联调构建副本中，将 `client-harmony/entry/src/main/ets/common/network/D01DeploymentTrust.ets` 的 `D01_DEPLOYMENT_TRUST` 设为 `{ origin: 'https://指定主机:指定端口', caPem: '公用 PEM 全文' }`。保留 PEM 首尾标记和换行。通用构建使用默认的 `undefined`。

匹配该 origin 的请求才加载联调 CA。客户端继续校验服务端证书及主机名或 IP SAN，并拒绝 HTTP 重定向。联调地址和证书覆盖、调试签名材料均留在本机。录入账号通过部署方的受保护渠道领取，在设备登录页输入。

在 DevEco Studio 为现有获准设备选择调试签名，然后在 `client-harmony/` 运行 `hvigorw assembleHap --mode module -p product=default -p buildMode=debug --no-daemon`。记录签名 HAP 的 SHA-256 后使用 `hdc install -r <签名 HAP>` 安装。 [候选服务公用 PEM 与指纹交接](https://github.com/legal-document-generator-team/legal-document-generator/issues/43#issuecomment-7350570723)

- 实际项目工作副本位于 `D:\Code_Space\Git_Space\legal-document-generator`，当时 `main` 干净且与远程 `2fe1699` 一致；修复位于独立功能工作树，其他成员无需使用此路径。
- 本机 JDK 21.0.10、Maven 3.9.9、Node 24.11.0、MySQL 客户端 8.4.13、DevEco Studio / Command Line Tools 和 SDK 已找到。`scripts/check-env.ps1` 检查构建命令，不替代 SDK、数据库、设备和签名验证。
- 从仓库根执行 `pwsh -NoProfile -File scripts/build.ps1 -Module all`，服务端离线构建与测试通过，鸿蒙 ArkTS 编译及未签名 HAP 构建通过；`-Module server` 或 `harmony` 可单独构建。`scripts/test.ps1` 单独运行测试。鸿蒙 SDK 对 `PATCH` 发出版本兼容警告；API 22～25 的草稿保存不应视为可用。
- `hdc list targets` 返回空列表，签名配置为空；未安装或运行 HAP、未验证证书链。真实设备操作及结果须单独记录。
- Flyway profile 不自动执行迁移；本次未连接或修改任何数据库，T05 的 11-27 探针与当前业务迁移分开记证。JaCoCo 0.8.13 已经授权下载，本机离线 profile 和报告检查通过；早先缺缓存的失败作为历史记录保留。详细状态见[验收矩阵](../06-quality/readiness-checklist.md#11-2026-11-29-协作开发修复与验收)。

## 10. 成员首次依赖准备与独立复核

本节供成员在**自己的电脑**执行；PR #6 / #7 已合并，其缺失证据后续补做只能记作合并后验证。评审尚未合并的适用 PR 时必须检出其实际最新源提交，而不是复制文件快照。仓库是私有的，成员本人先在 GitHub 接受邀请并使用已配置的 Git 凭据管理器或 SSH 完成认证；不要把令牌写入 URL、命令、日志或聊天。吕、王核对六人与账号的对应、仓库写入权限及实际访问；仓库邀请处于待接受状态不等于已有权限。

1. 在自己的新目录克隆完整 Git 工作树，检查 PR 页面实际源 SHA 和目标 main SHA，填入实际 PR 编号后核对两个输出。若源或目标更新影响评审证据，应复验。

   ```powershell
   git clone https://github.com/Cceased/legal-document-generator.git legal-document-generator-review
   Set-Location legal-document-generator-review
   $prNumber = Read-Host '输入待评审 PR 编号'
   git fetch origin "refs/pull/$prNumber/head"
   git switch --detach FETCH_HEAD
   git rev-parse HEAD
   git fetch origin main
   git rev-parse origin/main
   git status --short --branch
   ```

   第一项 SHA 必须与 PR 当前源提交一致，第二项必须与评审时实际目标 `main` 一致；不一致时先查明原因，不沿用旧证据。若复验已合并的 PR #6 或 #7，还须分别记录原 PR 目标基线和合并提交；合并后当前 `main` 可能已前进，不能把它当成原合并前目标 SHA。

   例如，PR #7 的源 SHA 为 `48335e23094e3756e08594ace29c4387bc136d9b`，原目标基线为 `51d89afd5b51c29f5f9f81bc151802db61dacabd`，合并提交为 `0525ddf12a6a9c8c2bceaf5d486d4cb1b86ce9ed`。在自己的独立复核克隆中，要验证合并结果可在核对并保护工作树后执行：

   ```powershell
   git show -s --format="%H%n%P%n%s" 0525ddf12a6a9c8c2bceaf5d486d4cb1b86ce9ed
   git switch --detach 0525ddf12a6a9c8c2bceaf5d486d4cb1b86ce9ed
   git rev-parse HEAD
   ```

   记录实际检出的 SHA，并标注为合并后补充验证；不得追认合并前门禁。随后按本节第 2～5 步记录环境、各条命令、退出码和未执行项。

2. 先检查工具和具体测试副作用：`java --version`、`javac -version`、`mvn --version`、`pwsh --version`；`pwsh -NoProfile -File scripts/check-env.ps1 -Module server` 检查 Java 和 Maven 运行的 JDK。需要鸿蒙构建时，在本人已有的 DevEco Studio / Command Line Tools 内确认配套 SDK，并检查 `Get-Command hvigorw`、`pwsh -NoProfile -File scripts/check-env.ps1 -Module harmony`；测试客户端纯逻辑还需支持 `stripTypeScriptTypes` 的 Node.js。命令存在不证明 SDK、签名或设备可用。

   使用 Command Line Tools 时，可同时记录 `hvigorw -v` 和 `ohpm -v` 的输出。已在当前会话设置 `DEVECO_SDK_HOME` 的成员可从 SDK 的 `default/sdk-pkg.json` 读取版本。使用 DevEco Studio 的成员从 IDE 核对所选 SDK。旧版 CLI 版本及对应的打包记录见第 8 节。

3. **首次 Maven 联网解析**：确认该提交的 POM、测试目标和许可，取得所需下载 / 费用授权后，在仓库根执行 `mvn -B -ntp -f server/pom.xml verify`。此命令会从配置的仓库下载缺失依赖和插件到成员的 Maven 本地缓存，编译并运行测试、写入本工作树的 `server/target/`；如需 JaCoCo，另按授权执行 `mvn -B -ntp -Pcoverage -f server/pom.xml verify`。联网或下载失败时记录实际失败，不关掉测试或伪报成功。不要通过聊天交换仓库认证信息。

4. 缓存已齐且两种工具链具备时，代码 PR 的非作者评审人在自己的电脑运行 `pwsh -NoProfile -File scripts/build.ps1 -Module all`，并运行 `pwsh -NoProfile -File scripts/test.ps1 -Module all`，逐项记录结果。需要单独定位模块时，可以将 `-Module all` 改为 `-Module server` 或 `-Module harmony`；这些分项结果是否满足课程一键构建门禁，按下方[独立构建留证要求](#独立构建留证)核实。分模块结果汇总已随 PR #7 合入 `main`；仍以复核时检出的实际脚本为准。服务端入口默认 Maven `-o` 离线解析；`-o` 不阻止测试代码自身访问网络或数据库，先检查该提交的测试及运行条件。

5. 按变更范围执行 `python -m unittest discover -s scripts -p 'test_*.py'`、`python scripts/scan-secrets.py`；如果已获准准备覆盖率插件，执行离线 `mvn -o -B -ntp -Pcoverage -f server/pom.xml verify` 后运行 `python scripts/check-java-reports.py`。秘密扫描只覆盖其说明中的有限范围；依赖漏洞扫描如未具备工具或授权则标记 `NOT_RUN`。HAP 未签名不等于设备运行通过；设备、真实数据库、模型及法律专业核验分别记录。

### 独立构建留证

评审人在 PR 记录真实身份、源 / 目标 SHA、工具版本、每条命令和退出码、各模块 `PASS` / `FAIL` / `BLOCKED` / `NOT_RUN`、测试数及截图或日志位置，并完成真实人类评审。项目与课程现行规定要求适用代码 PR 由非作者评审人在自己的电脑执行一键构建并留证。若一人缺少完整工具链，可由不同非作者分别提供模块证据，但须先由吕、王确认课程和项目门禁接受这种分项方式；未确认前不能据此宣称独立构建门禁已满足。作者本机、AI 静态复核及纯文件快照不替代上述要求。

### 成员环境回报模板

首次接入或工具链发生变化时，使用下列字段回报。已有任务或 PR 时，在对应记录留存可共享的版本和脱敏结果。访问失败时，可先回报已核实的工具版本，将构建结果标记为未运行并说明阻塞。

| 字段 | 填写内容 |
|---|---|
| 成员、任务及本周可用工时 | 姓名或项目角色、实际任务编号、可投入时数。 |
| 仓库访问 | 本人是否成功克隆，以及任务需要时验证的分支写入权限。 |
| 工具版本 | Git、JDK、Maven，或 DevEco Studio / Command Line Tools、Hvigor、ohpm 与 SDK，按任务填写。 |
| 构建证据 | 检出提交号、命令、通过 / 失败 / 未运行，以及可共享的产物路径或脱敏证据。 |
| 阻塞与所需协助 | 首条相关错误和复现命令，或尚未具备的访问权限或环境。 |
