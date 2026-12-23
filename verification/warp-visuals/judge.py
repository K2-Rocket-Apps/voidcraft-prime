#!/usr/bin/env python3
"""PASS or FAIL for one run of capture.sh, from the server's and the client's own logs; and the pictures put away.

judge.py <report folder> <screenshots> <evidence folder> <the poses' control file> <pose pattern> <live 0|1>
"""
import re
import shutil
import sys
from pathlib import Path


def judge(report, shots, evidence, control, pattern, live):
    client = (report / "client.log").read_text(encoding="utf-8", errors="replace")
    server = (report / "server.log").read_text(encoding="utf-8", errors="replace")
    lines, failed = [], 0

    def check(name, ok, detail=""):
        nonlocal failed
        failed += 0 if ok else 1
        lines.append(f"{'PASS' if ok else 'FAIL'} {name}{': ' + str(detail) if detail != '' else ''}")

    names = set()
    if pattern != "off":
        names = set(re.findall(r"^\d+ shot (\S+)", control.read_text(), re.M))
        frames = {m[1]: m for m in re.finditer(r"FRAME (\S+) stage=(\w+) alpha=([\d.]+) deep=([\d.]+) room=([\d.]+)"
                                               r" mean=\(([\d.,]+)\) lit=([\d.]+)", client)}
        check("every pose was photographed", names and names == set(frames), f"{len(frames)} of {len(names)}")
        blank = [name for name, m in frames.items() if float(m[7]) < .002 and "silence" not in name]
        check("no pose is blank", not blank, blank or "")
        wrong = [name for name, m in frames.items() if m[2] != (
            "NONE" if name.startswith(("before", "after")) else "CHARGE" if "charge" in name else
            "SPIN" if "spin" in name else "EXIT" if "exit" in name else "TRANSIT")]
        check("every pose shows the stage it was asked for", not wrong, wrong or "")
        check("the witness did every line", "-> FAILED" not in client and "-> UNKNOWN" not in client)
        maps = dict(re.findall(r"LIGHTMAP (\w+) (sum=\d+ hash=-?\d+)", client))
        check("the light map is the very same after as before",
              "before" in maps and maps["before"] == maps.get("after"), maps)
    errors = sorted(set(re.findall(r"GLERROR (.*)", client)))
    check("no OpenGL error", not errors, errors[:5] or "")
    refused = re.findall(r"The warp's .*(?:did not load|failed).*", client)
    check("every warp shader loaded and drew", not refused, refused[:3] or "")
    if live:
        for stage in ("WARP-ENGAGE", "WARP-DEPART", "WARP-ARRIVE"):
            check(f"server: {stage}", stage in server)
        for state in ("CHARGING", "READY", "ENGAGING", "TRANSIT"):
            check(f"client told {state}", f"WARP-CLIENT state={state}" in client)
        # ARRIVING may begin and end within one server tick, and then no record of it is sent: the record after it
        # always is, and says the same, that she is all the way and nothing pulled her out.
        check("client told she has arrived, all the way and not pulled out", re.search(
            r"WARP-CLIENT state=(?:ARRIVING|COOLDOWN) \S+ refusal=NONE drop=NONE charge=\d+ progress=1000 ", client))
        check("client saw the departure from outside", "WARP-CLIENT event=DEPART" in client)
        drawn = {m[1]: m for m in re.finditer(r"VISUALS-WITNESS WARP (\S+) .*?stage=(\w+) alpha=([\d.]+)", client)}
        for tag, stages in (("spin-up", ("SPIN", "TRANSIT")), ("transit", ("TRANSIT",)),
                            ("transit-last-still", ("TRANSIT",)), ("drop-out", ("EXIT",)), ("arrived", ("NONE",))):
            got = drawn.get(tag)
            check(f"{tag}: she is shown {' or '.join(stages)}", got and got[2] in stages,
                  got and f"{got[2]} alpha {got[3]}")
        seen = {m[1]: m for m in re.finditer(r"EYES (\S+) frames=(\d+) off=(\d+) turned=(\d+) blank=(\d+)", client)}
        # Ordered through the warp panel, the jump is watched over a console's screen, not from the bridge.
        for tag in ("drop-out",) if "shot 22-warp-panel" in client else ("jump", "drop-out"):
            m = seen.get(tag)
            check(f"{tag}: the pilot's eyes stay on her deck and on a viewscreen that is never blank",
                  m and int(m[2]) > 0 and m.group(3, 4, 5) == ("0", "0", "0"), m and m[0])
        for m in re.finditer(r"VISUALS-WITNESS PIXELS (\S+) .*?litFraction=([0-9.]+) meanRgb=([0-9.,]+)", client):
            check(f"frame {m[1]} is not blank", float(m[2]) > .0005, f"lit {float(m[2]):.4f}, mean rgb {m[3]}")
    away = report / "poses"
    shutil.rmtree(away, ignore_errors=True)
    away.mkdir(parents=True)
    for shot in sorted(shots.glob("*.png")):
        shutil.copy(shot, (away if shot.stem in names else evidence) / shot.name)
        if shot.stem not in names:
            lines.append(f"SHOT {shot.name}")
    lines.append("ALL PASS" if failed == 0 else f"{failed} FAILED")
    with open(report / "summary.txt", "a") as out:
        out.write("\n".join(lines) + "\n")
    print("\n".join(lines))
    return failed == 0


if __name__ == "__main__":
    folders = [Path(argument) for argument in sys.argv[1:5]]
    sys.exit(0 if judge(*folders, sys.argv[5], sys.argv[6] == "1") else 1)
