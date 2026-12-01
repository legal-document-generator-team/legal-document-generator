# T07-D01 集成报告与交接

日期 2026-12-01，负责人吕。T14 对应 SPEC/AC02、03、04、06、10。T16-D01 与 T07-D01 对应 SPEC-09 / AC09、S09 / S10、D01-N/E。 [冻结接口契约](../05-planning/integration-contracts/T14-T16-D01-interface-contract.md) · [ADR-003](../03-architecture/adr/ADR-003-t14-t16-d01-integration.md)

## 基线与现状

从 `origin/main@4329fc1fe8eecf90773524625f46e97e176eef95` 建立独立集成分支 `feature/lu-d01-shared-integration`。其中包含已合并的 PR #23、#25、#26、#27、#28。冻结契约从 `a5c9486119c1965c2dc2218f94226745f669475e` 按原文件导入。PR #27 提供 V1–V3 基线中的文书／审核和类型化审计基础，PR #28 提供仍待专业核验的 D01 配置和客户端下载保存代码。

| 范围 | 状态 | 证据或后续依赖 |
|---|---|---|
| T14 Layout、发布事务用例与历史查询 | 共享实现完成 | 历史无 Layout 配置仍可加载。发布要求正式会话、显式发布资格、候选 UUID 和配置摘要匹配的审批。马实现模板发布与审计的原子持久化。 |
| T16-D01 指定版本导出 | 共享实现完成 | 参考控制器及 JDBC 组合检查精确正文与模板 UUID，复用现有授权和 DOCX 渲染。默认应用继续拒绝导出路由。 |
| T07-D01 正式集成 | **BLOCKED** | 需要徐的 `JdbcD01ExportVersions`、马的 `JdbcTemplatePublicationStore` 和 `JdbcExportEventRecorder`、正式过滤器和唯一 Backend 装配、相应 Flyway 扩展，以及获准的隔离 MySQL 验证。 |
| D01 正式模板发布 | **BLOCKED** | 缺部署批准的资格映射、可信审批来源和陶提供的该版本专业核验记录。 |
| 真库持久化与设备验收 | **NOT_RUN** | 正式 MySQL 链路、并发 / 回滚 / 服务重启读回、鸿蒙 HTTPS 下载与真机保存 / 打开、归档所需的独立验收均未执行。王的工作暂缓。陶可推进自己的设备开发和测试。 |

## 马、徐接入示例

从 `origin/feature/lu-d01-shared-integration` 获取共同基线。下例变量分别由负责模块提供，`bearerToken` 来自可信认证入口，`requestId` 由服务端生成。

```java
var templates = new JdbcTemplatePublicationService(
        connections, sessions, publicationStore, approvalPolicy, Clock.systemUTC());
var approvalDigest = JdbcTemplatePublicationService.configurationDigest(approvedConfiguration);
var publication = templates.publish(bearerToken,
        new TemplatePublicationService.PublishRequest(candidateVersionId, approvedConfiguration), requestId);
var exactVersion = templates.find(publication.templateVersionId());
var history = templates.listHistory("D01", approvedConfiguration.templateId());

var backend = new D01ExportController.Backend(
        connections, documentAuthorization, exportVersions, publicationStore, exportEvents);
```

- 马实现 `TemplatePublicationStore` 时使用调用方连接。`append` 在同一事务写发布版及审计，通过发布 UUID 取得与 `ApprovalPolicy` 同一份、不可变或事务内锁定的可信批准登记。批准登记保存不可变配置引用及专业核验引用。审计保存可追踪引用和经校验的配置摘要。摘要取已解析配置的紧凑 UTF-8 JSON，按 Java 字符串顺序排序所有对象属性及 headings 键，保留字段与栏目数组顺序，再做 SHA-256。该摘要覆盖配置语义，受审原件通过不可变引用追溯。
- 马的 `ExportEventRecorder` 在独立短事务内提交事件快照与追加审计，校验同一请求的唯一尝试、合法状态边和完整快照 CAS。正式 HTTPS 入口复用现有过滤器。匹配后使用 `D01ExportController.requestId(request)` 与控制器共享服务端 UUID，通过 `REQUEST_ID_HEADER` 回传；按契约在启用时检查唯一且完整的 Backend。
- 徐的 `readTarget` 返回无正文的 `new D01ExportVersions.Target(exportTarget, versionNo, templateVersionId)`，`exportTarget` 的决定版本 ID 取真实同版通过关系。首次判权后，`readApprovedContent` 在传入连接返回同版正文与模板 UUID，缺正文或错关联分别抛 `BODY_NOT_FOUND` 或 `VERSION_MISMATCH`。人工快照和生成结果须有当时提交给审核所见版本的持久证据，栏目缺乏无损映射时拒绝导出。

## 验证与恢复边界

Windows、Java 21.0.10、Maven 3.9.9。基线离线 `test` 通过 220 项。本分支执行 `mvn -o -B -ntp -Pcoverage -f server/pom.xml clean verify`，245 项通过，零失败、零错误、零跳过。`python scripts/check-java-reports.py` 核对报告通过，JaCoCo 覆盖 1,729 / 1,905 行。3 项 HTTPS 组件测试包含在 245 项内。

离线构建涵盖现有回归、新增 Layout 校验、审批绑定、模板追加失败后的事务回滚、独立 HTTPS 组件和导出事件状态切换。HTTPS 正向测试使用真实容器 TLS、现有会话和授权逻辑、进程内 H2、固定正文与模板接口及测试事件记录器。默认应用另测真实过滤器下路由拒绝。正式 MySQL 验收须完成冻结契约 H01–H05、P01–P04，并记录实际 Flyway 版本、连接与时间证据、命令及执行结果。

写出前审计故障按 ADR-003 返回去敏 500，零 DOCX 字节。写出后终态记录无法确认时，保留已提交响应和最后可证实状态，按 `requestId` 与 `eventId` 查验。首轮不自动重发、补写或清理。从首次业务判权至写出各阶段以服务端证据为准。设备保存及可打开性由后续真机验收记录。

- 审计保留期限 **未决**（Q-18），待补录期限与保留规则。
- 审计恢复责任 **未决**（Q-18），待确定可执行核查的人员、备份与责任交接。
- 历史和在途撤权的原评审处置结论 **未决**（D-26 / Q-19），待补录。首轮按 ADR-003 在打开文件流前复判，流开始后不主动中断。

[项目待决事项](../00-project/decisions-pending.md) · [任务清单](../05-planning/tasks.md)
