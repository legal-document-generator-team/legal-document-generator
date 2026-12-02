# 服务端开发入口

服务端使用 Java 21 / Spring Boot 4.1.2。D01 提供会话、文书授权、普通表单、模型任务、审核与指定版本 DOCX 导出，按部署配置启用。默认仅监听 `127.0.0.1`；局域网使用前必须完成 HTTPS、证书信任和安全评审。

## 构建与测试

在仓库根目录执行 `pwsh -NoProfile -File scripts/build.ps1 -Module server`；该命令使用离线 Maven。测试会在本机回环地址短暂启动服务，不连接数据库或外部模型。Surefire XML 报告位于 `target/surefire-reports/`。JUnit 5.13.4 与 Surefire 3.5.4 为测试工具组合；本工程未使用依赖 JUnit 6 的 Spring Test 扩展。

可选 `coverage` profile 使用 JaCoCo 0.8.13：在仓库根目录运行 `mvn -o -B -ntp -Pcoverage -f server/pom.xml verify`。本机已按授权准备依赖并成功生成 `target/site/jacoco/`；其他电脑须各自准备缓存。根目录的 `python scripts/check-java-reports.py` 检查 Surefire 确有执行及覆盖率报告非空；报告范围只是当前工程代码，不代表业务验收。

JaCoCo 报告记录 Surefire 的覆盖率。联合启用 `coverage,mysql-integration` 时，Failsafe 的结果另见 `target/failsafe-reports/`，不会覆盖普通测试的执行数据。

## 当前安全边界

`FailClosedAuthenticationFilter` 仅允许显式启用的 HTTPS 会话、导出和 D01 业务路径。各业务服务在短事务内检查会话及当前动作权限。

`IdempotencyKey.isValid` 仅检查契约要求的键格式，不实现持久化幂等、权限或事务。`SimulatedModelAdapter` 是必须显式实例化的本地固定样本，不接收文书正文、不访问网络、不创建任务，其输出和各情形均标识为模拟。它不能证明真实模型效果，也不能直接当作业务任务成功结果。

`DraftPatchMerger` 按 D01 契约区分字段省略与显式空值、整体替换 `elements` 并报告内容是否变化；它只处理内存值及防御性复制。调用者必须要求至少一个可修改字段、验证字段是否允许清空及 `manualBody` 是否适用，并在数据库事务内复核当前身份、权限、归属、修订与状态，在真实内容变化时处理确认失效。本组件不是保存接口、事务或业务验收通过的证据。

## 数据库迁移边界

服务正常启动不配置数据库、不自动连接或迁移。Maven 的 `database-migration` profile 定义了 Flyway 12.4.0 和 MySQL 驱动入口，未绑定到默认生命周期，V1–V5 迁移分别评审与获准执行。需要专用数据库、权限和明确操作授权后，成员才可在私密环境注入 `LEGAL_DB_URL`、`LEGAL_DB_USER`、`LEGAL_DB_PASSWORD` 并由负责人评审、执行迁移。URL 不含凭证，密码不写入命令行、仓库或日志。`clean` 默认禁用，不自动创建 schema 或对已有库执行 baseline。此 profile 和未来 SQL 仍需在经授权的隔离数据库中完成真实集成验证。


## D01 业务接线

- 确认隔离 MySQL 已获准迁移至 V5，并复用原有数据库 TLS、应用 HTTPS 和角色配置。启用 `legal.auth.enabled=true` 后，额外配置 `legal.d01.flow.enabled=true` 和 `legal.d01.template-version-id`。后者为已专业核验并完成可信登记、正式发布的确切 UUID。普通新建仅接收该发布版本。
- 账号须分别具备已配置的录入角色和审核角色。经现有授权流程取得指定文书管理权的人员通过既有授权 API 为审核人设置该文书的 `VIEW` 与 `REVIEW` 权。创建人继续使用 D-22 的四项初始权。
- 模型默认关闭。吕确认调用批准、配额和停止条件后，由获准部署配置 `legal.d01.model.enabled=true`。同一属性前缀下设置 `endpoint`（完整 HTTPS Chat Completions 地址）、`id`、`deployment-id`、`max-calls`、`max-input-characters`、`max-output-tokens` 和 `timeout-seconds`。通过既有秘密注入机制提供 `LEGAL_D01_MODEL_API_KEY`。调用开始前按部署 ID 持久预留一次额度，超时和不明结果保留预留记录。部署 ID 由所批准的额度窗口决定。
- 鸿蒙首页连接项目 HTTPS，确保当前运行环境支持传输层的 PATCH 实现，并具备系统保存及 DOCX 打开应用。待办通过后，回到该版本刷新状态并下载。 [当前落地与验收状态](../docs/06-quality/t07-d01-integration-report.md#2026-12-02-d01-滚动进度与普通表单)
