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
