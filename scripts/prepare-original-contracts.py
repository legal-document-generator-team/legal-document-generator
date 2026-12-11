"""Prepare the D09 and D10 v3 candidates from the registered public originals."""

import argparse
from copy import deepcopy
import hashlib
import json
from pathlib import Path
import re
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

from lxml import etree


WORD = "{http://schemas.openxmlformats.org/wordprocessingml/2006/main}"
SPACE = "{http://www.w3.org/XML/1998/namespace}space"
MAIN = "word/document.xml"
CORE = "docProps/core.xml"
D09_SOURCE = "5ba94142afa49a1f76d55cb1c1be2bdef91b6d3a2970e2c8198bcda3fffa594c"
D09_WORD = "126a32485737700094fabc013e4845e7eed8e276f672db546f90515e6302e56c"
D10_SOURCE = "b61d8b900d9841b9a60604723e37c7dee23accd082bd8fd8d92f0de486a39075"
YES_NO = ("是", "否")


def tag(name):
    return WORD + name


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def printed(node):
    return "".join(item.text or "" for item in node.iter(tag("t"))).strip()


def mark(text, key, original="", option=None):
    text.set(SPACE, "preserve")
    name = key if option is None else f"{key}={option}"
    text.text = "{{" + name + "}}" + original


def insert_after(paragraph, anchor, keys):
    """Insert a field after each occurrence, using the exact anchor run style."""
    occurrences = [item for item in paragraph.iter(tag("t")) if anchor in (item.text or "")]
    if len(occurrences) != 1:
        raise ValueError(f"Expected one anchor run for {anchor}")
    item = occurrences[0]
    pieces = item.text.split(anchor)
    if len(pieces) != len(keys) + 1:
        raise ValueError(f"Unexpected occurrence count for {anchor}")
    item.text = pieces[0] + anchor
    last = item
    for index, (key, remainder) in enumerate(zip(keys, pieces[1:])):
        slot = etree.Element(tag("t"))
        mark(slot, key)
        last.addnext(slot)
        last = etree.Element(tag("t"), {SPACE: "preserve"})
        last.text = remainder + (anchor if index < len(keys) - 1 else "")
        slot.addnext(last)


def blanks(paragraph):
    groups = []
    current = []
    for item in paragraph.iter(tag("t")):
        value = item.text or ""
        underline = item.getparent().find(f"{tag('rPr')}/{tag('u')}")
        if underline is not None and underline.get(tag("val")) == "single" and not value.strip(" _＿　\t"):
            if not current:
                groups.append(current)
            current.append(item)
        elif value.strip():
            current = []
    return groups


def box_slots(paragraph, selections):
    choices = iter(selections)
    try:
        for node in list(paragraph.iter(tag("t"), tag("sym"))):
            if node.tag == tag("sym"):
                slot = etree.Element(tag("t"))
                key, option = next(choices)
                mark(slot, key, option=option)
                node.addprevious(slot)
                continue
            pieces = (node.text or "").split("□")
            if len(pieces) == 1:
                continue
            node.text = pieces[0]
            node.set(SPACE, "preserve")
            last = node
            for piece in pieces[1:]:
                key, option = next(choices)
                slot = etree.Element(tag("t"))
                mark(slot, key, "□", option)
                last.addnext(slot)
                last = etree.Element(tag("t"), {SPACE: "preserve"})
                last.text = piece
                slot.addnext(last)
        if next(choices, None) is not None:
            raise ValueError("Unused checkbox binding")
    except StopIteration as failure:
        raise ValueError("Unmapped checkbox") from failure


class Form:
    def __init__(self, body):
        self.body = list(body)
        self.fields = {}
        self.labels = {}
        self.narrative = None

    def field(self, key, group, label, options=()):
        required = label.endswith("*")
        label = label.rstrip("*")
        self.labels[key] = label
        field = dict(key=key, required=required, group=group, hint=f"{group} · {label}")
        if options:
            field["options"] = list(options)
        if key in self.fields:
            raise ValueError(f"Duplicate form field {key}")
        self.fields[key] = field
        return key

    def fill_blanks(self, paragraph, prefix, group, labels):
        groups = blanks(paragraph)
        if len(groups) != len(labels):
            raise ValueError(f"Unexpected blank count for {prefix}: {len(groups)} != {len(labels)}")
        for index, (items, label) in enumerate(zip(groups, labels), 1):
            key = self.field(f"{prefix}f{index}", group, label)
            for offset, item in enumerate(items):
                mark(item, f"~{key}" if offset else key, item.text or "")
        return [f"{prefix}f{index}" for index in range(1, len(labels) + 1)]

    def line(self, number, group, labels="", choices=()):
        paragraph = self.body[number]
        keys = self.fill_blanks(paragraph, f"p{number}", group, labels.split("|") if labels else [])
        self.boxes(paragraph, f"p{number}", group, choices)
        return keys

    def boxes(self, paragraph, prefix, group, choices):
        bindings = []
        for index, (label, options) in enumerate(choices, 1):
            selection = options + ("不适用",) if options == ("选用",) else options
            key = self.field(f"{prefix}x{index}", group, label, selection)
            bindings.extend((key, option) for option in options)
        if bindings:
            box_slots(paragraph, bindings)

    def inline(self, number, anchor, group, *labels):
        keys = [self.field(f"p{number}i{index}", group, label) for index, label in enumerate(labels, 1)]
        insert_after(self.body[number], anchor, keys)

    def empty_cell(self, cell, key, group, label):
        paragraph = cell.find(tag("p"))
        run = etree.SubElement(paragraph, tag("r"))
        properties = paragraph.find(f"{tag('pPr')}/{tag('rPr')}")
        if properties is not None:
            run.append(deepcopy(properties))
        mark(etree.SubElement(run, tag("t")), self.field(key, group, label))


def rows(form, index):
    return form.body[index].findall(tag("tr"))


def cells(row):
    return row.findall(tag("tc"))


def keep_signature_row(row):
    properties = row.find(tag("trPr"))
    if properties is None:
        properties = etree.Element(tag("trPr"))
        row.insert(0, properties)
    if properties.find(tag("cantSplit")) is None:
        existing_height = properties.find(tag("trHeight"))
        if existing_height is None:
            etree.SubElement(properties, tag("cantSplit"))
        else:
            existing_height.addprevious(etree.Element(tag("cantSplit")))


def fields(form, group, mapping):
    for number, labels in mapping.items():
        form.line(number, group, labels)


def check(label):
    return (label, ("选用",))


def d09(form, preserve_signature_pagination=False, keep_delivery_lines=False):
    group = "封面"
    form.inline(0, "合同编号：", group, "合同编号")
    fields(form, group, {6: "买受人*", 8: "出卖人*", 12: "签订年|签订月|签订日", 13: "签订地点"})
    header, first, second, total = rows(form, 34)
    titles = ("序号", "名称", "商标", "规格型号", "生产厂家", "计量单位", "数量", "单价", "总额", "交货期限", "备注")
    for index, cell in ((7, cells(header)[7]), (8, cells(header)[8])):
        for offset, paragraph in enumerate(cell.findall(tag("p"))):
            if not any(t.tag == tag("sym") or "□" in (t.text or "") for t in paragraph.iter(tag("t"), tag("sym"))):
                continue
            # The original taxes share a single choice across two separate paragraphs.
            key = f"tax{index}"
            if key not in form.fields:
                form.field(key, "标的物计价", f"{titles[index]}税费口径", ("含税", "不含税"))
            option = "不含税" if "不含税" in printed(paragraph) else "含税"
            box_slots(paragraph, [(key, option)])
    prototype = deepcopy(second)
    for row_number in range(1, 26):
        row = first if row_number == 1 else second if row_number == 2 else deepcopy(prototype)
        if row_number > 2:
            total.addprevious(row)
        row_group = f"标的物第 {row_number} 行"
        for column, (cell, label) in enumerate(zip(cells(row), titles, strict=True), 1):
            form.empty_cell(cell, f"goods{row_number}c{column}", row_group,
                            label + ("*" if row_number == 1 and column == 2 else ""))
        if row_number > 2:
            run = cells(row)[0].find(tag("p")).findall(tag("r"))[-1]
            mark(etree.SubElement(run, tag("t")), f"#extra{row_number}")
    total_paragraph = cells(total)[0].find(tag("p"))
    form.fill_blanks(total_paragraph, "total", "标的物合计",
                     "佰万位|拾万位|万位|仟位|佰位|拾位|元位|角位|分位|金额（元）".split("|"))

    for number, label in ((36, "质量标准"), (37, "技术要求"), (38, "其他要求")):
        form.line(number, "质量标准、技术要求", label, (check(label),))
    for number, label in ((40, "送货费"), (41, "安装费"), (42, "其他费用")):
        detail = ("费用名称|" if number == 42 else "") + f"{label}承担人|{label}金额（元）"
        form.line(number, "费用", detail, (check(label),))
    form.line(43, "费用", "合同总额（元）*", (("增值税", ("含", "不含")),))
    for number, label in ((45, "包装标准"), (46, "包装物的提供"), (47, "包装物的回收")):
        form.line(number, "包装", label, (check(label),))
    form.line(50, "附随品", "名称、规格、数量和交付方式")
    form.line(52, "结算", "一次性付款的其他时间",
              (check("一次性付款"), ("一次性付款时间", ("签约时", "交货时", "其他"))))
    for number, label, details in (
        (53, "分期付款", "分期期数|首付款时间|首付款（元）|余款支付安排"),
        (54, "预付款", "签约预付款（元）|预付款方式的余款（元）|余款付清时间"),
        (55, "定金", "签约定金（元）|定金方式的余款（元）|余款付清时间"),
    ):
        form.line(number, "结算", details, (check(label),))
    form.line(57, "发票", "开票期限（日）")
    form.line(59, "损耗", "合理损耗标准及计算方法")
    form.line(61, "交付", choices=(("交付方式*", ("买受人自提", "出卖人送货")),))
    form.line(62, "交付", "分批交付安排", (("交付批次", ("一次性交付", "分批交付")),))
    if keep_delivery_lines:
        paragraph = form.body[62]
        keep_lines = paragraph.find(tag("pPr")).find(tag("keepLines"))
        if keep_lines is None:
            raise ValueError("Expected the archived delivery paragraph pagination setting")
        keep_lines.set(tag("val"), "1")
        blank, = [node for node in paragraph.iter(tag("t")) if (node.text or "").startswith("{{p62f1}}")]
        spacer = etree.Element(tag("t"))
        spacer.set("{http://www.w3.org/XML/1998/namespace}space", "preserve")
        spacer.text = "　"
        blank.addprevious(spacer)
    fields(form, "交付", {63: "运输方式", 64: "交货时间*", 65: "交货地点"})
    fields(form, "检验", {67: "其他检验标准", 68: "检验期限（日）*|通知期限（日）",
                         69: "检验地点", 70: "鉴定费用承担人"})
    ownership = form.field("ownership", "所有权转移", "转移方式", ("按时点", "其他"))
    for number, label, option in ((72, "其他转移时点", "按时点"), (73, "其他转移约定", "其他")):
        form.line(number, "所有权转移", label)
        box_slots(form.body[number], [(ownership, option)])
    form.line(75, "风险承担", "毁损、灭失风险承担")
    fields(form, "安装调试", {77: "安装与调试安排", 78: "安装调试期限（日）"})
    form.line(82, "质量保证", "质保期（月）|服务响应期限（小时）")
    fields(form, "违约责任", {85: "出卖人迟延日违约金（‰）|解除期限（日）|解除违约金（‰）",
                              93: "买受人逾期付款日违约金（‰）|逾期付款解除期限（日）",
                              94: "分期款催告期限（日）", 95: "逾期提货日违约金（‰）|逾期提货解除期限（日）"})
    dispute = form.field("dispute", "争议解决", "争议解决方式", ("诉讼", "仲裁"))
    for number, label, option in ((98, "人民法院", "诉讼"), (99, "仲裁委员会", "仲裁")):
        form.line(number, "争议解决", label)
        box_slots(form.body[number], [(dispute, option)])
    form.narrative, = form.line(101, "其他约定事项", "其他约定事项")
    form.line(103, "合同生效", "生效年|生效月|生效日", (("生效时间", ("签名盖章之日", "约定日期")),))
    form.line(105, "合同份数", "总份数|买受人持有份数|出卖人持有份数")
    signature_row, = rows(form, 107)
    if not preserve_signature_pagination:
        keep_signature_row(signature_row)
    for index, cell in enumerate(cells(signature_row), 1):
        party = "买受人" if index == 1 else "出卖人"
        paragraphs = cell.findall(tag("p"))
        for paragraph_number, anchor, label in (
            (1, ": ", "统一社会信用代码"), (2, "（", "法定代表人"), (3, "（", "委托代表人"),
            (4, "地址：", "地址"), (5, "电话：", "电话"), (6, "开户银行：", "开户银行"), (7, "账号：", "账号"),
        ):
            insert_after(paragraphs[paragraph_number], anchor,
                         [form.field(f"party{index}f{paragraph_number}", f"{party}签署区", label)])


def d10(form, omit_sample_subtitle=False):
    if omit_sample_subtitle:
        subtitles = []
        for paragraph in (paragraph for block in form.body for paragraph in block.iter(tag("p"))):
            texts = list(paragraph.iter(tag("t")))
            if "".join(node.text or "" for node in texts).strip() == "（示范文本）":
                subtitles.append(texts)
        if len(subtitles) != 2:
            raise ValueError("Expected the two standalone D10 sample subtitles")
        for texts in subtitles:
            for node in texts:
                node.text = None
    for start, group in ((46, "甲方"), (57, "乙方")):
        form.line(start, group, f"{group}姓名或名称*")
        form.line(start + 1, group, "其他证件类型",
                  (("证件类型", ("居民身份证", "护照", "统一社会信用代码", "其他")),))
        fields(form, group, {start + 2: "证件号码", start + 3: "住所地", start + 4: "法定代表人|委托代理人",
                             start + 5: "联系人|联系电话", start + 6: "联系地址", start + 7: "邮政编码|电子邮箱"})
    group = "房屋基本状况"
    form.line(69, group, "房屋地址*")
    form.line(70, group, "房屋所有权人|其他出租身份|其他权属证明|权属证明编号",
              (("甲方的出租身份", ("所有权人", "购房人", "使用权人", "其他")),
               ("权属证明", ("房屋所有权证", "不动产权证书", "房屋买卖合同", "房屋租赁合同", "其他"))))
    form.line(71, group, "建筑面积（平方米）|抵押权人", (("是否设定抵押权", YES_NO),))
    form.line(72, group, "室数|厅数|卫数|厨数|朝向|其他装修情况",
              (("装修情况", ("毛坯", "简装", "精装", "其他")),))
    form.line(73, group, "车库或车位位置", (("是否配套车库或车位", YES_NO), ("是否一并出租", YES_NO)))
    form.line(74, group, "其他房屋状况")
    form.line(76, "租赁用途", "租赁用途*")
    form.line(78, "转租", choices=(("是否同意转租", YES_NO),))
    form.line(81, "转租", "其他解除条件", (("发现擅自转租后的解除条件", ("随时", "六个月内", "其他")),))
    form.line(83, "租赁期间",
              "租赁起始年*|租赁起始月*|租赁起始日*|租赁结束年*|租赁结束月*|租赁结束日*|"
              "免租天数|免租起始年|免租起始月|免租起始日|免租结束年|免租结束月|免租结束日",
              (("是否有免租期", YES_NO),))
    form.line(85, "租赁期间", "提前通知续租的天数")
    form.line(87, "租金", "月租金（元）*|月租金大写|税费", (("租金是否含税费", ("包含", "不包含")),))
    form.line(88, "租金", "其他支付周期", (("支付周期", ("月", "季度", "半年", "年", "一次性", "其他")),))
    fields(form, "租金", {90: "首期租金支付时间", 91: "剩余每期租金支付时间", 93: "账户户名",
                        94: "银行账号", 95: "开户行", 96: "车位月租金（元）|车位租金大写|车位租金支付时间",
                        97: "逾期付款解除期限（天）"})
    form.line(99, "押金", "押金（元）|押金大写")
    form.line(101, "押金", choices=(("押金是否计息", ("计息", "不计息")),))
    expenses = ("物业费", "水费", "电费", "电话费", "电视收视费", "网络使用费", "供暖费", "燃气费",
                "停车管理费", "卫生费", "公共部位电费", "其他")
    for number, party in ((104, "甲方"), (105, "乙方")):
        form.line(number, f"{party}承担的费用", "其他费用说明", tuple(check(label) for label in expenses))
    form.line(107, "费用承担", "催告后仍未缴纳的期限（天）",
              (check("乙方自行缴纳并从租金抵扣"), check("乙方向甲方催告")))
    form.line(108, "费用承担", "押金补足期限（天）")
    form.line(110, "交付与返还", "交付年|交付月|交付日|其他交付时间|迟延交房解除期限（日）",
              (("交付时间*", ("合同成立之日", "约定日期", "其他")),))
    form.line(113, "交付与返还", "逾期返还违约金标准")
    form.line(117, "房屋使用", choices=(("是否同意装修", YES_NO),))
    form.line(118, "房屋使用", "装修其他处理方式",
              (("到期装修处理方式", ("乙方拆除并恢复原状", "折价归甲方", "无偿归甲方", "其他")),))
    form.line(125, "房屋维修", choices=(("乙方能否自行维修", YES_NO),))
    form.line(129, "优先购买权", "房屋出售提前通知期限（日）")
    form.line(131, "保密", "其他保密信息")
    fields(form, "违约责任", {151: "提前收房或退租的提前通知期限（日）|提前收房或退租的违约金标准",
                              152: "甲方迟延交付标准|甲方迟延返还押金或租金标准",
                              154: "乙方逾期支付租金、押金或费用标准"})
    form.line(153, "违约责任", "乙方迟延返还责任标准|乙方迟延返还且未付租金期限（月）",
              (("甲方能否自行收房并处置物品", YES_NO),))
    form.line(156, "违约责任", choices=(("损失赔偿额是否包括约定期限的租金", YES_NO),))
    fields(form, "合同变更与终止", {173: "恢复原状期限（日）", 174: "其他终止情形"})
    form.line(177, "不可抗力", "提供证明材料期限（日）")
    form.line(182, "通知与送达", "书面通知联系方式变更期限（日）")
    dispute = form.field("dispute", "争议解决", "争议解决方式", ("1", "2"))
    group, = blanks(form.body[185])
    for offset, item in enumerate(group):
        mark(item, f"~{dispute}" if offset else dispute, item.text or "")
    form.fields[dispute]["hint"] = "1 为诉讼，2 为仲裁"
    fields(form, "争议解决", {186: "人民法院", 187: "仲裁委员会"})
    form.line(193, "合同份数", "总份数|甲方持有份数|乙方持有份数")
    form.narrative, = form.line(195, "其他约定事项", "其他约定事项")
    for first, group in ((200, "主合同签署区"), (213, "交割单签署区")):
        form.inline(first, "：", group, "甲方签署人", "乙方签署人")
        form.inline(first + 1, "：", group, "甲方法定代表人", "乙方法定代表人")
        form.inline(first + 2, "：", group, "甲方委托代理人", "乙方委托代理人")
        date = form.body[first + 3]
        date_text, = date.iter(tag("t"))
        for part, party in enumerate(("甲方", "乙方")):
            for character in "年月日":
                occurrence = list(re.finditer(r" +(?=" + character + ")", date_text.text))[part]
                key = form.field(f"p{first + 3}f{part}{'年月日'.index(character)}", group, f"{party}签署{character}")
                begin = max(occurrence.start(), occurrence.end() - 3)
                date_text.text = date_text.text[:begin] + "{{" + key + "}}" + date_text.text[begin:]
        # Split date blanks into independent runs so unfilled spaces retain the original layout.
        segments = re.split(r"(\{\{[a-zA-Z0-9]+}} +)", date_text.text)
        date_text.text = segments.pop(0)
        last = date_text
        for segment in segments:
            item = etree.Element(tag("t"), {SPACE: "preserve"})
            item.text = segment
            last.addnext(item)
            last = item
    form.inline(207, "：", "交割单信息", "交割房屋坐落")
    form.inline(208, "：", "交割单信息", "交割房屋权属证号")
    inventory = rows(form, 211)
    for first, end in ((0, 16), (16, 29), (29, 46), (46, 57), (57, 68), (68, 77), (77, 84)):
        room = printed(inventory[first])
        headings = [printed(cell) for cell in cells(inventory[first + 1])]
        for index in range(first + 2, end):
            row = cells(inventory[index])
            item = printed(row[0])
            group = f"交割单 · {room}"
            for column, cell in enumerate(row):
                if column == 0 and item:
                    continue
                description = item or f"第 {index - first - 1} 项"
                form.empty_cell(cell, f"inventory{index}c{column}", group, f"{description} · {headings[column]}")


def prepare(baseline, configuration, build_form, output, version=3):
    with ZipFile(baseline) as source:
        document = etree.fromstring(source.read(MAIN))
        form = Form(document.find(tag("body")))
        build_form(form)
        staged = output / f"{configuration['documentType']}-candidate.docx"
        with ZipFile(staged, "x") as target:
            for name in source.namelist():
                part = ZipInfo(name)
                part.compress_type = ZIP_DEFLATED
                payload = (etree.tostring(document, xml_declaration=True, encoding="UTF-8", standalone=True)
                           if name == MAIN else source.read(name))
                if name == CORE:
                    core = etree.fromstring(payload)
                    for editor in core.findall("{http://schemas.openxmlformats.org/package/2006/metadata/core-properties}lastModifiedBy"):
                        core.remove(editor)
                    payload = etree.tostring(core, xml_declaration=True, encoding="UTF-8", standalone=True)
                target.writestr(part, payload)
    digest = sha(staged)
    staged.rename(output / f"{digest}.docx")
    old_layout = configuration["layout"]
    configuration.update(versionNo=version, fields=list(form.fields.values()), sections=list(form.fields),
                         layout=dict(title=old_layout["title"], headings=form.labels, narrativeSection=form.narrative,
                                     contractDocxSha256=digest, originalContract=True))
    with (output / f"{configuration['documentType']}-original-v{version}.json").open("x", encoding="utf-8") as target:
        json.dump(configuration, target, ensure_ascii=False, indent=2)
        target.write("\n")
    print(configuration["documentType"], digest, len(form.fields))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("d09_wps", type=Path)
    parser.add_argument("d09_word_baseline", type=Path)
    parser.add_argument("d10_original", type=Path)
    parser.add_argument("output", type=Path)
    edition = parser.add_mutually_exclusive_group()
    edition.add_argument("--polished-display", action="store_true",
                         help="Generate D09 v5 and D10 v4 with the selected presentation corrections")
    edition.add_argument("--preserve-d09-pagination", action="store_true",
                        help="Generate D09 v4 with the original signature row pagination")
    args = parser.parse_args()
    for file, expected in ((args.d09_wps, D09_SOURCE), (args.d09_word_baseline, D09_WORD),
                           (args.d10_original, D10_SOURCE)):
        if sha(file) != expected:
            raise ValueError(f"Unexpected source file digest for {file.name}")
    configs = Path(__file__).resolve().parents[1] / "server/src/main/resources/templates"
    args.output.mkdir(parents=True, exist_ok=False)
    for name, baseline, renderer in (("D09", args.d09_word_baseline, d09), ("D10", args.d10_original, d10)):
        configuration = json.loads((configs / f"{name}-formal-v2.json").read_text(encoding="utf-8"))
        if args.polished_display:
            if name == "D09":
                prepare(baseline, configuration, lambda form: d09(form, True, True), args.output, version=5)
            else:
                prepare(baseline, configuration, lambda form: d10(form, True), args.output, version=4)
        elif name == "D09" and args.preserve_d09_pagination:
            prepare(baseline, configuration, lambda form: d09(form, preserve_signature_pagination=True),
                    args.output, version=4)
        else:
            prepare(baseline, configuration, renderer, args.output)


if __name__ == "__main__":
    main()
