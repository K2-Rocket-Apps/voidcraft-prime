#!/usr/bin/env python3
"""Judge scripts/transporter-ship-to-ship-smoke.sh (plan section 18.8) from both clients' logs and the server's.

Usage: transporter-ship-to-ship-judge.py <report-dir> <operator-name> <bystander-name>

Every assertion prints PASS or FAIL with what it was decided from. The exit status is 0 only when all pass. Each line
is matched whole: a line that says something did not happen never passes for one that says it did.
"""

import math
import os
import re
import sys


def read(path):
    try:
        with open(path, encoding="utf-8", errors="replace") as handle:
            return handle.read()
    except OSError:
        return ""


def samples(log, player):
    pattern = re.compile(
        r"TSTS-SAMPLE player=" + re.escape(player) + r" tick=(\d+) aboard=(\S+) at=(\S+) endeavour=(\S+)"
        r" strake=(\S+) effects=(\d+) other=(\S+)(?: strakeLocal=(\S+))?(?: hiddenTicks=(\d+))?$", re.M)
    out = []
    for match in pattern.finditer(log):
        out.append({
            "tick": int(match.group(1)),
            "aboard": match.group(2),
            "at": match.group(3),
            "endeavour": match.group(4),
            "strake": match.group(5),
            "effects": int(match.group(6)),
            "other": match.group(7),
            "strakeLocal": match.group(8) or "none",
            "hiddenTicks": int(match.group(9) or 0),
        })
    return out


def point(text):
    try:
        x, y, z = (float(v) for v in text.split(","))
        return (x, y, z)
    except ValueError:
        return None


def main():
    report, operator, bystander = sys.argv[1], sys.argv[2], sys.argv[3]
    server = read(os.path.join(report, "server.log"))
    client_a = read(os.path.join(report, "client-a.log"))
    client_b = read(os.path.join(report, "client-b.log"))
    summary = read(os.path.join(report, "processes.txt"))
    results = []

    def check(name, ok, detail=""):
        results.append(bool(ok))
        print(("PASS " if ok else "FAIL ") + name + (": " + detail if detail else ""))

    check("both players joined the dedicated server",
          f"{operator} joined the game" in server and f"{bystander} joined the game" in server)
    endeavour = re.search(r"^ENDEAVOUR=(\d+)$", summary, re.M)
    strake = re.search(r"^STRAKE=(\d+)$", summary, re.M)
    check("an Endeavour and a Strake were spawned", endeavour and strake,
          f"endeavour={endeavour.group(1) if endeavour else '-'} strake={strake.group(1) if strake else '-'}")
    found = re.findall(r"TSTS-FIND player=" + re.escape(operator) + r" endeavour=(-?\d+) strake=(-?\d+) ", client_a)
    ids = found[-1] if found else ("-1", "-1")
    check("the operator's client holds both ships", ids[0] != "-1" and ids[1] != "-1", f"ids {ids[0]}, {ids[1]}")
    endeavour_id, strake_id = ids
    # The screen opens a moment after the right-click; each press logs the menu it reached.
    opened = re.search(r"TSTS-PRESS player=" + re.escape(operator) + r" button=\d+ menu=TransporterConsoleMenu$",
                       client_a, re.M)
    check("right-clicking the console opened the Transporter console", opened,
          opened.group(0) if opened else "no press reached the console's menu")
    picked = re.search(r"TSTS-PICK player=" + re.escape(operator) + r" row=(\d+)$", client_a, re.M)
    check("her sensors put the Strake on the SHIPS tab, and the operator chose her", picked,
          picked.group(0) if picked else "never a choosable friendly row")
    locked = re.search(r"TSTS-VIEW player=" + re.escape(operator) + r" when=locked stage=LOCKED .*$", client_a, re.M)
    last_locked = re.findall(r"TSTS-VIEW player=" + re.escape(operator) + r" when=locked .*$", client_a, re.M)
    check("LOCK reached LOCKED on a dedicated server", locked,
          (locked.group(0) if locked else (last_locked[-1] if last_locked else "no view line"))[:200])
    # The windows are decided by the server: the requests it applied, and a beam that crossed both faces without a
    # shield refusal. (The client's view is logged within a second of the presses, before it refreshes: info only.)
    applied = re.findall(r"transporter command voidcraft:transporter\.request_window \(sequence \d+\) from session \d+:"
                         r" APPLIED", server)
    shield_refused = re.findall(r"operation core .* fault=(SHIELD_BLOCKED_\w+|SHIELD_RESTORED) ", server)
    check("REQUEST WINDOW opened the shield faces the beam crosses (applied, and no shield refusal)",
          len(applied) >= 1 and not shield_refused, f"{len(applied)} applied; refusals {shield_refused[:3]}")

    projection = re.search(r"TSTS-PROJECTION player=" + re.escape(bystander)
                           + r" held=(\w+) drawnShip=(-?\d+) target=(\w+) stage=(\S+)$", client_b, re.M)
    check("a bystander 2 m from the console was sent its projection (plan 6.11 item 2)",
          projection is not None and projection.group(1) == "true",
          projection.group(0) if projection else "no projection line")

    a = samples(client_a, operator)
    b = samples(client_b, bystander)
    check("both clients sampled the beam", len(a) > 20 and len(b) > 20, f"{len(a)} and {len(b)} samples")

    # The operator ends aboard the Strake, having left the Endeavour once and never come back.
    path = [s["aboard"] for s in a]
    changes = [(x, y) for x, y in zip(path, path[1:]) if x != y]
    arrived = bool(path) and path[-1] == strake_id
    to_strake = sum(1 for x, y in changes if y == strake_id)
    back = sum(1 for x, y in changes if x == strake_id)
    check("ENERGIZE SELF put the operator aboard the Strake", arrived,
          f"last aboard={path[-1] if path else '-'}, Strake={strake_id}")
    check("the operator was relocated exactly once (never duplicated, never sent back)", to_strake == 1 and back == 0,
          f"changes {changes[:6]}")

    moving = summary.find("STRAKE_MOVES=1") >= 0
    if moving:
        positions = [point(s["strake"]) for s in b if point(s["strake"])]
        travelled = math.dist(positions[0], positions[-1]) if len(positions) >= 2 else 0.0
        check("the Strake was moving while the beam landed on her", travelled > 3.0,
              f"{travelled:.1f} m over the sampled window")
        speed = None
        if positions and path:
            arrival = next((i for i, s in enumerate(a) if s["aboard"] == strake_id), None)
            if arrival is not None and 0 < arrival < len(a):
                lo, hi = a[arrival - 1], a[min(len(a) - 1, arrival + 1)]
                before, after = point(lo["strake"]), point(hi["strake"])
                step = math.dist(before, after) if before and after else 0.0
                ticks = max(1, hi["tick"] - lo["tick"])
                speed = step / ticks * 20.0
                print(f"info the Strake moved {step:.2f} m in {ticks} client ticks across the operator's arrival"
                      f" ({speed:.1f} m/s by the client's clock)")
        wanted = re.search(r"^MIN_SPEED=([\d.]+)$", summary, re.M)
        if wanted:
            check(f"the Strake was making at least {wanted.group(1)} m/s as the operator arrived",
                  speed is not None and speed >= float(wanted.group(1)),
                  f"{speed:.1f} m/s" if speed is not None else "no arrival")

    # Plan T4's turn during the charge: the server's own pose lines either side of the yaw.
    if re.search(r"^YAW=1$", summary, re.M):
        def pose_after(marker):
            at = server.find("TSTS-YAW " + marker)
            hit = re.search(r"9 pose: .* heading (-?[\d.]+) .* yaw ([-+][\d.]+), roll", server[at:]) if at >= 0 else None
            return (float(hit.group(1)), float(hit.group(2))) if hit else None
        before, turning = pose_after("before"), pose_after("turning")
        if before and turning:
            turned = abs((turning[0] - before[0] + 180) % 360 - 180)
            # The turn is the change of heading; the rate is one instant's reading, reported only.
            check("the Strake turned during the charge (the server's pose either side of the yaw)", turned >= 2.0,
                  f"heading {before[0]:.1f} to {turning[0]:.1f} deg ({turned:.1f} deg), yaw rate {turning[1]:+.4f} rad/s")
        else:
            check("the Strake turned during the charge (the server's pose either side of the yaw)", False,
                  "no pose line either side of the yaw")

    # Plan T4's acceptance: landed within 0.5 m of the slot, in the destination's own frame. The slot is the top of
    # the pad the server's operation line names; the operator's last sample is in the Strake's shipyard cells.
    target = re.findall(r"operation core .* to=(\d+) on ship#\d+ ", server)
    pad = re.search(r"pad " + (target[0] if target else "-") + r" at cell\((-?\d+), (-?\d+), (-?\d+)\)", server)
    landed = point(a[-1]["strakeLocal"]) if a else None
    if pad and landed:
        slot = (int(pad.group(1)) + 0.5, int(pad.group(2)) + 1.0, int(pad.group(3)) + 0.5)
        across = math.hypot(landed[0] - slot[0], landed[2] - slot[2])
        check("the operator landed within 0.5 m of the Strake's pad, in her own frame",
              across <= 0.5 and abs(landed[1] - slot[1]) <= 0.6,
              f"{across:.2f} m across, {landed[1] - slot[1]:+.2f} m up, from pad {target[0]}")
    else:
        check("the operator landed within 0.5 m of the Strake's pad, in her own frame", False,
              f"pad {'found' if pad else 'not found'}, last sample {'has' if landed else 'has no'} Strake frame")

    # The bystander's own client: it drew the transport and hid the operator's body during the dissolve, then drew
    # the operator again on the Strake.
    drew = [s for s in b if s["effects"] > 0]
    check("the bystander's client drew the transport", drew, f"{len(drew)} samples with an effect")
    hidden = [s for s in b if s["other"].startswith(operator + ":hidden")]
    ticks_hidden = max((s["hiddenTicks"] for s in b), default=0)
    check("the bystander's client hid the operator's body during the dissolve", hidden or ticks_hidden > 0,
          f"{len(hidden)} samples hidden; hidden for {ticks_hidden} client ticks, counted every tick")
    last_other = b[-1]["other"].split(":") if b else []
    check("the bystander's client drew the operator again, aboard the Strake",
          len(last_other) >= 3 and last_other[1] == "drawn" and last_other[2] == strake_id,
          ":".join(last_other[:3]) if last_other else "no sample")

    # Plan section 15.1's audio, as each client played it: the operator (who is also the passenger) hears the
    # energize, dematerialize and materialize cues in that order; the bystander, beside the Strake, hears the
    # materialize cue where the operator arrives. The gaps between them are printed beside the server's own stages.
    def cues(log, player):
        return [(m.group(1), int(m.group(2))) for m in re.finditer(
            r"TSTS-SOUND player=" + re.escape(player) + r" id=voidcraft:combat\.transporter_(\w+) ms=(\d+)$", log,
            re.M)]

    heard_a, heard_b = cues(client_a, operator), cues(client_b, bystander)
    order = [name for name, _ in heard_a if name in ("energize", "dematerialize", "materialize")]
    first = {}
    for name, at in heard_a:
        first.setdefault(name, at)
    sequence = [n for n in ("energize", "dematerialize", "materialize") if n in first]
    check("the operator's client played the energize, dematerialize and materialize cues, in that order",
          sequence == ["energize", "dematerialize", "materialize"]
          and first["energize"] < first["dematerialize"] < first["materialize"],
          f"heard {order[:6]}" if heard_a else "no transporter cue logged")
    check("the bystander's client played the materialize cue", any(n == "materialize" for n, _ in heard_b),
          f"heard {[n for n, _ in heard_b][:6]}" if heard_b else "no transporter cue logged")
    stage = {b: int(t) for a, b, t in re.findall(r"core \d+: (\w+) -> (\w+) at tick (\d+)", server)}
    if len(sequence) == 3 and "DEMATERIALIZING" in stage and "MATERIALIZING" in stage and "ENERGIZING" in stage:
        charge = 50 * (stage["DEMATERIALIZING"] - stage["ENERGIZING"])
        dissolve = 50 * (stage["MATERIALIZING"] - stage["DEMATERIALIZING"])
        print(f"info cue gaps on the operator's client: energize to dematerialize "
              f"{first['dematerialize'] - first['energize']} ms (server {charge} ms), dematerialize to materialize "
              f"{first['materialize'] - first['dematerialize']} ms (server {dissolve} ms)")

    # Plan 18.8's ADR-0145 check: neither client was ever sent a ship it already held.
    duplicate = [line for log in (client_a, client_b) for line in log.splitlines()
                 if "Received ship create packet for already loaded ship" in line]
    check("neither client logged a duplicate ship create (ADR-0145)", not duplicate,
          duplicate[0][:160] if duplicate else "none in either log")

    inspects = re.findall(r"operation core .* transports=(\d+)", server)
    check("the server counted exactly one transport", inspects and inspects[-1] == "1",
          f"transports={inspects[-1] if inspects else '-'}")
    rejected = re.findall(r"transporter command (\S+) \(sequence \d+\) from session \d+: REJECTED (\S+)", server)
    check("no transporter command was rejected", not rejected, ", ".join(f"{k} {w}" for k, w in rejected))
    errors = re.findall(r"^.*(?:Exception|ERROR).*voidcraft.*$", server, re.M)
    check("no Voidcraft exception or error on the server", not errors, errors[0][:200] if errors else "")
    frames = sorted(f for f in os.listdir(os.path.join(report, "screenshots")) if f.endswith(".png")) \
        if os.path.isdir(os.path.join(report, "screenshots")) else []
    check("the bystander's frames were taken", len(frames) >= 3, ", ".join(frames))

    print(f"{sum(results)}/{len(results)} checks passed")
    return 0 if all(results) else 1


if __name__ == "__main__":
    sys.exit(main())
