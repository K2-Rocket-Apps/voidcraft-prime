#!/usr/bin/env python3
"""Judge retained server authority, physical response and both real clients' observations.

No unit test or requested wrench substitutes for a measured body response here.
Missing readings fail. Software rendering is not a frame-time performance claim.
"""
import json
import math
from pathlib import Path
import re
import sys

out = Path(sys.argv[1])
evidence = json.loads((out / "evidence.json").read_text())
beats = {beat["name"]: beat for beat in evidence["beats"]}
pilot_log = (out / "pilot.log").read_text(errors="replace")
witness_log = (out / "witness.log").read_text(errors="replace")
results = []
NUMBER = r"[-+0-9.]+"
STICK = re.compile(r"1 helm: .*?stick:t=\(([^)]+)\):r=\(([^)]+)\)")
VELOCITY = re.compile(r"9 pose: .*?\| v \(([^)]+)\) m/s \| omega ship "
                      r"\(pitch (" + NUMBER + r"), yaw (" + NUMBER + r"), roll (" + NUMBER + r")\)")
STATION = re.compile(r"StationLine\[stationId=(\d+), role=voidcraft:conn, .*?holders=(\d+), "
                     r"leaseId=Optional(?:\[(\d+)\]|\.empty), holderActor=Optional(?:\[(-?\d+)\]|\.empty)")


def check(ok, name, detail=""):
    results.append(("PASS " if ok else "FAIL ") + name + (": " + detail if detail else ""))


def data(name):
    return beats.get(name, {}).get("server", "")


def vector(value):
    return tuple(float(v.strip()) for v in value.split(","))


def stick(name):
    match = STICK.search(data(name))
    return vector(match[1]) + vector(match[2]) if match else None


def pose(name):
    match = VELOCITY.search(data(name))
    return (vector(match[1]), tuple(float(match[i]) for i in (2, 3, 4))) if match else None


def frames(log, label=None):
    found = []
    for line in log.splitlines():
        if "FIGHTERFRAME " not in line:
            continue
        fields = dict(re.findall(r"([A-Za-z]+)=(\([^)]*\)|\S+)", line.split("FIGHTERFRAME ", 1)[1]))
        if label is None or fields.get("label") == label:
            found.append(fields)
    return found


def cross(a, b):
    return (a[1]*b[2]-a[2]*b[1], a[2]*b[0]-a[0]*b[2], a[0]*b[1]-a[1]*b[0])


def xyz(frame, key):
    return vector(frame[key][1:-1])


def leased(name):
    match = STATION.search(data(name))
    return bool(match and match[2] == "1" and match[3] and match[4])


def free(name):
    match = STATION.search(data(name))
    return bool(match and match[2] == "0" and match[3] is None and match[4] is None)


def neutral(name):
    axes = stick(name)
    return axes is not None and max(map(abs, axes)) < .002


check(evidence.get("finished") and evidence.get("server_exit") == 0, "bounded run and clean server exit")
check("level=voidcraft:space" in evidence.get("found", ""), "real Halcyon found in space")
check(leased("SEATED"), "pilot holds the server's Conn lease")
check("riding=true" in beats.get("SEATED", {}).get("pilot", ""), "pilot rides the real seat")
check(neutral("REBIND-OLD-W"), "old W is neutral after fighter forward is rebound to H")
rebound = stick("REBIND-H-HELD")
check(rebound is not None and rebound[2] > .99,
      "actual physical H flies after UI-equivalent KeyMapping rebind", str(rebound))
check(neutral("REBIND-RESTORED"), "restoring the forward binding leaves no input")
scan = stick("REBIND-SCANCODE-W")
check(scan is not None and scan[2] > .99, "physical W flies through a SCANCODE binding", str(scan))
check(neutral("SCANCODE-RESTORED"), "scan-code release and binding restoration center input")

axes = {"forward": (2, 1), "back": (2, -1), "port": (0, 1), "starboard": (0, -1),
        "up": (1, 1), "down": (1, -1), "roll-port": (5, -1), "roll-starboard": (5, 1),
        "yaw-starboard": (4, -1), "yaw-port": (4, 1), "pitch-down": (3, 1), "pitch-up": (3, -1)}
for name, (slot, sign) in axes.items():
    held = stick(name + "-HELD")
    check(held is not None and held[slot]*sign > .2
          and all(abs(v) < .002 for i, v in enumerate(held) if i != slot),
          name + " reaches only its intended server stick axis", str(held))
    check(neutral(name + "-RELEASED"), name + " release centers server input")
    before, after = pose(name + "-BEFORE"), pose(name + "-HELD")
    samples = frames(pilot_log, name + "-BEFORE")
    change = None
    if before and after:
        if slot < 3 and samples:
            frame = samples[-1]
            forward, up = xyz(frame, "forward"), xyz(frame, "up")
            direction = (cross(up, forward), up, forward)[slot]
            change = sum((a-b)*d*sign for a, b, d in zip(after[0], before[0], direction))
        elif slot >= 3:
            change = (after[1][slot-3]-before[1][slot-3])*sign
    check(change is not None and change > (.01 if slot < 3 else .001),
          name + " moves the physical body in its requested direction", "delta=" + str(change))
    check("applied=true" in data(name + "-HELD"), name + " is applied by the real physics backend")

for label in ("MENU-NEUTRAL", "FOCUS-NEUTRAL", "FREELOOK-HELD", "FREELOOK-RELEASED",
              "NO-THROTTLE-CRUISE", "LEASE-RETAKEN", "FIGHTER-RETAKEN"):
    check(neutral(label), label + " has no pending steering or translation")
check(any(f.get("menu") == "PauseScreen" for f in frames(pilot_log, "MENU-NEUTRAL")),
      "menu neutral was sampled while a real menu was open")
check(any(f.get("focus") == "false" for f in frames(pilot_log, "FOCUS-NEUTRAL")),
      "focus neutral was sampled while the GLFW window lacked focus")

before, after = pose("BRAKE-BEFORE"), pose("BRAKE-HELD")
speeds = [math.sqrt(sum(v*v for v in p[0])) for p in (before, after)] if before and after else []
check(len(speeds) == 2 and speeds[0] > .1 and speeds[1] < speeds[0]-.02,
      "held brake physically reduces coasting speed with velocity damping disabled", str(speeds))
check(leased("WITNESS-NO-CONTROL"), "witness physical input cannot take the pilot's Conn lease")
check("unseated Take and flight packet sent" in evidence.get("witness_packet", "")
      and neutral("WITNESS-NO-CONTROL"), "unseated witness flight packets cannot set Halcyon demand")
check(free("RELEASED") and "riding=true" in beats.get("RELEASED", {}).get("pilot", ""),
      "release frees the lease while the pilot stays seated")
check(leased("LEASE-RETAKEN"), "pilot retakes the same station through its real input")
check("single fighter packet followed by computer HOLD" in evidence.get("computer_handoff", "")
      and "autopilot=HOLD/" in data("COMPUTER-HOLD-AFTER-DEADLINE"),
      "computer HOLD survives the superseded fighter input deadline on the same chair")
for label in ("POWERED-EXIT", "DEAD-EXIT"):
    check(free(label) and "riding=false" in beats.get(label, {}).get("pilot", ""),
          label + " leaves the seat and frees the station")
check("generation=0" in beats.get("DEAD-PLANT", {}).get("pilot", ""), "dead-plant exit tested at zero generation")
for key in ("powered_exit_timing", "dead_exit_timing"):
    match = re.search(r"stood=true after (\d+) ticks", evidence.get(key, ""))
    check(bool(match and int(match[1]) <= 20), key + " completes within twenty observed client ticks",
          evidence.get(key, "missing"))
walking = evidence.get("vanilla_walk", {})
before = re.search(r"player=\(([^)]+)\)", walking.get("before", ""))
after = re.search(r"player=\(([^)]+)\)", walking.get("walking", ""))
walked = math.dist(vector(before[1]), vector(after[1])) if before and after else 0
check(walked > .05 and "vanillaForward=true" in walking.get("walking", ""),
      "after exit physical W reaches vanilla movement", "metres=" + str(walked))
check(any("screen=" + name in evidence.get("vanilla_inventory", "")
          for name in ("InventoryScreen", "CreativeModeInventoryScreen")),
      "after exit physical E opens vanilla inventory")

for label in ("CHASE", "roll-port-HELD", "pitch-down-HELD", "FREELOOK-HELD", "FREELOOK-RELEASED"):
    samples = frames(pilot_log, label)
    dots = [float(f["cameraDot"]) for f in samples if f.get("chase") == "true"]
    check(bool(dots) and min(dots) > .995, label + " actual rendered camera agrees with fighter pose",
          "samples=%d minQuaternionDot=%s" % (len(dots), min(dots) if dots else None))
for label in ("FIRST-PERSON", "FIRST-PERSON-AFTER-F5", "FIRST-FREELOOK", "FIRST-RECENTERED"):
    samples = frames(pilot_log, label)
    distances = [float(f["eyeDistance"]) for f in samples if f.get("chase") == "false"]
    check(bool(distances) and min(distances) >= 0 and max(distances) < 2,
          label + " actual camera stays at the seated eye", str(distances))
    check("cameraType=FIRST_PERSON" in beats.get(label, {}).get("pilot", ""),
          label + " selects first-person despite the prior vanilla third-person option")
first_looked = frames(pilot_log, "FIRST-FREELOOK")
first_reset = frames(pilot_log, "FIRST-RECENTERED")
look_angle = xyz(first_looked[-1], "angles") if first_looked else None
reset_angle = xyz(first_reset[-1], "angles") if first_reset else None
check(look_angle is not None and reset_angle is not None and
      (abs(look_angle[0]-reset_angle[0]) > 1 or abs(look_angle[1]-reset_angle[1]) > 1),
      "first-person Alt changes only the pilot's look")
check(bool(first_reset) and abs(reset_angle[1]) < .05 and
      abs((reset_angle[0]-float(first_reset[-1]["seatYaw"])+180) % 360 - 180) < .05,
      "first-person Alt release returns to the chair's local yaw and zero pitch")
check(neutral("FIRST-FREELOOK") and neutral("FIRST-RECENTERED"),
      "first-person free-look never steers the server")

looked = frames(pilot_log, "FREELOOK-HELD")
reset = frames(pilot_log, "FREELOOK-RELEASED")
check(bool(looked and reset) and any(f.get("camera") != reset[-1].get("camera") for f in looked),
      "free-look moves the camera and release returns to the ship-following pose")
os_stick = stick("OS-MOUSE-HELD")
check(evidence.get("os_mouse", {}).get("accepted") == 80
      and "mouseGrabbed=true" in beats.get("OS-MOUSE-HELD", {}).get("pilot", "")
      and "cursorMode=212995" in beats.get("OS-MOUSE-HELD", {}).get("pilot", ""),
      "all eighty OS mouse events were accepted while Minecraft held the disabled cursor")
check("boundary-mouse" in pilot_log and os_stick is not None
      and abs(os_stick[3]) + abs(os_stick[4]) > .01 and neutral("OS-MOUSE-AFTER"),
      "OS relative mouse movement reaches the real steering path and then centers", str(os_stick))
os_before, os_after = pose("OS-MOUSE-BEFORE"), pose("OS-MOUSE-HELD")
check(os_before is not None and os_after is not None
      and os_after[1][0] < os_before[1][0]-.001 and os_after[1][1] < os_before[1][1]-.001,
      "OS mouse up/right physically pitches up and yaws starboard",
      str([p[1] for p in (os_before, os_after) if p is not None]))

witness = frames(witness_log)
positions = [xyz(f, "at") for f in witness]
distance = max((math.dist(positions[0], at) for at in positions), default=0) if positions else 0
check(distance > .2, "second real client sees the rendered Halcyon move", "max metres=" + str(distance))
check(any("Pilot:true" in f.get("remote", "") for f in witness),
      "second real client sees the pilot mounted on the seat")
check(neutral("CAPITAL-MODE-HELD"), "held fighter W cannot become capital pitch across a mode change")
capital = stick("CAPITAL-PITCH-HELD")
check(capital is not None and capital[3] > .99 and all(abs(v) < .002 for i, v in enumerate(capital) if i != 3),
      "fresh physical W retains legacy capital pitch controls", str(capital))
for label in ("CAPITAL", "FIGHTER-RETAKEN"):
    expected = "false" if label == "CAPITAL" else "true"
    check(any(f.get("active") == expected for f in frames(pilot_log, label)),
          label + " selects the expected profile")
    hover = "true" if label == "CAPITAL" else "false"
    check(neutral(label) and "hover=" + hover in data(label),
          label + " restores its own server-authoritative neutral and hover semantics")

if evidence.get("coverage_revision", 1) >= 2:
    chair = frames(pilot_log, "CHAIR-CAMERA")
    check(any(f.get("hud") == "true" and f.get("feed") == "true" and f.get("mode") == "FLIGHT"
              for f in chair), "chair FLIGHT presents an actual retained exterior image with its hologram HUD")
    for name in ("EXTERIOR-FPV", "FPV-RECENTERED", "FPV-LOOP-RELEASED"):
        samples = frames(pilot_log, name)
        check(bool(samples) and all(f.get("fpv") == "true" and f.get("hud") == "true"
                                   and float(f["cameraDot"]) > .995 for f in samples),
              name + " keeps the hologram HUD and the correct full-attitude virtual camera")
        check(bool(samples) and min(float(f["eyeDistance"]) for f in samples) > 3
              and "riding=true" in beats.get(name, {}).get("pilot", ""),
              name + " moves only the camera outside while the pilot remains mounted")
    for angle, axis, sign in (("CHASE", 2, -1), ("BOW", 2, 1), ("PORT", 0, 1),
                               ("STARBOARD", 0, -1), ("ABOVE", 1, 1)):
        samples = [f for f in frames(pilot_log, "FEED-" + angle)
                   if f.get("feed") == "true" and f.get("feedEye") != "none"]
        offset = None
        if samples:
            frame = samples[-1]
            delta = tuple(a-b for a, b in zip(xyz(frame, "feedEye"), xyz(frame, "at")))
            forward, up = xyz(frame, "forward"), xyz(frame, "up")
            direction = (cross(up, forward), up, forward)[axis]
            offset = sum(a*b for a, b in zip(delta, direction)) * sign
        check(offset is not None and offset > 10, "F12 renders the " + angle + " exterior angle",
              "ship-relative offset=" + str(offset))
        command = stick("FEED-" + angle)
        check(command is not None and command[2] > .99,
              "switching to " + angle + " leaves held forward thrust active")
    check(neutral("FPV-FREELOOK") and neutral("FPV-RECENTERED"),
          "FPV free-look and recenter never become a steering command")
    loop = frames(pilot_log, "FPV-PITCH-LOOP")
    travel = sum(math.acos(max(-1, min(1, sum(x*y for x, y in zip(xyz(a, "forward"), xyz(b, "forward"))))))
                 for a, b in zip(loop, loop[1:]))
    inversion = min((sum(x*y for x, y in zip(xyz(loop[0], "up"), xyz(f, "up"))) for f in loop), default=1)
    check(travel > 2 * math.pi and inversion < -.8,
          "physical mouse pitch completes a full loop through inversion", "degrees=" + str(math.degrees(travel)))
    check(bool(loop) and all(f.get("fpv") == "true" and f.get("hud") == "true"
                            and float(f["cameraDot"]) > .995 for f in loop),
          "FPV and holograms follow the complete physical loop without a world-up camera snap")
    released = pose("FPV-LOOP-RELEASED")
    check(neutral("FPV-LOOP-RELEASED") and released is not None and abs(released[1][0]) < .3,
          "releasing loop input physically damps pitch below 0.3 rad/s")
    returned = frames(pilot_log, "FPV-RETURNED")
    check(bool(returned) and all(f.get("fpv") == "false" and 0 <= float(f["eyeDistance"]) < 2
                                for f in returned), "F4 returns the camera to the actual chair")

if evidence.get("coverage_revision", 1) >= 3:
    systems = evidence.get("solo_systems", "")
    check("state=LOCKED" in systems, "the Conn targeting keys acquire a real target lock in Direct Mouselook")
    rows = re.compile(r"Bank\[bank=WeaponBank\[family=(\w+), sector=(\w+)\], counts=\[([0-9, ]+)\]\]")
    fired = set()
    for line in systems.splitlines():
        if "bank fire result for Pilot on ship " not in line:
            continue
        for family, sector, counts in rows.findall(line):
            if int(counts.split(",")[0]) > 0:
                fired.add(family)
    check(bool(fired & {"PHASER", "BEAM"}), "physical left mouse fires the Conn's real bank", str(fired))
    check("LAUNCHER" in fired, "physical right mouse launches the Conn's real torpedo salvo")
    check("power=E8" in data("SOLO-ENGINE-PIPS") and "power=E4 S4 W4" in data("SOLO-BALANCED-PIPS"),
          "F6 and F9 operate authoritative power pips from the same pilot chair")
    allocations = sorted(int(v) for v in re.findall(
        r"Pilot at the conn seat sent Button\[page=ENGINEERING, button=(\d+)\]", systems))
    check(allocations == [51, 52, 54, 56, 58, 60]
          and not re.search(r"shield\.set_allocation[/ ](?:REFUSED|REJECTED)", systems),
          "keypad 8 operates all six installed shield faces through the Conn", str(allocations))
    check(leased("SOLO-SYSTEMS") and "riding=true" in beats.get("SOLO-SYSTEMS", {}).get("pilot", ""),
          "weapons, targets, shields and power are operated without leaving the pilot chair")
    check(leased("SHIFT-RESERVED") and "riding=true" in beats.get("SHIFT-RESERVED", {}).get("pilot", "")
          and neutral("SHIFT-RESERVED"), "holding Shift beyond the sneak failsafe never ejects or invents thrust")
    diagonal = stick("DIAGONAL-HELD")
    check(diagonal is not None and diagonal[:3] == (-1.0, 1.0, 1.0) and diagonal[3:] == (0.0, 0.0, 0.0),
          "W+D+Space request independent forward/starboard/up thrusters", str(diagonal))
    before, after = pose("DIAGONAL-BEFORE"), pose("DIAGONAL-HELD")
    basis = frames(pilot_log, "DIAGONAL-BEFORE")
    local_change = []
    if before and after and basis:
        forward, up = xyz(basis[-1], "forward"), xyz(basis[-1], "up")
        delta = tuple(a-b for a, b in zip(after[0], before[0]))
        local_change = [sum(a*b for a, b in zip(delta, axis)) * sign
                        for axis, sign in ((cross(up, forward), -1), (up, 1), (forward, 1))]
    check(len(local_change) == 3 and min(local_change) > .01,
          "diagonal input physically accelerates along all three requested local axes", str(local_change))
    check(neutral("DIAGONAL-RELEASED"), "releasing diagonal keys centers every translation axis")
    check("linearDamping=false" in data("DAMPERS-OFF") and "angularDamping=true" in data("DAMPERS-OFF"),
          "a brief X press disables linear dampeners without changing rotational stabilization")
    drift_before, drift_after = pose("DRIFT-BEFORE"), pose("DRIFT-AFTER-TURN")
    speed_before = math.sqrt(sum(x*x for x in drift_before[0])) if drift_before else 0
    speed_after = math.sqrt(sum(x*x for x in drift_after[0])) if drift_after else 0
    drift_alignment = (sum(a*b for a, b in zip(drift_before[0], drift_after[0])) / (speed_before*speed_after)
                       if speed_before > .1 and speed_after > .1 else 0)
    check(speed_before > 1 and .75 < speed_after/speed_before < 1.25 and drift_alignment > .95
          and neutral("DRIFT-AFTER-TURN"), "dampeners off preserves world momentum while turning",
          "speed=%s -> %s, velocity dot=%s" % (speed_before, speed_after, drift_alignment))
    earlier, later = frames(pilot_log, "DRIFT-BEFORE"), frames(pilot_log, "DRIFT-AFTER-TURN")
    turned = (math.degrees(math.acos(max(-1, min(1, sum(a*b for a, b in zip(
        xyz(earlier[-1], "forward"), xyz(later[-1], "forward"))))))) if earlier and later else 0)
    check(turned > 5, "the ship actually changes facing during the unpowered drift", "degrees=" + str(turned))
    stopped = pose("DAMPERS-STOP")
    stopped_speed = math.sqrt(sum(x*x for x in stopped[0])) if stopped else float("inf")
    check("linearDamping=true" in data("DAMPERS-STOP") and neutral("DAMPERS-STOP")
          and stopped_speed < speed_after * .75, "X restores physical counterthrust and reduces unwanted drift",
          "speed=" + str(stopped_speed))
    menu = beats.get("MENU-NEUTRAL", {}).get("pilot", "")
    check("mouseGrabbed=false" in menu, "opening a GUI releases mouse capture normally")

if evidence.get("coverage_revision", 1) >= 4:
    check("boundary-key key.keyboard.f10" in evidence.get("capital_mode_boundary", "")
          and any(f.get("active") == "true" for f in frames(pilot_log, "FIGHTER-RETAKEN"))
          and neutral("FIGHTER-RETAKEN") and "hover=false" in data("FIGHTER-RETAKEN"),
          "a between-tick mode press leaves capital controls and restores neutral fighter handling")
    check("boundary-key X pressed and released inside GUI" in evidence.get("menu_key_boundary", "")
          and "linearDamping=true" in data("MENU-KEY-CLOSED") and neutral("MENU-KEY-CLOSED"),
          "a GUI press cannot toggle dampeners after the GUI closes within the same tick")
    check(any("riding=true" in value for value in evidence.get("resit_attempts", [])),
          "ordinary chair use restores the actual mount before the power-loss exit test",
          str(evidence.get("resit_attempts", [])))

shots = list((out / "screenshots").glob("*/fighter-*.png"))
check(len(shots) >= 6, "screenshots retained for pilot and witness", str(len(shots)))
summary = "\n".join(results) + "\n"
(out / "summary.txt").write_text(summary)
print(summary, end="")
sys.exit(any(line.startswith("FAIL ") for line in results))
