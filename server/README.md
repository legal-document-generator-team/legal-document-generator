# 服务端开发入口

服务端为 Java 21 / Spring Boot 4.1.2 的起步工程。它尚未实现登录、文书权限或任何业务接口，不能用于处理真实文书。默认仅监听 `127.0.0.1`；局域网使用前必须完成 HTTPS、证书信任和安全评审。

## 构建与测试

在仓库根目录执行 `pwsh -NoProfile -File scripts/build.ps1 -Module server`；该命令使用离线 Maven。测试会在本机回环地址短暂启动服务，不连接数据库或外部模型。Surefire XML 报告位于 `target/surefire-reports/`。JUnit 5.13.4 与 Surefire 3.5.4 为测试工具组合；本工程未使用依赖 JUnit 6 的 Spring Test 扩展。

可选 `coverage` profile 使用 JaCoCo 0.8.13：在仓库根目录运行 `mvn -o -B -ntp -Pcoverage -f server/pom.xml verify`。本机已按授权准备依赖并成功生成 `target/site/jacoco/`；其他电脑须各自准备缓存。根目录的 `python scripts/check-java-reports.py` 检查 Surefire 确有执行及覆盖率报告非空；报告范围只是当前工程代码，不代表业务验收。

## 当前安全边界

`FailClosedAuthenticationFilter` 在尚无真实认证前拒绝所有 HTTP 请求（包括登录），返回去敏 `401 UNAUTHENTICATED` 与 `WWW-Authenticate: Bearer`。它不是认证或授权实现；负责认证的成员应在真实会话检查和各业务动作授权及其测试齐备后，再审慎替换此临时边界。不要删除该边界以便前后端联调。

仅当部署显式设置 `legal.auth.enabled=true` 并完成 MySQL TLS 配置时，`SessionConfiguration` 创建共享连接工厂，`D01ExportConfiguration` 装配唯一的 D01 导出 Backend（会话、文档授权、`JdbcD01ExportVersions`、模板发布存储与导出事件记录器）。过滤器仍只放行已冻结的导出路由与三个会话路由，其他业务路由继续拒绝。`legal.auth.input-roles` 与 `legal.auth.reviewer-roles` 以逗号分隔提供部署核定的录入 / 审核角色代码；缺省为空，不自动授予任何角色。此装配不代表模板发布审批、D01 专业核验或真实数据库验收已经通过。

`IdempotencyKey.isValid` 仅检查契约要求的键格式，不实现持久化幂等、权限或事务。`SimulatedModelAdapter` 是必须显式实例化的本地固定样本，不接收文书正文、不访问网络、不创建任务，其输出和各情形均标识为模拟。它不能证明真实模型效果，也不能直接当作业务任务成功结果。

`DraftPatchMerger` 按 D01 契约区分字段省略与显式空值、整体替换 `elements` 并报告内容是否变化；它只处理内存值及防御性复制。调用者必须要求至少一个可修改字段、验证字段是否允许清空及 `manualBody` 是否适用，并在数据库事务内复核当前身份、权限、归属、修订与状态，在真实内容变化时处理确认失效。本组件不是保存接口、事务或业务验收通过的证据。

## 数据库迁移边界

服务正常启动不配置数据库、不自动连接或迁移。Maven 的 `database-migration` profile 定义了 Flyway 12.4.0 和 MySQL 驱动入口，未绑定到默认生命周期；没有迁移 SQL。需要专用数据库、权限和明确操作授权后，成员才可在私密环境注入 `LEGAL_DB_URL`、`LEGAL_DB_USER`、`LEGAL_DB_PASSWORD` 并由负责人评审、执行迁移。URL 不含凭证，密码不写入命令行、仓库或日志。`clean` 默认禁用，不自动创建 schema 或对已有库执行 baseline。此 profile 和未来 SQL 仍需在经授权的隔离数据库中完成真实集成验证。
