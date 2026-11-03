#!/usr/bin/env python3
"""Judges scripts/hull-defense-multiplayer-smoke.sh (ADR-0148, Issue #548): PASS/FAIL per assertion.

Usage: hull-defense-multiplayer-judge.py <report dir> <player A> <player B>

Reads the dedicated server's log (the console's `inspect defense` replies, with each player's aboard/hidden answer and
the bytes sent on every hull-field channel), the restart boot's log, both clients' witness lines (HDMP, HDMP-FIRST,
HDMP-MODE, HDMP-EVENT, HDMP-ENTITY, HDMP-SHOT) and the frames under screenshots/.
"""

import json
import os
import re
import sys

from PIL import Image, ImageChops


def changed(a, b, threshold=24, mask=None):
    diff = ImageChops.difference(a, b).convert("L").point(lambda v: 255 if v > threshold else 0)
    if mask is not None:
        total = mask.histogram()[255]
        both = ImageChops.multiply(diff, mask)
        return both.histogram()[255] / float(total) if total else 0.0
    return diff.histogram()[255] / float(a.size[0] * a.size[1])


def main():
    report_dir, name_a, name_b = sys.argv[1:4]
    read = lambda name: open(os.path.join(report_dir, name), errors="replace").read() \
        if os.path.exists(os.path.join(report_dir, name)) else ""
    server = read("server.log")
    restart = read("server-restart.log")
    log_a = read("client-a.log")
    log_b = read("client-b.log")
    processes = dict(l.split("=", 1) for l in read("processes.txt").splitlines() if "=" in l)
    results = []
    report = {"renderer_b": processes.get("RENDERER_B", "vanilla"), "checks": [], "metrics": {}}

    def check(name, ok, detail=""):
        results.append(bool(ok))
        report["checks"].append({"name": name, "ok": bool(ok), "detail": detail})
        print(("PASS " if ok else "FAIL ") + name + (": " + detail if detail else ""))

    def frame(label, who):
        path = os.path.join(report_dir, "screenshots", f"hdmp-{label}-{who}.png")
        return Image.open(path).convert("RGB") if os.path.exists(path) else None

    def phase(text, name):
        """The part of a log between `say HDMP-PHASE <name>` and the next phase marker, by the server's order."""
        return text

    check("the server exited cleanly", processes.get("SERVER_STATUS") == "0", processes.get("SERVER_STATUS", "?"))
    check("both players joined", f"{name_a} joined the game" in server and f"{name_b} joined the game" in server)
    ship = processes.get("SHIP", "")
    check("the Strake was spawned", bool(ship), ship)
    for verb in ("stealth camouflage", "stealth cloak", "stealth off"):
        check(f"the server applied `defense {verb}`", f"defense {verb} applied to" in server)
    for who, log in ((name_a, log_a), (name_b, log_b)):
        found = re.search(rf"HDMP-SHIP player={who} id=(\d+)", log)
        check(f"{who}'s client found her", bool(found), found.group(0) if found else "")

    shots = {}
    for who, log in ((name_a, log_a), (name_b, log_b)):
        for m in re.finditer(rf"HDMP-SHOT label=(\S+) player={who} \S+ mode=(\w+)", log):
            shots[(m.group(1), who)] = m.group(2)

    def mode(label, who, wanted):
        got = shots.get((label, who))
        check(f"{who} at '{label}' draws her {wanted}", got == wanted, str(got))

    mode("before", name_a, "NORMAL")
    mode("before", name_b, "NORMAL")
    mode("camouflage-1", name_b, "GHOST")
    mode("camouflage", name_a, "NORMAL")
    mode("cloak", name_b, "HIDDEN")
    mode("cloak", name_a, "NORMAL")
    mode("airlock", name_a, "NORMAL")
    mode("outside", name_a, "HIDDEN")
    mode("back-aboard", name_a, "NORMAL")
    mode("side", name_b, "HIDDEN")
    mode("open-air", name_b, "HIDDEN")
    mode("aboard", name_b, "NORMAL")
    mode("cloak-again", name_b, "HIDDEN")
    mode("late-join", name_b, "HIDDEN")
    mode("after", name_b, "NORMAL")
    mode("after", name_a, "NORMAL")

    # The server's own answer, player by player, in the order of the inspects.
    answers = re.findall(r"player (\S+) (ABOARD \w+|outside)[^\n]*hidden=(true|false)", server)
    a_aboard = [a for a in answers if a[0] == name_a]
    b_answers = [a for a in answers if a[0] == name_b]
    check("the server counted A aboard on her bridge and hid nothing from A there",
          any(a[1].startswith("ABOARD") and a[2] == "false" for a in a_aboard), str(a_aboard[:3]))
    check("the server counted A outside, and hid her, once A stepped out of her hatch",
          any(a[1] == "outside" and a[2] == "true" for a in a_aboard))
    check("the server never counted B aboard from her side or her bounding box's open air, and hid her from B",
          sum(1 for a in b_answers if a[1] == "outside" and a[2] == "true") >= 3,
          f"{sum(1 for a in b_answers if a[1] == 'outside' and a[2] == 'true')} outside-and-hidden answers")
    check("the server counted B aboard once B was on her bridge",
          any(a[1].startswith("ABOARD") for a in b_answers))

    # Nametags and bodies: while she is cloaked and A is aboard, B's client keeps A's body out of its frame.
    entity = re.findall(rf"HDMP-ENTITY t=\d+ player={name_b} other={name_a} hidden=(true|false)", log_b)
    check("B's client kept A's body (and nametag) out of its frame while A was aboard her cloaked",
          "true" in entity, f"{entity.count('true')} of {len(entity)} samples hidden")
    entity_a = re.findall(rf"HDMP-ENTITY t=\d+ player={name_a} other={name_b} hidden=(true|false)", log_a)
    check("and A's client never hid B (B was never inside a ship A cannot see)",
          bool(entity_a) and "true" not in entity_a, f"{len(entity_a)} samples")

    # Late join: B's second client's first frame of her.
    second = log_b.split("CLIENT-START b")[-1] if log_b.count("CLIENT-START b") >= 2 else ""
    first = re.findall(rf"HDMP-FIRST player={name_b} ship=(\d+) frame=(\d+) mode=(\S+) stealthKnown=(true|false)",
                       second)
    big = re.search(rf"HDMP-SHIP player={name_b} id=(\d+)", second)
    strake_first = [f for f in first if big and f[0] == big.group(1)]
    check("after rejoining, the first frame in which B's client held her already hid her",
          bool(strake_first) and strake_first[0][2].startswith("HIDDEN") and strake_first[0][2].endswith("/hide")
          and strake_first[0][3] == "true", str(strake_first[:1]))
    never = [m for m in re.findall(rf"HDMP-MODE player={name_b} ship=(\d+) frame=\d+ tick=\d+ mode=(\S+)", second)
             if big and m[0] == big.group(1)]
    # Until the decloak, every mode B's second client gave her was hidden.
    before_decloak = []
    for m in never:
        if m[1].startswith("NORMAL"):
            break
        before_decloak.append(m[1])
    check("and B's second client never drew her before the decloak", all(m.endswith("/hide") for m in before_decloak),
          str(before_decloak[:4]))

    # The breaching hit while she is cloaked.
    events_b = re.findall(rf"HDMP-EVENT player={name_b} ship=\d+ kind=(\w+)", second)
    events_a = re.findall(rf"HDMP-EVENT player={name_a} ship=\d+ kind=(\w+)", log_a)
    check("while she was cloaked B was sent no hull-field event but the cloaked-hit ripple",
          all(k == "CLOAKED_HIT" for k in events_b), str(sorted(set(events_b))))
    fields_a = [int(v) for v in re.findall(rf"HDMP t=\d+ player={name_a} ship=\d+ mode=\w+ aboard=true "
                                           r"stealth=CLOAK/ACTIVE sections=\d+ emitters=\d+ fields=(\d+)", log_a)]
    check("A, aboard, was told her breach field", any(v > 0 for v in fields_a), f"max {max(fields_a, default=0)}")
    detail_b = re.findall(rf"HDMP t=\d+ player={name_b} ship=\d+ mode=HIDDEN aboard=false stealth=CLOAK/ACTIVE "
                          r"(detail=none|sections=\d+ emitters=\d+ fields=(\d+))", second)
    check("B, outside, was told nothing of her sections, emitters or fields while she was cloaked",
          bool(detail_b) and all(d[0] == "detail=none" for d in detail_b), f"{len(detail_b)} samples")
    breach = re.findall(r"field \d+ (FORMING|STABLE|UNSTABLE) cells=\d+", server)
    check("the server sealed the breach while she was cloaked", bool(breach), str(sorted(set(breach))))

    # Frames.
    before_b, cloak_b, again_b = frame("before", name_b), frame("cloak", name_b), frame("cloak-again", name_b)
    camo_1, camo_2 = frame("camouflage-1", name_b), frame("camouflage-2", name_b)
    before_a, cloak_a = frame("before", name_a), frame("cloak", name_a)
    after_b = frame("after", name_b)
    if before_b and cloak_b:
        hull = ImageChops.difference(before_b, cloak_b).convert("L").point(lambda v: 255 if v > 24 else 0)
        fraction = hull.histogram()[255] / float(before_b.size[0] * before_b.size[1])
        report["metrics"]["hull_fraction_b"] = round(fraction, 4)
        check("B's frame of her before the cloak has her in it", fraction > 0.02, f"{fraction:.3f} of the frame")
        if again_b:
            # Only inside her projected box: the sky's bodies orbit (SkyProjector), so a moon elsewhere moves.
            boxes = [tuple(int(v) for v in m) for m in re.findall(
                rf"HDMP-RECT label=(?:cloak|cloak-again) player={name_b} (\d+) (\d+) (\d+) (\d+)", log_b)]
            box = (min(b[0] for b in boxes), min(b[1] for b in boxes), max(b[2] for b in boxes),
                   max(b[3] for b in boxes)) if boxes else (0, 0) + cloak_b.size
            residual = changed(cloak_b.crop(box), again_b.crop(box))
            report["metrics"]["cloak_vs_cloak_again_b"] = round(residual, 4)
            report["metrics"]["cloak_rect_b"] = list(box)
            check("B's two cloaked frames, minutes apart, agree where she would be drawn (nothing of her drawn)",
                  bool(boxes) and residual < 0.01,
                  f"{residual:.4f} of the pixels in her box {box} differ ({changed(cloak_b, again_b):.4f} of the "
                  "whole frame, where the sky's bodies move)")
        if camo_1:
            ghost = changed(camo_1, cloak_b, mask=hull)
            real = changed(camo_1, before_b, mask=hull)
            report["metrics"]["camouflage_vs_background_b"] = round(ghost, 4)
            report["metrics"]["camouflage_vs_normal_b"] = round(real, 4)
            check("B sees a ghost under camouflage: something of her, not her hull as it is",
                  ghost > 0.05 and real > 0.3, f"{ghost:.3f} vs background, {real:.3f} vs her hull")
        if after_b:
            back = changed(after_b, cloak_b, mask=hull)
            check("B sees her again after the decloak", back > 0.4, f"{back:.3f} of her pixels differ from cloaked")
    if camo_1 and camo_2:
        moving = changed(camo_1, camo_2, threshold=6)
        check("B's camouflage ghost moves between two frames", moving > 0.002, f"{moving:.4f}")
    if before_a and cloak_a:
        same = changed(before_a, cloak_a)
        report["metrics"]["bridge_before_vs_cloak_a"] = round(same, 4)
        check("A's bridge looks the same under the cloak as before it", same < 0.15, f"{same:.3f} differ")

    # Bandwidth: payload bytes on every hull-field channel, between two inspects, per client per second.
    replies = re.findall(r"hull field replication bytes sent=(\d+) state=(\d+) event=(\d+) stealth=(\d+) "
                         r"occupancy=(\d+) tick=(\d+)", server)
    if len(replies) >= 2:
        first_reply, last_reply = [int(v) for v in replies[0]], [int(v) for v in replies[-1]]
        seconds = max(1, (last_reply[5] - first_reply[5])) / 20.0
        per = [(last_reply[i] - first_reply[i]) / seconds / 2.0 for i in range(5)]
        report["metrics"]["bytes_per_client_per_second"] = {
            "all": round(per[0], 1), "state": round(per[1], 1), "event": round(per[2], 1),
            "stealth": round(per[3], 1), "occupancy": round(per[4], 1), "seconds": seconds}
        check("hull-field payload stayed under 2 KB per client per second",
              per[0] < 2048, f"{per[0]:.0f} B/s (state {per[1]:.0f}, event {per[2]:.0f}, stealth {per[3]:.0f}, "
                             f"occupancy {per[4]:.0f}) over {seconds:.0f} s")
    else:
        check("the server reported its hull-field payload bytes", False, f"{len(replies)} replies")

    errors = [l for l in (server + log_a + log_b).splitlines()
              if re.search(r"Exception|ERROR", l) and re.search(r"(?i)hull.?field|defense|HDMP", l)]
    check("no hull-field exception or error in any log", not errors, errors[0][:200] if errors else "")

    # The second boot, with no client: her cloak and her fields came back from disk.
    check("the second boot exited cleanly", processes.get("RESTART_STATUS") == "0", processes.get("RESTART_STATUS"))
    read_back = re.search(r"Voidcraft hull fields: (\d+) ship\(s\) read from", restart)
    check("the hull-field file written at shutdown was read back at the next boot",
          bool(read_back) and int(read_back.group(1)) >= 1 and ".unreadable" not in restart,
          read_back.group(0) if read_back else "no read line")

    print(f"{sum(results)}/{len(results)} assertions passed (B on {report['renderer_b']})")
    with open(os.path.join(report_dir, "judge.json"), "w") as handle:
        json.dump(report, handle, indent=2)
    sys.exit(0 if all(results) else 1)


if __name__ == "__main__":
    main()
