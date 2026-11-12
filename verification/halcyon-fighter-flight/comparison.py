"""Six real chairs, normal dev boarding/right-click admission and physical keyboard/mouse controls."""
import re
import math
import time


def exercise(pilot, witness, console, beat, hold, brake, server_log, evidence):
    evidence["comparison_mounts"] = {}
    evidence["comparison_exits"] = {}
    evidence["comparison_guis"] = {}
    config = pilot.dir / "config/voidcraft-flight.properties"
    evidence["preferences_before"] = config.read_text()
    def observed_motion():
        source = evidence["beats"][-1]["server"]
        match = re.search(r"9 pose: .*?\| v \(([^)]+)\) m/s \| omega ship "
                          r"\(pitch ([-+0-9.]+), yaw ([-+0-9.]+), roll ([-+0-9.]+)\)", source)
        if not match:
            return None
        velocity = tuple(float(v.strip()) for v in match[1].split(","))
        angular = tuple(float(match[i]) for i in (2, 3, 4))
        return velocity, angular

    def measure_until(name, ship, predicate):
        deadline = time.monotonic() + 45
        while time.monotonic() < deadline:
            beat(name, ship_id=ship)
            motion = observed_motion()
            if motion is not None and predicate(motion):
                return
        raise RuntimeError("physical condition did not arrive: " + name)

    def stop(name, ship):
        pilot.input.key("Control_L", True)
        try:
            measure_until(name, ship, lambda m: math.dist(m[0], (0, 0, 0)) < .35
                          and max(map(abs, m[1])) < .03)
        finally:
            pilot.input.key("Control_L", False)
        time.sleep(.3)

    set_number = evidence.get("comparison_set", 1)
    scenario = "halcyon-flight-2" if set_number == 2 else "halcyon-flight"
    hold("backslash", 1.4)
    for slot in range(1, 7):
        number = slot + (set_number - 1) * 6
        prefix = "STYLE-" + str(number)
        print("COMPARISON " + prefix, flush=True)
        console("execute as Pilot at Pilot run voidcraftdev scenario " + scenario + " board " + str(slot))
        time.sleep(3)
        found = pilot.act("find " + str(number))
        ship = re.search(r"Halcyon " + str(number) + r" [^\n]* assembled as [^\n]*=ship#(\d+)",
                         server_log.read_text(errors="replace")).group(1)
        mount = pilot.act("sit")
        evidence["comparison_mounts"][str(number)] = mount
        if "riding=true" not in mount:
            raise RuntimeError("comparison mount failed: " + prefix + " " + mount)
        time.sleep(2)
        pilot.input.tap("v")
        time.sleep(.6)
        beat(prefix + "-SEATED", ship_id=ship)
        pilot.act("shot comparison-" + str(number) + "-chase")
        # All six still translate with the physical W key and stop with actual opposing engines.
        pilot.input.key("w", True)
        measure_until(prefix + "-FORWARD", ship, lambda m: math.dist(m[0], (0, 0, 0)) > 2)
        pilot.input.key("w", False)
        stop(prefix + "-STOPPED", ship)
        if number == 4:
            pilot.act("turn 40 0 12")
            pilot.input.move(100, -40)
            pilot.act("frames 4")
            beat(prefix + "-MOUSE-IGNORED", ship_id=ship)
            pilot.input.key("Right", True)
            measure_until(prefix + "-ROTATING", ship, lambda m: m[1][1] < -.05)
            pilot.input.key("Right", False)
            fire_start = len(server_log.read_text(errors="replace"))
            pilot.input.click(1)
            pilot.input.click(3)
            time.sleep(1)
            evidence["keyboard_fire"] = server_log.read_text(errors="replace")[fire_start:]
            evidence["keyboard_weapon_cursor"] = pilot.act("status")
            pilot.input.key("Alt_L", True)
            time.sleep(.5)
            evidence["keyboard_alt"] = pilot.act("status")
            pilot.input.key("Alt_L", False)
            time.sleep(.5)
            evidence["keyboard_cursor_restored"] = pilot.act("status")
        else:
            if number == 10:
                strafing = pilot.start("turn 25 -20 80")
                measure_until(prefix + "-MOUSE-STRAFE", ship, lambda m: math.dist(m[0], (0, 0, 0)) > 1)
                pilot.done(strafing)
                stop(prefix + "-STRAFE-STOPPED", ship)
                pilot.input.key("grave", True)
            if number == 12:
                pilot.input.key("grave", True)
                pilot.act("turn 120 -20 1")
                pilot.act("frames 4")
                beat(prefix + "-PREVIEW", ship_id=ship)
                pilot.act("shot comparison-12-preview")
                pilot.input.key("grave", False)
                measure_until(prefix + "-ROTATING", ship, lambda m: m[1][1] < -.05)
            else:
                turning = pilot.start("turn 25 0 120")
                measure_until(prefix + "-ROTATING", ship,
                              lambda m: m[1][2] > .05 if number == 8 else m[1][1] < -.05)
                pilot.done(turning)
            if number == 10:
                pilot.input.key("grave", False)
        pilot.act("frames 4")
        time.sleep(.3)
        beat(prefix + "-MOUSE-STOPPED", ship_id=ship)
        if number in (5, 11, 12):
            measure_until(prefix + "-AIM-SETTLED", ship, lambda m: max(map(abs, m[1])) < .03)
        if number in (1, 5, 7, 11, 12):
            pilot.input.tap("Home")
        stop(prefix + "-ROTATION-STOPPED", ship)
        # Drone should correct the bank; other styles keep it. Never set a ship orientation here.
        pilot.input.key("e", True)
        measure_until(prefix + "-BANKING", ship, lambda m: m[1][2] > .15)
        pilot.input.key("e", False)
        time.sleep(3)
        beat(prefix + "-BANK-RELEASED", ship_id=ship)
        stop(prefix + "-SETTLED", ship)
        if number in (3, 5, 9, 11, 12):
            pilot.act("computer-order hold")
            pilot.act("frames 35")
            beat(prefix + "-COMPUTER-HOLD", ship_id=ship)
            stop(prefix + "-MANUAL-RETAKEN", ship)
        if number == 7:
            measure_until(prefix + "-SPRING-CENTERED", ship, lambda m: max(map(abs, m[1])) < .03)
        if number == 2:
            pilot.input.tap("x")
            pilot.input.tap("z")
            evidence["preferences_after_comparison_2"] = config.read_text()
            pilot.input.tap("x")
            pilot.input.tap("z")
        if number == 1:
            pilot.act("turn 30 0 1")
        if number == 5:
            pilot.act("turn 50 -20 1")
            pilot.act("shot comparison-5-aim")
        menu = pilot.start("menu 60")
        time.sleep(.5)
        evidence["comparison_guis"][str(number)] = pilot.act("status")
        pilot.done(menu)
        pilot.act("frames 4")
        time.sleep(.4)
        beat(prefix + "-GUI-RESTORED", ship_id=ship)
        pilot.input.tap("F4")
        pilot.input.tap("F12")
        time.sleep(1)
        pilot.act("shot comparison-" + str(number) + "-fpv")
        if number == 1:
            pilot.act("turn 30 -15 1")
            pilot.act("shot comparison-1-stick")
            pilot.input.tap("Home")
        stop(prefix + "-SETTLED", ship)
        exiting = pilot.start("watchexit")
        hold("backslash", 1.4)
        evidence["comparison_exits"][str(number)] = pilot.done(exiting)
        beat(prefix + "-EXIT", ship_id=ship)
        if "riding=true" in pilot.act("status"):
            raise RuntimeError("comparison exit failed: " + prefix)
    # Admission again after flying/rotating the last hull, without teleporting or granting a seat.
    evidence["comparison_reentry"] = pilot.act("sit")
    if "riding=true" not in evidence["comparison_reentry"]:
        raise RuntimeError("comparison re-entry failed")
    # Stop while occupied verifies normal seat removal and the boarding return snapshot.
    console("execute as Pilot at Pilot run voidcraftdev scenario " + scenario + " stop")
    time.sleep(5)
    evidence["comparison_cleanup"] = pilot.act("status")
    evidence["comparison_cleanup_server"] = server_log.read_text(errors="replace")[-25000:]
