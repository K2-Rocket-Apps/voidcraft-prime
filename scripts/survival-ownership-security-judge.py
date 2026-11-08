#!/usr/bin/env python3
"""Judge scripts/survival-ownership-security-smoke.sh from the server logs it kept.

Each of the fifteen checks is PASS or FAIL. The process exits 0 only when every one passes.
Removal revokes the pairing at once, so the old recall is refused as unpaired rather than as a live
pairing whose holder is no longer crew.
Usage: scripts/survival-ownership-security-judge.py <report-dir>
"""

import pathlib
import sys


def main() -> int:
    report = pathlib.Path(sys.argv[1])
    boot1 = (report / "boot1.log").read_text(encoding="utf-8", errors="replace")
    boot2 = (report / "boot2.log").read_text(encoding="utf-8", errors="replace")
    client_a = (report / "client-a.log").read_text(encoding="utf-8", errors="replace")
    client_b = (report / "client-b.log").read_text(encoding="utf-8", errors="replace")
    summary = (report / "summary.txt").read_text(encoding="utf-8", errors="replace")
    checks = [
        ("1. both clients joined", "OwnA joined the game" in boot1 and "OwnB joined the game" in boot1
            and "OWN harness installed" in client_a and "OWN harness installed" in client_b),
        ("2. A owns a ship by assembling it",
            "command OwnA :" in section(boot1, "MARKER-assembled", "MARKER-stranger")
            and " owner" in section(boot1, "MARKER-assembled", "MARKER-stranger")),
        ("3. B starts with no membership", "You are not a member of a ship here." in after(boot1, "MARKER-stranger")),
        ("4. B cannot pair, use a station, or edit the hull",
            ("pairing OwnB voidcraft.transporter.communicator.refused "
             "voidcraft.transporter.fault.not_crew") in section(
                boot1, "MARKER-stranger", "MARKER-invited")
            and "refused station OwnB" in section(boot1, "MARKER-stranger", "MARKER-invited")
            and "refused hull OwnB" in section(boot1, "MARKER-stranger", "MARKER-invited")),
        ("5. A invites B as officer", "command OwnA : Invited OwnB as officer." in boot1),
        ("6. B accepts", "command OwnB : You joined the crew." in boot1),
        ("7. officer may take the helm and may not take the captain's chair",
            "allowed station OwnB" in section(boot1, "MARKER-joined", "MARKER-removed")
            and "HELM" in section(boot1, "MARKER-joined", "MARKER-removed")
            and "refused station OwnB" in section(boot1, "MARKER-joined", "MARKER-removed")
            and "CAPTAIN" in section(boot1, "MARKER-joined", "MARKER-removed")),
        ("8. B can pair", "pairing OwnB voidcraft.transporter.communicator.paired" in section(
            boot1, "MARKER-joined", "MARKER-removed")),
        ("9. A removes B", "command OwnA : Removed OwnB." in boot1),
        ("10. the next station use is refused",
            "refused station OwnB" in after(boot1, "MARKER-removed")),
        ("11. the old pairing cannot recall",
            "pairing OwnB voidcraft.transporter.communicator.refused "
            "voidcraft.transporter.fault.communicator_unpaired" in after(boot1, "MARKER-removed")),
        ("12. B's open station session on A's ship is closed",
            "closed session " in section(boot1, "MARKER-removed", "MARKER-second")),
        ("13. B's own ship still accepts B",
            "assembler attributed engine" in after(boot1, "MARKER-second")
            and "OwnB owner" in after(boot1, "MARKER-second")
            and "refused hull OwnB" not in after(boot1, "MARKER-second")),
        ("14. a restart keeps the same membership",
            "command OwnA :" in boot2 and " owner" in boot2 and "command OwnB :" in boot2),
        ("15. a Fleet Battle uses match crew and leaves A's ownership file unchanged",
            "IDLE -> STAGING" in boot2 and "OWNERSHIP_UNCHANGED=yes" in summary),
    ]
    failed = 0
    for name, ok in checks:
        print(("PASS " if ok else "FAIL ") + name)
        if not ok:
            failed += 1
    print(f"{len(checks) - failed}/{len(checks)} passed")
    return 1 if failed else 0


def after(text: str, marker: str) -> str:
    at = text.find(marker)
    return text[at:] if at >= 0 else ""


def section(text: str, start: str, end: str) -> str:
    body = after(text, start)
    stop = body.find(end)
    return body if stop < 0 else body[:stop]


if __name__ == "__main__":
    sys.exit(main())
