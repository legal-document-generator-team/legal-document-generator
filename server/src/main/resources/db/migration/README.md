# 数据库迁移

`V1__auth_core.sql` 对应 T05 / T11-D01，仅建立 USER_ACCOUNT、ROLE、USER_ROLE、LOGIN_SESSION 四张认证表。状态存储为 ENABLED / DISABLED，登录名区分大小写；保留创建/更新时间、唯一键和禁止级联删除的外键。会话创建代码写入 `expires_at=NULL`；迁移不创建默认用户、密码、角色映射或文书业务表，不自动启用认证。

新增或修改迁移仍须按项目数据契约评审。执行前核实已授权的独立实例、专库、备份及受限迁移账号；已执行的版本不原地修改。现有 `database-migration` profile 不绑定构建生命周期，`cleanDisabled=true`、`createSchemas=false`、`baselineOnMigrate=false` 保持有效。普通构建不会自动迁移。

通过私密环境配置 `LEGAL_DB_URL`、`LEGAL_DB_USER`、`LEGAL_DB_PASSWORD` 后，使用 `mvn -B -ntp -Pdatabase-migration -f server/pom.xml flyway:migrate`，随后重复 migrate 并执行 `flyway:validate`。URL 要求 TLS 主机身份校验，Java 信任库须明确包含对应 CA；不关闭证书检查，不把数据库密码放进命令参数、仓库或日志。迁移账号限定到获授权的专库，应用账号不授予 DDL 或全局权限。

MySQL DDL 可能隐式提交；迁移失败时保留现场、核查实际表状态，禁止自动 clean、repair 或覆盖旧数据。恢复到另一个获授权的空库后再执行 Flyway validate，不能把事务回滚当作 DDL 的完整恢复方案。

真实验证入口为 `RealMySqlSessionIT`。普通 Surefire 发现规则不运行 `*IT`，未运行不算通过。经批准在 `127.0.0.1:13306` 准备专库 `legal_auth_verify_20261130`，先执行 V1，再由迁移账号在该验证库单独执行测试资源 `mysql-document-fixture.sql`。后者只有文书/授权的最小测试夹具，绝不是正式文书迁移，也不证明徐的草稿模块已集成。

私密配置 `LEGAL_MYSQL_TEST_URL`（该专库、`sslMode=VERIFY_IDENTITY`）、`LEGAL_MYSQL_TEST_USER=legal_auth_test`、`LEGAL_MYSQL_TEST_PASSWORD`、`LEGAL_MYSQL_TEST_DATADIR`（实际获准的数据目录），使用受限测试账号，明确配置 Java CA 信任库后执行：

```powershell
mvn -o -B -ntp -Pcoverage -f server/pom.xml '-Dtest=*Test,RealMySqlSessionIT' clean verify
python scripts/check-java-reports.py
```

该入口包含通常单元测试和 10 项真实 MySQL 检查，不会建库、建表、删除历史或自动清库；只在验证库插入随机 UUID 的虚构样本，并对这些样本执行角色撤销、会话停用和事务回滚。复验会保留虚构样本，不得指向真实业务数据。账号、证书和权限由各复验人按获授权环境独立准备，不能复制他人凭据。

## V2/V3 业务与审计切片

V2新增DOCUMENT、DOCUMENT_GRANT、DOCUMENT_VERSION、CONFIRMED_SNAPSHOT、REVIEW_TASK、REVIEW_DECISION；V3新增AUDIT_EVENT。已执行V1不变。完整字典/ER/约束及实施证据见docs/03-architecture/database-implementation.md。禁止把旧验证库的两张fixture直接当作正式迁移，须选择批准的独立空业务schema。

mysql-integration profile使用Failsafe3.5.4，仅运行administration/BusinessDatabaseIT；默认离线构建不会执行它。私密配置LEGAL_MYSQL_TEST_URL、USER、PASSWORD，明确Java CA信任库后运行 `mvn -B -ntp -Pcoverage,mysql-integration -f server/pom.xml clean verify`。测试精确限定legal_document_verify_20261201、13306、受限DML账号，拒绝DDL/清库。现有徐的RealMySqlDraftReviewIT待其修正URL校验及接入审计，不将其声称为本次已运行。

有二进制日志且log_bin_trust_function_creators=0时触发器需管理员迁移权限；不自动修改GLOBAL或授予应用全局权限。MySQL DDL隐式提交，失败后先核对残留对象、保存记录并取得精确恢复授权，禁止自动clean/repair。V2首次布尔CHECK失败后的恢复已单独批准，仅删除本轮dev库两张空表，保留V1认证数据。

后续模板、模型任务外键及其他审计动作按对应模块评审。V2/V3 证据覆盖本节业务与审计切片。

## V5 D01 任务切片

V5 在 V4 之后增加 AI_TASK、按获准部署保留调用数的额度表、版本活动任务外键和待审生成审计。执行迁移前核查已存在的活动任务指针与 V4 一致性，保留既有数据。2026-12-02，获准隔离 MySQL 已依序应用 V5、V6，并通过 Flyway 完整校验。 [执行回执](https://github.com/legal-document-generator-team/legal-document-generator/issues/48#issuecomment-7349740465)配置及运行入口见[服务端说明](../../../../../README.md#d01-业务接线)。

## V6 同版审核正文候选

按 **V1 → V2 → V3 → V4 → [V5 任务表](V5__d01_model_tasks.sql) → [V6 审核正文](V6__review_body.sql)** 应用。共享 V5 保留原脚本和校验和。V6 使用徐的正文补丁 DDL，按文书和版本、版本和模板、审核任务和版本三组外键关联，审核任务唯一。表和追加保护触发器由 V6 创建，历史版本正文由原服务承载。

本次隔离库预检、批准范围、执行顺序和失败处置见[马的迁移预检](../../../../../../docs/06-quality/t07-d01-integration-report.md#2026-12-02-隔离库-v5v6-迁移预检)。执行实际迁移前由吕确认脚本、专库及操作范围。


## V7 D01 文书名称与法院版草稿来源

[V7](V7__d01_title_and_court_draft_source.sql) 在 `DOCUMENT` 增加可空的 `title`，旧文书保留原创建时间和内容。上线顺序为在获授权数据库备份并校验 V1–V6，执行 V7 与 Flyway validate，更新服务端，最后发布新版鸿蒙客户端。核对旧文书的标题仍为空、新文书可写入中文名称、列表和审核待办可读回。V7 同时创建法院版草稿来源表，由主键和唯一键约束重试和新草稿，并用四个外键绑定创建账户、源版本、目标版本和目标模板。仅从一致的 V6 升级。若 V7 已存在或发现部分 DDL 生效，停止启动候选服务，由环境负责人按可恢复备份处理并重新校验历史。

## V10 D01 精简版草稿复制

[V10](V10__d01_compact_draft_copy.sql) 从一致的 V9 升级。来源表增加可空的修订号。旧记录保持为空，精简版复制记录保存请求的源修订号用于幂等判断。迁移完成后部署新版服务，再发布并选用法院版 v3。用旧版复制请求及精简版同键重试核对两条路径。
