"""Mark fill locations in the court DOC converted to DOCX. Keep the output in an approved asset directory."""

import argparse
import hashlib
import json
import re
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

from lxml import etree

WORD = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
NS = {"w": WORD}
TEXT = "{" + WORD + "}t"
ORIGINAL = "66a857c5e45ea47b9027000844440527e18fc00f9c0cccafcbf0d44aeff0e686"
MARKER = re.compile(r"\{\{[#.a-zA-Z0-9_]+(?:=[^{}]+)?}}")
SECTIONS = {
    "parties": "当事人信息",
    "claims": "诉讼请求",
    "jurisdiction": "约定管辖",
    "preservation": "诉前保全",
    "facts": "事实与理由",
    "mediation": "对纠纷解决方式的意愿",
    "signatures": "具状人及日期",
}
YES_NO = ("是", "否")
UNDERSTANDING = ("了解", "不了解")
ORG_TYPES = (
    "有限责任公司", "股份有限公司", "上市公司", "其他企业法人", "事业单位", "社会团体", "基金会",
    "社会服务机构", "机关法人", "农村集体经济组织法人", "城镇农村的合作经济组织法人",
    "基层群众性自治组织法人", "个人独资企业", "合伙企业", "不具有法人资格的专业服务机构",
)


def marker(key, option=None):
    return "{{" + key + (("=" + option) if option is not None else "") + "}}"


def replace(paragraph, pattern, replacement):
    runs = paragraph.findall(".//w:t", NS)
    original = "".join(run.text or "" for run in runs)
    matches = list(re.finditer(pattern, original))
    if len(matches) != 1:
        raise ValueError(f"Expected one location for {pattern!r}, found {len(matches)} in {original!r}")
    start, end = matches[0].span()
    offset = 0
    for run in runs:
        content = run.text or ""
        stop = offset + len(content)
        if offset <= start < stop:
            run.text = content[:start - offset] + replacement + content[max(start, end) - offset:]
        elif start < offset < end:
            run.text = content[min(end - offset, len(content)):]
        offset = stop


def append(paragraph, content):
    run = etree.SubElement(paragraph, "{" + WORD + "}r")
    sample = paragraph.find("w:r/w:rPr", NS)
    if sample is not None:
        run.append(etree.fromstring(etree.tostring(sample)))
    text = etree.SubElement(run, TEXT)
    text.text = content


def date_marks(key):
    return (marker(key + ".year") + "年" + marker(key + ".month") + "月"
            + marker(key + ".day") + "日")


class Layout:
    def __init__(self, document):
        self.body = document.find("w:body", NS)
        self.tables = [table.findall("w:tr", NS) for table in self.body.findall("w:tbl", NS)]
        if list(map(len, self.tables)) != [4, 4, 14, 14, 9, 1]:
            raise ValueError("Converted document does not have the registered table structure")
        self.fields = {}

    def field(self, path, label, kind="TEXT", required=False, options=(), condition=None):
        definition = dict(path=path, label=label, type=kind, required=required, options=options)
        if condition:
            definition["when"], definition["equalsValue"] = condition
        previous = self.fields.setdefault(path, definition)
        if previous != definition:
            raise ValueError(f"Conflicting definitions for {path}")

    def text(self, paragraph, key, label, anchor=None, *, path=None, required=False, kind="TEXT", condition=None):
        self.field(path or key, label, kind, required, condition=condition)
        if anchor is None:
            append(paragraph, marker(key))
        else:
            replace(paragraph, re.escape(anchor), anchor + marker(key))

    def checks(self, paragraphs, key, label, choices=YES_NO, *, path=None, required=True,
               multiple=False, condition=None, printed=None):
        self.field(path or key, label, "MULTIPLE" if multiple else "CHOICE", required, choices, condition)
        labels = printed or {option: option + "□" for option in choices}
        # A negative option can contain the positive label, as in 不了解 and 了解.
        for option in sorted(labels, key=lambda item: -len(labels[item])):
            word = labels[option]
            candidates = [item for item in paragraphs if word in "".join(item.xpath(".//w:t/text()", namespaces=NS))]
            if len(candidates) != 1:
                raise ValueError(f"Ambiguous checkbox {word!r} for {key}")
            replacement = (word[:-1] if word.endswith("□") else word) + marker(key, option)
            replace(candidates[0], re.escape(word), replacement)

    def dated(self, paragraph, key, label, *, path=None, required=False, condition=None, before=""):
        self.field(path or key, label, "DATE", required, condition=condition)
        replace(paragraph, re.escape(before) + r"\s*年\s*月\s*日", before + date_marks(key))

    def row(self, table, row, repeat=None):
        element = self.tables[table][row]
        for height in element.findall("w:trPr/w:trHeight", NS):
            if height.get("{" + WORD + "}hRule") == "exact":
                height.set("{" + WORD + "}hRule", "atLeast")
        cells = element.findall("w:tc", NS)
        if repeat:
            append(cells[0].find("w:p", NS), marker("#" + repeat))
        return cells[-1].findall("w:p", NS)

    def people(self, role, natural, organization):
        group = "parties." + role
        path = group + ".*."
        self.field(path + "id", "当事人编号", required=True)
        self.field(path + "kind", "当事人类型", "CHOICE", True, ("natural", "organization"))
        self.field(path + "name", "姓名或名称", required=True)
        self.field(path + "domicile", "住所地", required=True)
        self.field(path + "phone", "联系电话")
        private = (path + "kind", "natural")
        entity = (path + "kind", "organization")
        ordinary = self.row(*natural, repeat=group + ".natural")
        self.text(ordinary[0], ".name", "姓名或名称", "姓名：", path=path + "name", required=True)
        self.checks([ordinary[1]], ".gender", "性别", ("男", "女"),
                    path=path + "gender", condition=private)
        self.dated(ordinary[2], ".birthDate", "出生日期", path=path + "birthDate",
                   before="出生日期：", condition=private)
        for line, field, label, anchor in (
            (2, "ethnicity", "民族", "民族："), (3, "employer", "工作单位", "工作单位："),
            (3, "position", "职务", "职务："), (3, "phone", "联系电话", "联系电话："),
            (4, "domicile", "住所地", "住所地（户籍所在地）："), (4, "residence", "经常居住地", "经常居住地："),
            (5, "idType", "证件类型", "证件类型："), (5, "idNumber", "证件号码", "证件号码："),
        ):
            if field == "idType":
                self.field(path + field, label, "CHOICE", False,
                           ("居民身份证", "护照", "港澳居民来往内地通行证", "台湾居民来往大陆通行证", "其他"), private)
                replace(ordinary[line], re.escape(anchor), anchor + marker("." + field))
            else:
                self.text(ordinary[line], "." + field, label, anchor, path=path + field,
                          required=field == "domicile",
                          condition=None if field in ("domicile", "phone") else private)
        self.text(ordinary[5], ".idTypeNote", "其他证件说明", path=path + "idTypeNote",
                  condition=(path + "idType", "其他"))
        corporate = self.row(*organization, repeat=group + ".organization")
        for line, field, label, anchor, must in (
            (0, "name", "姓名或名称", "名称：", True),
            (1, "domicile", "住所地", "住所地（主要办事机构所在地）：", True),
            (2, "registeredAddress", "注册地或登记地", "注册地 / 登记地：", False),
            (3, "legalRepresentative", "法定代表人或负责人", "法定代表人 / 负责人：", True),
            (3, "legalRepresentativePosition", "法定代表人或负责人职务", "职务：", False),
            (3, "phone", "联系电话", "联系电话：", False),
            (4, "unifiedSocialCreditCode", "统一社会信用代码", "统一社会信用代码：", True),
        ):
            self.text(corporate[line], "." + field, label, anchor, path=path + field, required=must,
                      condition=None if field in ("name", "domicile", "phone") else entity)
        self.checks(corporate[5:10], ".organizationType", "组织类型", ORG_TYPES,
                    path=path + "organizationType", condition=entity)
        self.checks(corporate[10:], ".ownership", "所有制性质", ("国有", "民营", "其他"),
                    path=path + "ownership", condition=entity, printed={"国有": "国有□", "民营": "民营□", "其他": "其他"})
        self.checks(corporate[10:], ".stateOwnership", "国有控股或参股", ("控股", "参股"),
                    path=path + "stateOwnership", condition=(path + "ownership", "国有"))

    def agents(self):
        group = "parties.agents"
        path = group + ".*."
        row = self.row(1, 0, repeat=group)
        self.checks(row, "parties.agentPresence", "是否有委托代理人", ("有", "无"))
        for line, key, label, anchor, must in (
            (1, "name", "代理人姓名", "姓名：", True), (2, "employer", "代理人单位", "单位：", False),
            (2, "position", "代理人职务", "职务：", False), (2, "phone", "代理人联系电话", "联系电话：", True),
        ):
            self.text(row[line], "." + key, label, anchor, path=path + key, required=must)
        self.checks(row, ".authority", "代理权限", ("一般授权", "特别授权"), path=path + "authority")
        self.field(path + "principalRefs", "委托当事人", "REFERENCES", True)
        append(row[-1], marker(".principalRefs.names"))

    def claims(self):
        row = self.row(2, 3)
        self.dated(row[0], "claims.principal.asOfDate", "本金计算截止日期", required=True, before="截至")
        self.text(row[0], "claims.principal.amount", "尚欠本金", "尚欠本金", required=True, kind="AMOUNT")
        self.text(row[1], "claims.principal.currencyNote", "本金的币种及备注")
        row = self.row(2, 4)
        self.dated(row[0], "claims.interest.asOfDate", "利息计算截止日期", required=True, before="截至")
        self.text(row[0], "claims.interest.amount", "尚欠利息", "尚欠利息", required=True, kind="AMOUNT")
        self.text(row[1], "claims.interest.calculation", "利息计算方式", "计算方式：", required=True)
        self.checks([row[2]], "claims.interest.toActualPayment", "是否请求利息至实际清偿")
        row = self.row(2, 5)
        option = "claims.accelerationOrTermination"
        self.checks(row, option + ".presence", "是否要求提前还款或解除合同")
        self.checks(row, option + ".types", "提前还款或解除合同", ("提前还款（加速到期）", "解除合同"),
                    multiple=True, condition=(option + ".presence", "是"))
        for index, key, label, field, anchor in (
            (6, "securityRights", "是否主张担保权利", "content", "内容："),
            (7, "enforcementCosts", "是否主张实现债权的费用", "detail", "明细："),
        ):
            row = self.row(2, index)
            prefix = "claims." + key
            self.checks(row, prefix + ".presence", label)
            self.text(row[0], prefix + "." + field, label[4:] + anchor[:-1], anchor,
                      required=True, condition=(prefix + ".presence", "是"))
        self.checks(self.row(2, 8), "claims.litigationCosts", "是否主张诉讼费用")
        self.text(self.row(2, 9)[0], "claims.otherRequests", "其他请求")
        total = self.row(2, 10)[0]
        self.text(total, "claims.totalAmount", "标的总额", kind="AMOUNT", required=True)
        self.text(total, "claims.totalCurrency", "标的总额币种", required=True)
        self.text(total, "claims.totalCalculation", "标的总额暂计口径")

    def preservation(self):
        row = self.row(2, 12)
        self.checks(row, "jurisdiction.hasAgreement", "有无仲裁或管辖约定", ("有", "无"))
        self.text(row[0], "jurisdiction.contractClause", "仲裁或管辖约定内容", "合同条款及内容：",
                  required=True, condition=("jurisdiction.hasAgreement", "有"))
        row = self.row(2, 13)
        self.checks(row, "preservation.hasPriorPreservation", "是否已诉前保全")
        for idx, key, name, kind in ((0, "court", "保全法院", "TEXT"), (0, "time", "保全时间", "PARTIAL_DATE"),
                                     (1, "caseNo", "保全案号", "TEXT")):
            self.text(row[idx], "preservation." + key, name, name + "：", kind=kind,
                      condition=("preservation.hasPriorPreservation", "是"))

    def facts(self):
        def text(t, r, p, key, label, anchor=None, **options):
            self.text(self.row(t, r)[p], "facts." + key, label, anchor, **options)

        def checks(t, r, key, label, choices=YES_NO, **options):
            self.checks(self.row(t, r), "facts." + key, label, choices, **options)

        for key, label, kind, must in (("name", "合同名称", "TEXT", True), ("number", "合同编号", "TEXT", False),
                                       ("signDate", "合同签订时间", "DATE", False), ("place", "合同签订地点", "TEXT", False)):
            paragraph = self.row(3, 2)[0]
            self.field("facts.contract." + key, label, kind, must)
            append(paragraph, marker("facts.contract." + key + ".labelled"))
        text(3, 3, 0, "contract.lender", "出借人", "出借人：", required=True)
        text(3, 3, 0, "contract.borrower", "借款人", "借款人：", required=True)
        text(3, 4, 0, "loan.agreedAmount", "约定借款金额", "约定：", kind="AMOUNT", required=True)
        text(3, 4, 1, "loan.actualAmount", "实际提供金额", "实际提供：", kind="AMOUNT", required=True)
        checks(3, 4, "loan.provisionMethod", "借款提供方式", ("现金", "转账", "其他"),
               printed={"现金": "现金□", "转账": "转账□", "其他": "其他"})
        text(3, 4, 2, "loan.otherMethod", "其他提供方式", "其他{{facts.loan.provisionMethod=其他}}：", condition=("facts.loan.provisionMethod", "其他"))
        checks(3, 5, "term.isDue", "借款是否到期")
        paragraph = self.row(3, 5)[1]
        self.dated(paragraph, "facts.term.startDate", "约定借款期限起", before="约定期限：")
        self.dated(paragraph, "facts.term.endDate", "约定借款期限止", before="起至")
        paragraph = self.row(3, 6)[0]
        self.field("facts.interest.hasAgreedRate", "是否约定利率", "CHOICE", False, ("有约定利率", "无约定利率"))
        replace(paragraph, "利率□", "利率" + marker("facts.interest.hasAgreedRate", "有约定利率"))
        condition = ("facts.interest.hasAgreedRate", "有约定利率")
        self.field("facts.interest.rate", "约定利率百分值", "RATE", True, condition=condition)
        replace(paragraph, r" +%", marker("facts.interest.rate") + "%")
        self.field("facts.interest.rateUnit", "利率单位", "CHOICE", True, ("年", "季", "月"), condition)
        for unit in ("年", "季", "月"):
            replace(paragraph, unit, unit + marker("facts.interest.rateUnit", unit))
        text(3, 6, 0, "interest.contractClauseNo", "利率合同条款号", "第", condition=condition)
        paragraph = self.row(3, 7)[0]
        self.dated(paragraph, "facts.provision.date", "借款提供日期", required=True)
        self.field("facts.provision.amount", "该日借款提供金额", "AMOUNT", True)
        replace(paragraph, r" +元", marker("facts.provision.amount") + "元")
        methods = ("到期一次性还本付息", "按月计息、到期一次性还本", "按季计息、到期一次性还本",
                   "按年计息、到期一次性还本", "其他")
        checks(3, 8, "repayment.method", "还款方式", methods,
               printed={key: (key if key == "其他" else key + "□") for key in methods})
        text(3, 8, 1, "repayment.otherMethod", "其他还款方式", "其他{{facts.repayment.method=其他}}：",
             condition=("facts.repayment.method", "其他"))
        text(3, 9, 0, "repayment.principalPaid", "已还本金", "已还本金：", kind="AMOUNT")
        text(3, 9, 1, "repayment.interestPaid", "已还利息", "已还利息：", kind="AMOUNT")
        self.dated(self.row(3, 9)[1], "facts.repayment.interestPaidThrough", "还息截止日期", before="还息至")
        checks(3, 10, "overdue.exists", "是否存在逾期还款")
        text(3, 10, 0, "overdue.since", "逾期开始日期", "逾期时间：", kind="DATE", required=True,
             condition=("facts.overdue.exists", "是"))
        checks(3, 11, "securityContract.signed", "是否签订物的担保合同")
        condition = ("facts.securityContract.signed", "是")
        text(3, 11, 0, "securityContract.signDate", "担保合同签订日期", "签订时间：", kind="DATE",
             required=True, condition=condition)
        text(3, 12, 0, "security.guarantor", "担保人", "担保人：", required=True, condition=condition)
        text(3, 12, 0, "security.collateral", "担保物", "担保物：", required=True, condition=condition)
        checks(3, 13, "maximumSecurity.isMaximum", "是否为最高额担保")
        condition = ("facts.maximumSecurity.isMaximum", "是")
        text(3, 13, 1, "maximumSecurity.determinationDate", "担保债权确定日期", "担保债权的确定时间：",
             kind="DATE", required=True, condition=condition)
        text(3, 13, 1, "maximumSecurity.limit", "担保额度", "担保额度：", kind="AMOUNT",
             required=True, condition=condition)
        checks(4, 0, "registration.registered", "是否办理抵押或质押登记")
        checks(4, 0, "registration.type", "登记类型", ("正式登记", "预告登记"),
               condition=("facts.registration.registered", "是"))
        checks(4, 1, "guarantee.signed", "是否签订保证合同")
        condition = ("facts.guarantee.signed", "是")
        text(4, 1, 0, "guarantee.signDate", "保证合同签订日期", "签订时间：", kind="DATE", required=True,
             condition=condition)
        text(4, 1, 0, "guarantee.guarantor", "保证人", "保证人：", required=True, condition=condition)
        text(4, 1, 1, "guarantee.mainContent", "保证合同主要内容", "主要内容：", required=True, condition=condition)
        checks(4, 1, "guarantee.method", "保证方式", ("一般保证", "连带责任保证"), condition=condition)
        checks(4, 2, "otherSecurity.exists", "是否有其他担保方式")
        condition = ("facts.otherSecurity.exists", "是")
        text(4, 2, 0, "otherSecurity.form", "其他担保形式", "形式：", required=True, condition=condition)
        text(4, 2, 0, "otherSecurity.signDate", "其他担保签订日期", "签订时间：", kind="DATE",
             required=True, condition=condition)
        text(4, 3, 0, "otherMatters", "其他需要说明的内容")
        text(4, 4, 0, "basis.contract", "合同约定依据", "合同约定：")
        text(4, 4, 0, "basis.law", "法律规定依据", "法律规定：")
        text(4, 5, 0, "evidenceList", "证据清单")

    def mediation_and_signatures(self, separate_signature_date=False):
        self.checks(self.row(4, 7), "mediation.understandsNonLitigation", "是否了解非诉讼调解",
                    UNDERSTANDING, required=False)
        benefits = self.row(4, 8)
        for index, caption in enumerate(("排期安排", "诉讼费用", "调解组织选择", "调解保密性", "调解协议效力"), 1):
            self.checks([benefits[index * 2 - 1]], f"mediation.benefit{index}", caption, UNDERSTANDING, required=False)
        self.checks(self.row(5, 0), "mediation.willingness", "是否考虑先行调解",
                    ("是", "否", "暂不确定"), required=False,
                    printed={"是": "是□", "否": "否□", "暂不确定": "暂不确定，想要了解更多内容□"})
        signature, = self.body.xpath("w:p[.//w:t[contains(., '具状人')]]", namespaces=NS)
        append(signature, marker("#signatures"))
        self.text(signature, ".signatory", "具状人姓名或名称", "）：", path="signatures.*.signatory", required=True)
        self.field("signatures.*.mode", "签署方式", "CHOICE", False, ("签字", "盖章", "签字并盖章"))
        if separate_signature_date:
            signer = marker(".signatory")
            replace(signature, re.escape(signer), signer + marker(".mode.signatureMode"))
            replace(signature, "日期：", "日期：" + marker(".date"))
            date_text, = signature.xpath("w:r/w:t[starts-with(., '日期：')]", namespaces=NS)
            date_text.addprevious(etree.Element("{" + WORD + "}br"))
        else:
            replace(signature, "日期：", marker(".mode.signatureMode") + "  日期：" + marker(".date"))
        self.field("signatures.*.date", "签署日期", "DATE", True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("original", type=Path, help="Archived original .doc")
    parser.add_argument("converted", type=Path, help="Unmodified DOCX conversion of the original")
    parser.add_argument("output", type=Path, help="Local candidate output directory")
    parser.add_argument("--layout-v2", action="store_true",
                        help="Keep both original party type rows and a separate signature date line")
    args = parser.parse_args()
    if hashlib.sha256(args.original.read_bytes()).hexdigest() != ORIGINAL:
        raise ValueError("The original DOC does not match the registered court file")
    args.output.mkdir(parents=True, exist_ok=True)
    with ZipFile(args.converted) as source:
        document = etree.fromstring(source.read("word/document.xml"))
        layout = Layout(document)
        layout.people("plaintiff", (0, 2), (0, 3))
        layout.agents()
        layout.people("defendant", (1, 1), (1, 2))
        layout.people("thirdParty", (1, 3), (2, 0))
        layout.claims()
        layout.preservation()
        layout.facts()
        layout.mediation_and_signatures(separate_signature_date=args.layout_v2)
        slots = sorted({slot for text in document.xpath("//w:t/text()", namespaces=NS)
                        for slot in MARKER.findall(text)})
        output = args.output / "court-form-candidate.docx"
        with ZipFile(output, "x") as result:
            for name in source.namelist():
                part = ZipInfo(name)
                part.compress_type = ZIP_DEFLATED
                part_data = (etree.tostring(document, xml_declaration=True, encoding="UTF-8", standalone=True)
                             if name == "word/document.xml" else source.read(name))
                result.writestr(part, part_data)
    digest = hashlib.sha256(output.read_bytes()).hexdigest()
    output.rename(output.with_name(digest + ".docx"))
    configuration = {
        "templateId": "d01-private-loan-court-form", "documentType": "D01",
        "versionNo": 2 if args.layout_v2 else 1,
        "source": "无锡市梁溪区人民法院《67类纠纷要素式诉状范本汇总》第2项",
        "applicability": "民间借贷纠纷民事起诉状，待同版专业核验与可信登记",
        "fields": [dict(key=section, required=section in ("parties", "claims", "facts", "signatures"))
                   for section in SECTIONS],
        "sections": list(SECTIONS),
        "layout": {
            "title": "民事起诉状（民间借贷纠纷）", "headings": SECTIONS,
            "courtForm": {"sha256": digest, "slots": slots, "fields": list(layout.fields.values())},
        },
    }
    if args.layout_v2:
        configuration["layout"]["courtForm"]["preservePartyTypeRows"] = True
        configuration["applicability"] = "民间借贷纠纷民事起诉状，适用于本课程项目非商业发布，按 D-33 / D-37 可信登记"
    with (args.output / "D01-private-loan-candidate.json").open("x", encoding="utf-8") as handle:
        json.dump(configuration, handle, ensure_ascii=False, indent=2)
        handle.write("\n")
    print(digest)


if __name__ == "__main__":
    main()
