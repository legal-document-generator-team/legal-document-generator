# D01 V3-2 至 V3-4 离线验证

基线为 PR #89 合并后的主线 `38dd511`。关联 SPEC-03 / FR03 / AC03。生产任务入口、API 和数据库契约均沿用 v1。

## V3-2 字段规格

已发布 v3 作为主模板。运行时以规范化配置 SHA-256 验证规格绑定，摘要不匹配返回 `TEMPLATE_DIGEST_MISMATCH`，提示“规格需要重新绑定”。对照 v2 使用独立绑定的测试规格。对照表覆盖 152 条路径，v4 候选只比较路径集合。 [v2 → v3 字段映射](../05-planning/d01-v2-to-v3-field-mapping.md)

离线定向命令 `mvn -o -B -ntp -f server/pom.xml -Dtest=D01FieldSpecTest,D01GoldenScenarioTest test` 通过 19 项，0 失败、0 跳过。

## V3-3 并行 FILL

当前 `D01_MODEL_BUDGET.reserved_calls` 只累计已预留次数。V5 的约束为大于等于零，存储层按次累加，没有强制数值上限。既有运行环境及费用配置未改变。 [数据库定义](../../server/src/main/resources/db/migration/V5__d01_model_tasks.sql#L47) [计数实现](../../server/src/main/java/com/cceased/legaldocuments/document/D01ModelTaskStore.java#L77)

隔离 FILL 入口按最多五个并行字段组提交，每组最多一次。V3-4 可追加一个修复请求，单任务阶段上界为并行组数加一，最多六次，并受调用方传入的更低尝试额度和超时约束。测试仅执行替身，FILL 的提示词模板排除法律规定依据，实例输入使用虚构案情。

离线定向命令 `mvn -o -B -ntp -f server/pom.xml -Dtest=D01FillClientTest,D01FieldSpecTest,D01ModelClientTest test` 通过 17 项，0 失败、0 跳过。
