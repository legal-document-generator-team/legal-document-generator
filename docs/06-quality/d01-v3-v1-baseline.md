# D01 V3-0 v1 评测基线

关联 SPEC-03 / FR03 / AC03。生产代码基线为主线 `22478ec7`。其 v1 已包含 PR #86 引文修复。本页记录 V3-1 改动前的结果，供后续同条件对照。

## 用例与口径

26 条虚构案情共标注 63 个字段。A 为明示，B 为相对日期，C 为当事人角色或一对多，D 为派生，E 为未提及。模型替身分别扰动引文或映射中的空白、全角数字、全角逗号、首尾标点和选项别名，并在指定用例返回编造的引文。案情原文和预期结果保持固定。

- 终态召回计状态和值均命中的标注字段数，除以同类标注总数。
- 填充精度计状态和值均正确的实际填充数，除以同类实际提取或推导填充数。
- 幻觉填充率计预期为 `ASK` 或 `NOT_APPLICABLE` 却被实际填充的字段。待确认默认值和追问均不计作填充，分母为同类预期留空的字段数。0/0 表示无对应样本。
- 静默丢失计结果中没有可用填充值、待确认默认值或追问的标注字段。覆盖未完成时，结果中缺失的字段也纳入统计。
- 编造引文反馈计审计请求中被明确指出的编造。调用数为测试替身实际接到的阶段请求数。没有设定质量硬阈值。

## 结果

| Noise | Scenarios | Model calls | Incomplete | Fabrications reported |
| --- | ---: | ---: | ---: | ---: |
| NONE | 26 | 78 | 0 | 0 |
| NO_SPACES | 26 | 78 | 0 | 0 |
| FULLWIDTH_DIGITS | 26 | 78 | 0 | 0 |
| FULLWIDTH_COMMAS | 26 | 78 | 0 | 0 |
| EXTRA_PUNCTUATION | 26 | 78 | 0 | 0 |
| OPTION_ALIAS | 26 | 78 | 0 | 0 |
| FABRICATED_QUOTE | 26 | 76 | 2 | 2 |

| Noise | Type | State recall | Fill precision | Hallucination rate | Silent losses |
| --- | --- | ---: | ---: | ---: | ---: |
| NONE | A | 32/36 | 32/32 | 0/0 | 2 |
| NONE | B | 4/4 | 2/2 | 0/2 | 0 |
| NONE | C | 12/12 | 12/12 | 0/0 | 0 |
| NONE | D | 5/5 | 5/5 | 0/0 | 0 |
| NONE | E | 5/6 | 0/1 | 1/5 | 0 |
| NO_SPACES | A | 32/36 | 32/32 | 0/0 | 2 |
| NO_SPACES | B | 4/4 | 2/2 | 0/2 | 0 |
| NO_SPACES | C | 12/12 | 12/12 | 0/0 | 0 |
| NO_SPACES | D | 5/5 | 5/5 | 0/0 | 0 |
| NO_SPACES | E | 5/6 | 0/1 | 1/5 | 0 |
| FULLWIDTH_DIGITS | A | 32/36 | 32/32 | 0/0 | 2 |
| FULLWIDTH_DIGITS | B | 4/4 | 2/2 | 0/2 | 0 |
| FULLWIDTH_DIGITS | C | 12/12 | 12/12 | 0/0 | 0 |
| FULLWIDTH_DIGITS | D | 5/5 | 5/5 | 0/0 | 0 |
| FULLWIDTH_DIGITS | E | 5/6 | 0/1 | 1/5 | 0 |
| FULLWIDTH_COMMAS | A | 32/36 | 32/32 | 0/0 | 2 |
| FULLWIDTH_COMMAS | B | 4/4 | 2/2 | 0/2 | 0 |
| FULLWIDTH_COMMAS | C | 12/12 | 12/12 | 0/0 | 0 |
| FULLWIDTH_COMMAS | D | 5/5 | 5/5 | 0/0 | 0 |
| FULLWIDTH_COMMAS | E | 5/6 | 0/1 | 1/5 | 0 |
| EXTRA_PUNCTUATION | A | 4/36 | 4/4 | 0/0 | 23 |
| EXTRA_PUNCTUATION | B | 4/4 | 2/2 | 0/2 | 0 |
| EXTRA_PUNCTUATION | C | 6/12 | 6/6 | 0/0 | 6 |
| EXTRA_PUNCTUATION | D | 2/5 | 2/2 | 0/0 | 3 |
| EXTRA_PUNCTUATION | E | 5/6 | 0/1 | 1/5 | 0 |
| OPTION_ALIAS | A | 31/36 | 31/31 | 0/0 | 3 |
| OPTION_ALIAS | B | 4/4 | 2/2 | 0/2 | 0 |
| OPTION_ALIAS | C | 12/12 | 12/12 | 0/0 | 0 |
| OPTION_ALIAS | D | 5/5 | 5/5 | 0/0 | 0 |
| OPTION_ALIAS | E | 5/6 | 0/1 | 1/5 | 0 |
| FABRICATED_QUOTE | A | 31/36 | 31/31 | 0/0 | 3 |
| FABRICATED_QUOTE | B | 4/4 | 2/2 | 0/2 | 0 |
| FABRICATED_QUOTE | C | 12/12 | 12/12 | 0/0 | 0 |
| FABRICATED_QUOTE | D | 5/5 | 5/5 | 0/0 | 0 |
| FABRICATED_QUOTE | E | 4/6 | 0/0 | 0/5 | 2 |

无噪声基线中，A 类有 4 个字段未命中。E 类的 1 个幻觉填充来自真实引文被配到了案情未说明的诉讼费字段。编造引文的 2 个试例均进入审计反馈且覆盖未完成。首尾标点噪声下，审计能重新获取部分事实，映射值仍存在匹配缺口。

## 执行记录

- `python3 v3_prototype.py` 退出 0。参考原型使用手写模型输出。
- 基线 `mvn -o -B -ntp -f server/pom.xml verify`（使用独立法院模板测试资源）执行 369 项，367 通过、2 跳过，0 失败。
- V3-0 `mvn -o -B -ntp -f server/pom.xml -Dtest=D01GoldenScenarioTest test` 执行 14 项，12 通过、2 跳过，0 失败。
- 基线保留 `uppercaseYuan` 和 `dottedDate` 两个 `@Disabled` 专项断言。对应案情仍参与完整统计。
- 仅执行模型替身验证。真实模型 token、时延、真实 MySQL、鸿蒙设备和切换门槛均未在此基线验证。


## V3-1b 之后

沿用 PR #88 合并版 `da5183c` 的 26 条虚构案情、63 个字段和同一 `EXTRA_PUNCTUATION` 包装器（`【引文】`）。下面的数字来自修改前后两次离线运行。V3-1b 新增的补充用例单独断言，未纳入原有统计分母。

| 字段类型 | 终态召回，修改前 → 修改后 | 填充精度，修改前 → 修改后 | 幻觉填充，修改前 → 修改后 | 静默丢失，修改前 → 修改后 |
| --- | ---: | ---: | ---: | ---: |
| A 明示 | 4/36 → 36/36 | 4/4 → 36/36 | 0/0 → 0/0 | 23 → 0 |
| B 相对日期 | 4/4 → 4/4 | 2/2 → 2/2 | 0/2 → 0/2 | 0 → 0 |
| C 角色与一对多 | 6/12 → 12/12 | 6/6 → 12/12 | 0/0 → 0/0 | 6 → 0 |
| D 派生 | 2/5 → 5/5 | 2/2 → 5/5 | 0/0 → 0/0 | 3 → 0 |
| E 未提 | 5/6 → 5/6 | 0/1 → 0/1 | 1/5 → 1/5 | 0 → 0 |

两次评测各记录 78 次替身调用和 0 条覆盖不完整案情。v1 首轮继续用完整引文，并由既有审计处理修复。定位器在完整匹配失败后才尝试去掉边缘标点，审计和表单匹配复用此能力。已存在的原文字面带标点时优先保留。对带币值或日期的匹配继续检查数字边界。

新增用例覆盖普通汉字和混合金额、带“号”的日期、斜线和汉字日期、非法日期、金额简写、重复引文的上下文和原文 UTF-16 偏移。测试从原文确认 `3万5千元` 和汉字日期的建议值，并验证从 `二万五千元` 截取 `五千元` 会被拒绝。客户端沿用已有建议值和原文核验逻辑。

- 改动前 `mvn -o -B -ntp -f server/pom.xml -Dtest=D01GoldenScenarioTest,QuoteLocatorTest,TypeNormalizersTest test` 43 项通过，0 失败、0 跳过。
- 改动后 `mvn -o -B -ntp -f server/pom.xml -Dtest=D01GoldenScenarioTest,QuoteLocatorTest,TypeNormalizersTest,D01FactExtractionTest,D01CourtPrefillTest test` 77 项通过，0 失败、0 跳过。
- 既有断言全部保留。真实模型、真实 MySQL 和鸿蒙设备未在本轮验证。引文真实但字段错配的风险仍由上表 E 类保留。
- 服务端全量 `mvn -o -B -ntp -f server/pom.xml verify`（法院模板独立测试副本）413 项通过，0 失败、0 跳过。
