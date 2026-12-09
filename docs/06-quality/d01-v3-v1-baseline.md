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
