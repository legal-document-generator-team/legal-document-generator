# D01 法院版 v2 → v3 字段路径映射

主评模板为已发布 v3，对照模板为已发布 v2。使用 V3-1c 核验的规范化配置摘要，V3-2 测试重新验证了两份配置：v2 `047346a6969053c4099603cf74e8bcc746f66c47e78494315e8188735e6ba162`，v3 `cc7ced89d53dac5cdbbe42a25f48f7d4244b9926f71dd66dc0fa412f5b4afefb`。 [模板来源](d01-v3-inventory.md#已发布模板与原型差异)

行分类为路径不变、路径改名、选项或必填条件变化、只存在于一个版本。连续相同的属性只写一次，差异用箭头表示 v2 → v3。“—”表示该版本无字段或该类型无枚举。

v2 有 151 条路径，v3 有 152 条。其中 128 条定义保持一致，23 条选项或必填条件变化，1 条只存在于 v3，路径改名 0 条。结构性 `.id` 与 `REFERENCES` 同样列在此表，模型字段清单会由 `extractionFields` 过滤。v4 候选仅核对路径集合，与 v3 的 152 条路径完全一致。 [字段入口](../../server/src/main/java/com/cceased/legaldocuments/document/D01CourtContent.java#L41)

| v2 路径 | v3 路径 | 分类 | 类型 | 必填与适用条件 | 选项 |
| --- | --- | --- | --- | --- | --- |
| `claims.accelerationOrTermination.presence` | `claims.accelerationOrTermination.presence` | 选项或必填条件变化 | CHOICE | 必填 → 选填 | 是、否 |
| `claims.accelerationOrTermination.types` | `claims.accelerationOrTermination.types` | 路径不变 | MULTIPLE | 必填，当 `claims.accelerationOrTermination.presence` = 是 | 提前还款（加速到期）、解除合同 |
| `claims.enforcementCosts.detail` | `claims.enforcementCosts.detail` | 路径不变 | TEXT | 必填，当 `claims.enforcementCosts.presence` = 是 | — |
| `claims.enforcementCosts.presence` | `claims.enforcementCosts.presence` | 选项或必填条件变化 | CHOICE | 必填 → 选填 | 是、否 |
| `claims.interest.amount` | `claims.interest.amount` | 选项或必填条件变化 | AMOUNT | 必填 → 必填，当 `claims.interest.requested` = 是 | — |
| `claims.interest.asOfDate` | `claims.interest.asOfDate` | 选项或必填条件变化 | DATE | 必填 → 必填，当 `claims.interest.requested` = 是 | — |
| `claims.interest.calculation` | `claims.interest.calculation` | 选项或必填条件变化 | TEXT | 必填 → 必填，当 `claims.interest.requested` = 是 | — |
| — | `claims.interest.requested` | 只存在于一个版本 | — → CHOICE | — → 必填 | — → 是、否 |
| `claims.interest.toActualPayment` | `claims.interest.toActualPayment` | 选项或必填条件变化 | CHOICE | 必填 → 必填，当 `claims.interest.requested` = 是 | 是、否 |
| `claims.litigationCosts` | `claims.litigationCosts` | 选项或必填条件变化 | CHOICE | 必填 → 选填 | 是、否 |
| `claims.otherRequests` | `claims.otherRequests` | 路径不变 | TEXT | 选填 | — |
| `claims.principal.amount` | `claims.principal.amount` | 路径不变 | AMOUNT | 必填 | — |
| `claims.principal.asOfDate` | `claims.principal.asOfDate` | 路径不变 | DATE | 必填 | — |
| `claims.principal.currencyNote` | `claims.principal.currencyNote` | 路径不变 | TEXT | 选填 | — |
| `claims.securityRights.content` | `claims.securityRights.content` | 路径不变 | TEXT | 必填，当 `claims.securityRights.presence` = 是 | — |
| `claims.securityRights.presence` | `claims.securityRights.presence` | 选项或必填条件变化 | CHOICE | 必填 → 选填 | 是、否 |
| `claims.totalAmount` | `claims.totalAmount` | 路径不变 | AMOUNT | 必填 | — |
| `claims.totalCalculation` | `claims.totalCalculation` | 路径不变 | TEXT | 选填 | — |
| `claims.totalCurrency` | `claims.totalCurrency` | 路径不变 | TEXT | 必填 | — |
| `facts.basis.contract` | `facts.basis.contract` | 路径不变 | TEXT | 选填 | — |
| `facts.basis.law` | `facts.basis.law` | 路径不变 | TEXT | 选填 | — |
| `facts.contract.borrower` | `facts.contract.borrower` | 路径不变 | TEXT | 必填 | — |
| `facts.contract.lender` | `facts.contract.lender` | 路径不变 | TEXT | 必填 | — |
| `facts.contract.name` | `facts.contract.name` | 选项或必填条件变化 | TEXT | 必填 → 选填 | — |
| `facts.contract.number` | `facts.contract.number` | 路径不变 | TEXT | 选填 | — |
| `facts.contract.place` | `facts.contract.place` | 路径不变 | TEXT | 选填 | — |
| `facts.contract.signDate` | `facts.contract.signDate` | 路径不变 | DATE | 选填 | — |
| `facts.evidenceList` | `facts.evidenceList` | 路径不变 | TEXT | 选填 | — |
| `facts.guarantee.guarantor` | `facts.guarantee.guarantor` | 路径不变 | TEXT | 必填，当 `facts.guarantee.signed` = 是 | — |
| `facts.guarantee.mainContent` | `facts.guarantee.mainContent` | 路径不变 | TEXT | 必填，当 `facts.guarantee.signed` = 是 | — |
| `facts.guarantee.method` | `facts.guarantee.method` | 路径不变 | CHOICE | 必填，当 `facts.guarantee.signed` = 是 | 一般保证、连带责任保证 |
| `facts.guarantee.signDate` | `facts.guarantee.signDate` | 路径不变 | DATE | 必填，当 `facts.guarantee.signed` = 是 | — |
| `facts.guarantee.signed` | `facts.guarantee.signed` | 选项或必填条件变化 | CHOICE | 必填 → 选填 | 是、否 |
| `facts.interest.contractClauseNo` | `facts.interest.contractClauseNo` | 路径不变 | TEXT | 选填，当 `facts.interest.hasAgreedRate` = 有约定利率 | — |
| `facts.interest.hasAgreedRate` | `facts.interest.hasAgreedRate` | 路径不变 | CHOICE | 选填 | 有约定利率、无约定利率 |
| `facts.interest.rate` | `facts.interest.rate` | 路径不变 | RATE | 必填，当 `facts.interest.hasAgreedRate` = 有约定利率 | — |
| `facts.interest.rateUnit` | `facts.interest.rateUnit` | 路径不变 | CHOICE | 必填，当 `facts.interest.hasAgreedRate` = 有约定利率 | 年、季、月 |
| `facts.loan.actualAmount` | `facts.loan.actualAmount` | 路径不变 | AMOUNT | 必填 | — |
| `facts.loan.agreedAmount` | `facts.loan.agreedAmount` | 路径不变 | AMOUNT | 必填 | — |
| `facts.loan.otherMethod` | `facts.loan.otherMethod` | 路径不变 | TEXT | 选填，当 `facts.loan.provisionMethod` = 其他 | — |
| `facts.loan.provisionMethod` | `facts.loan.provisionMethod` | 路径不变 | CHOICE | 必填 | 现金、转账、其他 |
| `facts.maximumSecurity.determinationDate` | `facts.maximumSecurity.determinationDate` | 路径不变 | DATE | 必填，当 `facts.maximumSecurity.isMaximum` = 是 | — |
| `facts.maximumSecurity.isMaximum` | `facts.maximumSecurity.isMaximum` | 选项或必填条件变化 | CHOICE | 必填 → 选填 | 是、否 |
| `facts.maximumSecurity.limit` | `facts.maximumSecurity.limit` | 路径不变 | AMOUNT | 必填，当 `facts.maximumSecurity.isMaximum` = 是 | — |
| `facts.otherMatters` | `facts.otherMatters` | 路径不变 | TEXT | 选填 | — |
| `facts.otherSecurity.exists` | `facts.otherSecurity.exists` | 选项或必填条件变化 | CHOICE | 必填 → 选填 | 是、否 |
| `facts.otherSecurity.form` | `facts.otherSecurity.form` | 路径不变 | TEXT | 必填，当 `facts.otherSecurity.exists` = 是 | — |
| `facts.otherSecurity.signDate` | `facts.otherSecurity.signDate` | 路径不变 | DATE | 必填，当 `facts.otherSecurity.exists` = 是 | — |
| `facts.overdue.exists` | `facts.overdue.exists` | 选项或必填条件变化 | CHOICE | 必填 → 选填 | 是、否 |
| `facts.overdue.since` | `facts.overdue.since` | 路径不变 | DATE | 必填，当 `facts.overdue.exists` = 是 | — |
| `facts.provision.amount` | `facts.provision.amount` | 路径不变 | AMOUNT | 必填 | — |
| `facts.provision.date` | `facts.provision.date` | 路径不变 | DATE | 必填 | — |
| `facts.registration.registered` | `facts.registration.registered` | 选项或必填条件变化 | CHOICE | 必填 → 选填 | 是、否 |
| `facts.registration.type` | `facts.registration.type` | 路径不变 | CHOICE | 必填，当 `facts.registration.registered` = 是 | 正式登记、预告登记 |
| `facts.repayment.interestPaid` | `facts.repayment.interestPaid` | 路径不变 | AMOUNT | 选填 | — |
| `facts.repayment.interestPaidThrough` | `facts.repayment.interestPaidThrough` | 路径不变 | DATE | 选填 | — |
| `facts.repayment.method` | `facts.repayment.method` | 选项或必填条件变化 | CHOICE | 必填 → 选填 | 到期一次性还本付息、按月计息、到期一次性还本、按季计息、到期一次性还本、按年计息、到期一次性还本、其他 |
| `facts.repayment.otherMethod` | `facts.repayment.otherMethod` | 路径不变 | TEXT | 选填，当 `facts.repayment.method` = 其他 | — |
| `facts.repayment.principalPaid` | `facts.repayment.principalPaid` | 路径不变 | AMOUNT | 选填 | — |
| `facts.security.collateral` | `facts.security.collateral` | 路径不变 | TEXT | 必填，当 `facts.securityContract.signed` = 是 | — |
| `facts.security.guarantor` | `facts.security.guarantor` | 路径不变 | TEXT | 必填，当 `facts.securityContract.signed` = 是 | — |
| `facts.securityContract.signDate` | `facts.securityContract.signDate` | 路径不变 | DATE | 必填，当 `facts.securityContract.signed` = 是 | — |
| `facts.securityContract.signed` | `facts.securityContract.signed` | 选项或必填条件变化 | CHOICE | 必填 → 选填 | 是、否 |
| `facts.term.endDate` | `facts.term.endDate` | 路径不变 | DATE | 选填 | — |
| `facts.term.isDue` | `facts.term.isDue` | 选项或必填条件变化 | CHOICE | 必填 → 选填 | 是、否 |
| `facts.term.startDate` | `facts.term.startDate` | 路径不变 | DATE | 选填 | — |
| `jurisdiction.contractClause` | `jurisdiction.contractClause` | 路径不变 | TEXT | 必填，当 `jurisdiction.hasAgreement` = 有 | — |
| `jurisdiction.hasAgreement` | `jurisdiction.hasAgreement` | 选项或必填条件变化 | CHOICE | 必填 → 选填 | 有、无 |
| `mediation.benefit1` | `mediation.benefit1` | 路径不变 | CHOICE | 选填 | 了解、不了解 |
| `mediation.benefit2` | `mediation.benefit2` | 路径不变 | CHOICE | 选填 | 了解、不了解 |
| `mediation.benefit3` | `mediation.benefit3` | 路径不变 | CHOICE | 选填 | 了解、不了解 |
| `mediation.benefit4` | `mediation.benefit4` | 路径不变 | CHOICE | 选填 | 了解、不了解 |
| `mediation.benefit5` | `mediation.benefit5` | 路径不变 | CHOICE | 选填 | 了解、不了解 |
| `mediation.understandsNonLitigation` | `mediation.understandsNonLitigation` | 路径不变 | CHOICE | 选填 | 了解、不了解 |
| `mediation.willingness` | `mediation.willingness` | 路径不变 | CHOICE | 选填 | 是、否、暂不确定 |
| `parties.agentPresence` | `parties.agentPresence` | 选项或必填条件变化 | CHOICE | 必填 → 选填 | 有、无 |
| `parties.agents.*.authority` | `parties.agents.*.authority` | 路径不变 | CHOICE | 必填 | 一般授权、特别授权 |
| `parties.agents.*.employer` | `parties.agents.*.employer` | 路径不变 | TEXT | 选填 | — |
| `parties.agents.*.name` | `parties.agents.*.name` | 路径不变 | TEXT | 必填 | — |
| `parties.agents.*.phone` | `parties.agents.*.phone` | 路径不变 | TEXT | 必填 | — |
| `parties.agents.*.position` | `parties.agents.*.position` | 路径不变 | TEXT | 选填 | — |
| `parties.agents.*.principalRefs` | `parties.agents.*.principalRefs` | 路径不变 | REFERENCES | 必填 | — |
| `parties.defendant.*.birthDate` | `parties.defendant.*.birthDate` | 路径不变 | DATE | 选填，当 `parties.defendant.*.kind` = natural | — |
| `parties.defendant.*.domicile` | `parties.defendant.*.domicile` | 路径不变 | TEXT | 必填 | — |
| `parties.defendant.*.employer` | `parties.defendant.*.employer` | 路径不变 | TEXT | 选填，当 `parties.defendant.*.kind` = natural | — |
| `parties.defendant.*.ethnicity` | `parties.defendant.*.ethnicity` | 路径不变 | TEXT | 选填，当 `parties.defendant.*.kind` = natural | — |
| `parties.defendant.*.gender` | `parties.defendant.*.gender` | 选项或必填条件变化 | CHOICE | 必填，当 `parties.defendant.*.kind` = natural → 选填，当 `parties.defendant.*.kind` = natural | 男、女 |
| `parties.defendant.*.id` | `parties.defendant.*.id` | 路径不变 | TEXT | 必填 | — |
| `parties.defendant.*.idNumber` | `parties.defendant.*.idNumber` | 路径不变 | TEXT | 选填，当 `parties.defendant.*.kind` = natural | — |
| `parties.defendant.*.idType` | `parties.defendant.*.idType` | 路径不变 | CHOICE | 选填，当 `parties.defendant.*.kind` = natural | 居民身份证、护照、港澳居民来往内地通行证、台湾居民来往大陆通行证、其他 |
| `parties.defendant.*.idTypeNote` | `parties.defendant.*.idTypeNote` | 路径不变 | TEXT | 选填，当 `parties.defendant.*.idType` = 其他 | — |
| `parties.defendant.*.kind` | `parties.defendant.*.kind` | 路径不变 | CHOICE | 必填 | natural、organization |
| `parties.defendant.*.legalRepresentative` | `parties.defendant.*.legalRepresentative` | 路径不变 | TEXT | 必填，当 `parties.defendant.*.kind` = organization | — |
| `parties.defendant.*.legalRepresentativePosition` | `parties.defendant.*.legalRepresentativePosition` | 路径不变 | TEXT | 选填，当 `parties.defendant.*.kind` = organization | — |
| `parties.defendant.*.name` | `parties.defendant.*.name` | 路径不变 | TEXT | 必填 | — |
| `parties.defendant.*.organizationType` | `parties.defendant.*.organizationType` | 路径不变 | CHOICE | 必填，当 `parties.defendant.*.kind` = organization | 有限责任公司、股份有限公司、上市公司、其他企业法人、事业单位、社会团体、基金会、社会服务机构、机关法人、农村集体经济组织法人、城镇农村的合作经济组织法人、基层群众性自治组织法人、个人独资企业、合伙企业、不具有法人资格的专业服务机构 |
| `parties.defendant.*.ownership` | `parties.defendant.*.ownership` | 路径不变 | CHOICE | 必填，当 `parties.defendant.*.kind` = organization | 国有、民营、其他 |
| `parties.defendant.*.phone` | `parties.defendant.*.phone` | 路径不变 | TEXT | 选填 | — |
| `parties.defendant.*.position` | `parties.defendant.*.position` | 路径不变 | TEXT | 选填，当 `parties.defendant.*.kind` = natural | — |
| `parties.defendant.*.registeredAddress` | `parties.defendant.*.registeredAddress` | 路径不变 | TEXT | 选填，当 `parties.defendant.*.kind` = organization | — |
| `parties.defendant.*.residence` | `parties.defendant.*.residence` | 路径不变 | TEXT | 选填，当 `parties.defendant.*.kind` = natural | — |
| `parties.defendant.*.stateOwnership` | `parties.defendant.*.stateOwnership` | 路径不变 | CHOICE | 必填，当 `parties.defendant.*.ownership` = 国有 | 控股、参股 |
| `parties.defendant.*.unifiedSocialCreditCode` | `parties.defendant.*.unifiedSocialCreditCode` | 路径不变 | TEXT | 必填，当 `parties.defendant.*.kind` = organization | — |
| `parties.plaintiff.*.birthDate` | `parties.plaintiff.*.birthDate` | 路径不变 | DATE | 选填，当 `parties.plaintiff.*.kind` = natural | — |
| `parties.plaintiff.*.domicile` | `parties.plaintiff.*.domicile` | 路径不变 | TEXT | 必填 | — |
| `parties.plaintiff.*.employer` | `parties.plaintiff.*.employer` | 路径不变 | TEXT | 选填，当 `parties.plaintiff.*.kind` = natural | — |
| `parties.plaintiff.*.ethnicity` | `parties.plaintiff.*.ethnicity` | 路径不变 | TEXT | 选填，当 `parties.plaintiff.*.kind` = natural | — |
| `parties.plaintiff.*.gender` | `parties.plaintiff.*.gender` | 选项或必填条件变化 | CHOICE | 必填，当 `parties.plaintiff.*.kind` = natural → 选填，当 `parties.plaintiff.*.kind` = natural | 男、女 |
| `parties.plaintiff.*.id` | `parties.plaintiff.*.id` | 路径不变 | TEXT | 必填 | — |
| `parties.plaintiff.*.idNumber` | `parties.plaintiff.*.idNumber` | 路径不变 | TEXT | 选填，当 `parties.plaintiff.*.kind` = natural | — |
| `parties.plaintiff.*.idType` | `parties.plaintiff.*.idType` | 路径不变 | CHOICE | 选填，当 `parties.plaintiff.*.kind` = natural | 居民身份证、护照、港澳居民来往内地通行证、台湾居民来往大陆通行证、其他 |
| `parties.plaintiff.*.idTypeNote` | `parties.plaintiff.*.idTypeNote` | 路径不变 | TEXT | 选填，当 `parties.plaintiff.*.idType` = 其他 | — |
| `parties.plaintiff.*.kind` | `parties.plaintiff.*.kind` | 路径不变 | CHOICE | 必填 | natural、organization |
| `parties.plaintiff.*.legalRepresentative` | `parties.plaintiff.*.legalRepresentative` | 路径不变 | TEXT | 必填，当 `parties.plaintiff.*.kind` = organization | — |
| `parties.plaintiff.*.legalRepresentativePosition` | `parties.plaintiff.*.legalRepresentativePosition` | 路径不变 | TEXT | 选填，当 `parties.plaintiff.*.kind` = organization | — |
| `parties.plaintiff.*.name` | `parties.plaintiff.*.name` | 路径不变 | TEXT | 必填 | — |
| `parties.plaintiff.*.organizationType` | `parties.plaintiff.*.organizationType` | 路径不变 | CHOICE | 必填，当 `parties.plaintiff.*.kind` = organization | 有限责任公司、股份有限公司、上市公司、其他企业法人、事业单位、社会团体、基金会、社会服务机构、机关法人、农村集体经济组织法人、城镇农村的合作经济组织法人、基层群众性自治组织法人、个人独资企业、合伙企业、不具有法人资格的专业服务机构 |
| `parties.plaintiff.*.ownership` | `parties.plaintiff.*.ownership` | 路径不变 | CHOICE | 必填，当 `parties.plaintiff.*.kind` = organization | 国有、民营、其他 |
| `parties.plaintiff.*.phone` | `parties.plaintiff.*.phone` | 路径不变 | TEXT | 选填 | — |
| `parties.plaintiff.*.position` | `parties.plaintiff.*.position` | 路径不变 | TEXT | 选填，当 `parties.plaintiff.*.kind` = natural | — |
| `parties.plaintiff.*.registeredAddress` | `parties.plaintiff.*.registeredAddress` | 路径不变 | TEXT | 选填，当 `parties.plaintiff.*.kind` = organization | — |
| `parties.plaintiff.*.residence` | `parties.plaintiff.*.residence` | 路径不变 | TEXT | 选填，当 `parties.plaintiff.*.kind` = natural | — |
| `parties.plaintiff.*.stateOwnership` | `parties.plaintiff.*.stateOwnership` | 路径不变 | CHOICE | 必填，当 `parties.plaintiff.*.ownership` = 国有 | 控股、参股 |
| `parties.plaintiff.*.unifiedSocialCreditCode` | `parties.plaintiff.*.unifiedSocialCreditCode` | 路径不变 | TEXT | 必填，当 `parties.plaintiff.*.kind` = organization | — |
| `parties.thirdParty.*.birthDate` | `parties.thirdParty.*.birthDate` | 路径不变 | DATE | 选填，当 `parties.thirdParty.*.kind` = natural | — |
| `parties.thirdParty.*.domicile` | `parties.thirdParty.*.domicile` | 路径不变 | TEXT | 必填 | — |
| `parties.thirdParty.*.employer` | `parties.thirdParty.*.employer` | 路径不变 | TEXT | 选填，当 `parties.thirdParty.*.kind` = natural | — |
| `parties.thirdParty.*.ethnicity` | `parties.thirdParty.*.ethnicity` | 路径不变 | TEXT | 选填，当 `parties.thirdParty.*.kind` = natural | — |
| `parties.thirdParty.*.gender` | `parties.thirdParty.*.gender` | 选项或必填条件变化 | CHOICE | 必填，当 `parties.thirdParty.*.kind` = natural → 选填，当 `parties.thirdParty.*.kind` = natural | 男、女 |
| `parties.thirdParty.*.id` | `parties.thirdParty.*.id` | 路径不变 | TEXT | 必填 | — |
| `parties.thirdParty.*.idNumber` | `parties.thirdParty.*.idNumber` | 路径不变 | TEXT | 选填，当 `parties.thirdParty.*.kind` = natural | — |
| `parties.thirdParty.*.idType` | `parties.thirdParty.*.idType` | 路径不变 | CHOICE | 选填，当 `parties.thirdParty.*.kind` = natural | 居民身份证、护照、港澳居民来往内地通行证、台湾居民来往大陆通行证、其他 |
| `parties.thirdParty.*.idTypeNote` | `parties.thirdParty.*.idTypeNote` | 路径不变 | TEXT | 选填，当 `parties.thirdParty.*.idType` = 其他 | — |
| `parties.thirdParty.*.kind` | `parties.thirdParty.*.kind` | 路径不变 | CHOICE | 必填 | natural、organization |
| `parties.thirdParty.*.legalRepresentative` | `parties.thirdParty.*.legalRepresentative` | 路径不变 | TEXT | 必填，当 `parties.thirdParty.*.kind` = organization | — |
| `parties.thirdParty.*.legalRepresentativePosition` | `parties.thirdParty.*.legalRepresentativePosition` | 路径不变 | TEXT | 选填，当 `parties.thirdParty.*.kind` = organization | — |
| `parties.thirdParty.*.name` | `parties.thirdParty.*.name` | 路径不变 | TEXT | 必填 | — |
| `parties.thirdParty.*.organizationType` | `parties.thirdParty.*.organizationType` | 路径不变 | CHOICE | 必填，当 `parties.thirdParty.*.kind` = organization | 有限责任公司、股份有限公司、上市公司、其他企业法人、事业单位、社会团体、基金会、社会服务机构、机关法人、农村集体经济组织法人、城镇农村的合作经济组织法人、基层群众性自治组织法人、个人独资企业、合伙企业、不具有法人资格的专业服务机构 |
| `parties.thirdParty.*.ownership` | `parties.thirdParty.*.ownership` | 路径不变 | CHOICE | 必填，当 `parties.thirdParty.*.kind` = organization | 国有、民营、其他 |
| `parties.thirdParty.*.phone` | `parties.thirdParty.*.phone` | 路径不变 | TEXT | 选填 | — |
| `parties.thirdParty.*.position` | `parties.thirdParty.*.position` | 路径不变 | TEXT | 选填，当 `parties.thirdParty.*.kind` = natural | — |
| `parties.thirdParty.*.registeredAddress` | `parties.thirdParty.*.registeredAddress` | 路径不变 | TEXT | 选填，当 `parties.thirdParty.*.kind` = organization | — |
| `parties.thirdParty.*.residence` | `parties.thirdParty.*.residence` | 路径不变 | TEXT | 选填，当 `parties.thirdParty.*.kind` = natural | — |
| `parties.thirdParty.*.stateOwnership` | `parties.thirdParty.*.stateOwnership` | 路径不变 | CHOICE | 必填，当 `parties.thirdParty.*.ownership` = 国有 | 控股、参股 |
| `parties.thirdParty.*.unifiedSocialCreditCode` | `parties.thirdParty.*.unifiedSocialCreditCode` | 路径不变 | TEXT | 必填，当 `parties.thirdParty.*.kind` = organization | — |
| `preservation.caseNo` | `preservation.caseNo` | 路径不变 | TEXT | 选填，当 `preservation.hasPriorPreservation` = 是 | — |
| `preservation.court` | `preservation.court` | 路径不变 | TEXT | 选填，当 `preservation.hasPriorPreservation` = 是 | — |
| `preservation.hasPriorPreservation` | `preservation.hasPriorPreservation` | 选项或必填条件变化 | CHOICE | 必填 → 选填 | 是、否 |
| `preservation.time` | `preservation.time` | 路径不变 | PARTIAL_DATE | 选填，当 `preservation.hasPriorPreservation` = 是 | — |
| `signatures.*.date` | `signatures.*.date` | 路径不变 | DATE | 必填 | — |
| `signatures.*.mode` | `signatures.*.mode` | 路径不变 | CHOICE | 选填 | 签字、盖章、签字并盖章 |
| `signatures.*.signatory` | `signatures.*.signatory` | 路径不变 | TEXT | 必填 | — |
