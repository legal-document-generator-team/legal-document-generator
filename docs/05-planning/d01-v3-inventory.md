# D01 V3-1c 现状盘点

盘点基线为 PR #88 合并提交 `da5183c` 及同分支的 V3-1b。关联 SPEC-03 / FR03 / AC03。本页记录已经合入的 v1 行为和供评审的迁移建议。

## 已有派生规则

派生只使用共识候选和通过核验的事实。单个字段的候选存在不同规范值时，`answers` 不给出唯一值。`grounded` 只接纳完整落在原文证据范围内且唯一的语义值。输出前核对目标字段存在、值合法和证据编号非空。下表中的“否”表示现有结果省略 `inferred` 属性。 [候选归并][answers] [证据定位][grounded] [输出校验][emit]

| 规则 | 输入及条件 | 输出字段 | inferred | 迁入规格时保留 |
| --- | --- | --- | --- | --- |
| `PROVISION_ON_LOAN_DATE` | 借款日的已核验原文和借款当天实际支付的已核验原文。若已有 `facts.provision.date` 映射，只有与借款日相同才生成建议。 | `facts.provision.date` | 否 | `DERIVE` 复用相对日期事实和明确锚点。现行借款日原文识别独立于 `facts.contract.signDate` 的填写状态。 [实现][loan] |
| `TERM_START_FROM_LOAN_DATE` | 已核验的借款日及可选的 `facts.term.endDate`。借款日不得晚于已经识别的到期日，且没有同路径映射。 | `facts.term.startDate` | 是 | `DERIVE` 保留推定标记、原文依赖及用户确认。 [实现][loan] |
| `DEADLINE_BEFORE_AS_OF` | `facts.term.endDate` 与 `claims.principal.asOfDate`。没有余额日期映射时，才考虑已识别且彼此一致的 `signatures.*.date`。 | `facts.term.isDue` | 否 | `DERIVE` 保留严格早于的比较和 `asOf`。缺少日期时由缺项逻辑接续。 [实现][maturity] |
| `PAST_DEADLINE_WITH_BALANCE` | 上述到期日及截至日，再加原文明确的“尚欠／未还／剩余本金”。截至日已过到期日且剩余本金大于零时输出“是”，否则输出“否”。 | `facts.overdue.exists` | 否 | `DERIVE` 保留“余额原文须可验证”的前置条件。逾期起算日和天数没有现行规则。 [实现][maturity] |
| `NO_AGREED_RATE_OR_INTEREST_CLAIM` | `facts.interest.hasAgreedRate` 为“无约定利率”且有原文依据，同时核验无利息诉请，利息请求额缺失或为零。 | `facts.repayment.interestPaid` | 否 | `DERIVE` 保留两项独立依据。法院版 v2 缺少利息诉请开关时，从已核验事实寻找明确不主张利息的原文。 [实现][amounts] [旧版利息条件][no-interest] |
| `ADD_PRINCIPAL_AND_INTEREST_CLAIMS` | `claims.principal.amount`；已核验的无利息诉请，或 `claims.interest.requested` 为“是”且存在 `claims.interest.amount`。 | `claims.totalAmount` | 否 | `DERIVE` 沿用本金加利息和两位小数表示，缺少可确定的利息条件就留待补充。 [实现][amounts] |
| `ROLE_MATCHES_PARTY_NAME`（出借人） | `facts.contract.lender` 候选仅能与一条 `parties.{plaintiff,defendant,thirdParty}.*.name` 匹配，且不能与借款人候选同名。 | `facts.contract.lender` | 否 | `DERIVE` 关系校核，保留原文和匹配姓名。 [实现][role] |
| `ROLE_MATCHES_PARTY_NAME`（借款人） | `facts.contract.borrower` 候选仅能与一条同组姓名匹配，且不能与出借人候选同名。 | `facts.contract.borrower` | 否 | `DERIVE` 关系校核，保留原文和匹配姓名。 [实现][role] |

相对日期已映射且值一致时，服务端可同时返回原文候选和派生建议，鸿蒙核对页把同值候选显示为需选中的派生建议。出借人与借款人直接映射仅作为服务端校核输入，响应对这两条路径投影校核通过的派生建议。迁移时应固定这两类优先规则，再验证兼容投影逐字段一致。 [服务端投影][projection] [客户端派生呈现][review-derived]

## 缺项与默认

`DEFAULTS` 是资格名单。字段需适用，已有填写值或派生值时不生成缺项。必填缺失优先为 `REQUIRED_MISSING`。可选默认还要求字段为 `CHOICE`，选项恰为“是／否”，且没有映射。满足这些条件时只建议“否”，由用户确认。下表用已知绑定的 v2、v3 配置对照资格。 [名单][gap-sets] [判定顺序][gap-add]

| 名单路径 | 法院版 v2 缺失 | 法院版 v3 缺失 | 规格对应 |
| --- | --- | --- | --- |
| `claims.accelerationOrTermination.presence` | 必填追问 | 可选默认“否” | `ASK` / `DEFAULT` [判定][gap-add] |
| `claims.securityRights.presence` | 必填追问 | 可选默认“否” | `ASK` / `DEFAULT` [判定][gap-add] |
| `claims.enforcementCosts.presence` | 必填追问 | 可选默认“否” | `ASK` / `DEFAULT` [判定][gap-add] |
| `jurisdiction.hasAgreement` | 必填追问 | 选项为“有／无”，无默认建议 | v2 为 `ASK`，v3 如需追问须由规格明确。 [判定][gap-add] |
| `preservation.hasPriorPreservation` | 必填追问 | 可选默认“否” | `ASK` / `DEFAULT` [判定][gap-add] |
| `facts.securityContract.signed` | 必填追问 | 可选默认“否” | `ASK` / `DEFAULT` [判定][gap-add] |
| `facts.maximumSecurity.isMaximum` | 必填追问 | 可选默认“否” | `ASK` / `DEFAULT` [判定][gap-add] |
| `facts.registration.registered` | 必填追问 | 可选默认“否” | `ASK` / `DEFAULT` [判定][gap-add] |
| `facts.guarantee.signed` | 必填追问 | 可选默认“否” | `ASK` / `DEFAULT` [判定][gap-add] |
| `facts.otherSecurity.exists` | 必填追问 | 可选默认“否” | `ASK` / `DEFAULT` [判定][gap-add] |

| 常量或规则 | 现行行为和规格对应 |
| --- | --- |
| `ASK_WHEN_OPTIONAL` → `claims.litigationCosts` | v2 必填则为 `REQUIRED_MISSING`，v3 选填则为 `NOT_MENTIONED`，两者均映射 `ASK`。 [判定][gap-add] |
| `ASK_WHEN_OPTIONAL` → `mediation.willingness` | v2、v3 均可选，无值时 `NOT_MENTIONED`，映射 `ASK`，保留“暂不确定”选项。 [判定][gap-add] |
| `REQUIRED_GROUPS` → `parties.plaintiff` | 无角色映射时仍核对原告第 0 行的适用字段。缺失且必填映射 `ASK`。 [行适用性][gap-rows] |
| `REQUIRED_GROUPS` → `parties.defendant` | 无角色映射时仍核对被告第 0 行。其他行按已有映射启用。 [行适用性][gap-rows] |
| `REQUIRED_GROUPS` → `signatures` | 无签署映射时仍核对签署第 0 行。签署字段按绑定模板的条件判断。 [行适用性][gap-rows] |
| 缺少计算截至日 | 已有到期日但没有余额日期和签署日期时，补查 `claims.principal.asOfDate`。必填优先，选填使用 `NOT_MENTIONED`。映射 `ASK`。 [时点缺口][gap-asof] [判定][gap-add] |

## 现行响应和迁移兼容

| 数组 | 已有字段 | 鸿蒙消费 |
| --- | --- | --- |
| `result.derivedElements` | `code` 为具体字段路径，`value` 为已规范化的字符串，`origin: "DERIVED"`，`rule` 为规则名，`basedOn` 为原文事实编号。可带 `asOf` 和 `inferred: true`。 [API 契约][contract] [接口类型][client-wire] | 缺失数组取空。仅完整结果进入派生核对。客户端重新核验事实编号对应的 UTF-16 区间和原文，检查模板路径及类型，并呈现依据和截至日。当前没有单独渲染 `inferred`。派生建议需显式勾选，既有手填值优先。 [读任务][client-read] [核对][review-derived] [采用][client-adopt] [截至日呈现][client-asof] |
| `result.gaps` | `path`、`label`、`reason`。原因有 `REQUIRED_MISSING`、`NOT_MENTIONED`、`CONFIRM_DEFAULT`。最后一类才带 `defaultValue: "否"` 和 `origin: "DEFAULT"`。 [API 契约][contract] [接口类型][client-wire] | 缺失数组取空。编辑器仅在完整结果传入；客户端按绑定字段、行条件和手填值过滤，将缺项展示为待补充，将合格默认项展示为未勾选建议。 [读任务][client-read] [完整性检查][client-editor] [缺口核对][client-gaps] |

建议在 v3 用同一条字段账本生成两个兼容投影，并继续投影带原文的 `elements` 和 `courtPrefillElements`。原文提取状态要保留 `sourceFacts` 及其 UTF-16 证据。派生状态须同时保留字段依赖与原文事实编号。账本的字段依赖与旧数组中 `basedOn` 的事实编号含义不同，投影旧数组时应继续给事实编号。待确认默认和追问按上表现有路径、原因、字段类型及候选状态投影。`CONFLICT`、`NOT_APPLICABLE` 需要在后续契约评审明确旧客户端降级的显示方式。 [现行投影][projection] [来源校验][review-derived] [旧缺项原因][gap-add]

| 兼容风险 | 后续验收关注点 |
| --- | --- |
| 历史任务没有账本，较早结果甚至没有两个新增数组。 | 继续支持空数组回退，读取仍校验草稿修订号；未核对的部分结果不能自动采用派生或默认。 [读任务][client-read] [完整性检查][client-editor] |
| 双轨投影同字段出现不同类型、值、证据或自动选中状态。 | 逐字段比较同一个结果源的三个投影。覆盖同值相对日期、同名角色、多个行号、手填值、派生默认均待确认。 [服务端投影][projection] [核对与初始勾选][review-derived] [采用][client-adopt] |
| 存储与传输随行数及证据重复增大。 | `AI_TASK.result_json` 为原生 JSON，沿用每组最多 25 行。评审时测实际 MySQL 包与任务结果大小，避免把三份重复证据当作独立数据源。 [数据库定义][task-json] [容量说明][contract-size] [行上限][max-rows] |
| 删除旧数组会让仍使用旧客户端的历史和新任务失去派生、缺项提示。 | 保留旧数组，完成客户端兼容期验证后再评估下线。契约所有者确认和双轨数据验证仍待完成。 [现有客户端依赖][client-read] [API 契约][contract] |

## v1 组件去向

| 组件 | v3 迁移建议 | 保留与下线条件 |
| --- | --- | --- |
| `D01FactExtraction` | v3 用 FILL 和按需修复替换 v1 的编排。复用 `QuoteLocator`、原文证据区间、当前版本的任务预算与修订保护。 | v1 路径保留作影子对照和回滚。V3-9 门槛通过且保留期结束后，才评估删除 v1 专用编排。 [v1 编排][extract] [任务执行][tasks] |
| `D01CourtExcerpts` | 复用证据范围、模板路径与行号校验、类型规范化。v1 的 MAP 枚举和旧 `excerpts` 解码由 v3 闸门及兼容投影接续。 | 保留通用定位与类型能力。V3-9 后核对是否还有 v1 与旧读取入口，再删除旧映射专用路径。 [映射与证据范围][map] [旧入口与行号][legacy-map] |
| `D01Derivations` | 复用本页列出的现有派生语义，经黄金集逐字段对照后迁入规格执行。 | v1 仍使用现有实现作对照和回滚，最终只清理过渡适配，派生逻辑由规格承接。 [派生入口][loan] [派生投影][projection] |
| `D01CourtGaps` | 复用模板适用性、已存在值、必填优先和待确认默认，由同一账本投影。 | 保留 v1 缺项行为至兼容期结束。V3-9 后评估删除重复的 v1 包装。 [缺项计算][gap-asof] [缺项判定][gap-add] |

## 已发布模板与原型差异

字段清单取自实际模板文件，通过仓库的 `TemplateConfigLoader`、`configurationDigest` 和 `extractionFields` 读取。比对配置和 DOCX 登记摘要后，v2 为 Mmz 已发布版本，v3 为本机隔离测试服务已发布版本。v4 的候选配置字段定义与 v3 一致，本轮只有候选摘要证据。不同环境和历史文书仍应使用任务绑定的模板版本。 [v2 发布回执][v2-receipt] [配置加载][load] [登记摘要][digest] [字段入口][fields] [精简版制作与保留策略][compact]

| 版本及范围 | 发布版本 UUID | 配置 SHA-256 | DOCX SHA-256 | 表单路径 / 可提取 |
| --- | --- | --- | --- | ---: |
| 法院版 v2，Mmz 已发布 | `fc5609c3-8eb5-5549-b66e-f3ab46e2b895` | `047346a6969053c4099603cf74e8bcc746f66c47e78494315e8188735e6ba162` | `015b20831bcbe09bb0ee466ee55076c6fb57470357843960682f1767d0039b39` | 151 / 147 |
| 法院版 v3，本机隔离测试已发布 | `e1d0608a-fddf-5ded-bc4c-8f13541bb479` | `cc7ced89d53dac5cdbbe42a25f48f7d4244b9926f71dd66dc0fa412f5b4afefb` | `015b20831bcbe09bb0ee466ee55076c6fb57470357843960682f1767d0039b39` | 152 / 148 |
| 法院版 v4，签署版式候选 | 待发布证据 | `e97e6ae106fda4af631d6fa0132d6f1dd27c48d500f3b5b7f79e0e8a02363a04` | `559716b06fcd72fb7736bff9682d9eb0e160e466dea223b82cb8fb5e0d42b71e` | 152 / 148 |

v3 的本机发布回执日期为 2026-12-07，回执的配置与资源摘要均与盘点中的 v3 相同。本次复核使用离线配置和现有回执。路径形状的差异如下，完整路径列在文末。 [配置登记读取][register] [v4 候选说明][v4]

| 原型示例 | 绑定模板实际路径与语义 |
| --- | --- |
| `parties.plaintiff.0.{name,domicile,kind}`、`parties.defendant.0.{name,domicile,kind}`、`signatures.0.{signatory,date}` | 模板定义使用 `*`，任务与表单按行使用实际编号，例如 `parties.plaintiff.0.name`。 [字段入口][fields] [行检查][legacy-map] |
| `facts.lender` / `facts.borrower` | `facts.contract.lender` / `facts.contract.borrower`，采用时校核当事人姓名。 [角色实现][role] [采用][client-adopt] |
| `facts.provision.method` | `facts.loan.provisionMethod`，允许“现金／转账／其他”。交付日期和金额分别使用 `facts.provision.date`、`facts.provision.amount`。 [模板生成器][loan-template] |
| `facts.overdue.startDate` / `facts.overdue.days` | 起始日字段是 `facts.overdue.since`，仅当 `facts.overdue.exists` 为“是”时适用。盘点配置没有独立天数字段，且现行派生只产出 `facts.overdue.exists`。 [模板生成器][overdue-template] [现行实现][maturity] |
| `claims.currency` | v2、v3 的标的总额币种为 `claims.totalCurrency`，是必填文本。单独的本金币种及备注为 `claims.principal.currencyNote`，是选填文本。两字段均无枚举选项。 [总额币种][total-currency-template] [本金币种及备注][currency-template] |
| `facts.mediation.willing` | `mediation.willingness`，选项有“是／否／暂不确定”，缺失进入现有追问名单。 [模板生成器][mediation-template] [名单][gap-sets] |
| `facts.interest.hasAgreedRate` | v2、v3 都使用同名选填单选字段，选项为“有约定利率／无约定利率”。它记录双方是否约定利率，独立于诉讼请求中的利息开关。 [利率字段生成][agreed-rate-template] |
| `claims.interest.requested` | 精简版 v3 新增必填单选“是／否”，v4 候选保留。v2 缺少该字段，采用已核验的明确利息诉请事实。v3 将利息金额、计算方式、截至日和至实际给付四个字段限定为请求利息时适用。 [利息开关生成][interest-request-template] [v2 兼容][no-interest] |
| 其余 19 个原型路径 | 在 v2、v3 同名存在。类型和必填条件须读取绑定配置，例如 `claims.litigationCosts` 由 v2 必填改为 v3 可选。 [字段入口][fields] [精简模板脚本][compact-script] |

### 本次订正清单

1. **币种行**补入必填文本 `claims.totalCurrency`，并区分选填文本 `claims.principal.currencyNote`。两者分别对应标的总额币种与本金币种及备注。 [总额币种][total-currency-template] [本金币种及备注][currency-template]
2. **约定利率行**单列 `facts.interest.hasAgreedRate` 的选填单选定义及“有约定利率／无约定利率”标签。 [利率字段生成][agreed-rate-template]
3. **利息诉请行**补明 `claims.interest.requested` 是 v3 新增的必填“是／否”单选，并保留 v2 兼容规则。 [利息开关生成][interest-request-template] [v2 兼容][no-interest]
4. **其余同名路径行**更新为 19 项。原型的 36 项逐一对照 v2、v3 绑定配置，余下对照行的路径与适用版本经复核。 [字段入口][fields] [精简模板脚本][compact-script]

### 完整路径

下列路径为 v2、v3 的并集。未特别标注的路径同时存在于这两版。标记“内部”的路径属于表单结构或引用，`extractionFields` 会排除。v4 候选返回和 v3 相同的字段定义。 [提取字段过滤][fields] [v4 候选说明][v4]

#### parties.plaintiff

- `parties.plaintiff.*.id`（内部）
- `parties.plaintiff.*.kind`
- `parties.plaintiff.*.name`
- `parties.plaintiff.*.domicile`
- `parties.plaintiff.*.phone`
- `parties.plaintiff.*.gender`
- `parties.plaintiff.*.birthDate`
- `parties.plaintiff.*.ethnicity`
- `parties.plaintiff.*.employer`
- `parties.plaintiff.*.position`
- `parties.plaintiff.*.residence`
- `parties.plaintiff.*.idType`
- `parties.plaintiff.*.idNumber`
- `parties.plaintiff.*.idTypeNote`
- `parties.plaintiff.*.registeredAddress`
- `parties.plaintiff.*.legalRepresentative`
- `parties.plaintiff.*.legalRepresentativePosition`
- `parties.plaintiff.*.unifiedSocialCreditCode`
- `parties.plaintiff.*.organizationType`
- `parties.plaintiff.*.ownership`
- `parties.plaintiff.*.stateOwnership`

#### parties.agentPresence

- `parties.agentPresence`

#### parties.agents

- `parties.agents.*.name`
- `parties.agents.*.employer`
- `parties.agents.*.position`
- `parties.agents.*.phone`
- `parties.agents.*.authority`
- `parties.agents.*.principalRefs`（内部）

#### parties.defendant

- `parties.defendant.*.id`（内部）
- `parties.defendant.*.kind`
- `parties.defendant.*.name`
- `parties.defendant.*.domicile`
- `parties.defendant.*.phone`
- `parties.defendant.*.gender`
- `parties.defendant.*.birthDate`
- `parties.defendant.*.ethnicity`
- `parties.defendant.*.employer`
- `parties.defendant.*.position`
- `parties.defendant.*.residence`
- `parties.defendant.*.idType`
- `parties.defendant.*.idNumber`
- `parties.defendant.*.idTypeNote`
- `parties.defendant.*.registeredAddress`
- `parties.defendant.*.legalRepresentative`
- `parties.defendant.*.legalRepresentativePosition`
- `parties.defendant.*.unifiedSocialCreditCode`
- `parties.defendant.*.organizationType`
- `parties.defendant.*.ownership`
- `parties.defendant.*.stateOwnership`

#### parties.thirdParty

- `parties.thirdParty.*.id`（内部）
- `parties.thirdParty.*.kind`
- `parties.thirdParty.*.name`
- `parties.thirdParty.*.domicile`
- `parties.thirdParty.*.phone`
- `parties.thirdParty.*.gender`
- `parties.thirdParty.*.birthDate`
- `parties.thirdParty.*.ethnicity`
- `parties.thirdParty.*.employer`
- `parties.thirdParty.*.position`
- `parties.thirdParty.*.residence`
- `parties.thirdParty.*.idType`
- `parties.thirdParty.*.idNumber`
- `parties.thirdParty.*.idTypeNote`
- `parties.thirdParty.*.registeredAddress`
- `parties.thirdParty.*.legalRepresentative`
- `parties.thirdParty.*.legalRepresentativePosition`
- `parties.thirdParty.*.unifiedSocialCreditCode`
- `parties.thirdParty.*.organizationType`
- `parties.thirdParty.*.ownership`
- `parties.thirdParty.*.stateOwnership`

#### claims

- `claims.principal.asOfDate`
- `claims.principal.amount`
- `claims.principal.currencyNote`
- `claims.interest.requested`（v3）
- `claims.interest.asOfDate`
- `claims.interest.amount`
- `claims.interest.calculation`
- `claims.interest.toActualPayment`
- `claims.accelerationOrTermination.presence`
- `claims.accelerationOrTermination.types`
- `claims.securityRights.presence`
- `claims.securityRights.content`
- `claims.enforcementCosts.presence`
- `claims.enforcementCosts.detail`
- `claims.litigationCosts`
- `claims.otherRequests`
- `claims.totalAmount`
- `claims.totalCurrency`
- `claims.totalCalculation`

#### jurisdiction

- `jurisdiction.hasAgreement`
- `jurisdiction.contractClause`

#### preservation

- `preservation.hasPriorPreservation`
- `preservation.court`
- `preservation.time`
- `preservation.caseNo`

#### facts

- `facts.contract.name`
- `facts.contract.number`
- `facts.contract.signDate`
- `facts.contract.place`
- `facts.contract.lender`
- `facts.contract.borrower`
- `facts.loan.agreedAmount`
- `facts.loan.actualAmount`
- `facts.loan.provisionMethod`
- `facts.loan.otherMethod`
- `facts.term.isDue`
- `facts.term.startDate`
- `facts.term.endDate`
- `facts.interest.hasAgreedRate`
- `facts.interest.rate`
- `facts.interest.rateUnit`
- `facts.interest.contractClauseNo`
- `facts.provision.date`
- `facts.provision.amount`
- `facts.repayment.method`
- `facts.repayment.otherMethod`
- `facts.repayment.principalPaid`
- `facts.repayment.interestPaid`
- `facts.repayment.interestPaidThrough`
- `facts.overdue.exists`
- `facts.overdue.since`
- `facts.securityContract.signed`
- `facts.securityContract.signDate`
- `facts.security.guarantor`
- `facts.security.collateral`
- `facts.maximumSecurity.isMaximum`
- `facts.maximumSecurity.determinationDate`
- `facts.maximumSecurity.limit`
- `facts.registration.registered`
- `facts.registration.type`
- `facts.guarantee.signed`
- `facts.guarantee.signDate`
- `facts.guarantee.guarantor`
- `facts.guarantee.mainContent`
- `facts.guarantee.method`
- `facts.otherSecurity.exists`
- `facts.otherSecurity.form`
- `facts.otherSecurity.signDate`
- `facts.otherMatters`
- `facts.basis.contract`
- `facts.basis.law`
- `facts.evidenceList`

#### mediation

- `mediation.understandsNonLitigation`
- `mediation.benefit1`
- `mediation.benefit2`
- `mediation.benefit3`
- `mediation.benefit4`
- `mediation.benefit5`
- `mediation.willingness`

#### signatures

- `signatures.*.signatory`
- `signatures.*.mode`
- `signatures.*.date`

[answers]: ../../server/src/main/java/com/cceased/legaldocuments/document/D01Derivations.java#L78
[grounded]: ../../server/src/main/java/com/cceased/legaldocuments/document/D01Derivations.java#L194
[emit]: ../../server/src/main/java/com/cceased/legaldocuments/document/D01Derivations.java#L218
[loan]: ../../server/src/main/java/com/cceased/legaldocuments/document/D01Derivations.java#L100
[maturity]: ../../server/src/main/java/com/cceased/legaldocuments/document/D01Derivations.java#L121
[amounts]: ../../server/src/main/java/com/cceased/legaldocuments/document/D01Derivations.java#L143
[no-interest]: ../../server/src/main/java/com/cceased/legaldocuments/document/D01Derivations.java#L165
[role]: ../../server/src/main/java/com/cceased/legaldocuments/document/D01Derivations.java#L184
[projection]: ../../server/src/main/java/com/cceased/legaldocuments/document/D01FactExtraction.java#L100
[gap-sets]: ../../server/src/main/java/com/cceased/legaldocuments/document/D01CourtGaps.java#L20
[gap-add]: ../../server/src/main/java/com/cceased/legaldocuments/document/D01CourtGaps.java#L56
[gap-rows]: ../../server/src/main/java/com/cceased/legaldocuments/document/D01CourtGaps.java#L39
[gap-asof]: ../../server/src/main/java/com/cceased/legaldocuments/document/D01CourtGaps.java#L30
[contract]: ../03-architecture/api-contract.md#L40
[contract-size]: ../03-architecture/api-contract.md#L44
[client-wire]: ../../client-harmony/entry/src/main/ets/common/main/DocumentApi.ets#L236
[client-read]: ../../client-harmony/entry/src/main/ets/common/main/DocumentApi.ets#L632
[client-editor]: ../../client-harmony/entry/src/main/ets/pages/main/D01CourtFormEditor.ets#L273
[client-asof]: ../../client-harmony/entry/src/main/ets/pages/main/D01CourtFormEditor.ets#L806
[review-derived]: ../../client-harmony/entry/src/main/ets/common/main/CourtFormPrefill.ets#L146
[client-gaps]: ../../client-harmony/entry/src/main/ets/common/main/CourtFormPrefill.ets#L204
[client-adopt]: ../../client-harmony/entry/src/main/ets/common/main/CourtFormPrefill.ets#L246
[task-json]: ../../server/src/main/resources/db/migration/V5__d01_model_tasks.sql#L20
[max-rows]: ../../server/src/main/java/com/cceased/legaldocuments/document/D01CourtContent.java#L26
[extract]: ../../server/src/main/java/com/cceased/legaldocuments/document/D01FactExtraction.java#L61
[tasks]: ../../server/src/main/java/com/cceased/legaldocuments/document/D01ModelTasks.java#L224
[map]: ../../server/src/main/java/com/cceased/legaldocuments/document/D01CourtExcerpts.java#L22
[legacy-map]: ../../server/src/main/java/com/cceased/legaldocuments/document/D01CourtExcerpts.java#L85
[v2-receipt]: ../06-quality/evidence/2026-12-05-d01-court-v2-matepad-progress.md#L9
[load]: ../../server/src/main/java/com/cceased/legaldocuments/template/TemplateConfigLoader.java#L29
[digest]: ../../server/src/main/java/com/cceased/legaldocuments/template/JdbcTemplatePublicationService.java#L185
[fields]: ../../server/src/main/java/com/cceased/legaldocuments/document/D01CourtContent.java#L41
[register]: ../../server/src/main/java/com/cceased/legaldocuments/template/D01PublicationRegistration.java#L46
[compact]: ../../server/README.md#L44
[v4]: ../06-quality/t07-d01-integration-report.md#L7
[loan-template]: ../../scripts/prepare-d01-court-template.py#L245
[overdue-template]: ../../scripts/prepare-d01-court-template.py#L275
[currency-template]: ../../scripts/prepare-d01-court-template.py#L190
[total-currency-template]: ../../scripts/prepare-d01-court-template.py#L214
[agreed-rate-template]: ../../scripts/prepare-d01-court-template.py#L253
[interest-request-template]: ../../scripts/prepare-d01-compact-template.py#L45
[mediation-template]: ../../scripts/prepare-d01-court-template.py#L316
[compact-script]: ../../scripts/prepare-d01-compact-template.py#L15
