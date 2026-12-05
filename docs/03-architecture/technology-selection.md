# 技术选型与可行性比较（阶段 2）

- 项目：基于自然语言处理的法律文书自动生成系统；日期：2026-11-09。
- 状态：**用户已选择方案 A；推荐 MySQL Community Server 8.4.13 LTS 作为项目基线**。团队复核及具体版本组合的运行验证仍待完成；这不代表依赖已安装、API 已开通或需求基线已批准。
- 输入：[SRS 草稿](../01-requirements/SRS.md)、[功能 Spec](../02-specs/README.md)、[范围与 MVP](../01-requirements/scope-and-mvp.md)、[待决事项](../00-project/decisions-pending.md)；重大取舍见 [ADR-001](adr/ADR-001-technology-stack.md)。
- 用户已确认：选择方案 A 并要求择优确定 MySQL 版本；鸿蒙为硬性要求，设备与具体版本暂不确定，按真机或模拟器规划；免费优先、任何少量费用须另行批准，只使用虚构或脱敏数据；服务端拟在开发电脑运行并通过局域网连接演示。8.4.13 是根据该要求作出的技术选择，并非用户指定的版本号。
- 用户于 2026-11-13 确认 12 种文书均为目标范围；具体需求基线、质量阈值及教师对演示环境的解释仍待评审。允许开展选型调研不等于批准这些细节或正式开发。

## 1. 结论：方案 A

**HarmonyOS 原生 ArkTS / ArkUI + Java 21 + Spring Boot 4.1.2 模块化单体 + MySQL 8.4.13 LTS + 模型适配接口 + Apache POI**。优先评估阿里云百炼华北 2（北京）`qwen3.7-plus` 的可用免费额度；将模型服务限制在配置和适配层，真实调用、账号、配额和任何付费须单独获得授权。用户已选择方案 A。推荐此组合的原因：符合鸿蒙硬约束，与现有立项方案及课程 JUnit 要求相符；本机已有 Java 21 和 Maven；单服务便于六人围绕统一状态、授权和事务协作，也减少部署与集成负担。团队实际技术水平未知，以上是基于项目资料与本机事实的判断，不是对全组能力的假设。

模型首选是**条件性接入候选**：免费额度资格、实名认证、调用权限、模型效果和设备网络均未知；免费额度不可用时不自动启用付费模型。备选仍通过同一适配边界评估。预计模型准确率、延迟、成本及文书有效性均未实测，不能由模型名称保证。

## 2. 必要输入与约束

| 维度 | 已知事实 / 待确认 |
|---|---|
| 系统形态 | 鸿蒙原生客户端（ArkTS / ArkUI、Stage 模型）与网络连接的独立服务，文本输入与 Word 输出；不得以网页或其他平台客户端替代鸿蒙客户端。 |
| 业务 | 用户、文书级授权、人工确认、任务、版本、审核和 Word；需要将多条状态变更作为一致事务处理。 |
| 模型 | 需提取与起草能力，但不训练自有大模型；只传虚构或脱敏数据；法条与法律效力判断由人工负责。 |
| 期限和人员 | 2026-11-13 用户将目标明确为 2026-12-18，六人每人每周最多 5 小时，项目不需要很复杂；实际可投入工时和技能仍未核实。 |
| 部署 | 开发电脑承载服务，局域网接入；最终验收要求的测试人员电脑无开发环境，如何与鸿蒙设备、服务端主机组合须教师确认。 |
| 不纳入首期 | 法律知识库、全面法律问答、OCR、多模态卷宗、电子签章等不在现有首期需求；不引入向量数据库和检索服务来制造新范围。 |

## 3. 候选方案比较

| 比较维度 | A：鸿蒙 + Java / Spring Boot（推荐） | B：鸿蒙 + Python / FastAPI |
|---|---|---|
| 客户端 | ArkTS / ArkUI，Stage 模型；与 B 相同。 | ArkTS / ArkUI，Stage 模型；不以网页代替鸿蒙应用。 |
| 后端及 ORM | Java 21、Spring Boot、Spring Data JPA / Hibernate；事务和授权集中处理。 | Python 3.13、FastAPI、SQLAlchemy 2.x / Alembic；模型生态接入灵活。 |
| 数据库 | MySQL 8.4 LTS，JDBC；独立项目库。 | 同样可使用 MySQL 8.4，使用 Python 数据库驱动。 |
| 登录与授权 | Spring Security，服务端会话/不透明令牌及角色、文书和动作授权。 | FastAPI 安全依赖和服务端会话/令牌；资源授权需团队自行组合和验证。 |
| AI / 文档 | HTTPS 模型适配；POI XWPF 生成 DOCX。 | HTTPS 模型适配；python-docx 生成 DOCX。 |
| 测试与课程 | JUnit Jupiter、Spring 测试、鸿蒙测试；与课程要求的 JUnit 路线一致。 | pytest 等合适，但任务书写有 JUnit 或 NUnit，是否接受 Python 测试应请教师确认。 |
| 环境复用 | 本机检测到 JDK 21、Maven 3.9.9、MySQL 8.0.40 客户端和服务端程序；有运行中的 MySQL 服务，但尚未核实该服务使用的程序版本或连接方式。 | 本机检测到 Python 3.13；其服务端依赖和团队其他设备未核实。 |
| 取舍 | 与现有报告一致、一个后端语言和统一事务模型；Spring Boot 4.x 及相关库仍需实际集成验证。 | Python 处理文本与模型较自然；会偏离既有 Java 方案，课程测试口径、成员经验和迁移成本需确认。 |
| 开发/维护成本 | 模块边界较清晰；JPA、权限与异步任务仍需学习和评审。 | 可能减少部分 AI 代码样板；授权、数据库迁移和工程规范需要明确整合。 |
| 部署及依赖 | 一个后端服务和一个数据库；无须先引入 Python 微服务、消息队列或 Kubernetes。 | 同样可以单服务；无需为了 AI 接入强行增加第二套 Java 服务。 |
| 决策 | 用户已选择；后续仍须实测关键兼容性并由团队复核。 | 保留为合理备选；仅在团队 Python 能力明显更强且课程测试口径获确认时重新评估。 |

Python/FastAPI 不是不适合 NLP；本项目拟调用现有模型服务，NLP 需求本身不能证明必须更换后端语言。[FastAPI 官方发布记录](https://fastapi.tiangolo.com/release-notes/)和 [SQLAlchemy 文档](https://docs.sqlalchemy.org/en/21/intro.html)可支持备选方案进一步验证。

## 4. 推荐组件、版本与验证状态

| 模块 | 推荐 | 官方证据及当前状态 |
|---|---|---|
| 鸿蒙端 | ArkTS + ArkUI + Stage；DevEco Studio 和兼容 SDK 按实际设备选配。 | [华为首个应用指南](https://developer.huawei.com/consumer/cn/doc/harmonyos-guides/start-with-ets-stage/)以 DevEco Studio 26.0.0 Release 及对应 SDK 为示例；这是教程示例，**不是已确定的设备最低版本**。真机/模拟器、SDK、签名及环境未验证。 |
| Java 运行时 | **Eclipse Temurin JDK 21.0.13+9** 作为目标团队基线；在授权前仅记录本机已有 Oracle JDK 21.0.10。 | [Adoptium 发布](https://adoptium.net/news/2026/10/eclipse-temurin-17021-21013-2505-2701-available)；[免费使用条款说明](https://adoptium.net/docs/faq)。Oracle JDK 21.0.13 起许可不同，详见 [Oracle FAQ](https://www.oracle.com/java/technologies/javase/jdk-faqs.html)。目标 JDK 未安装或验证。 |
| 后端 | Spring Boot **4.1.2**，Spring MVC，Maven **3.9.9**。 | [Spring 4.1.2 系统要求](https://docs.spring.io/spring-boot/4.1/system-requirements.html)为 Java 17 起及 Maven 3.6.3 起；本机 Java 21.0.10 / Maven 3.9.9 的版本输出满足该最低要求，但**未编译本项目**。 |
| 维护状态 | 不以 Spring Boot 3.5 作为新基线。 | [Spring 官方 3.5.16 公告](https://spring.io/blog/2026/06/25/spring-boot-3-5-16-available-now/)说明其为 3.5.x 最后一个开源版本，建议迁至 4.0/4.1。 |
| 数据库 | **MySQL Community Server 8.4.13 LTS**，独立项目实例或经批准的独立库；不覆盖原实例。 | [官方 8.4.13 下载页](https://dev.mysql.com/downloads/mysql/8.4.html?os=3)提供 Windows 安装包；8.4 与更新的 9.7 均为[仍在维护的 LTS 线路](https://blogs.oracle.com/mysql/mysql-october-2026-ga-releases-now-available)，详细取舍见下文。2026-11-10 只读检查发现 PATH 中 `mysql` 与 `mysqld` 均报告 8.0.40，另有运行中的 `MySQL` Windows 服务；该服务的实际二进制版本、监听和连接方式尚未核实。[MySQL 8.0 EOL](https://dev.mysql.com/doc/relnotes/mysql/8.0/en/)为 2026 年 4 月。 |
| 驱动及 ORM | MySQL Connector/J **26.10.0** + Spring Data JPA / Hibernate；数据库模式由 Flyway 管理。 | [Connector/J 26.10 兼容说明](https://dev.mysql.com/doc/connector-j/en/connector-j-versions.html)列 MySQL 8.4+、JRE 8+；Spring Boot 4.1.2 BOM 默认驱动为 9.7.0，因此 26.10.0 是**显式覆盖**，必须做依赖树、连接和事务测试。该驱动实现 JDBC 4.2，专属 JDBC 4.3 的调用可能不受支持；Hibernate 组合是否触及这些方法仍需实测。Hibernate 7.4.13.Final、Flyway 12.4.0 由 [Boot BOM](https://docs.spring.io/spring-boot/4.1/appendix/dependency-versions/coordinates.html)管理。 |
| 模式迁移 | Flyway core + `flyway-mysql`；迁移脚本只面向专用项目数据库。 | [Spring 数据初始化说明](https://docs.spring.io/spring-boot/how-to/data-initialization.html)要求 MySQL 的数据库专用模块；[Flyway MySQL 页面](https://documentation.red-gate.com/fd/mysql-277579322.html)未明确列 8.4 为已验证版本，故 **12.4 + 8.4.13 仍须实际验证**。不混用自动建表与迁移作为主要机制。 |
| 身份与权限 | Spring Security（BOM 管理 7.1.2）；服务端不透明短期会话令牌、可撤销会话及角色 + 文书 + 动作 + 审核任务校验。 | [Spring Security 密码存储](https://docs.spring.io/spring-security/reference/features/authentication/password-storage.html)；具体令牌生命周期、客户端安全存放和接口契约进入阶段 3 设计，尚未实现。 |
| 文书 | Apache POI **6.0.0** 的 XWPF，输出 Word `.docx`。 | [POI 发布说明](https://poi.apache.org/)要求 Java 17+；[XWPF 指南](https://poi.apache.org/components/document/quick-guide-xwpf.html)说明核心支持 DOCX、但 API 不完整。需逐模板验证版式、可打开性和版本对应，不能保证任意复杂模板都支持。 |
| 模型调用 | Spring HTTP 客户端以 HTTPS 接入 OpenAI 兼容协议；优先候选百炼 `qwen3.7-plus`，只请求项目需用的文本/结构化结果，不默认启用联网或工具执行。 | [百炼模型说明](https://help.aliyun.com/zh/model-studio/text-generation-model)、[结构化输出](https://help.aliyun.com/zh/model-studio/qwen-structured-output)。JSON 格式不保证事实正确，服务端仍需模式和业务规则校验；模型尚未调用、账号与额度未知。 |
| API 与验证 | REST + JSON，阶段 3 固定版本、错误码和接口契约；OpenAPI 文档作为契约格式。 | `springdoc-openapi` 可选而非新增前提；若使用，项目官方 [兼容矩阵](https://github.com/springdoc/springdoc.github.io/blob/master/src/docs/asciidoc/faq.adoc)列 Boot 4.1.x 对应 springdoc 3.1–3.2，组合须自行测试。 |
| 测试 | JUnit Jupiter（Boot BOM 为 **6.0.3**）、Spring 测试、MockMvc、必要的真实 MySQL 集成测试；鸿蒙端 Hypium / UiTest。 | [Boot 测试说明](https://docs.spring.io/spring-boot/how-to/testing.html)、[华为测试框架](https://developer.huawei.com/consumer/en/doc/best-practices/bpta-automated-testing-frameworks/)；测试依赖尚未安装，覆盖率和 84 场景未执行。 |
| 格式、质量、构建 | ArkTS Code Linter、Maven 编译与测试、可选 Checkstyle / JaCoCo 和 OWASP Dependency-Check。 | [华为 Code Linter](https://developer.huawei.com/consumer/cn/doc/harmonyos-guides/ide-hmos-codelinter-rule)、[Dependency-Check](https://jeremylong.github.io/DependencyCheck/index.html)。插件版本、下载、漏洞库网络和课程扫描口径待阶段 7 核实。 |
| 代码管理及 CI | 用户表示已有课程仓库并要求新建 GitHub 仓库；课程平台要求及两者关系待确认。建议 Git 功能分支和 PR，先用可复核的本机验证，平台及时间允许再考虑 CI。 | 课程资料指向 Azure DevOps Server 2022；[Azure 分支策略](https://learn.microsoft.com/en-us/azure/devops/repos/git/branch-policies?view=azure-devops-2022)表明自动构建验证需要流水线。课程仓库尚未核实；2026-11-12 已创建 GitHub 私有空仓库，未配置流水线。 |
| 容器与部署 | 当前优先本机进程 + 独立数据库 + 局域网；Docker Compose 仅在后续获准且环境具备时作为可选方案。 | 本机命令路径未发现 Docker；不把容器化设为开始工作的前提。演示环境和 TLS 信任链仍需实测。 |

### 4.1 MySQL 版本选择（2026-11-09）

| 版本 | 现状 | 项目取舍 |
|---|---|---|
| **8.4.13 LTS** | Oracle 当前仍维护的 8.4 长期支持线路；Community Server 可免费下载。 | 作为本项目基线。综合课程项目工期、稳定的 LTS 特性集，以及当前 Flyway 版本的已验证版本提示，优先降低不必要的集成不确定性；当前目标与容量以[决策记录](../00-project/decisions-pending.md)为准。 |
| 9.7.4 LTS | 更新的受维护 LTS 线路；Connector/J 26.10 官方列明支持 8.4 及更高版本。 | 是合理的后续评估对象，但方案中的 Flyway 12.4.0 将它视作高于 Flyway 已验证版本，预计产生提示；不能仅凭版本更新就断言更适合当前组合。 |
| 26.10 Innovation | 更新的 Innovation 线路，同样是正式发布的产品。 | 适合愿意随创新版定期升级的场景，本项目优先长期维护线路。 |

依据：[Oracle 2026 年 10 月发布公告](https://blogs.oracle.com/mysql/mysql-october-2026-ga-releases-now-available)、[MySQL 发布线路说明](https://dev.mysql.com/doc/refman/8.4/en/mysql-releases.html)和 [Connector/J 兼容说明](https://dev.mysql.com/doc/connector-j/en/connector-j-versions.html)。[Flyway 12.4.0 的 MySQL 版本检查源码](https://github.com/flyway/flyway/blob/flyway-12.4.0/flyway-database/flyway-mysql/src/main/java/org/flywaydb/database/mysql/MySQLDatabase.java)以 9.4 为最高已验证版本参考值；其[检查逻辑](https://github.com/flyway/flyway/blob/flyway-12.4.0/flyway-core/src/main/java/org/flywaydb/core/internal/database/base/Database.java)对更高版本记录警告，因此 9.7.4 会触发该提示，8.4.13 不会触发这条“版本较新”提示。这只是源码分析，并非实际运行结果；Flyway 的公开验证列表也未单列 8.4，**不能据此宣称 8.4.13 已获 Flyway 认证或本项目组合已兼容**。如后续验证失败，应记录证据并重新评估数据库或迁移工具，不自动切换。

## 5. 模块与技术映射

| 需求 / 过程 | 技术边界与职责 |
|---|---|
| FR01 / FR10 账号、授权、审计 | Spring Security + 数据库权限和审计记录；客户端隐藏按钮仅作交互提示，服务端为最终权限判定点。 |
| FR02–FR04 输入、确认与检查 | ArkUI 分步交互；Java 服务保存文书版本、执行模板规则并呈现来源和可编辑候选。 |
| FR05–FR06 任务与生成 | Java 模型适配接口隔离厂商与协议，限制请求并校验返回；任务与版本分别维护；失败和超时保持输入。 |
| FR07–FR08 审核和历史 | Java 事务、JPA 版本检查与 MySQL 一致性约束；旧通过版本不可覆盖。 |
| FR09 Word 交付 | 服务端 POI 基于**通过的指定版本**生成 DOCX，权限与审核校验后交付并记录。 |
| NFR 与课程证据 | JUnit / Spring 测试、鸿蒙测试、人工检查 Word、构建与 PR 记录；结果关联 AC，不能用假数据代替运行证据。 |

## 6. 拟定部署与数据流

```mermaid
flowchart LR
    A["鸿蒙真机或模拟器<br/>ArkTS / ArkUI"] -->|局域网 HTTPS / JSON| B["开发电脑<br/>Spring Boot 服务"]
    B --> C[("项目专用 MySQL 8.4")]
    B --> D["POI 生成指定版本 DOCX"]
    B -->|公网 HTTPS：仅虚构或脱敏文本| E["百炼模型服务<br/>额度与访问待授权"]
    D --> A
    T["测试人员电脑<br/>无开发环境的演示要求"] -. 设备展示方式待教师确认 .-> A
```

此图是选型层面的候选部署，并非已通过总体设计或现场验收。局域网接入须验证地址、访问权限、HTTPS 证书及鸿蒙端信任链；不能通过关闭证书校验掩盖问题。公网不可用或额度耗尽时，系统应显示失败并保留输入；**测试替身只能验证协议和异常，不能冒充真实模型生成或通过模型质量验收**。

课程要求在测试人员电脑上演示且不得有开发环境；用户目前希望开发电脑运行服务。鸿蒙真机投屏/模拟器、测试人员电脑、后台服务分别放在哪里是否符合课程要求，须向教师确认；如不能接受跨机器演示，后续准备不带 IDE 的独立运行环境，而不自行更改现有电脑配置。

## 7. 免费额度、成本与模型约束

首期启用 DeepSeek V4.1 Flash，OpenAI 兼容接口使用 `deepseek-flash`，采用 JSON Object 并优先验证非思考模式。D01 首轮真实模型验收含重试最多四次且不超过 ¥1。按 [D-39](../00-project/decisions-pending.md#已确认事项)，在具备受控凭据和部署标识的环境，D01、D09、D10 默认启用。D09、D10 首轮各最多四次、各不超过 ¥1，与 D01 分开计数。下方其他模型比较供后续评估。 [DeepSeek API 文档](https://api-docs.deepseek.com/)

截至 2026-11-09，[百炼价格表](https://help.aliyun.com/zh/model-studio/model-pricing)列华北 2（北京）`qwen3.7-plus` 新人额度为 100 万 Token，且需符合账户和有效期条件；别名目前指向 `qwen3.7-plus-2026-05-26`，该固定快照的价格表列为**无免费额度**。别名与快照额度独立，别名未来可能改变，不能宣称完全可复现。验收时应记录调用时间、模型 ID、厂商当时公布的映射、参数、模板与测试样本版本；如需固定快照，先核实费用并获批准。

[百炼免费额度规则](https://help.aliyun.com/zh/model-studio/new-free-quota)说明：新人额度通常 90 天、输入和输出共用额度，只有北京地域适用；额度耗尽后默认可能转入按量计费，“用完即停”默认关闭且设置可能有生效延迟。实际额度属于用户账号状态，本阶段无权、也没有登录核实。实际调用前由用户决定是否开通，核对模型和区域的剩余额度、启用并确认保护生效；若无额度或保护无法确认则停止，不自动转付费。

仅用于估算：若 **140 次请求**每次平均 3,000 输入 + 1,200 输出 Token（输出含可能计费的思考 Token），则合计输入 420,000、输出 168,000 Token。按北京地域该模型每次输入 ≤256K 时的**原价**输入 ¥2/百万、输出 ¥8/百万计算，不考虑额度或优惠约 **¥2.184**；仅是假设，真实重试、上下文、思考长度、费率和额度会改变结果，不能视为已批准预算或实际账单。只要实际调用可能产生费用，须先获得用户单独批准。

官方材料存在待核实差异：[深度思考说明](https://help.aliyun.com/zh/model-studio/deep-thinking/)称 `qwen3.7-plus` 可关闭思考，[错误码说明](https://help.aliyun.com/zh/model-studio/error-code)却将其列为不可设置为 false 的例子；以账户所在地域和实时接口行为为准，在获授权后验证，不能预设哪一说法适用。结构化输出与思考模式的实际组合也须验证。

## 8. 验证和阻塞项

1. **规格评审**：用户与团队确认 SRS/Spec 和十二种文书、首增量、样本及拟定指标；模板和法律依据由专业人员核验。
2. **设备兼容**：确定鸿蒙设备 / 模拟器系统与 SDK；核对 DevEco Studio、HAP 签名、网络权限、局域网证书以及课程演示机要求。[华为真机/模拟器签名说明](https://developer.huawei.com/consumer/cn/doc/app/agc-help-releasefaq-0000001110342644/)提示真机调试签名和设备范围限制。
3. **干净环境依赖**：在用户批准软件安装与依赖下载后，以项目独立实例测试 Temurin 21、Boot 4.1.2、Connector/J 26.10、MySQL 8.4.13、Flyway 12.4 和 POI 6 的依赖树、建库、数据事务回滚、迁移失败恢复、并发与 DOCX 打开。[MySQL 部分 DDL 会隐式提交](https://dev.mysql.com/doc/refman/8.4/en/implicit-commit.html)，不能假定迁移中的建表操作都能随事务回滚；也不能假设“文档宣称兼容”等于组合已运行。
4. **模型与费用**：用户操作账号及免费保护，确认确有额度且生效，单独批准实际调用；以虚构或脱敏样本验证 JSON Schema、字段溯源、限时、失败、成本和 60 个样本的待评审指标。若不满足，重新评估模型/预算，不能用测试替身冒充真实效果。
5. **课程门禁**：确认六人及自拟选题、评分细则、预研代码时间和无开发环境演示的具体口径；仓库和分支策略以后再经授权设置。

## 9. 用户操作与边界

本阶段不要求现在安装或注册任何东西。阶段 7 如需执行，先分别给出安装或账号操作的具体用途、范围、风险、验证和回退方式，等待用户完成或授权；不请求用户在聊天中提供 API Key 或密码。用户已选择方案 A，具体组件的可行性仍须经授权后验证并由团队复核；若预算、设备或法律模板约束变化，先更新 ADR 和相关方案，必要时重新请用户决定。
