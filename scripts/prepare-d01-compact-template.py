"""Derive the D01 compact candidate from the archived court v2 publication assets."""

import argparse
from copy import deepcopy
import hashlib
import json
from pathlib import Path
import shutil
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

from lxml import etree


ARCHIVED_DOCX = "015b20831bcbe09bb0ee466ee55076c6fb57470357843960682f1767d0039b39"
ORIGINAL_DOC = "66a857c5e45ea47b9027000844440527e18fc00f9c0cccafcbf0d44aeff0e686"
TEMPLATE_ID = "d01-private-loan-court-form"
INTEREST_REQUESTED = "claims.interest.requested"
INTEREST_DETAILS = {
    "claims.interest.asOfDate", "claims.interest.amount", "claims.interest.calculation",
    "claims.interest.toActualPayment",
}
OPTIONAL = {
    "parties.plaintiff.*.gender", "parties.defendant.*.gender", "parties.thirdParty.*.gender",
    "parties.agentPresence", "claims.accelerationOrTermination.presence", "claims.securityRights.presence",
    "claims.enforcementCosts.presence", "claims.litigationCosts", "jurisdiction.hasAgreement",
    "preservation.hasPriorPreservation", "facts.contract.name", "facts.term.isDue", "facts.repayment.method",
    "facts.overdue.exists", "facts.securityContract.signed", "facts.maximumSecurity.isMaximum",
    "facts.registration.registered", "facts.guarantee.signed", "facts.otherSecurity.exists",
}
WORD = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
NS = {"w": WORD}
MAIN_PART = "word/document.xml"


def candidate(directory):
    config = json.loads((directory / "D01-private-loan-candidate.json").read_text(encoding="utf-8"))
    form = config["layout"]["courtForm"]
    asset = directory / (ARCHIVED_DOCX + ".docx")
    if (config["documentType"], config["templateId"], config["versionNo"], form["sha256"]) != (
        "D01", TEMPLATE_ID, 2, ARCHIVED_DOCX
    ) or hashlib.sha256(asset.read_bytes()).hexdigest() != ARCHIVED_DOCX:
        raise ValueError("Expected the archived D01 court v2 asset")
    fields = {field["path"]: field for field in form["fields"]}
    if not (OPTIONAL | INTEREST_DETAILS) <= fields.keys() or INTEREST_REQUESTED in fields:
        raise ValueError("Unexpected D01 court v2 field definitions")
    for path in OPTIONAL:
        fields[path]["required"] = False
    for path in INTEREST_DETAILS:
        fields[path].update(when=INTEREST_REQUESTED, equalsValue="是")
    requested = dict(path=INTEREST_REQUESTED, label="是否主张利息", type="CHOICE", required=True, options=["是", "否"])
    position = form["fields"].index(fields["claims.interest.asOfDate"])
    form["fields"].insert(position, requested)
    config["versionNo"] = 3
    config["applicability"] = "民间借贷纠纷民事起诉状（精简填写），适用于本课程项目非商业发布，按 D-33 / D-37 可信登记"
    return config, asset


def original_signature(document, form, separate_date, name_only):
    date, = document.xpath("//w:t[text()='日期：{{.date}}']", namespaces=NS)
    line_break = date.getprevious()
    if line_break is None or line_break.tag != f"{{{WORD}}}br":
        raise ValueError("Expected the archived signature date break")
    if not separate_date:
        date.getparent().remove(line_break)
    signer, = document.xpath("//w:t[contains(text(), '{{.signatory}}{{.mode.signatureMode}}')]", namespaces=NS)
    slot = "{{.mode.signatureMode}}"
    signer.text = signer.text.replace(slot, "" if name_only else "{{.mode.signatureLabel}}")
    if name_only:
        form["slots"].remove(slot)
    else:
        form["slots"][form["slots"].index(slot)] = "{{.mode.signatureLabel}}"


def original_narratives(document, form):
    for section, heading, hint, style_anchor in (
        ("claims", "诉讼请求", "（可完整表述诉讼请求", "{{claims.principal.amount}}"),
        ("facts", "事实与理由", "（可完整表述纠纷涉及的事实与理由", "{{facts.loan.agreedAmount}}"),
    ):
        path = section + ".statement"
        slot = "{{" + path + "}}"
        paragraph, = document.xpath(f"//w:p[w:r/w:t[starts-with(text(), '{hint}')]]", namespaces=NS)
        sample, = document.xpath(f"(//w:r[w:t[contains(text(), '{style_anchor}')]])[1]", namespaces=NS)
        statement = etree.Element(f"{{{WORD}}}p")
        properties = paragraph.find("w:pPr", NS)
        if properties is not None:
            statement.append(deepcopy(properties))
        run = etree.SubElement(statement, f"{{{WORD}}}r")
        style = sample.find("w:rPr", NS)
        if style is not None:
            run.append(deepcopy(style))
        etree.SubElement(run, f"{{{WORD}}}t").text = slot
        paragraph.addnext(statement)
        for height in paragraph.xpath("ancestor::w:tr[1]/w:trPr/w:trHeight[@w:hRule='exact']", namespaces=NS):
            height.set(f"{{{WORD}}}hRule", "atLeast")
        form["fields"].append(dict(path=path, label=heading + "正文", type="TEXT", required=False, options=[]))
        form["slots"].append(slot)

    birthday = "出生日期：{{.birthDate.year}}年{{.birthDate.month}}月{{.birthDate.day}}日"
    births = document.xpath(f"//w:t[text()='{birthday}']", namespaces=NS)
    addresses = document.xpath("//w:t[text()='经常居住地：{{.residence}}']", namespaces=NS)
    borrower, = document.xpath("//w:t[text()='借款人：{{facts.contract.borrower}}']", namespaces=NS)
    if len(births) != 3 or len(addresses) != 3:
        raise ValueError("Expected three natural-person rows from the court original")
    for birthday_text in births:
        birthday_text.text = "出生日期：      {{.birthDate.year}}年        {{.birthDate.month}}月         {{.birthDate.day}}日"
        birthday_text.set("{http://www.w3.org/XML/1998/namespace}space", "preserve")
    for continuation in [*addresses, borrower]:
        continuation.addprevious(etree.Element(f"{{{WORD}}}br"))


def build_original_layout(asset, output, config, include_narratives=False, separate_date=False, name_only=False):
    form = config["layout"]["courtForm"]
    with ZipFile(asset) as source:
        document = etree.fromstring(source.read(MAIN_PART))
        original_signature(document, form, separate_date, name_only)
        if include_narratives:
            original_narratives(document, form)
        with ZipFile(output, "x") as target:
            for name in source.namelist():
                part = ZipInfo(name)
                part.compress_type = ZIP_DEFLATED
                content = (etree.tostring(document, xml_declaration=True, encoding="UTF-8", standalone=True)
                           if name == MAIN_PART else source.read(name))
                target.writestr(part, content)
    digest = hashlib.sha256(output.read_bytes()).hexdigest()
    output.rename(output.with_name(digest + ".docx"))
    config["versionNo"] = 7 if name_only else 6 if separate_date else 5 if include_narratives else 4
    form["sha256"] = digest
    form["slots"].sort()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archived_v2", type=Path)
    parser.add_argument("output", type=Path, help="New local candidate directory")
    layout = parser.add_mutually_exclusive_group()
    layout.add_argument("--original-signature", action="store_true",
                        help="Prepare v4 using the original court signature and date layout")
    layout.add_argument("--original-narratives", type=Path, metavar="COURT_ORIGINAL_DOC",
                        help="Prepare v5 with the two editable statements and the original court layout")
    layout.add_argument("--narratives-with-signature-date-line", type=Path, metavar="COURT_ORIGINAL_DOC",
                        help="Prepare v6 with the original signature date on its own line")
    layout.add_argument("--signature-name-only", type=Path, metavar="COURT_ORIGINAL_DOC",
                        help="Prepare v7 with only the signer's name and a separately laid out date")
    args = parser.parse_args()
    original_doc = args.signature_name_only or args.narratives_with_signature_date_line or args.original_narratives
    config, asset = candidate(args.archived_v2)
    if original_doc is not None and hashlib.sha256(original_doc.read_bytes()).hexdigest() != ORIGINAL_DOC:
        raise ValueError("Expected the registered official D01 .doc")
    args.output.mkdir(parents=True, exist_ok=False)
    if args.original_signature or original_doc is not None:
        build_original_layout(asset, args.output / "court-form-candidate.docx", config, original_doc is not None,
                              args.narratives_with_signature_date_line is not None or args.signature_name_only is not None,
                              args.signature_name_only is not None)
    else:
        shutil.copyfile(asset, args.output / asset.name)
    with (args.output / "D01-private-loan-candidate.json").open("x", encoding="utf-8") as stream:
        json.dump(config, stream, ensure_ascii=False, indent=2)
        stream.write("\n")
    print(config["layout"]["courtForm"]["sha256"])


if __name__ == "__main__":
    main()
