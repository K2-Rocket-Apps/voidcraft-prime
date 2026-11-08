#!/usr/bin/env python3
"""Judge scripts/survival-crew-gui-smoke.sh from the server and client logs it saved.

Exit 0 only when every assertion holds. The script's own process exit is this judge's exit.
"""

import re
import sys
from pathlib import Path


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8", errors="replace") if path.exists() else ""


def after(text: str, marker: str) -> str:
    at = text.rfind(marker)
    return text[at:] if at >= 0 else ""


def main() -> int:
    report = Path(sys.argv[1] if len(sys.argv) > 1 else "build/reports/runtime/survival-crew-gui")
    boot1 = read(report / "boot1.log")
    boot2 = read(report / "boot2.log")
    client_b = read(report / "client-b.log")
    summary = read(report / "summary.txt")
    removed = after(boot1, "MARKER-removed")
    before_removal = boot1.split("MARKER-removed", 1)[0]
    checks = [
        ("1. the assembler granted the ship", "assembler attributed engine" in boot1),
        ("2. the Captain page invited B", "gui OwnA invite : Invited OwnB as officer." in boot1),
        ("3. the Captain page withdrew B's invite",
            "gui OwnA cancel : Cancelled the invitation for OwnB." in boot1),
        ("4. B was told about the invitation", "crew notice OwnB " in client_b),
        ("5. the toast was drawn for B", "crew toast OwnB " in client_b),
        ("6. B was told again after rejoining", client_b.count("crew notice OwnB ") >= 2),
        ("7. the inbox listed an invitation",
            any(int(count) > 0 for count in re.findall(r"crew inbox OwnB (\d+)", client_b))),
        ("8. B accepted from the inbox", "gui OwnB accept : You joined the crew." in boot1),
        ("9. the Captain page set B's role", "gui OwnA role : Set OwnB to crew." in boot1),
        ("10. B paired", "pairing OwnB voidcraft.transporter.communicator.paired" in boot1),
        ("11. B's paired recall is not refused as unpaired",
            "communicator.paired" in before_removal and (
                "communicator.recalling" in before_removal
                or ("communicator.refused" in before_removal
                    and "communicator_unpaired" not in before_removal))),
        ("12. B paired again after another relog",
            boot1.count("pairing OwnB voidcraft.transporter.communicator.paired") >= 2),
        ("13. the Captain page removed B", "gui OwnA remove : Removed OwnB." in boot1),
        ("14. the old pairing cannot recall",
            "pairing OwnB voidcraft.transporter.communicator.refused "
            "voidcraft.transporter.fault.communicator_unpaired" in removed),
        ("15. a match left A's ownership file unchanged", "OWNERSHIP_UNCHANGED=yes" in summary),
        ("16. the match reached staging", "IDLE -> STAGING" in boot2),
    ]
    failed = 0
    for name, ok in checks:
        print(("PASS " if ok else "FAIL ") + name)
        failed += not ok
    print(f"{len(checks) - failed}/{len(checks)}")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
