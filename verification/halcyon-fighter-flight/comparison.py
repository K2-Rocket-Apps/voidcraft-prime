"""Six real chairs, normal dev boarding/right-click admission and physical keyboard/mouse controls."""
import re
import time


def exercise(pilot, witness, console, beat, hold, brake, server_log, evidence):
    evidence["comparison_mounts"] = {}
    evidence["comparison_exits"] = {}
    evidence["comparison_guis"] = {}
    config = pilot.dir / "config/voidcraft-flight.properties"
    evidence["preferences_before"] = config.read_text()
    hold("backslash", 1.4)
    for number in range(1, 7):
        prefix = "STYLE-" + str(number)
        print("COMPARISON " + prefix, flush=True)
        console("execute as Pilot at Pilot run voidcraftdev scenario halcyon-flight board " + str(number))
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
        time.sleep(1)
        beat(prefix + "-FORWARD", ship_id=ship)
        pilot.input.key("w", False)
        brake()
        beat(prefix + "-STOPPED", ship_id=ship)
        if number == 4:
            pilot.act("turn 40 0 12")
            pilot.input.move(100, -40)
            pilot.act("frames 4")
            beat(prefix + "-MOUSE-IGNORED", ship_id=ship)
            pilot.input.key("Right", True)
            time.sleep(1)
            beat(prefix + "-ROTATING", ship_id=ship)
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
            turning = pilot.start("turn 25 0 60")
            time.sleep(.8)
            beat(prefix + "-ROTATING", ship_id=ship)
            pilot.done(turning)
        pilot.act("frames 4")
        time.sleep(.3)
        beat(prefix + "-MOUSE-STOPPED", ship_id=ship)
        if number in (1, 5):
            pilot.input.tap("Home")
        brake()
        # Drone should correct the bank; other styles keep it. Never set a ship orientation here.
        pilot.input.key("e", True)
        time.sleep(.5)
        beat(prefix + "-BANKING", ship_id=ship)
        pilot.input.key("e", False)
        time.sleep(3)
        beat(prefix + "-BANK-RELEASED", ship_id=ship)
        brake()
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
        pilot.act("menu")
        evidence["comparison_guis"][str(number)] = pilot.act("status")
        pilot.act("close")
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
        brake()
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
    console("execute as Pilot at Pilot run voidcraftdev scenario halcyon-flight stop")
    time.sleep(5)
    evidence["comparison_cleanup"] = pilot.act("status")
    evidence["comparison_cleanup_server"] = server_log.read_text(errors="replace")[-25000:]
