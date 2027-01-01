"""Check the world audit against the reports from one ship engine build."""

import argparse
import csv
import json
from pathlib import Path
import re
import subprocess
import sys
import tempfile


ROOT = Path(__file__).resolve().parents[1]
BOARD = ROOT / "docs/ship-engine-inventory/world-rows.tsv"
REPORTS = ROOT / "build/reports/world-rows"
STAGES = ("run1", "run2", "p7", "p8", "p9", "p10")
FIELDS = "id phases due rig tests defect status scenario".split()


def read_rows(path):
    with path.open(encoding="utf-8", newline="") as stream:
        reader = csv.DictReader(stream, delimiter="\t", quoting=csv.QUOTE_NONE)
        if reader.fieldnames != FIELDS:
            raise ValueError("invalid world row header")
        return list(reader)


def due_by(rows, through):
    stages = STAGES[:STAGES.index(through) + 1]
    return [row for row in rows if row["due"] in stages]


FAMILIES = {"A": 24, "B": 22, "C": 16, "D": 35, "E": 17, "F": 13, "M": 8}
SECOND = {"A23", "B6", "C15", "D35", "E6", "E9", "E16", "F2", "F9"}
LATER = {"E17": "p7", "F12": "p8", "B17": "p9", "E10": "p9", "E12": "p10"}
RIGS = {"build", "server", "two-clients", "graphics", "r710"}
COMMIT = re.compile(r"[0-9a-f]{40}")


def validate(rows):
    missing = {f"{letter}{i}" for letter, n in FAMILIES.items() for i in range(1, n + 1)}
    index = {}
    for row in rows:
        if set(row) != set(FIELDS) or any(not value or value.strip() in {"", "-"} for value in row.values()):
            raise ValueError(f"incomplete world row {row.get('id')}")
        key = row["id"]
        if key not in missing:
            raise ValueError(f"unknown or duplicate world row {key}")
        missing.remove(key)
        due = LATER.get(key, "run2" if key in SECOND else "run1")
        if row["due"] != due or row["rig"] not in RIGS or row["status"] not in {"open", "done"}:
            raise ValueError(f"{key} has invalid due stage, rig or status")
        phases = row["phases"].split(",")
        if not set(phases) <= {str(i) for i in range(1, 11)} or len(set(phases)) != len(phases):
            raise ValueError(f"{key} needs the responsible phases")
        if key in LATER and due[1:] not in phases:
            raise ValueError(f"{key} missing phase {due[1:]}")
        tests = row["tests"].split(",")
        if len(set(tests)) != len(tests) or any(not re.fullmatch(r"[A-Za-z][A-Za-z0-9_.-]*", t) for t in tests):
            raise ValueError(f"{key} needs a name per test")
        index[key] = row
    if missing:
        raise ValueError("missing world rows " + ", ".join(sorted(missing)))
    return index


def unique_fields(pairs):
    obj = {}
    for key, value in pairs:
        if key in obj:
            raise ValueError(f"duplicate JSON field {key}")
        obj[key] = value
    return obj


def write_report(folder, rig, commit, results):
    """Replace one rig's complete results, retaining failures and skips for the checker."""
    if rig not in RIGS or not COMMIT.fullmatch(commit):
        raise ValueError("unknown rig or incomplete build commit")
    data = json.dumps({"commit": commit, "rig": rig, "results": list(results)}, indent=2)
    folder.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=folder, prefix=rig + "-", delete=False) as stream:
        path = Path(stream.name)
    try:
        path.write_text(data + "\n", encoding="utf-8")
        path.replace(folder / (rig + ".json"))
    finally:
        path.unlink(missing_ok=True)


def read_report(path, commit, index):
    report = json.loads(path.read_text(encoding="utf-8"), object_pairs_hook=unique_fields)
    if not isinstance(report, dict) or not isinstance(report.get("results"), list):
        raise ValueError(f"{path} needs a results list")
    rig = path.stem
    if rig not in RIGS or report.get("rig") != rig:
        raise ValueError(f"{path} has an unknown or mismatched rig")
    if report.get("commit") != commit:
        raise ValueError(f"{rig} report is not from commit {commit}")
    found = set()
    for result in report["results"]:
        if not isinstance(result, dict) or not isinstance(result.get("row"), str):
            raise ValueError(f"{path} has a result without a row")
        key = result["row"]
        row = index.get(key)
        if row is None or row["rig"] != rig:
            raise ValueError(f"{key} is not assigned to rig {rig}")
        test = result.get("test")
        if test not in row["tests"].split(","):
            raise ValueError(f"{key} has an unexpected test {test}")
        if (key, test) in found:
            raise ValueError(f"duplicate result for {key} {test}")
        if result.get("normal") != "passed":
            raise ValueError(f"{key} {test} did not pass on {rig}")
        if result.get("planted") != "failed" or result.get("defect") != row["defect"]:
            raise ValueError(f"{key} {test} did not expose the listed defect")
        found.add((key, test))
    return found


def check(rows, reports, commit, through=None):
    index = validate(rows)
    if not COMMIT.fullmatch(commit):
        raise ValueError("expected a full build commit")
    found = set()
    for path in sorted(reports.glob("*.json")):
        found.update(read_report(path, commit, index))
    required = {row["id"] for row in rows if row["status"] == "done"}
    if through:
        required.update(row["id"] for row in due_by(rows, through))
    missing = [f"{key} {test} on {row['rig']}" for key, row in index.items() if key in required
               for test in row["tests"].split(",") if (key, test) not in found]
    if missing:
        raise ValueError("missing world checks\n" + "\n".join(missing))
    return len(required)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--through", choices=STAGES, help="also require every check due by this stage")
    parser.add_argument("--reports", type=Path, default=REPORTS)
    args = parser.parse_args()
    try:
        rows = read_rows(BOARD)
        head = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()
        count = check(rows, args.reports, head, args.through)
    except (OSError, ValueError, subprocess.CalledProcessError, csv.Error) as error:
        print(error, file=sys.stderr)
        return 1
    print(f"{len(rows)} world rows, {count} required rows verified for {head}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
