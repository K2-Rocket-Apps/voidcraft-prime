#!/usr/bin/env python3
"""ADR-0171 Amendment 7's judge: PASS or FAIL per assertion for a leave.py report directory.

Usage: python3 verification/warp-crew/leave_judge.py build/reports/warp-leave/<name>
"""
from pathlib import Path
import re
import sys

STAY, LEAVE = "WarpStay", "WarpLeave"
DRAWN = re.compile(r"VISUALS-WITNESS WARP (\S+) ship=(-?\d+) aboard=(\w+) state=(\w+) stage=(\w+)"
                   r" alpha=([\d.]+) room=([\d.]+) flash=([\d.]+) strip=(\w+)")


def seconds(text, at):
    """The time of day of the log line that holds this offset, in seconds."""
    line = text[text.rfind("\n", 0, at) + 1:at + 1]
    clock = re.search(r"\[(\d\d):(\d\d):(\d\d)", line)
    return sum(int(part) * unit for part, unit in zip(clock.groups(), (3600, 60, 1))) if clock else None


def judge(report):
    report = Path(report)
    logs = {name: (report / f"{name}.log").read_text("utf-8", "replace") if (report / f"{name}.log").exists() else ""
            for name in ("server", STAY, LEAVE)}
    # Everything after the third warp's deletion is judged by itself, at the end.
    whole = logs
    logs = {name: text.split("DELETE her in transit")[0] for name, text in whole.items()}
    server, failed, lines = logs["server"], 0, []

    def check(name, ok, detail=""):
        nonlocal failed
        failed += 0 if ok else 1
        lines.append(f"{'PASS' if ok else 'FAIL'} {name}{': ' + str(detail) if detail != '' else ''}")

    stopped = report / "failure.txt"
    check("the run reached its end", not stopped.exists(), stopped.read_text().strip() if stopped.exists() else "")

    for step in ("charging", "spinup", "transit"):
        off = server.find(f"LEAVE {step}")
        told = server.find("WARP-CREW-LEFT ", off) if off >= 0 else -1
        line = server[told:server.find("\n", told)] if told >= 0 else "no WARP-CREW-LEFT line"
        late = (seconds(server, told) or 0) - (seconds(server, off) or 0) if told >= 0 else None
        # In transit she is given the two seconds the bubble gives anyone who steps through it (OVERBOARD).
        allowed = 4 if step == "transit" else 1
        check(f"{step}: the server told {LEAVE} they were off her within {allowed} s", told >= 0
              and f"player={LEAVE} " in line and 0 <= late <= allowed, f"{late} s, {line}")
    off, departed = server.find("LEAVE spinup"), server.find("WARP-DEPART ")
    told = server.find("WARP-CREW-LEFT ", max(off, 0))
    check("they stepped off, and were told, before she went", 0 <= off < told < departed, (off, told, departed))
    check(f"nobody but {LEAVE} was ever told they had left", set(re.findall(r"WARP-CREW-LEFT .*? player=(\S+)", server))
          == {LEAVE})
    corridor = re.findall(r"WARP-ROSTER ship=\S+ into=corridor riders=(\d+)", server)
    check("the first bubble carried one player, the second two and a boat, and the third two and what is left of it",
          corridor[:2] == ["1", "3"] and corridor[2:] in (["2"], ["3"]), corridor)
    boat = server.find(f"BOAT {LEAVE} rides")
    stood, second = server.find("WARP-STOOD-UP ", boat), server.find("WARP-DEPART ", boat)
    check(f"{LEAVE} was stood up from its boat before she went", 0 <= boat < stood < second
          and f"rider={LEAVE}" in server[stood:server.find("\n", stood)], (boat, stood, second))
    check("stepping out in transit is still an overboard", f"rider={LEAVE} " in
          "".join(re.findall(r"WARP-OVERBOARD .*", server)))

    drawn = {name: {m.group(1): m.groups()[1:] for m in DRAWN.finditer(whole[name])} for name in (STAY, LEAVE)}

    def shown(name, tag):
        got = drawn[name].get(tag)
        return got and dict(ship=got[0], aboard=got[1] == "true", state=got[2], stage=got[3],
                            alpha=float(got[4]), room=float(got[5]), flash=float(got[6]), strip=got[7] == "true")

    for name in (STAY, LEAVE):
        got = shown(name, "aboard-charging")
        check(f"{name} sees her charge from aboard", got and got["aboard"] and got["strip"]
              and got["state"] == "CHARGING", got)
    got = shown(LEAVE, "back-aboard")
    check(f"{LEAVE} back aboard sees her charge again", got and got["aboard"] and got["strip"]
          and got["state"] in ("CHARGING", "READY"), got)
    for tag in ("off-charging", "off-spinup", "transit-1", "transit-2"):
        got = shown(LEAVE, tag)
        check(f"{tag}: {LEAVE} is drawn nothing from inside her", got and not got["aboard"] and not got["strip"]
              and got["stage"] == "NONE" and got["alpha"] == got["room"] == got["flash"] == 0, got)
    for name, tag in ((STAY, "transit-1"), (STAY, "aboard-transit"), (LEAVE, "aboard-transit"), (STAY, "transit-2"),
                      (STAY, "aboard-doomed"), (LEAVE, "aboard-doomed")):
        got = shown(name, tag)
        check(f"{tag}: {name} is in the tunnel", got and got["aboard"] and got["state"] == "TRANSIT"
              and got["stage"] == "TRANSIT" and got["alpha"] > 0.9, got)

    leaver = logs[LEAVE]
    for step, back in (("charging", "BOARD charging"), ("spinup", "BOARD arrival"), ("transit", "BOARD again")):
        off = leaver.find(f"[Server] LEAVE {step}")
        end = leaver.find(f"[Server] {back}", off)
        away = leaver[off:end if end >= 0 else len(leaver)] if off >= 0 else ""
        told = away.find("WARP-CLIENT left ")
        check(f"{step}: {LEAVE}'s client was told it had left, and of nothing more from inside her until it was put"
              " back", told >= 0 and "WARP-CLIENT state=" not in away[told:], f"told at {told}")
        if step == "spinup":
            check("spinup: it saw her go from outside", 0 <= told < away.find("WARP-CLIENT event=DEPART"))
    extra = leaver.count("WARP-CLIENT left ") - 3
    if extra > 0:
        lines.append(f"NOTE {LEAVE}'s client was told {extra} more time(s) that it had left. A teleport aboard can be"
                     " read back at the old place for one tick; the server's WARP-CREW-LEFT line says where")
    stayer = logs[STAY]
    check(f"{STAY}'s client was never told it had left", stayer and "WARP-CLIENT left " not in stayer)
    states = re.findall(r"WARP-CLIENT state=(\w+)", stayer)
    for state, times in (("ENGAGING", 3), ("TRANSIT", 3), ("COOLDOWN", 2)):
        check(f"{STAY} was told {state} on {times} warps", states.count(state) == times, states.count(state))

    gone = {name: text[len(logs[name]):] for name, text in whole.items()}
    lost = gone["server"].find("WARP-LOST ")
    late = (seconds(gone["server"], lost) or 0) - (seconds(whole["server"], len(server)) or 0) if lost >= 0 else None
    check("deleted: the server noticed within 2 s", late is not None and 0 <= late <= 2, f"{late} s")
    check("deleted: her drive is held for an operator, not waited for", re.search(
        r"WARP-RECOVER ship=\S+ .*seen=GONE action=QUARANTINE", gone["server"]))
    for name in (STAY, LEAVE):
        told = gone[name].find("WARP-CLIENT left ")
        check(f"deleted: {name} was told once that it had left, and nothing after", told >= 0
              and gone[name].count("WARP-CLIENT left ") == 1 and "WARP-CLIENT state=" not in gone[name][told:])
        got = shown(name, "deleted")
        check(f"deleted: {name} is drawn nothing from inside her", got and not got["aboard"] and not got["strip"]
              and got["stage"] == "NONE" and got["alpha"] == got["room"] == got["flash"] == 0, got)
        check(f"deleted: {name} was put out on her lane", re.search(rf"WARP-STRANDED .*rider={name} ", gone["server"]))
    lines.append("ALL PASS" if failed == 0 else f"{failed} FAILED")
    (report / "summary.txt").write_text("\n".join(lines) + "\n")
    print("\n".join(lines), flush=True)
    return failed == 0


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    sys.exit(0 if judge(sys.argv[1]) else 1)
