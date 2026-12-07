"""Derive the D01 compact candidate from the archived court v2 publication assets."""

import argparse
import hashlib
import json
from pathlib import Path
import shutil


ARCHIVED_DOCX = "015b20831bcbe09bb0ee466ee55076c6fb57470357843960682f1767d0039b39"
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


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archived_v2", type=Path)
    parser.add_argument("output", type=Path, help="New local candidate directory")
    args = parser.parse_args()
    config, asset = candidate(args.archived_v2)
    args.output.mkdir(parents=True, exist_ok=False)
    with (args.output / "D01-private-loan-candidate.json").open("x", encoding="utf-8") as stream:
        json.dump(config, stream, ensure_ascii=False, indent=2)
        stream.write("\n")
    shutil.copyfile(asset, args.output / asset.name)
    print(ARCHIVED_DOCX)


if __name__ == "__main__":
    main()
