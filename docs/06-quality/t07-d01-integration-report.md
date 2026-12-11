# T07-D01 集成报告与交接

日期 2026-12-01，负责人吕。T14 对应 SPEC/AC02、03、04、06、10。T16-D01 与 T07-D01 对应 SPEC-09 / AC09、S09 / S10、D01-N/E。 [冻结接口契约](../05-planning/integration-contracts/T14-T16-D01-interface-contract.md) · [ADR-003](../03-architecture/adr/ADR-003-t14-t16-d01-integration.md)

## 2026-12-11 鸿蒙预览一致性与 DOCX 回归

- 对应 SPEC-03 / AC03 与 SPEC-09 / AC09。D01、D09、D10 共用鸿蒙的分组预览和送审组件。合同预览按已确认字段分组，指定版本审核和 DOCX 仍使用已绑定的完整原表。相同草稿与原文可复用已经成功的提取结果，单独保存字段产生的新草稿修订不触发模型。
- D01 v7 的姓名后省去签署方式，日期独立一行。D09 v5 的分批交付段落完整留在同一页。D10 v4 移除两处独立的「（示范文本）」字样。离线 Maven 451 项、鸿蒙 Node 225 项通过。LibreOffice 渲染检查覆盖短件、长件及三处版式修正。设备 WPS 和真实模型的本轮验收待补。

## 2026-12-11 三类案情提取与原表导出回归

- 范围关联 SPEC-03 / AC03 与 SPEC-09 / AC09。D01 的「事实与理由」直接采用 AI 核对后的原文候选，签名日期随 v6 模板独立成行。D09 两段付款约定分别保留，按数量、含税单价和比例计算金额，再在原表的「其他约定事项」候选中保留完整条件。D10 将租金、费用承担及交接和退款要求分别映射至原表。D09 v4 恢复 Word 转换基准的签署行分页属性。
- 归档法院候选参与离线 Maven `verify`，450 项通过，0 失败、0 跳过。鸿蒙 Node 225 项通过，Hvigor 生成未签名 HAP。三个案例使用虚构材料及模型替身。HTTPS 测试覆盖原版短长件、审批、同版下载和导出审计。结构比对覆盖固定段落、原表格属性、字体资源、页眉页脚、选项和交割单。LibreOffice 中 D09 原 WPS 7 页，登记 Word 转换基准和短件均 8 页，长件 10 页。D10 原件和短件均 22 页，长件 24 页。D01 单人和多人签署的日期均另起一行。
- 项目隔离 MySQL 已登记 D01 v6、D09 v4、D10 v3，本机 HTTPS 回读的三个默认模板与登记一致。原局域网地址已离线，本轮用现有证书覆盖的 127.0.0.1 监听。历史文书仍按原模板登记导出。真实模型和真机 WPS 的本轮验收待补。

## 2026-12-07 公开原版 DOCX 候选

- D01 v4 保留法院表格与现有精简字段，具状人和日期沿用原模板的段落及 15 磅方正小标宋_GBK。D09、D10 v3 分别根据公开附件建立逐项填表配置，审核与导出共用冻结字段和登记模板，原封面、条文、明细表、交割单及签署区随 DOCX 输出。历史版本继续读取原登记模板。 [候选制作与发布步骤](../../server/README.md#公开原版-docx-候选)
- 离线服务端 335 项、鸿蒙 Node 182 项通过，Hvigor 生成未签名 HAP。虚构短件与长件覆盖 D09 标的物第 3、25 行和同页签署区、D10 交割单首尾填充与补充约定、D01 单个及多个具状人。指定版本 HTTPS 下载核对 DOCX 响应及 `WRITE_COMPLETED` 文件摘要。模型预览检查使用本地替身。
- 桌面 Word 打开三类短件和长件。D09 双方签署区同页，D10 长件末行填充值和附加约定保留。D01 内嵌方正字体是原件的字形子集，Word 对长名称中的部分新增字发生替换。完整字体仍待获准补齐。新候选待 D-37 登记与隔离环境发布，MatePad WPS 逐页验收待设备连接后执行。


## 2026-12-06 D09、D10 正式模板候选与隔离发布交接

T31-D09、T24-D10 的代码与资产已完成本机验证，马负责隔离发布和启用 AI，吕负责其余业务复核、实测及留证。课程评审与合并沿用现有门禁。开发基线为主线 `f29a54b`（已合入 #65、#67、#68、#69、#70）。关联 SPEC/AC01–10、V3-AC01～14 及两类各 N/M/C/F/R/P/E。D-36、D-38 确定首期范围，D-37 作为逐版本的课程非商业发布依据，D-39 分类型限定真实模型用量。 [决策记录](../00-project/decisions-pending.md#已确认事项) · [验收矩阵](../00-project/requirements-traceability.md#v3-项目验收映射)

### 来源、字段、适用范围与候选摘要

| 项目 | D09 工业品买卖合同 | D10 城镇住房租赁合同 |
|---|---|---|
| 官方来源 | 北京、天津、河北市场监管部门于 2023 年发布 BTHF-2023-0102。课程候选范围为京津冀普通工业品单标的交易。 [发布通知](https://scjgj.beijing.gov.cn/zwxx/scjgdt/202311/t20231101_3292478.html) · [示范附件入口](https://scjgj.beijing.gov.cn/bsfw/bmfw/sfwbbm/jjjht/202310/t20231024_3285981.html) | 市场监管总局 2025 年 4 月制定 GF-2025-2614。原件以城镇房屋居住租赁为主要用途，本项目候选范围为居住整租。 [发布通知](https://www.samr.gov.cn/xw/zj/art/2025/art_e085c40350204b1e84af59d8b9bc5945.html) · [总局示范文本库](https://htsfwb.samr.gov.cn/View?id=2340996b-882d-47a4-b74d-c30784628737) |
| 原件 SHA-256 | `5ba94142afa49a1f76d55cb1c1be2bdef91b6d3a2970e2c8198bcda3fffa594c`（WPS 原件，69,632 字节） | `b61d8b900d9841b9a60604723e37c7dee23accd082bd8fd8d92f0de486a39075`（Word 原件，68,545 字节） |
| 配置与 Word 版式 | `industrial-goods-sale` 第 2 版。 [配置及逐栏提示](../../server/src/main/resources/templates/D09-formal-v2.json) · [DOCX 资源](../../server/src/main/resources/templates/contract-docx/6d23d54719156e43b80afcf9ab5b54a1000ab8639c722c6d04c3cdb2439924ec.docx) | `urban-home-lease` 第 2 版。 [配置及逐栏提示](../../server/src/main/resources/templates/D10-formal-v2.json) · [DOCX 资源](../../server/src/main/resources/templates/contract-docx/4c0dd63173e13c74911e92d790fced4a355bbff4275b96e5070f516ee8d720b4.docx) |
| 模板版本 UUID | `d7adb752-27c2-5c71-8b3c-3531e579f768` | `f0f30e22-2d8f-5e6e-a8b0-1c999ec5a1ff` |
| 发布校验的配置 SHA-256 | `1d74e2bc72ca92c5319d8de90d5e4943903f824b361760c1e2b569c2253ec378` | `fd327d5e829502712753af19533e84adcb47b9a201b621b7fb0534820f47bcda` |
| DOCX 资源 SHA-256 | `6d23d54719156e43b80afcf9ab5b54a1000ab8639c722c6d04c3cdb2439924ec` | `4c0dd63173e13c74911e92d790fced4a355bbff4275b96e5070f516ee8d720b4` |
| `projectApprovalReference` | `D-37/T31-D09` | `D-37/T24-D10` |
| 必填栏目 | 买受人、出卖人、标的物、费用及合同总额、交付、检验 | 出租人、承租人、房屋状况、用途、租赁期间、租金、交付及返还 |
| 条件项与栏目映射 | 合同编号及签订信息、当事人、原件一至十九项依次对应 `contractInformation`、`buyer`、`seller` 及配置 `goods` 至 `effect`。送货或安装费用、分批交货、分期/预付款/定金、从属配件、担保、质保及选择的争议解决均按约定填入对应栏目。签署区分买受人和出卖人，分别留用印、法定代表人、委托代表人及日期位置。 | 当事人、原件第一至二十一条依次对应 `lessor`、`lessee` 及配置 `dwelling` 至 `additionalTerms`。抵押、车位随租、转租、免租、押金、装修、维修与争议解决在适用时填写。房屋交割单记录权属证号、费用和表计、物品状态、钥匙及凭证。主合同与交割单各有甲乙双方签署区，分别留签名/盖章、法定代表人、委托代理人及日期位置。 |

两份原件已从官方入口回读，字节摘要与项目资料目录 `资料/政府公开模板/` 中的留存原件一致。课程输出采用 A4 栏目式合同，标的物清单和房屋交割单用可换行正文承载。版式保留原件栏目顺序和签署职责，以来源编号标注参照关系。正文写入人工确认或最终编辑后冻结的内容，留空的可选栏目以空白呈现。原件的使用说明、固定条文、勾选框和逐格明细表未嵌入项目版式。旧工程候选资源继续仅供回归。

**由吕复核的业务边界。** 必填按项目的栏目粒度校验。D09 的交易地域细则、跨地域/多标的、分期与定金结构、含税总价和分项金额一致性仍需确定额外校验口径。D10 的非居住及非整租、特定出租主体、押金规则、免租日期与租期上限等暂以适用范围提示和审核人核对处理。条件项使用录入提示及人工核对，程序拦截空必填、重复或仍需核对的要素，现阶段没有对合同自由文本做跨字段事实判定。若业务评审调整字段、范围或条款填充方式，另发新版本并重算摘要。

### 本轮可复验结果

- 每类三条路径均使用虚构数据。自然语言提取使用逐字文本候选，人工核对后走 AI 补充约定。第二条为手工录入后做 AI 补充约定。第三条为手工录入后普通模板。两类均用同一机制保存、显式送审、独立审核和查阅历史，导出读取同次审批冻结正文。AI 预览仅改写补充约定，核心栏目沿用已确认材料。
- 本机 HTTPS + H2，模型以确定性替身验证。D09-N/M/C/F/R/P/E 与 D10-N/M/C/F/R/P/E 均覆盖。M 为缺必填，C 为未消解的待核对项，F 为模型超时且快照保留，R 为退回后派生及重审，P 为非授权角色不能填写或审核，E 为拒绝待审、退回、无导出权或错误版本，审过的指定版逐栏与冻结正文及同请求 `WRITE_COMPLETED` 摘要一致。配置错挂他类 UUID 时无法新建，资产错配阻止发布登记。 [三路径与七场景测试](../../server/src/test/java/com/cceased/legaldocuments/document/DocumentCommandHttpTest.java) · [D-37 发布和错配测试](../../server/src/test/java/com/cceased/legaldocuments/template/ProjectOperationsTest.java)
- 离线定向 `clean test` 82 项通过，服务端 `mvn -o -B -ntp -f server/pom.xml verify` 321 项通过，均 0 失败、0 跳过。D01 回归使用受控候选资产的本机副本。鸿蒙 Node 171 项通过。Hvigor 离线构建生成未签名 HAP，保留既有网络及文件操作警告。
- 桌面 Microsoft Word 12.0 打开并复核以下实际下载件。两类均为 A4，短件 3 页，长件 4 页，长件末尾校验句完整。D09 买卖双方签署区同页。D10 主合同及交割单的两处签署区各自完整。设备 WPS 留待签名设备验证。

| 下载证据 | 签署区 | 文件 SHA-256 |
|---|---|---|
| [D09 虚构短件](evidence/d09-v2-short.docx) | 第 3 页 | `6b58ed5533506b1ffc08dfd1cef1ceccde61a2c8789b38cbe67815e772ab8ff0` |
| [D09 虚构长件](evidence/d09-v2-long.docx) | 第 4 页 | `afaba72db8e840c6a2282906f7517cf5cb78488be9eccec8cff3a1f1eb20608f` |
| [D10 虚构短件](evidence/d10-v2-short.docx) | 第 3 页含交割单 | `1d00734e7fe93d1a5ceae14a632f1b06b992c6ca3e0fecdd8eba0af811a6108f` |
| [D10 虚构长件](evidence/d10-v2-long.docx) | 第 4 页含交割单 | `8f17d5008689363fcbb66bfbcf8f2e02e85ea96a17d877c66725220feaf33656` |

输入可从 [D09 虚构样本](../../server/src/test/resources/contract-samples/D09.json) 和 [D10 虚构样本](../../server/src/test/resources/contract-samples/D10.json) 复用。复跑 `mvn -o -B -ntp -f server/pom.xml '-Dtest=DocumentCommandHttpTest#formalContractsUseTheirOwnTemplateAndExportOnlyTheFrozenApprovedVersion,ProjectOperationsTest' test`，导出件位于 `server/target/contract-evidence/`。

### 马执行隔离发布与启用 AI

1. 选用本 PR 已验证的提交构建 JAR。核对 JAR 及 `BOOT-INF/classes/templates/contract-docx/<资源 SHA-256>.docx` 中两份资产的 SHA-256。配置和资产均可从上表的私有仓库路径取件。记录隔离环境当前 JAR、D09/D10 的选择值及已验证的备份恢复点。验证 MySQL 8.4.13 和目标构建所需的 V9 迁移状态。使用隔离的项目账号，沿用现有受控交接和启动入口。 [Mmz 部署与运维](../07-environment/deployment-plan.md#mmz-项目共享环境)
2. 每类在其 `approved-releases/<模板 UUID>/registration.json` 录入可信登记。字段为 `templateVersionId`、`configurationDigest`、`configurationReference`（候选配置的固定提交或获准不可变路径）、`configuration`（配置文件全文作为 JSON 对象）、`publisherAccountId`、`approvedBy`、`approvedAt`（记录中的实际批准时间）及上表 `projectApprovalReference`。由获准的登记人使用受保护的真实身份与时间。D-37 使用项目批准字段，`professionalReviewReference` 留空。账号凭据沿用私密注入。
3. 使用隔离环境的 `Get-MmzReleaseReceipt -Version <模板 UUID>` 和 `Publish-MmzTemplate -Version <模板 UUID>` 分别处理两个 UUID。核对回执的 UUID、规范化配置摘要和资源摘要。读取 `TEMPLATE_PUBLISHED` 的同次脱敏请求 ID、操作者、版本与 `PROJECT_APPROVAL:D-37/T31-D09` 或 `PROJECT_APPROVAL:D-37/T24-D10`。确认类型正确后，在隔离启动配置分别设置 `D09_TEMPLATE_VERSION_ID`、`D10_TEMPLATE_VERSION_ID` 并重启。通过获准录入账号读回 `/api/v1/templates` 的两类类型、ID 和版本，再各建一份虚构件核对绑定。
4. 需要回退时，各类型恢复切换前实际记录的已验证选择值。该类型没有先前发布值时，将其选择项恢复为空。保留已发布行、审计和历史批准件，继续用包含对应布局资源的 JAR 回归导出。若需回退 JAR 或库，由马在隔离环境按已验证恢复点执行，先保存本轮证据，并读回原 D01 及此前已批准的指定版本。

5. 按 D-39 在同一隔离后端注入受控模型凭据、部署标识及两类额度配置。交接启用状态、部署标识、两类模板 UUID、脱敏发布回执、获准访问条件及额度核对所需的脱敏证据。启用后的真实模型场景由吕验证。

### 2026-12-06 马的隔离发布回执

Mmz 在原隔离 HTTPS 端口 8446 启动 PR #72 合并提交 `c4a066e5d152188276e7bb710f9c4b2f559d6155` 的 JAR，SHA-256 为 `a4bbcbdb3fea90b0af5af180ae7c0c8c3e8e09eb8302a4c874c9de8e9c2c73c7`。两份 JAR 内置 DOCX 的 SHA-256 与候选表一致。Maven 离线 verify 共 321 项，319 项通过、2 项因未注入 D01 资产跳过。随后从受控副本注入已核对的 D01 资产，定向复验 11 项全部通过，覆盖上述两项。

| 类型 | 模板版本 UUID | 可信登记文件 SHA-256 | 发布审计与 HTTPS 绑定 |
|---|---|---|---|
| D09 | `d7adb752-27c2-5c71-8b3c-3531e579f768` | `7c491f3ef2a12437949d46ba2985089c9758e767d141758d781442e666b7bc32` | `TEMPLATE_PUBLISHED`，`1675b1ff…`，`PROJECT_APPROVAL:D-37/T31-D09`。虚构建稿 201 `cecafa09…`，读回 200 `66d58938…`。 |
| D10 | `f0f30e22-2d8f-5e6e-a8b0-1c999ec5a1ff` | `11fa141b124eb613c57d2d99ee87702b0e82688a87ad71833944115aefb57a83` | `TEMPLATE_PUBLISHED`，`ddee6e11…`，`PROJECT_APPROVAL:D-37/T24-D10`。虚构建稿 201 `6ff6e712…`，读回 200 `0bf72d42…`。 |

- **可信登记与发布。** 复用受控登记身份和应用发布账号 `d01-release-publisher`，以 [PR #72](https://github.com/legal-document-generator-team/legal-document-generator/pull/72) 的合并时间记录分工与候选确认。Mmz 共享 JEA 计划任务尚未启用，本轮从 Mmz 本机通过同一 JAR 的受控 `ProjectOperations` 命令执行。两条 MySQL 审计均回读到相同发布账号、UUID、请求 ID、批准依据及候选配置摘要，发布命令回执也核对了两份 DOCX 摘要。
- **数据库与回退。** MySQL 8.4.13 仅监听隔离端口 13307，以 `VERIFY_IDENTITY` 接入 `legal_infra_verify_20261201`。V8 切换前备份 SHA-256 为 `2d401da2f0f5bfe5d2c6a10b084d149102cdb16d5381493e2b79c9cee1c92cd7`。在同实例独立库恢复，读回迁移校验和及账号、文书、版本、审核、审计计数，先在恢复库应用 V9 并校验，再在目标库应用 V9，Flyway 两处均校验 9 项成功。沿用原数据库运行账号，将库级 DML 收窄到 18 个业务表，并按 V9 单独授权删除过程。回退演练使用新 JAR 和原空白 D09/D10 选择，HTTPS 模板列表读回原 D01 法院版 v2。原 D01 批准件第 5 修订的读取和 DOCX 导出均为 200，同次 `WRITE_COMPLETED`（`45b4a928…`）摘要与下载一致，为 `f99befb8949616559ca68d0e41c4421032d68843e321db0cc1bee9560846c149`。恢复两类选用值后，HTTPS 列表 200（`33067f33…`）读回三类确切版本，D09/D10 发布行保留，库内原有 20 个已批准版本的状态、修订和模板 UUID 均与恢复库一致，原审核任务的状态和版本绑定也一致。
- **隔离应用账号。** 应要求为已有 `root` 应用账号补齐现存文书的查看、编辑、生成、审核、导出和管理授权。更新与审计同一事务，首次补 2 项，两个新增草稿再补 12 项。数据库读回 131/131 份隔离文书各有六项有效授权，权限独立于审核状态和业务分权规则。两类 HTTPS 建稿和读回使用获准录入测试账号。
- **AI 与接入。** 服务以受控凭据、`deepseek-flash` 和显式启用配置启动。沿用原部署标识 `d01-court-v2-8446-ai-20261206`，D09、D10 分别使用加 `.D09`、`.D10` 后缀的独立额度记录。两类首轮分别为最多 4 次、¥1，含重试。本轮两类模型调用和数据库预留均为 0。原 D01 额度记录为 4 次。北京时间 18:16，供应商余额接口 200，账户可用，CNY 余额覆盖两类合计 ¥2 上限。供应商历史账单仍由吕核对。吕通过获准网络访问 Mmz 隔离 HTTPS 端口 8446，沿用原测试证书和受保护账号交接。原始回执与备份置于 Mmz 受控目录。 [DeepSeek 余额接口](https://api-docs.deepseek.com/api/get-user-balance/)

### 吕执行分类型验收

| 检查 | D09（吕） | D10（吕） |
|---|---|---|
| 真实 MySQL 与可信发布 | 等马给出隔离 JAR、D09 UUID 回执、账号和回退基线。吕复验真实 MySQL、读回发布审计和回退结果，按 D09-N/M/C/F/R/P/E 留证。 | 等马给出隔离 JAR、D10 UUID 回执、账号和回退基线。吕复验真实 MySQL、读回发布审计和回退结果，按 D10-N/M/C/F/R/P/E 留证。 |
| 签名 MatePad 和 WPS | 三路径各走一次，分别核对买受人/出卖人、十九项及签署区。用短、长件检查 WPS 分页和长段落尾部。 | 三路径各走一次，分别核对出租人/承租人、二十一条、主合同与交割单签署。用短、长件检查 WPS 分页和长段落尾部。 |
| 指定版与审计 | 记录 D09 模板 UUID、文书版本、脱敏请求 ID，核对设备文件与同次 `WRITE_COMPLETED` 的 SHA-256，并检查旧批准版。 | 记录 D10 模板 UUID、文书版本、脱敏请求 ID，核对设备文件与同次 `WRITE_COMPLETED` 的 SHA-256，并检查旧批准版。 |
| D-39 真实模型 | 吕先核对 D09 启用的部署标识、相应 `D01_MODEL_BUDGET` 预留及供应商账单。已用量可核对后才按剩余限额执行，总数含重试最多 4 次且 ≤ ¥1。 | 吕对 D10 单独执行同样的用量核对，独立执行含重试最多 4 次且 ≤ ¥1 的上限。 |

马的隔离发布和 AI 启用回执见上节。签名真机、设备 WPS、实际设备文件摘要、真实 MySQL、发布和回退复验及真实模型实测由吕按类型留证。课程独立评审、评审人独立构建及合并由现有流程指定的人员执行。

## 2026-12-05 D01 法院版 v2 隔离发布与设备阶段证据

- Mmz 在 8446 / V8 隔离环境用获准账号登记并发布法院版 v2，模板 UUID 为 `fc5609c3-8eb5-5549-b66e-f3ab46e2b895`，选用版本及摘要已读回。该轮报告记录备份、恢复及旧批准版本读回，真实模型关闭。 [发布回执](https://github.com/legal-document-generator-team/legal-document-generator/issues/60#issuecomment-7432748675)
- MatePad 普通虚构件已完成建稿、录入、确认、预览、提交与独立账号审核，读回 APPROVED。长文本件仍为草稿。切换 PR #67 候选 JAR 后，本机 HTTPS 的旧批准版回归通过。两件的设备版本导出、审计摘要比对、设备 WPS 及桌面 Word 验证仍待执行。 [设备阶段回执](https://github.com/legal-document-generator-team/legal-document-generator/issues/60#issuecomment-7433489607) · [PR #67](https://github.com/legal-document-generator-team/legal-document-generator/pull/67)

## 2026-12-04 MVP-3 V3 项目联调

- 按 D-36 冻结 D01、D09、D10 项目范围。关联 [V3-AC01～14](../00-project/requirements-traceability.md#v3-项目验收映射)、T09/T11/T12/T14/T15/T16/T30。注册、三条生成路径、草稿栏目的持久化、显式送审、版本历史、指定版导出使用正式入口。
- Maven 离线 verify 在配置受控 D01 候选资产后执行，311 项通过、0 项跳过，服务端 JAR 构建通过，覆盖 D-37 与 D01 v2 修复。鸿蒙 Node 测试 171 项通过，ArkTS 离线构建产出未签名 HAP。三类配置驱动的预览、人工编辑、审批、冻结正文和 DOCX 回读使用虚构数据验证。模拟模型测试单独计入组件验证。
- 本机隔离 MySQL 8.4.13 使用独立数据目录和 Windows 共享内存连接执行 V1～V7，写入一条虚构停用账号，备份到独立库恢复，再把源测试库升级到 V8。新增 `draft_sections_json`、两项 CHECK 约束和源库及恢复库的虚构账号均已回读。V7 备份 SHA-256 为 `daaaee1a703bba3122da046e1324ce198f7763df726441a434997eafbcc495a3`。本轮实库演练通过 SQL 客户端验证迁移内容，Mmz 上的 Flyway 验证及部署单独留证。
- D-37 已登记三类非商业发布的 `projectApprovalReference` 与 `PROJECT_APPROVAL:` 审计形式。发布测试覆盖 D01、D09、D10 放行，D02 仅凭项目批准拒绝、原专业审核路径保留，以及账号或摘要不符拒绝。D09、D10 的正式 Word 版式和各版受控登记仍待完成。当前 HDC 未枚举到设备，真实模型调用 0 次。 [决策记录](../00-project/decisions-pending.md#已确认事项)

## 2026-12-04 D01 法院版式与密文交接

- 受控交付改用私有 Issue 五段密文。v1 已回读重组并核验 SHA-256，交付记录保留。Word 复核发现 v1 前两张表各缺一个未选当事人类型行，正式启用已暂停。 [v1 密文交付](https://github.com/legal-document-generator-team/legal-document-generator/issues/60#issuecomment-7401832856) · [v1 暂停记录](https://github.com/legal-document-generator-team/legal-document-generator/issues/60#issuecomment-7401880220)
- v2 五段已回读，重组为 155,375 字节，SHA-256 为 `eec94f6bc8e69a37c292653d18b07a88699c136d74775042cb2ffed80160b51f`。 [第 1 段](https://github.com/legal-document-generator-team/legal-document-generator/issues/60#issuecomment-7410540045) · [第 2 段](https://github.com/legal-document-generator-team/legal-document-generator/issues/60#issuecomment-7410540837) · [第 3 段](https://github.com/legal-document-generator-team/legal-document-generator/issues/60#issuecomment-7410542230) · [第 4 段](https://github.com/legal-document-generator-team/legal-document-generator/issues/60#issuecomment-7410543046) · [第 5 段](https://github.com/legal-document-generator-team/legal-document-generator/issues/60#issuecomment-7410543949) · [v2 收件与切换清单](https://github.com/legal-document-generator-team/legal-document-generator/issues/60#issuecomment-7410584563)
- v2 模板 UUID 为 `fc5609c3-8eb5-5549-b66e-f3ab46e2b895`，DOCX 资源 SHA-256 为 `015b20831bcbe09bb0ee466ee55076c6fb57470357843960682f1767d0039b39`，Java 规范化配置 SHA-256 为 `047346a6969053c4099603cf74e8bcc746f66c47e78494315e8188735e6ba162`。D01 继续按 D-33 逐版登记。
- Word 逐页比对法院下载原件和虚构普通件，均为 A4、6 页、6 张表。核对栏目、合并单元格、勾选项、签署区及跨页。长文本多当事人样例为 9 页、6 张表。普通件的本机 HTTPS 下载和直接导出 SHA-256 均为 `ae101ca26b9fd0fef04dc2f692b201e06edd0c644ccc5b6359c5b04415501c60`。修复基于 V7，提交 `07461b5bc819090746f1c352f9ffc0a99d069101`，Maven 离线 verify 309 项通过、0 跳过。 [V7 排版 PR #66](https://github.com/legal-document-generator-team/legal-document-generator/pull/66)
- Mmz 最近主机预检显示项目 MySQL 13306 和 8445 均未监听，远程运维入口尚未启用。当前机器复测 8445 和 5986 均不可达。Mmz 收件解密、V7 恢复读回、可信登记、发布审计请求 ID、8445 实际运行提交、回退验证及 MatePad/WPS 验收均待主机侧回执。 [主机预检](https://github.com/legal-document-generator-team/legal-document-generator/issues/60#issuecomment-7401090894) · [受控回执入口](https://github.com/legal-document-generator-team/legal-document-generator/issues/60#issuecomment-7410584563)

## Mmz 共享运维入口验收

2026-12-04，项目决定沿用马维护的 Mmz。仓库交付手动启动、固定受控发布和可按请求 ID 对应实际操作者的会话入口。一次性授权和主机配置见[共享部署说明](../07-environment/deployment-plan.md#mmz-项目共享环境)。

- 前一轮在同一份 Java 改动上执行 `mvn -o -B -ntp -f server/pom.xml package`，构建成功，308 项中 306 项通过、2 项跳过。H2 用虚构的 D01、D02 配置验证同一应用发布账号、批准依据和数据库审计关联。模拟计划任务覆盖首次启动、重复启动、数据库预检失败时保留运行实例，以及重启。
- 本轮在 Windows PowerShell 5.1 验证了脚本解析、JEA 配置文件、五个角色命令和发布调用。用虚构会话确认拒绝错误端点，并核对操作者、登记文件摘要与传给发布命令的请求 ID。现有 JAR 可在应用启动前拒绝未知运维命令。

待 Mmz 主机部署后，依序记录六人操作权限回执、两名成员的独立启动及发布回执、MySQL 和 HTTPS 状态、会话记录与数据库审计对应关系，以及使用虚构数据的 MatePad 登录、录入、审核和 Word 下载。D01 及另一个具备发布条件的类型分开记录。当前会话没有 Mmz 主机管理入口，上述主机与设备项待实测。

## 2026-12-03 MatePad API 24 建稿和保存回执

北京时间 13:46–13:48，吕使用受保护渠道领取的录入测试账号，在 MatePad Pro（HarmonyOS API 24）连接 PR #51 的隔离 HTTPS 服务。部署源提交为 `6bf5e29f96c4c3da5f844dcae4dc01ffa31d7bc2`，环境为 V6 隔离 MySQL。已核对交接 PEM 指纹及 HTTPS 校验。覆盖 T08、T09.1-D01、T10、T12-D01，关联 SPEC/AC01、02、03、08。 [部署回执](https://github.com/legal-document-generator-team/legal-document-generator/pull/51#issuecomment-7368770198)

| 真机步骤 | HTTP 与脱敏请求 ID | 实际结果 |
| --- | --- | --- |
| 录入身份登录和获取模板 | 登录 200，响应无请求 ID；模板 200，`e9d0499e…` | 读取已发布的联调模板，版本 `b7933d26-7354-4f83-bd18-3a5f28e124e6` |
| 新建及首次读回 | POST 201，`0c62342d…`；GET 200，`79f2b5e6…` | 文书 `472487d5-19ba-4a06-94e9-311e330f54ff`，版本 `e2fe9dad-feea-4412-a26e-ff7e7b2902e8`，修订号 0 |
| 旧版首次保存 | 客户端拦截，未发送 HTTP 请求 | 显示 `PATCH requires a compatible HarmonyOS API; draft saving is unavailable`，本地输入完整保留 |
| 修复后打开同一文书并保存 | 保存前 GET 200，`0d19ec48…`；PATCH 200，`982e927f…` | 修订号 0 → 1 |
| 退出文书并重新打开 | GET 200，`3d53f236…` | 同一版本、修订 1，界面文字与提交的虚构事实逐字一致 |

TLS 基线客户端 `d57b3f0f18367b339862f870a2328449dc4f664b`，修复客户端 `5eb977d312f44badaf455e31b568649a63ea4ea8`。两轮设备测试包均使用本地信任配置和同一调试签名。本次报表采集仅在联调包增加路径类型、HTTP 状态、修订号、文书和版本标识及请求 ID 前缀记录。客户端常规构建未带报表采集。三个 HAP 的 SHA-256 如下。

| 调试签名 HAP | SHA-256 |
| --- | --- |
| TLS 基线真机取证包 | `9459635e747c4962ba817f514abf11b86f7f0c9a3c16961c9390b415e604516a` |
| PATCH 修复真机取证包 | `3f58212fabe1c49137570969d65cb845c4be571b2ba80e40fe39d8e28e728157` |
| PATCH 修复常规联调包 | `6ad65907b20b00c428f73a4c74eac706ded3475c689c3be5565bd9bf9f1b9f9d` |

Hvigor `assembleHap` 调试签名构建及 HDC 覆盖安装通过。安装常规联调包后再次打开同一文书，读回一致。Node 客户端回归 156 项通过，包括 PATCH 请求体、冲突和网络失败保留输入、修订推进及证书范围匹配。仍有 ArkTS API 可能抛出异常及既有 `getContext` 弃用提示。

同一虚构草稿已交接审核与同版 DOCX 负责人。T10 继续跟踪授权、人工送审、审核、指定版 DOCX 设备内打开、真实模型和正式模板核验。 [第三棒交接](https://github.com/legal-document-generator-team/legal-document-generator/pull/51#issuecomment-7369144240)

## 2026-12-03 D01 真机回执与主线集成

吕于 00:44–01:15（北京时间）在 MatePad Pro（HarmonyOS API 24）复测。调试签名包基于客户端 `118d557` 加本机 TLS 修复，连接服务端 `40fdb06` 和 V6 隔离库。真机安装、HTTPS 登录、文书列表、授权页当前账号读取及既有管理授权的幂等确认均通过。临时管理账号没有录入角色，模板列表为空。真机新建和保存需使用录入账号复验。此回执对应 T08 / T10 / T11-D01，覆盖 SPEC-01 / AC01 与 SPEC-10 / AC10 的适用步骤。 [吕的真机回执](https://github.com/legal-document-generator-team/legal-document-generator/issues/43#issuecomment-7353312729)

隔离库已依序执行 V5、V6，完整 Flyway 校验通过。候选 HTTPS 已用虚构录入样本验证登录、模板读取、新建、保存和版本读回。本轮用该候选的公用 PEM 复查未认证模板请求，返回预期 401。 [隔离库迁移回执](https://github.com/legal-document-generator-team/legal-document-generator/issues/48#issuecomment-7349740465) · [Mmz 冒烟记录](https://github.com/legal-document-generator-team/legal-document-generator/issues/43#issuecomment-7350168857)

主线集成以 `c535dae` 为基线，纳入 `118d557` 的 D01 完整后端装配、固定迁移和鸿蒙授权修复。复用主线的人工送审契约，按部署配置启用相应 HTTP 装配。生成结果与人工送审均写入同一审核正文存储，并由指定版导出读取。旧章节中的迁移未执行状态保留当时的记录。

主线集成在本机执行离线 `clean verify`，服务端 292 项通过，零失败、错误和跳过。包含两种部署配置下的 HTTPS 人工送审、审核和指定版 DOCX 回归。鸿蒙 Node 纯逻辑 155 项通过。构建 JAR 中的 V5、V6 原始字节分别与已验证脚本 SHA-256 一致。

T10 继续推进。吕的 TLS 修复仍需共享源改动，真机还需使用录入账号完成模板读取和建稿。仓库内的草稿 PATCH 当前要求 Network Kit 26.0.0，API 24 保存仍需兼容实现和真机复验。审核通过到指定版本下载、打开以及真实模型、正式模板专业核验各自留证。 [鸿蒙 HTTP 接口说明](https://developer.huawei.com/consumer/en/doc/harmonyos-references/js-apis-http/)

## 2026-12-03 鸿蒙文书授权与确认

D01 鸿蒙应用在真实服务模式显示当前登录账号的应用 UUID。从文书列表可直接按文书 UUID 管理授权，已有查看权的用户也可从文书详情进入并带入该文书 UUID。使用现有 `PUT /api/v1/admin/documents/{documentId}/grants/{accountId}/{action}` 授予或撤销 `VIEW`、`REVIEW`、`MANAGE_GRANTS`。界面只在服务端确认请求状态后显示成功。文书管理权仍由服务端判定和留存审计。关联 T11-D01、T10、SPEC-01 / AC01、SPEC-10 / AC10 和 D-22。

本机同时修复了重复确认在响应修订号推进后误报校验未通过的问题。已确认的快照可复用，未保存的草稿和更新后的修订需按原规则校验。关联 SPEC-03/04。另修复候选中阻止 ArkTS 编译的任务状态错误抛出写法。

验证使用已安装的本机工具。Node 客户端全套 155 项通过，涵盖授权请求、撤销、拒绝、响应状态不匹配及确认复用。DevEco `assembleHap` 构建出未签名 HAP，已有 API 22 / PATCH 兼容警告。`hdc list targets` 返回空。本次是本机构建和自动化验证，设备运行与 Mmz 的实际文书授权及审计验收待回执。

## 2026-12-02 D01 第一阶段组合候选

第一阶段覆盖 T07-D01、T15-D01、T30-D01 和 SPEC-05/06/07/09。徐的 `32813e1` 独立复跑 284 项通过。马的基础、V6 接线、固定徐版 V6 三次重放分别得到 Git 树 `3e9738968f46e4280322295429ae39c0c06ffd00`、`a89166548051826e59b1b4044f4fd3ca78ffa6d2`、`c0325afd2de4ac3e80ce14c7923c20003a1d0668`。两份后续补丁 SHA-256 均与回执相同，最后一棵树全量 277 项通过。 [徐 PR #45](https://github.com/Cceased/legal-document-generator/pull/45) · [马的补丁](https://github.com/Cceased/legal-document-generator/issues/43#issuecomment-7343347776) · [固定徐版 SQL](https://github.com/Cceased/legal-document-generator/issues/43#issuecomment-7343656446)

组合分支以马的接线为基座，接入陈的 `e1eb259` 校验、客户端 422 处理和虚构六栏样例。版本读取与导出复用一套 `REVIEW_BODY` 存储。生成完成后，从绑定的确认快照核对栏目，正文写入、待审状态推进、冻结正文、生成任务终态与审计同事务。徐 PR #45 的备选 HTTP 装配和冻结存储保留在其独立评审分支，避免正式流重复注册相同路由。 [陈的六栏样例](https://github.com/Cceased/legal-document-generator/blob/e1eb259ae61cd32201842a688defc335b7efb3d5/server/src/test/resources/d01-generation-six-column.json)

| 固定脚本 | 原始字节 SHA-256 | Flyway 校验和 |
|---|---|---:|
| V5 原样取自 `96297ce` | `5cdfe8c591d342072736a75cbf466e613398bcd001b7709bafbe7ca8f2044c5e` | `-1738588165` |
| V6 原样取自徐的 `32813e1` | `c8bb8c11f07ef0b351c6b3cfbc10624c68663fa9c374fb408691185ae6948c89` | `261394056` |

Windows 检出这两份 SQL 时强制 LF，以便工作树和 JAR 保持审批记录中的原始字节。下文预检保留早期马版 V6 校验和作为历史记录，现行执行顺序与校验值以上表为准。 [迁移批准范围](https://github.com/Cceased/legal-document-generator/pull/44)

组合候选执行 `mvn -o -B -ntp -Pcoverage -f server/pom.xml clean verify`，服务端 282 项通过，零失败、错误和跳过。定向用例用 H2 和虚构生成结果验证 `courtName` 返回 422、提交和回滚、审核与 DOCX 一致。客户端文书 API、D01 适配器和生成任务跟踪共 29 项通过。

下一阶段以马的去敏预检为起点。目标库仍为 V4，缺可验证的恢复备份、具备 V5/V6 执行权限的受控账号，以及新建文书首位 `MANAGE_GRANTS` 持有人的落实方式。第一阶段未执行 MySQL 迁移、真实业务 HTTPS 联调或模型调用。 [马的预检回执](https://github.com/Cceased/legal-document-generator/issues/43#issuecomment-7343656446)

## 2026-12-02 隔离库 V5/V6 迁移预检

拟用本机 `127.0.0.1:13306/legal_infra_verify_20261201`，MySQL 8.4.13，数据目录 `G:/mysql/legal-document-8.4.13-data`。本次只读连接使用 TLS 主机身份校验，协商 `TLS_AES_128_GCM_SHA256`。实例强制 TLS，二进制日志开启，`log_bin_trust_function_creators=0`。当前业务账号仅有目标库读写权限。旧版下载 HTTPS 维持独立的 8443。

| Flyway 版本 | 目标库已安装脚本 | 校验和 |
| --- | --- | ---: |
| 1 | `V1__auth_core.sql` | 2023364929 |
| 2 | `V2__document_review_core.sql` | -1502593131 |
| 3 | `V3__audit_events.sql` | -287280851 |
| 4 | `V4__template_publications_and_export_events.sql` | -1608016285 |

四条历史均成功，起始版本为 4。当前查询未见 `AI_TASK`、`D01_MODEL_BUDGET` 或 `REVIEW_BODY`，活动生成指针非空行数为 0。V6 引用的版本归属、模板绑定和审核任务复合唯一索引已回读。共享 V5 取 `96297ce`，正文 DDL 取徐补丁在 `79d26db` 中的 SQL，保留其表与触发器定义并顺延编号。

| 待批准脚本 | 候选 Flyway 校验和 | UTF-8、LF 规范化 SHA-256 |
| --- | ---: | --- |
| `V5__d01_model_tasks.sql` | -1738588165 | `5cdfe8c591d342072736a75cbf466e613398bcd001b7709bafbe7ca8f2044c5e` |
| `V6__review_body.sql` | 1322892252 | `b37d709894795ebd5fd840d0d41b0816fe531c3c27d6ea69663543afca7060ac` |

只读 `flyway:info` 回读 V1–V4 Success，V5 与 V6 Pending。使用 `-Dflyway.ignoreMigrationPatterns=*:pending` 验证已执行历史与候选的对应关系，通过。完整 `flyway:validate` 用于批准迁移后的回执。

### 审批与执行顺序

1. 由吕批准 [V5 任务表](../../server/src/main/resources/db/migration/V5__d01_model_tasks.sql)、[V6 审核正文](../../server/src/main/resources/db/migration/V6__review_body.sql)、目标专库与迁移、虚构样本测试的范围。记录候选引用、脚本摘要和部署账号的适用权限。迁移账号须能在该专库创建及引用表、修改现有表并创建受保护触发器。当前应用账号只有 DML，需要已有权限的迁移管理员；数据库配置和应用账号权限保持原状。
2. 执行前复核实例身份、目标 schema、Flyway 历史和校验和。取得包含触发器及 Flyway 历史的可恢复备份。按批准的停写范围协调写入端，在迁移前再次确认活动生成指针、表和触发器状态，避免并发写入打破外键前置条件。
3. 起始为 V4 时先用 Flyway 从固定候选迁移到 V5，再回读 `AI_TASK`、`D01_MODEL_BUDGET`、活动任务外键和审计变更。随后迁移到 V6，回读正文表、三个外键和两个追加保护触发器。用最终候选执行 Flyway validate，保存迁移结果。如果同一 `V5__d01_model_tasks.sql` 已成功且校验和一致，识别已有记录后直接从 V5 继续到 V6。
4. 若已安装的 V5 文件名或校验和与共享脚本不同，或已有同名表、触发器而无对应成功记录，暂停并交吕与数据库负责人处理。保留该库已安装的 V5 原脚本与原校验和。该库如需新增结构，另行审批后续版本，不重用 V5 编号。

以下命令用于批准后的执行。先以受保护机制配置迁移账号和 TLS 信任。每条命令完成后核对相应对象及 Flyway 结果再继续。

```powershell
mvn -o -B -ntp -Pdatabase-migration -f server/pom.xml '-Dflyway.target=5' flyway:migrate
mvn -o -B -ntp -Pdatabase-migration -f server/pom.xml flyway:info
mvn -o -B -ntp -Pdatabase-migration -f server/pom.xml '-Dflyway.target=6' flyway:migrate
mvn -o -B -ntp -Pdatabase-migration -f server/pom.xml flyway:info flyway:validate
```

MySQL DDL 可能隐式提交。出错时暂停后续迁移和候选启动，保留首条失败语句、SQLState、Flyway 版本和残留对象。先核对表、外键、触发器与 Flyway 历史，再由授权管理员按恢复方案处理。可在另一获准空库恢复并验证备份。禁止自动 clean、repair 或覆盖原有数据。

### 批准后的验收

继续运行时在独立候选复用徐的 `JdbcReviewBodyStore`。生成结果、版本推进、审核任务、冻结正文、任务成功状态与生成审计由一个事务提交。启用 D01 业务流后，指定版本读取和导出读取同源冻结栏目，导出还校验该冻结任务有同版通过决定。原有仅导出模式继续使用历史版本投影。

本地 `D01FrozenGenerationTest` 使用 H2 和直接提供的虚构生成结果，核对待审读取与同版通过后的导出投影逐栏相等。测试还使生成成功审计在事务末尾写入失败，确认版本、任务与正文均回滚。该证据覆盖应用事务与投影。真实 Flyway 迁移、HTTPS 和 DOCX 回执仍须在获准目标环境取得。

本地离线 `mvn -o -B -ntp -Pcoverage -f server/pom.xml clean verify` 通过 277 项，零失败、零错误、零跳过。JaCoCo 覆盖 2,412 / 3,217 行，报告核验和有限秘密扫描通过。生成用例直接接收虚构结果，本轮未调用外部模型。

使用受控的虚构生成结果，在该实例验证成功路径。核对同一任务的结果、待审版本、开放审核任务、冻结正文、模板和生成审计。再使写入事务在冻结后、提交前失败，核对无成功终态、无新增待审任务和冻结正文、无生成成功审计，确认原版本修订与状态未被部分推进。外部模型调用需另获实际授权。

经候选 HTTPS 登录，以指定审核人读取待审任务及该文书的指定版冻结正文，并用当前修订号提交通过决定。用具备 EXPORT 的账号下载同版，预期 HTTP 200、指定版本文件名、DOCX 的栏目顺序、逐栏文本和空项均与审核所见匹配。对下载字节计算 SHA-256，与同一 `X-Request-Id` 下的 `WRITE_COMPLETED` 导出事件和审计逐项比对。回执记录 Flyway 历史、测试结果和去敏请求 ID。本次仅执行只读预检，实际迁移和上述运行证据待批准后获取。

## 2026-12-02 第三棒 马到徐的接线交付

共享基线为 `96297ce939c34e30fd468dd90be22415be1b3410`。本阶段复用该候选的普通表单、会话和文书授权路由，补上 T14 的部署侧登记校验与发布审计连接，以及 T05/T07-D01 的 HTTPS profile。徐可在此候选上实现法院字段、确认快照、同版审核。 [部署与登记配置](../../server/README.md#马到徐的迁移与-https-配置)

| 接入项 | 请求与权限 |
|---|---|
| 会话 | `POST /api/v1/sessions` 登录，`GET /api/v1/me` 获取当前账号 UUID 和角色，`DELETE /api/v1/sessions/current` 撤销当前会话。 |
| 模板与新建 | `GET /api/v1/templates` 读取部署所选发布版。录入账号用 `POST /api/v1/documents` 提交 `templateVersionId`，获得文书 UUID、首版 UUID 与 `revision`。创建人获该文书的 VIEW、EDIT、GENERATE、EXPORT。 |
| 列表和读回 | `GET /api/v1/documents` 返回当前 VIEW 范围内的文书。用 `GET /api/v1/documents/{documentId}/versions/{versionId}` 读确切版本和修订号。 |
| 保存和确认 | `PATCH .../draft` 携带 `expectedRevision` 及至少一个允许的修改字段，与共享候选一致。要素使用 `code/value/sourceKind/pending`。后端按实际绑定的发布版检查字段，确认入口为 `POST .../confirmations`。保存和确认需当前 VIEW 与 EDIT。 |
| 按文书授权 | `PUT /api/v1/admin/documents/{documentId}/grants/{accountId}/{action}` 携带布尔 `active`。实际文书 UUID 来自新建响应，操作者必须当前持有该文书 MANAGE_GRANTS。审核人具备审核角色后，由获权操作者对该文书分别授予 VIEW 与 REVIEW。授权变更和审计同事务。 |

目标获准 MySQL 8.4.13 只读回读为 V1–V4 成功，V5 所涉的活动生成指针当前为零。共享候选待执行 `V5__d01_model_tasks.sql`。当前测试样例模板缺正式发布核验引用。需由吕交付已确认字段、同版批准登记和发布资格，随后用获准账号执行迁移及启用候选服务。

本阶段离线 `mvn -o -B -ntp -DskipTests -f server/pom.xml clean verify` 编译并生成 JAR。Flyway `info` 只读回读 V1–V4 为 Success，V5 d01 model tasks 为 Pending。有限秘密扫描通过。试跑文书、实际发布、模型调用和统一测试留在相应后续阶段。

## 2026-12-02 D01 滚动进度与普通表单

主线基线 740dcc0。本机 HTTPS 和隔离 MySQL 对指定版导出、撤权和审计取得证据。陶在鸿蒙 API 22 模拟器经 HTTPS 下载预置夹具并保存到应用沙箱，设备内打开与普通表单正文核对仍待后续。 [模拟器实测](https://github.com/Cceased/legal-document-generator/pull/37#issuecomment-7318580160)

| 当前事项 | 负责人及剩余交付 |
|---|---|
| 普通表单 | 马、徐从 POST /api/v1/documents 接新建、草稿、确认与实际审核。普通表单以实际保存和审核决定生成同版证据。 |
| 模型任务 | 陈实现真实提取生成、持久任务及原子送审。吕确认账号、额度和费用停止条件。 |
| 正式模板 | 吕组织同版专业签署，陶提供候选与来源，马接可信登记和获批发布资格。 |
| 鸿蒙 | 陶、陈接真实审核、指定版下载、系统保存和 DOCX 打开。王在后续阶段组织独立复核及验收。 |

进度、阻塞和负责人随每段落地更新[任务主表](../05-planning/tasks.md)及相关计划。T10 保持实施中。

### 法院公开模板与后续实施

D01 采用《67类纠纷要素式诉状范本汇总》第 2 项「民间借贷纠纷民事起诉状」。官方原件已归档，表单、生成、审核、导出共用经确认的字段与版本映射。现有六栏目代码作为工作入口和组件基础。法院原件有与借贷案由对应的选项和表格，仍需实现实际字段和出件布局。 [原件与摘要](../00-project/source-inventory.md#d01-法院公开模板)

2026-12-02 曾采用九步串行安排。本段保留当时的实施记录。当前协作及测试时点按 [D01 并行执行](../05-planning/member-assignments/README.md#d01-并行执行)。

### 普通表单本地实施

#### 陈的生成与审核交接

T15-D01 / T30-D01 对应 SPEC-04/05/06/07/09、AC04/05/06/07/09。生成按文书版本绑定的模板 UUID 校验并组装有序的 `section/value` 正文。P-08 六栏样例依次为 `title`、`parties`、`claims`、`facts`、`evidence`、`signature`，省略独立的受诉法院 `courtName`。模板声明独立的 `preservation.court` 时，该栏目保留确认快照中的保全法院原值。

[虚构联调样例](../../server/src/test/resources/d01-generation-six-column.json) 包含确认要素与六栏模型输出。负例在 `output` 额外加入 `"courtName": "虚构受诉法院"`。复跑 `mvn -o -B -ntp -f server/pom.xml -Dtest=D01GenerationHandoffTest test`。

| 场景 | 隔离验证结果 |
|---|---|
| 合法六栏 | `writeGeneratedContent` 后，以写入前的 revision 调用 `openReviewTask(GenerationHandoff)`，同事务提交。版本修订号只增加一次，进入 `PENDING_REVIEW`。调用审核决定服务批准后，指定版 DOCX 的标题、六栏和换行与审核所见一致。 |
| 增加 `courtName` | 本机 HTTP 任务查询返回 `422 RESULT_VALIDATION_FAILED`。版本保持 `CONFIRMED`，revision、确认快照和输入保持原值，无新增审核任务、生成正文或成功审计。 |
| 审核任务插入后审计写入故障 | 正文、版本状态、审核任务和 AI 任务完成结果一并回滚。 |
| 独立的保全法院 | 使用声明该字段的测试模板验证原值进入独立栏目，模型补写或替换时拒绝。 |

本轮使用进程内 H2、模型响应替身及实际 JDBC 审核、指定版本导出投影和 DOCX 渲染。`mvn -o -B -ntp -Pcoverage -f server/pom.xml clean verify` 通过 280 项，含 5 项生成交接回归。鸿蒙 API 定向回归通过 21 项。鸿蒙全量 Node 测试 151 通过、1 失败，重复确认用例在上游 `96297ce` 同样失败。本轮尚未验证实际 MySQL、外部模型、民间借贷结构化模板发布和鸿蒙设备。

从 740dcc0 建立独立工作树。服务端接入文书新建、草稿保存、模板校验确认、已发布模板查询、合格审核人、待办和决定。V5 草案增加模型任务与调用额度记录，经权限、修订和模型结果复查后同事务写入生成正文、待审版本、审核任务和审计。鸿蒙从首页连接真实 HTTPS。在普通表单产生版本，审核人读同版正文作决定，录入人刷新状态后下载指定通过版并调用系统保存与打开。下载成功保留请求 ID。

| 部署阻塞 | 接续责任 |
|---|---|
| V5 尚未在获准隔离库执行，现有 #37 证据覆盖旧基线 | 马安排获准迁移和设备可达 HTTPS。与徐、陈处理部署后首个实际接口失败。 |
| D01 模板缺同版专业签署及可信批准登记 | 吕确认来源、许可、适用范围、专业签署与导出内容。陶提供候选，马按获批流程登记并发布。 |
| 真实模型调用未启用 | 吕确认授权、账户额度和停止条件。陈按获准配置接入。 |
| API 22 只取得预置夹具下载与落盘 | 陶落实支持项目 PATCH 实现、证书信任和 DOCX 打开的鸿蒙环境。陈接续审核操作。 |

本工作树的离线 Maven compile 通过。Hvigor assembleHap 完成 ArkTS 编译并产出未签名 debug HAP，日志保留当前 API 22 配置对应的 PATCH 兼容提示。文档静态检查已核对 37 个主任务、涉及的 D01 行、六份成员任务书和引用。在本阶段，V5 迁移、真实模型调用、设备运行、业务测试、独立复核及逐栏比对留待后续。T10 保持实施中。[部署配置](../../server/README.md#d01-业务接线)

## 2026-12-02 吕批准 D01 隔离库迁移

吕于 2026-12-02 在「解除专库迁移审批阻塞」会话中确认本人身份，指定两份共享脚本及唯一目标专库，并要求解决当前阻塞。此处记录 T07-D01 / T30-D01 / T06-D01 的执行授权。

| 项目 | 批准范围与核对结果 |
|---|---|
| 目标 | 仅限持有该实例的机器本机 `127.0.0.1:13306/legal_infra_verify_20261201`。使用专库受限迁移账号及 TLS 主机身份校验。 |
| V5 | 先执行共享候选的 [V5__d01_model_tasks.sql](https://github.com/Cceased/legal-document-generator/blob/96297ce939c34e30fd468dd90be22415be1b3410/server/src/main/resources/db/migration/V5__d01_model_tasks.sql)。Git 原始字节 SHA-256 为 `5cdfe8c591d342072736a75cbf466e613398bcd001b7709bafbe7ca8f2044c5e`。 |
| V6 | 再执行共享组合中的 `V6__review_body.sql`。执行前须用徐可交付的共享文件引用核对原件和摘要。 |
| 执行 | 先核对目标实例、备份、Flyway 历史和前置状态，只允许缺失的 V5、V6 依序执行。完成后用 `flyway:validate` 和只读回读确认历史及结构。遇到校验和冲突、历史失败或部分建表即停止，保留现场给迁移负责人处理。 |
| 排除 | 其他库或 3306、账号和权限变更、全局配置、`clean`、`repair`、覆盖或清理旧数据、发布模板和外部模型调用均不在本次迁移授权内。 |

**执行状态 `BLOCKED`。** 本次本机检查未发现 13306 监听，未取得受控 DDL 凭据注入或 V6 的共享原件。主线的历史 DPAPI 凭据记录对应 DML 测试账号。马在已有交接中回报目标实例曾只读核实 V1–V4 成功、V5 待执行。本次无 V5/V6 执行或代跑回执。马在持有目标实例及受控迁移凭据的机器运行，徐在 [D01 第三棒交接](https://github.com/Cceased/legal-document-generator/issues/43)关联 V6 的不可变引用。执行后回填实际脚本摘要、Flyway 前后状态、校验结果和执行时间。凭据仅经持有人控制的本机进程配置注入。 [迁移入口](../../server/src/main/resources/db/migration/README.md)

### 迁移前联调证据与验收

| 交付 | 已取得的证据与剩余输入 |
|---|---|
| 徐的生成送审与 V6 | 徐回报本地提交 `32813e1`、全量 284 项通过。远端未查到 `feature/d01-generation-review`。待共享完整提交或可校验补丁，并标明 `V6__review_body.sql` 的不可变引用和 SHA-256。 |
| 马的接线与隔离库 | [Issue #43 接线基座](https://github.com/Cceased/legal-document-generator/issues/43)已从 `96297ce` 原样重放，Git 树为 `3e9738968f46e4280322295429ae39c0c06ffd00`。马回报基于 `4b191e4` 的后续 V6 候选离线 277 项通过，完整补丁仍须提供团队可读引用。目标库此前回读到 V4；执行人需用受控迁移账号重验历史、备份与 V5/V6 待执行状态。 |
| 陈的六栏生成样例 | [固定样例](https://github.com/Cceased/legal-document-generator/blob/e1eb259ae61cd32201842a688defc335b7efb3d5/server/src/test/resources/d01-generation-six-column.json)沿用 P-08，省略独立受诉法院 `courtName`。在该提交离线复跑 `D01GenerationHandoffTest`，5 项通过；证据来自本地测试库与虚构模型结果。 |

V5/V6 迁移与 `flyway:validate` 通过后，在上述隔离库和实际 HTTPS 服务用虚构样例按以下三项留证。迁移及真实链路当前仍待执行。

1. 越界 `courtName` 返回 422，版本保持 `CONFIRMED`，修订号、确认快照及正文保持原值，审核任务、冻结正文和生成成功审计均无新增。
2. 合法生成使版本进入 `PENDING_REVIEW`，revision 加一，生成终态、审核任务、`REVIEW_BODY` 与生成审计同事务提交。在事务末尾注入失败后回读，确认版本和任务未留下部分写入。
3. 审核通过后，用同一文书、版本、审核任务和模板 UUID 核对审核读取与指定版 DOCX 正文，逐栏比对标题、顺序、内容和换行。留存去敏请求 ID、文件摘要和比对结果。

## 2026-12-02 马侧正式接线与本机 HTTPS 验证

基线 `c64a9af66da8668daaaa7a435617b0c848eaf695`。在独立工作树复用马侧 `451483b` 的唯一 Backend 接线、徐侧精确版本投影及相应组件测试。实际应用启动正式认证过滤器、会话、授权、模板和事件 JDBC 组件，数据库连接校验 TLS 主机身份。`D01HttpsMySqlIT` 在已授权的 `127.0.0.1:13306/legal_infra_verify_20261201` 使用随机生成的虚构账号和两版文书夹具，Spring 只监听本机动态端口。

| 验证 | 实际结果 |
|---|---|
| 登录并按指定版下载（H02） | v1、v2 分别为 200。正文与各自版本匹配。MIME、文件名、长度和 `Cache-Control: no-store` 均通过。 |
| 请求追踪与持久化（H05 / P03） | 每个成功响应的请求 ID 对应指定版本、操作者及唯一导出事件。数据库的 `REQUESTED`、`FILE_READY` 和 `WRITE_COMPLETED` 与实际写出一致。按响应字节重新计算的 SHA-256 与事件及审计匹配。 |
| Spring 重启读回 | 关闭第一个应用上下文并启动新 HTTPS 服务。已有会话继续下载 v1，产生新的请求 ID，首轮审计仍可查询。 |
| 拒绝和撤权（H01、H03 的适用路径） | 缺会话 401、未知版本 404、保留查看权时撤销导出权 403、注销 204 后导出 401。拒绝返回去敏 JSON。 |
| 写出前复查（H04） | 测试装饰器等待正式 JDBC 记录器提交 `FILE_READY`，再用独立的 MySQL 连接撤权。返回 403 和 JSON，零 DOCX 字节。事件及审计记录 `WRITE_FAILED / WRITE_DENIED`，保留文件摘要，写出时间为空。 |

首次验证发现响应体可在 `WRITE_COMPLETED` 提交前到达客户端。契约规定终态在写出后记录，因此用例等待最多五秒验证持久化终态，随后比对事件和审计。离线构建通过 275 项普通测试。干净编译后在隔离 MySQL 共通过 14 项，其中 `D01HttpsMySqlIT` 1 项、`PublicationAndExportIT` 7 项、`TemplateExportSchemaIT` 6 项，零失败、零错误、零跳过。

```powershell
mvn -o -B -ntp -Pmysql-integration '-Dit.test=D01HttpsMySqlIT,PublicationAndExportIT,TemplateExportSchemaIT' -f server/pom.xml clean test-compile failsafe:integration-test failsafe:verify
```

复跑需配置获准 `LEGAL_MYSQL_TEST_*`、与其匹配的 `LEGAL_DB_*` 及受信 CA。

T07-D01 整体仍在进行。跨设备 HTTPS、鸿蒙保存和打开、真实模型生成链路、模板专业核验及非作者评审仍需独立证据。已验证的重启范围为 Spring 服务，MySQL 实例持续运行。

## 2026-12-01 马：隔离 MySQL 持久化补验

核对范围为总任务表 T01–T37、子任务表、马个人任务书、当前代码与既有交付。本轮成功 `git fetch origin`，以 `main@c64a9af66da8668daaaa7a435617b0c848eaf695` 新建 `feature/ma-t07-persistence-on-main`，工作树为 `H:/github/ma-t07-persistence-verification`。原 `feature/ma-t14-t16-infrastructure@06ed1cf` 的未合并接线及 LAN 记录保留，未覆盖。核查时 GitHub 无开放 Issue 或 PR；这不表示 T01–T37 已完成，仓库任务表仍是任务来源。

本轮在用户明确授权后，仅轮换 `legal_infra_test@localhost` 的随机密码并更新本机 DPAPI 凭据。最初 4 项 IT 因旧凭据登录失败；轮换后通过。未修改其他账号、表结构、旧库、3306 或 GLOBAL 配置。

| 验证范围 | 本轮实测结果 |
|---|---|
| 普通服务端单元 / 组件测试 | Surefire 259 项，零失败、零错误、零跳过；其中包含 H2、Mock 和本机 HTTPS 组件测试，不能计为真实 MySQL 端到端。 |
| 模板 / 导出 JDBC | `PublicationAndExportIT` 7 项，真实 MySQL 全通过；包含原有 4 项及本轮新增 3 项。 |
| V4 结构与保护 | `TemplateExportSchemaIT` 6 项，真实 MySQL 全通过。 |
| 本轮真实 MySQL 合计 | 13 项，零失败、零错误、零跳过；不是在旧 22 项证据之外新增 13 项。 |

新增测试证明：两个真实记录器并发使用同一 expected 快照，仅一个状态推进及对应审计提交；MySQL 拒绝超出 TIMESTAMP 范围的审计时间时，事件创建 / 状态推进和审计一起回滚；写入 JVM 正常退出后，另一独立 JVM 能按 UUID、自然键和历史列表精确读取同一模板的旧版与新版，拒绝重复创建导出事件，并以原 FILE_READY 快照继续完成导出，保留三阶段审计。子进程只通过环境继承数据库凭据，不在参数或输出中记录凭据。

测试使用 MySQL 8.4.13、`127.0.0.1:13306/legal_infra_verify_20261201`、`sslMode=VERIFY_IDENTITY`，由现有测试账号运行，仅追加虚构夹具及执行受测事务。配置 `LEGAL_MYSQL_TEST_URL`、`LEGAL_MYSQL_TEST_USER`、`LEGAL_MYSQL_TEST_PASSWORD` 后执行：

```powershell
mvn -o -B -ntp '-Pcoverage,mysql-integration' '-Dit.test=PublicationAndExportIT,TemplateExportSchemaIT' -f server/pom.xml clean verify
# 跨 JVM 历史断言补充到两版后，重新编译并重跑这两个真实 MySQL 测试类：
mvn -o -B -ntp '-Pcoverage,mysql-integration' '-Dit.test=PublicationAndExportIT,TemplateExportSchemaIT' -f server/pom.xml test-compile failsafe:integration-test failsafe:verify
# 随后移除数据库环境变量，单独复核普通离线构建：
mvn -o -B -ntp -Pcoverage -f server/pom.xml verify
python scripts/check-java-reports.py
python scripts/scan-secrets.py
git diff --check
```

本机另传入受信 CA 的 Java truststore 路径、类型及完整性密码；数据库密码仅从本机受保护凭据进入进程环境。报告文件为 `server/target/surefire-reports`、`server/target/failsafe-reports`。联合运行的现行 JaCoCo `append=false` 会使 IT 执行数据覆盖单测数据，故不将联合报告的覆盖率声称为全服务端覆盖率。另在未设置数据库环境变量的进程中执行普通离线 `verify`，259 项再次通过；该次单测独立覆盖数据为 1959 / 2148 行，代表本次普通测试范围。

边界：这里验证的是 **JDBC 使用方跨 JVM 的持久性与恢复**，没有重启共享 MySQL 实例，也没有验证完整 Spring 服务重启、正式 HTTPS 成功下载、鸿蒙设备或法律专业核验。本节之后的正式接线及本机 HTTPS 实测见本报告上方 2026-12-02 记录。

## 2026-12-01 五人共用样例与验收

本节用于陶、徐、马、陈、王复用同一套 D01 样例。开工基线为 `36686d28de8af2d6225f0a0f1da1152789a4fd74`。交付基线已快进至 `4cd896d47e92cd447d4a1417a7b9db1832967f92`。吕在独立分支 `feature/lu-d01-acceptance` 上整理。相关任务为 T03-D01、T14、T16-D01、T07-D01，技术验收关联 SPEC-09 / AC09、S09/S10。

| 合并记录 | 可复用的实现与当前边界 |
|---|---|
| [PR #31](https://github.com/Cceased/legal-document-generator/pull/31) · `531cf21` | Layout、精确模板与正文绑定、导出协调器、HTTP 控制器和事件端口已合入。 |
| [PR #32](https://github.com/Cceased/legal-document-generator/pull/32) · `3d821be` | 发布拒绝装配和历史版导出组件验证已合入。 |
| [PR #33](https://github.com/Cceased/legal-document-generator/pull/33) · `36686d2` | 马的 V4 迁移、JDBC 发布存储和导出事件记录器已合入。过滤器支持配置后的 HTTPS 下载入口。`D01ExportVersions` 正式实现及唯一完整 `Backend` 注册待交付。V4 目标实例执行证据、正式装配和端到端结果待补。 |
| [PR #34](https://github.com/Cceased/legal-document-generator/pull/34) · `4cd896d` | 陶的六栏目 Layout 与鸿蒙流程模拟用例已合入。下载用例使用文件头字节及保存／打开替身。 |

徐的 [读取适配器阶段提交](https://github.com/Cceased/legal-document-generator/commit/1b5fc6b42baac12fa3fd8951a06b8f9b5f356f3b) 已含 JDBC 精确查询、同版决定读取和测试。其分支从 PR #30 分出，另带一份旧端口。接入时复用主线的 `D01ExportVersions` 和 DTO 校验，保留读取适配器与所属模块差异。正式后端需要将徐的模板查询接到马的发布存储，并传入同一事务连接和所选模板 UUID。

### 样例与判断方式

[共用样例配置](../../server/src/test/resources/lu-template-example.json) 和 [HTTPS 复跑用例](../../server/src/test/java/com/cceased/legaldocuments/export/D01ExportHttpTest.java) 始终使用虚构数据。文书 v1、v2 各有独立 `versionId` 和同版审核决定，分别绑定同一测试模板 `fictional-d01` 的模板版本 1、7。模板 UUID 与文书 UUID 各自生成。模板号有意区别于文书 v2 的版本号，用于校验文件名来自文书版本。以下六个栏目键及次序供组件和正式联调共用。文件标题分别为「虚构样本｜民事起诉状 v1」及「虚构样本｜民事起诉状 v2 <修订>」。栏目使用陶的候选 Layout 顺序与标题，文书标题、v2 的修订标记及签署内容用于区分测试版本。

| 栏目键 | DOCX 栏目 | 文书 v1 | 文书 v2 |
|---|---|---|---|
| `title` | 民事起诉状 | D01 共用样例 v1 | D01 共用样例 v2 |
| `parties` | 当事人信息 | `原告样本甲；被告样本乙` | `原告样本甲；被告样本乙` |
| `claims` | 诉讼请求 | 样例金额 100 元 | 样例金额 200 元 |
| `facts` | 事实与理由，v2 加「（修订）」 | 样例事项 A | 样例事项 B & <仅 v2> |
| `evidence` | 证据 | 虚构凭据 A | 保留栏目和空段 |
| `signature` | 具状人及日期 | 虚构签署甲｜2026-12-01 | 虚构签署乙｜2026-12-02 |

调用 `POST /api/v1/documents/{documentId}/versions/{versionId}/exports`，使用 HTTPS、当前 Bearer 会话及空请求体。遵循 [API 判定顺序](../03-architecture/api-contract.md#d01-导出判定顺序) 和 [冻结契约 H01–H05、P01–P04](../05-planning/integration-contracts/T14-T16-D01-interface-contract.md#9-自动化测试与独立验收门禁)。

| 场景 | 通过判据 |
|---|---|
| v1、v2 分别有同版通过决定且当前有 `EXPORT` | 依次下载 v1、v2，再重取 v1。各返回 200、DOCX MIME、`D01-v1.docx` 或 `D01-v2.docx`、准确长度及 `no-store`。标题、完整段落及落款逐项匹配。`X-Request-Id` 对应 `WRITE_COMPLETED` 事件，操作者、指定版本和 DOCX SHA-256 一致。 |
| 错文书／不存在的版本 | 同形去敏 404 `NOT_FOUND`。 |
| v2 未通过或状态为已通过但决定指向 v1 | 仅 `EXPORT` 时 404 `NOT_FOUND`，同时具备 `VIEW` 时 409 `ILLEGAL_STATE`。首次判权拒绝时正文读取次数为零。 |
| 正文、模板 UUID 或栏目对应错误 | 此前判权通过也应返回去敏 500 `INTERNAL_ERROR`，事件为 `GENERATION_FAILED / INPUT_UNAVAILABLE`。 |
| 撤权或会话失效 | 撤销唯一 `EXPORT` 后重取返回 404 `NOT_FOUND`，保留 `VIEW` 时为 403 `ACTION_FORBIDDEN`。在 `FILE_READY` 与写出复判之间撤销唯一导出权也返回 404，并留 `WRITE_FAILED / WRITE_DENIED`。失效会话为 401 `UNAUTHENTICATED`。 |
| 所有拒绝 | 去敏 JSON，无附件响应头、DOCX 字节或样例正文。 |

### D01 专业核验与马的审批登记交接

- 陶的仓库候选为 [D01-civil-complaint-v1.json](../../server/src/main/resources/templates/D01-civil-complaint-v1.json)，类型 `D01`，模板 `d01-civil-complaint`，版本 `1`，来源为项目 SRS 表 3 候选要素。PR #34 已补齐六栏目 Layout。可冻结引用 `4cd896d47e92cd447d4a1417a7b9db1832967f92:server/src/main/resources/templates/D01-civil-complaint-v1.json`。标准配置摘要为 `3456275463d04bb6e467c31698892cad97d99a4ca4d2d3d7cd147c0e69075aea`。候选 UUID、原始来源及许可证据、同版署名和可信登记待落实。官方起诉状按案由提供示范文本，供核验人选择对照范围。 [最高人民法院发布说明](https://www.court.gov.cn/zixun/xiangqing/470651.html)
- **吕组织、陶提供**：定位原始文本的发布机构、案由、日期或版本、原件位置及使用许可依据。按候选 UUID、配置不可变引用及发布摘要送同一版核验，附六栏目、字段映射、展示顺序、落款位置及具体适用和排除范围。
- **专业核验人待落实**。核验回执应逐项记录来源有效性、项目内复制／改编／分发许可及限制、适用和排除范围、各字段与栏目、落款及签署位置。记录逐项结论、异议及建议修改、署名与可核查的专业角色、核验时间、原意见位置、精确候选 UUID 和配置摘要。配置变动后重新绑定。当前没有可归档的署名原件或通过结论。
- **马接收**：可信登记记录 `templateVersionId`、`documentType`、`templateId`、`versionNo`、`configurationDigest`、`configurationReference`、`approvedBy`、`approvedAt`、`professionalReviewReference`。使用 `JdbcTemplatePublicationService.configurationDigest` 对完整配置计算摘要。`ApprovalPolicy` 按当前认证人与确切类型及模板 ID 判断独立发布资格，并在同一事务读取不可变或已锁定的登记。发布版本、登记引用／摘要与审计须原子持久化。缺登记或错配为 `ILLEGAL_STATE`，超出发布资格为 `ACTION_FORBIDDEN`。正式发布保持关闭，直至资格映射获批、可信登记就绪且取得同版署名结论。

### 五人接续与正式验收

| 成员 | 可以接续的工作与待交结果 |
|---|---|
| 陶 | 基于 PR #34 的完整 Layout，补交原始来源、版本、许可依据及供核验的候选 UUID。正式链路就绪后留鸿蒙 HTTPS、系统保存与实际打开证据。 |
| 徐 | 将现有 JDBC 适配器对齐主线端口 `D01ExportVersions.readTarget` 和 `readApprovedContent`。前者在调用方事务与锁范围内按文书和指定版本读取无正文元数据、同版决定及模板 UUID。后者在同一事务、初检授权后提供实际留存的被审正文和同一模板 UUID。缺正文／错绑定按 `BODY_NOT_FOUND`／`VERSION_MISMATCH` 拒绝。 |
| 马 | 基于 PR #33 接唯一完整后端，复用正式过滤器、当前会话与文书权限。按权限和环境授权提供 Flyway 实测、HTTPS、写出复判新事务和事件 CAS／追加审计同事务的证据，并接收上列发布登记。 |
| 陈 | 与徐用六键核对结构元素与栏目映射，补齐生成任务、待审快照、被审文书版本与模板 UUID 的持久绑定证据。已审空栏目保持空值字符串。 |
| 王 | 复跑本节矩阵。正式环境具备后记录基线、`requestId`、`eventId`、文件摘要和实际结果。用 Word/WPS 打开两份正式链路下载文件，逐项核对中文栏目、版本、落款及是否需要修复。 |

正式链路留证仍需徐的正式读取适配器及马的装配、获准隔离 MySQL 和实际 HTTPS 条件。Word/WPS 与鸿蒙真机打开记录待执行。模型调用和正式验收未执行。已取得的下列文件来自本机组件 HTTPS 下载。

### 可复跑与已取得的证据

```powershell
mvn -o -B -ntp -Pcoverage '-Dlegal.test.exportSamples=true' -f server/pom.xml clean verify
python scripts/check-java-reports.py
node --disable-warning=ExperimentalWarning --test client-harmony/tests/d01-end-to-end.test.mjs client-harmony/tests/export-download.test.mjs
```

- 基线定向命令 `mvn -o -B -ntp '-Dtest=D01ExportHttpTest,JdbcTemplatePublicationServiceTest,JdbcTemplatePublicationStoreTest,JdbcExportEventRecorderTest' -f server/pom.xml test`，20 项通过。
- 本轮离线构建通过 259 项，零失败、零错误、零跳过。报告校验通过，共覆盖 1,959 / 2,148 行。HTTPS 使用 Spring/Tomcat、实际会话和动作授权逻辑、内存 H2、固定版本和模板读取及事件替身。通过 OOXML 全段落比较验证各自版本、六个中文栏目和落款。响应字节 SHA-256 与同请求写出事件一致。
- 鸿蒙侧 Node 24.11.0 模拟流程与下载校验共 16 项通过，零失败、零跳过。PR #34 的保存和打开走客户端替身。
- 文件位于 `server/target/export-evidence/`，`D01-v1.docx` 为 1,195 字节，SHA-256 `95a79a7fb9118a02a79806462061167cdc29e1dc3daa0f835fe1870f51b55d62`。`D01-v2.docx` 为 1,229 字节，SHA-256 `2c155748307893a34789e9a1c0998ba8306e8d533a2141fd1dea2a96acb1bef6`。重复生成使用本次输出的实际摘要关联事件。

### D09、D10、D11 的独立配置与来源核对

已落在 [单独的测试资源目录](../../server/src/test/resources/lu-candidates)，各类型使用独立配置标识和栏目，配置仅供工程验证，必填条件待评审。复跑 `LuContractCandidateConfigurationsTest` 核对加载、栏目集合与顺序、类型和版本隔离。归属 T31-D09、T24-D10、T24-D11。

| 类型 | 已查到的官方来源与待核事项 |
|---|---|
| D09 买卖合同 | 北京市市场监管局发布《京津冀地区工业品买卖合同（2023）》及附件入口。吕提请核验其地域和标的边界、与本项目买卖合同范围的匹配程度、许可、完整条款与落款。 [发布页](https://scjgj.beijing.gov.cn/bsfw/bmfw/sfwbbm/jjjht/202310/t20231024_3285981.html) |
| D10 租赁合同 | 总局 GF—2025—2614 使用说明主要面向城镇房屋居住租赁。吕提请核验该范围、地方差异、许可及房屋权属、交付、租押金、签署等栏目。 [总局示范文本](https://htsfwb.samr.gov.cn/View?id=2340996b-882d-47a4-b74d-c30784628737) |
| D11 劳动合同 | 平顶山市人社局转载人社部 2019 年《劳动合同（通用）》及独立的劳务派遣文本。吕与陈核对通用场景、特殊用工边界、许可、必要栏目与签署，王接 D11 测试。 [发布及附件](https://rsj.pds.gov.cn/contents/66103/753807.html) |

## PR #32 合并前的复核与交接

### 实际基线与状态

2026-12-01 从 `origin/main@531cf21ead79f03e641214baa63838ff93b94951` 建立 `feature/lu-t14-publication-integration`。PR #31 已合并，原始共享实现为 `41542412d4eba8c71fae5568963310b478777ff5`。相对第一父提交共 23 个文件，冻结契约已由 PR #29 合入。GitHub 上 PR #31 无已提交 Review 或评论，原共享提交的 Actions 为 skipped，合并提交未查到 PR Actions 运行。本轮是在新 worktree 对合并提交单独重建，由 Codex 执行，非作者人工独立评审仍待取得。 [PR #31](https://github.com/Cceased/legal-document-generator/pull/31) · [上一轮 Actions](https://github.com/Cceased/legal-document-generator/actions/runs/46640959012)

| 状态 | 范围 | 证据与门禁 |
|---|---|---|
| READY | 共享 Java 端口与组件交接 | `TemplatePublicationService`、`TemplatePublicationStore`、`JdbcTemplatePublicationService`、`D01ExportVersions`、`D01ExportController.Backend` 和 `ExportEventRecorder` 已合并，可供正式实现接入。 |
| IN_PROGRESS | T14 / T16-D01 正式集成准备 | 发布拒绝装配和边界组件测试已具备。本轮文档提供 T09.3 管理接口评审稿，正式启用仍按下列门禁。 |
| BLOCKED | T14 正式发布 | 未查到获批的发布资格映射和可信审批登记。D01 配置仍为开发候选，缺完整 Layout 和真实专业核验引用。 |
| BLOCKED | T07-D01 与 T16-D01 正式下载 | 远程主线和开放 PR 未见徐、马负责的正式适配器交付。默认应用继续拒绝导出。待正式适配器、Flyway、HTTPS 入口及唯一 Backend 到齐，并在获准隔离 MySQL 验证。 |
| NOT_RUN | 真实环境与人工验收 | 正式数据库并发、回滚、审计和重启读回、真实 HTTPS、鸿蒙真机保存与打开、非作者人工验收待执行。王的工作暂缓。 |

### 发布权限及审批证据接入

现有 `JdbcSessionService.Principal` 提供经当前数据库会话验证的账户 UUID 和角色，可供未来获批映射使用。文书授权集合及 `RoleMapping` 中的录入／审核角色均不授予模板发布资格。目前无获批映射。需要接入内部历史读取时，可使用 `JdbcTemplatePublicationService.withoutApprovalPolicy(connections, sessions, store, clock)`。有效会话的发布请求返回 `ACTION_FORBIDDEN`，不查询审批或追加发布；无效会话维持 `UNAUTHENTICATED`。具备正式资格映射和可信审批登记后，由部署显式传入 `ApprovalPolicy`。本轮未注册生产策略或开放管理路由。

`ApprovalPolicy.mayPublish` 在 `JdbcSessionService.authenticate(Connection, token)` 后检查确切 `documentType` 与区分大小写的 `templateId` 范围。`findApproval` 通过同一事务按候选 UUID 读取可信登记。服务复核 UUID、类型、模板 ID、版本号及配置摘要。适配器须核验实际批准人、时间、不变配置引用和专业核验引用，并保证登记在事务内不可变或加锁。缺证据或错配返回 `ILLEGAL_STATE`，读取故障返回去敏 `INTERNAL_ERROR`。马的 `append` 要用该事务内的同一登记写发布及对应审计，审计记录仅存可追溯引用和摘要。DTO 对引用的非空校验不能证明来源真实，缺原件时继续拒绝发布。

### T09.3 管理接口评审稿

现行 API §3.4 给出发布方向，历史读取尚无管理 HTTP 契约。T09.3 当前可核查到审核管理原型，模板管理对接仍待马协调。以下为最小方案，待权限与字段评审。

| 接口提案 | 请求、授权和响应 |
|---|---|
| `POST /api/v1/admin/template-versions/{templateVersionId}/publications` | 路径使用 UUID。客户端不提交配置、批准人或审批记录。正式会话认证后按候选元数据验证明确的发布资格，再由服务端取得可信登记和对应的不可变候选配置，调用发布用例进行事务内复核。成功建议 `201`，返回版本 UUID、类型、模板 ID、版本号和发布时间。 |
| `GET /api/v1/admin/templates/{templateId}/versions?documentType=D01` | 正式会话及独立、明确的模板历史读取范围，按区分大小写的模板 ID 和类型精确查询。建议 `200` 返回按版本号升序的发布摘要列表，合法授权范围内无记录返回空列表。 |

沿用现有 HTTPS Bearer 认证和 JSON 信封，服务端生成请求 ID 并在 `X-Request-Id`、信封及去敏审计关联。无效请求 `400 INVALID_REQUEST`，会话无效 `401 UNAUTHENTICATED` 并返回 Bearer 挑战，范围未授权 `403 ACTION_FORBIDDEN`，获权范围内候选不存在 `404 NOT_FOUND`，已发布或审批缺失／错配 `409 ILLEGAL_STATE`，存储故障 `500 INTERNAL_ERROR`。返回摘要不包含凭据、审批原件、堆栈或业务正文。管理历史保持可信内部查询，待马与吕确认外部授权和响应后再接页面。 [API 契约 §3.4](../03-architecture/api-contract.md#34-管理与审计)

### 成员接入清单

| 成员 | 已可核对的成果 | 待提供及核对点 |
|---|---|---|
| 徐 | PR #26 的文书版本、确认快照及审核存储，`JdbcReviewStore.readDecision` 和 `GenerationHandoff` 边界。 | 实现 `JdbcD01ExportVersions` 的 `readTarget`、`readApprovedContent`。提供同文书同版本精确查询、通过决定、实际 `templateVersionId`，以及人工和生成送审各自固定、不可替换的正文来源。 |
| 马 | 正式会话及当前文书授权，PR #27 的 V1–V3 基线和现有类型化审计。 | 交付 `JdbcTemplatePublicationStore`、`JdbcExportEventRecorder`、扩展 Flyway、正式 HTTPS 和唯一 Backend。发布、审批引用、审计同事务；导出阶段 CAS 与追加审计同事务。用获准隔离 MySQL 证明并发、回滚、重启读回和实际 HTTPS。 |
| 陶 | PR #28 的待核验 D01 候选及 PR #30 的下载长度检查、系统保存入口。仓库候选已有 `title`、`parties`、`claims`、`facts`、`evidence`、`signature` 六个 sections。 | 提交六键对应的完整 Layout、不可变候选引用及取得后的真实专业核验证据；正式接线后提供设备经 HTTPS 下载、保存和打开证据。 |
| 陈 | 可核对模拟模型适配以及徐的生成审核交接入口。 | 提供 D01 字段与栏目规则、生成结果同待审版本与任务的持久关联及无损栏目映射，以 `D01ExportVersions.Content.sections` 的精确键集合验收。 |

### 本轮验证证据

| 执行对象 | 命令与结果 |
|---|---|
| 合并提交 `531cf21` | `mvn -o -B -ntp -Pcoverage -f server/pom.xml clean verify` 通过 245 项，零失败、零错误、零跳过。`python scripts/check-java-reports.py` 通过，JaCoCo 覆盖 1,729 / 1,905 行。 |
| 本轮分支 | 相同干净构建与报告校验通过 248 项，零失败、零错误、零跳过，JaCoCo 覆盖 1,733 / 1,910 行。确认历史配置兼容、范围隔离、审批错配与读取故障拒绝、发布冲突及回滚。通过精确段落比较验证历史模板、栏目顺序、中文及 XML 特殊字符和已审空栏目，验证缺版、缺栏、多栏及错 UUID 拒发。 |
| 授权、审计与客户端 | 组件环境复核读取正文前与写出前判权、审计故障零 DOCX 字节及写后终态。测试使用 H2、虚构正文和事件端口替身。`node --disable-warning=ExperimentalWarning --test client-harmony/tests/export-download.test.mjs` 通过 14 项，覆盖下载长度与保存流程。 |

两次 Java 构建均为 Windows、Java 21.0.10、Maven 3.9.9 下的本机离线执行。未启用 MySQL profile，未运行鸿蒙设备验收。仓库秘密扫描、差异检查及构建日志的选定测试异常／审批引用检查通过。

### 未决事项

Q-02 的发布资格映射、审批登记来源及专业核验分别待证。Q-18 的审计保留期限、备份及恢复责任仍待业务决定。D-26 / Q-19 的历史及在途撤权原评审结论待补录。ADR-003 已确定写出前复判、首轮流开始后不主动中断、审计状态不确定时保留最后可证实状态且不自动清理的技术边界。 [待决事项](../00-project/decisions-pending.md)

## 上一轮基线与现状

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

## 2026-12-03 D01 民间借贷法院版候选

- T12-D01、T14–T16-D01、T31-D01，关联 SPEC-02–07／AC02–07 与 SPEC-09／AC09。发布版配置绑定法院 DOCX 资源的 SHA-256。录入、确认、审核与指定版导出沿用版本绑定，审核正文存储保留结构化值、顺序和十进制金额。
- 新增旧版复制草稿及核对资料接口。进程内 H2 覆盖精确旧版、草稿创建、同键并发重试、禁止借用旧审批及撤销源查看权。测试 HTTPS 导出使用虚构结构化夹具，覆盖出件摘要和写出前撤权。 [接口候选](../03-architecture/api-contract.md#d01-法院版接口增量待项目契约评审)
- 在桌面 WPS 打开并逐页核对原件、HTTPS 下载普通件及长文本多人件。三份均保留六个表格和 A4 页面，分别为六页、六页和八页。已核对标题、填写说明、选框、换页和落款。 [来源与候选摘要](../00-project/source-inventory.md#d01-法院公开模板)
- 鸿蒙客户端完成离线 ArkTS 构建并生成未签名调试 HAP。沿用已有 API 24 草稿 PATCH 兼容修复的 Remote Communication Kit 实现，本轮没有安装到真机。V7 仍待获准 MySQL 执行及验证，法院版的许可、同版专业核验、可信发布和 MatePad 闭环仍待完成。 [部署与复测](../../server/README.md#d01-民间借贷法院版)
- 本轮设置本地 `D01_COURT_CANDIDATE` 后执行离线 Maven verify，298 项测试通过。Node 客户端回归 157 项通过。构建与测试均使用虚构数据，本轮未调用外部模型。

## 2026-12-05 D01 法院版 v2 隔离发布与版式复核

本轮关联 T07-D01、T14–T16-D01 和 SPEC-09／AC09。以下为 Mmz 隔离环境回执；法院版 v2 的鸿蒙设备业务闭环与最终验收仍待完成。 [Issue #60](https://github.com/legal-document-generator-team/legal-document-generator/issues/60)

- **受控收件及发布。** 法院版 v2 模板 UUID 为 `fc5609c3-8eb5-5549-b66e-f3ab46e2b895`，Java 规范化配置 SHA-256 为 `047346a6969053c4099603cf74e8bcc746f66c47e78494315e8188735e6ba162`，DOCX 资源 SHA-256 为 `015b20831bcbe09bb0ee466ee55076c6fb57470357843960682f1767d0039b39`。加密交接包重组、解密和两项摘要核对通过；使用已确认的发布账号按 D-33 可信登记并发布，审计请求 ID 前缀 `a4bb8de6`。发布版本、资源摘要与审计已从数据库读回。
- **运行环境及旧版回归。** 先在 8446 运行主线 `ec986697ac2b70d341177b9cce60689c6cddeead` 重建 JAR，SHA-256 为 `8a16b4d9a57db92c04806d5fe14baed61638ebbec6dcec11d2b2b735712f9d03`；连接本机 13307 的 V8 隔离库，新建模板选择 v2，模型关闭。切换后原批准版 `e2fe9dad-feea-4412-a26e-ff7e7b2902e8` 仍为 revision 5，原审核任务可读；导出请求 ID 前缀 `c55a5518`，19 段正文与原冻结内容一致，文件 SHA-256 `a4b96a533ce6fe59e426f412ecb48d360ef0fd9fd22fb0a9fd566c09a8647f9b` 与 `WRITE_COMPLETED` 审计一致。该回归由本机 HTTPS 发起。13:52 为设备验证将 8446 切换到下述修复候选，旧版本机 HTTPS 回归再次通过，详见设备阶段记录。
- **备份与重启核对。** 发布前 V8 逻辑备份 SHA-256 为 `8e871cde53392ccebc5b106c2dbe19e055317b2edbb6a23e71c9e7364b5ae087`。主机重启后，恢复前另逐文件保全停机数据目录并核对 199 项摘要；从副本启动独立实例检查 19 张表，随后恢复 13307 并再次检查 19 张表。v2 发布审计、两份旧批准版本和 18 条审核任务均已读回。旧 JAR、模板选择和停机快照留在受控目录。
- **桌面版式与修复候选。** 法院原件 SHA-256 `66a857c5e45ea47b9027000844440527e18fc00f9c0cccafcbf0d44aeff0e686` 已核对。在桌面 Word 中，原件与普通虚构样件均为 A4、6 页、6 张表；长样件为 9 页、6 张表。主线样件的部分填充值受原模板过大右缩进影响而过窄换行。修复候选 [PR #67](https://github.com/legal-document-generator-team/legal-document-generator/pull/67) 已在虚构样件上复核该问题，并保持上述页数与表格数；带实际 v2 候选资产的离线完整验证 312 项通过、0 跳过。修复提交 `7f5532ec89a1f83eaabd02f0cfcc128c9d40c74b` 的 JAR SHA-256 为 `b8501766a86d4575e480f373711356b1ba993bd2476b3696bcf608b26920bc8f`。在 18446／13308 数据库副本的本机 HTTPS 预演中，v2 可选，原批准版及审核任务可读；旧版导出请求前缀 `00d3f218`，正文和写完成审计摘要一致。13:52 修复候选已切换到 8446 隔离环境用于真机验证，PR 仍待独立评审。
- **设备阶段进度与待完成。** 普通虚构件已在 MatePad 完成建稿、录入、确认、预览、提交和独立账号审核通过；长文本件已建稿。两件尚未进行设备导出、文件摘要和审计比对、WPS 及桌面 Word 核验，当前真机验收未完成。完整阶段记录见[设备测试回执](evidence/2026-12-05-d01-court-v2-matepad-progress.md)。此前 [V3 设备回执](https://github.com/legal-document-generator-team/legal-document-generator/issues/60#issuecomment-7419158788)使用的是另一联调模板，不能作为法院版 v2 的设备验收。
- **共享运维另行待办。** Issue #60 中的 D-35 共享运维入口仍未验收。当前令牌未提升，查询 JEA 配置被拒；目标按需计划任务查询未找到，WinRM 服务处于停止状态，六名成员的独立 Windows 身份及本人连接尚无本轮回执。完成该项需要主机管理员配置已获准的 HTTPS 通道、计划任务和 JEA，并核对实际身份；当前 8446 为本轮隔离测试服务。
