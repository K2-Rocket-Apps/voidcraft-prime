#!/usr/bin/env python3
"""Judge six-style evidence; absent observations are failures, never inferred successes."""
import json
import math
from pathlib import Path
import re
import sys

out = Path(sys.argv[1])
e = json.loads((out / "evidence.json").read_text())
beats = {b["name"]: b for b in e["beats"]}
log = (out / "pilot.log").read_text(errors="replace")
results = []


def check(ok, name, detail=""):
    results.append(("PASS " if ok else "FAIL ") + name + (": " + str(detail) if detail else ""))


def data(name):
    return beats.get(name, {}).get("server", "")


def status(name):
    return beats.get(name, {}).get("pilot", "")


def vector(text):
    return tuple(float(v.strip()) for v in text.split(","))


def stick(name):
    m = re.search(r"1 helm: .*?stick:t=\(([^)]+)\):r=\(([^)]+)\)", data(name))
    return vector(m[1]) + vector(m[2]) if m else None


def pose(name):
    m = re.search(r"9 pose: .*?\| v \(([^)]+)\) m/s \| omega ship "
                  r"\(pitch ([-+0-9.]+), yaw ([-+0-9.]+), roll ([-+0-9.]+)\)", data(name))
    return (vector(m[1]), tuple(float(m[i]) for i in (2, 3, 4))) if m else None


def neutral(name):
    axes = stick(name)
    return axes is not None and max(map(abs, axes)) < .002


def properties(text):
    return sorted(line for line in text.splitlines() if line and not line.startswith("#"))


check(e.get("finished") and e.get("server_exit") == 0, "bounded comparison and clean server exit")
check(e.get("comparison"), "real six-ship comparison scenario selected")
set_number = e.get("comparison_set", 1)
for number in range(1 + (set_number - 1) * 6, 7 + (set_number - 1) * 6):
    prefix = "STYLE-" + str(number)
    check("riding=true" in e.get("comparison_mounts", {}).get(str(number), ""),
          prefix + " ordinary use mounts actual seat")
    seated = status(prefix + "-SEATED")
    check("style=" + str(number) in seated and "seated=true" in seated, prefix + " independent chair style", seated)
    check("mouseGrabbed=" + ("false" if number == 4 else "true") in seated,
          prefix + " owns the intended mouse capture")
    check("holders=1" in data(prefix + "-SEATED"), prefix + " server station lease")
    forward = stick(prefix + "-FORWARD")
    motion = pose(prefix + "-FORWARD")
    check(forward is not None and forward[2] > .99, prefix + " physical W requests forward", forward)
    check(motion is not None and math.dist(motion[0], (0, 0, 0)) > 1, prefix + " real hull accelerates", motion)
    stopped = pose(prefix + "-STOPPED")
    check(stopped is not None and math.dist(stopped[0], (0, 0, 0)) < 1,
          prefix + " actual engines brake translation", stopped)
    turning = pose(prefix + "-ROTATING")
    check(turning is not None and (turning[1][2] > .03 if number == 8 else turning[1][1] < -.03),
          prefix + (" real mouse roll response" if number == 8 else " real yaw response"), turning)
    released = stick(prefix + "-MOUSE-STOPPED")
    if number == 1:
        check(released is not None and released[4] < -.2, "Mouse Helm retains virtual-stick demand", released)
    elif number in (2, 4, 6):
        check(released is not None and abs(released[4]) < .002, prefix + " released input requests no yaw", released)
    if number == 6:
        coast = pose(prefix + "-MOUSE-STOPPED")
        check(coast is not None and coast[1][1] < -.03, "Acro preserves actual angular momentum", coast)
    if number in (1, 2, 4, 6, 7, 8, 10):
        check(neutral(prefix + "-GUI-RESTORED"), prefix + " GUI clears retained demand")
    check("mouseGrabbed=false" in e.get("comparison_guis", {}).get(str(number), ""),
          prefix + " GUI releases mouse")
    check("stood=true" in e.get("comparison_exits", {}).get(str(number), ""), prefix + " ordinary hold exit")
    check("riding=false" in status(prefix + "-EXIT") and "holders=0" in data(prefix + "-EXIT"),
          prefix + " releases both mount and server lease")
    for camera in ("chase", "fpv"):
        check((out / "screenshots/Pilot" / ("comparison-" + str(number) + "-" + camera + ".png")).exists(),
              prefix + " " + camera + " screenshot retained")
    if number in (3, 5, 9, 11, 12):
        check("autopilot=HOLD/" in data(prefix + "-COMPUTER-HOLD"),
              prefix + " generated steering yields to Lumen HOLD")
        check("autopilot=OFF" in data(prefix + "-MANUAL-RETAKEN"), prefix + " fresh brake retakes control")
    if number in (5, 11, 12):
        settled = pose(prefix + "-AIM-SETTLED")
        check(settled is not None and max(map(abs, settled[1])) < .03,
              prefix + " target converges with real angular braking", settled)
if set_number == 1:
    check("bank fire result for Pilot" in e.get("keyboard_fire", ""), "free-cursor weapon clicks reach server systems")
    check(neutral("STYLE-4-MOUSE-IGNORED"), "Keyboard Helm ignores relative and OS mouse steering")
    check("mouseGrabbed=false" in e.get("keyboard_weapon_cursor", ""), "weapon clicks preserve keyboard free cursor")
    check("mouseGrabbed=true" in e.get("keyboard_alt", ""), "Alt captures keyboard free-look")
    check("mouseGrabbed=false" in e.get("keyboard_cursor_restored", ""), "Alt release restores keyboard free cursor")
    check(properties(e.get("preferences_before", "missing"))
          == properties(e.get("preferences_after_comparison_2", "absent")),
          "comparison #2 assist toggles preserve normal saved preferences")
else:
    check(neutral("STYLE-7-SPRING-CENTERED"), "Spring Stick returns to neutral without opposite mouse motion")
    yoke = stick("STYLE-8-ROTATING")
    check(yoke is not None and abs(yoke[4]) < .002 and yoke[5] > .2, "Mouse Yoke changes roll instead of yaw", yoke)
    bank = stick("STYLE-9-ROTATING")
    check(bank is not None and bank[4] < 0 and abs(bank[5]) > .02, "Banked Turns request yaw and bank", bank)
    strafe = stick("STYLE-10-MOUSE-STRAFE")
    check(strafe is not None and strafe[0] < 0 and strafe[1] > 0 and max(map(abs, strafe[3:5])) < .002,
          "Mouse Strafe translates without rotating the nose", strafe)
    check(neutral("STYLE-12-PREVIEW"), "Course Cast preview does not rotate the hull before release")
    check((out / "screenshots/Pilot/comparison-12-preview.png").exists(), "Course Cast preview rendered")
check("riding=true" in e.get("comparison_reentry", ""), "ordinary re-entry after flying the last ship")
check("riding=false" in e.get("comparison_cleanup", "")
      and "seated=false" in e.get("comparison_cleanup", ""), "scenario stop releases occupied chair")
check("mouseGrabbed=true" in e.get("comparison_cleanup", ""), "scenario stop restores normal mouse capture")
server = e.get("comparison_cleanup_server", "")
check("STOPPED" in server or "stopped" in server, "scenario cleanup reported", server[-1200:])
for result in results:
    print(result)
failed = sum(r.startswith("FAIL") for r in results)
(out / "comparison-assertions.json").write_text(json.dumps({"passed": len(results) - failed,
        "total": len(results), "results": results}, indent=2) + "\n")
raise SystemExit(1 if failed else 0)
