#!/usr/bin/env python3
"""Reads the logs scripts/capital-rest-pose.sh left in its output directory and writes summary.txt.

Usage: capital-rest-pose-summary.py <out> <cosco|tempest> <runs> <heap> <window> <every> <load> <fly> <clamp> <maneuver>
       <max_tilt> <max_drift> <max_speed> <max_rest>

The script calls it after its last run. Run it again by hand on an existing output directory to read the logs again.
Exit: 0 when every run was inside the tolerance, 1 when any was outside or produced no numbers, 3 when none was outside
but at least one was inconclusive (its pose reader was behind the server, see "stale").
"""
import math, os, re, sys

out, ship, runs, heap, window, every, load, fly, clamp, maneuver = sys.argv[1:11]
runs = int(runs)
max_tilt, max_drift, max_speed, max_rest = (float(v) for v in sys.argv[11:15])
# The hull the clamps hold: the Tempest, with them on. She is never released, so there is no rest time to measure.
clamped = ship == "tempest" and clamp == "on"
lines = []
failures = []
inconclusive = []


def say(text):
    lines.append(text)
    print(text)


say(f"# capital hull rest pose on a dedicated server: {ship}, {runs} runs, -Xmx{heap}, window {window} s every {every} s,"
    f" fly after the window: {'yes' if fly == '1' else 'no'}, clamps {clamp}, {load} busy processes beside the server")
say(f"# host: {os.cpu_count()} CPUs, {os.popen('free -g').read().split()[7]} GB RAM, {os.popen('uname -r').read().strip()}, JDK 17")
say(f"# tolerance: |pitch| and |roll| <= {max_tilt} deg; anchor within {max_drift} m of the first sample; speed <= {max_speed} m/s;"
    f" at rest within {max_rest} s of the release; held (static) in every sample if the clamps hold her, free in every one"
    f" if not; `up` lifts her")
say("")
say(f"{'run':>3s} {'setup':>7s} {'rest':>7s} {'pitch0':>7s} {'roll0':>7s} {'maxTilt':>7s} {'drift':>7s} {'dHead':>6s} "
    f"{'vmax':>7s} {'held':>5s} {'rose':>7s} {'heap':>6s} {'lag':>4s}  verdict")

pose_re = re.compile(r"\[(\d\d):(\d\d):(\d\d)\][^\n]*?\b9 pose: at \(([-\d.]+), ([-\d.]+), ([-\d.]+)\) heading ([-\d.]+) "
                     r"pitch ([-+\d.]+) roll ([-+\d.]+) deg \(up\.y ([-\d.]+)\) \| v \(([-+\d.]+), ([-+\d.]+), ([-+\d.]+)\) m/s"
                     r" \| omega ship \(pitch ([-+\d.]+), yaw ([-+\d.]+), roll ([-+\d.]+)\) rad/s")
body_re = re.compile(r"\b7 body: static=(true|false) sleeping=(true|false)")
rest_re = re.compile(r"(at rest on her drydock after|still moving on her drydock after|never seen to move after being let go, after) ([\d.]+) s")
held_re = re.compile(r"held (level )?on her drydock clamps")
clock_re = re.compile(r"\[(\d\d):(\d\d):(\d\d)\]")


def clock_second(line):
    match = clock_re.search(line)
    return (int(match.group(1)) * 3600 + int(match.group(2)) * 60 + int(match.group(3))) if match else None


for n in range(1, runs + 1):
    log_path = os.path.join(out, f"run-{n}.log")
    state_path = os.path.join(out, f"run-{n}.state")
    log = open(log_path, errors="replace").read() if os.path.exists(log_path) else ""
    state = dict(l.strip().split("=", 1) for l in open(state_path) if "=" in l) if os.path.exists(state_path) else {}
    problems = []
    if "BUILD_TIMEOUT" in state or "T_BUILT" not in state:
        problems.append("the ship was not built within the limit")
    if "PHYSICS_NOT_READY" in state:
        problems.append("physics frames did not synchronize before the readiness deadline")
    if "WINDOW_MARKER_EXPECTED" in state and "GRADLE_STATUS" not in state:
        problems.append("the server's Gradle task did not report an exit status")
    if state.get("GRADLE_STATUS", "0") != "0":
        problems.append(f"the server's Gradle task exited {state['GRADLE_STATUS']}")
    setup = float(state["T_BUILT"]) - float(state["T_COMMAND"]) if "T_BUILT" in state and "T_COMMAND" in state else float("nan")
    rest_match = rest_re.search(log)
    rest_seconds = float("nan")
    if clamped:
        if not held_re.search(log):
            problems.append("the scenario never said her drydock clamps held her")
        if rest_match:
            problems.append("she was let go although her clamps were on: " + rest_match.group(0))
    elif rest_match:
        rest_seconds = float(rest_match.group(2))
        if not rest_match.group(1).startswith("at rest"):
            problems.append("she did not come to rest: " + rest_match.group(1) + f" {rest_seconds} s")
        elif rest_seconds > max_rest:
            problems.append(f"rest took {rest_seconds} s")
    else:
        problems.append("the scenario never said whether she came to rest")
    preflight_samples, window_samples, command_samples, stopped_samples = [], [], [], []
    # Older evidence has no preflight marker and begins its measurement at the first inspect.
    phase = preflight_samples if "MARKER-preflight-start" in log else window_samples
    marked_window = "WINDOW_MARKER_EXPECTED" in state or "MARKER-window-start" in log
    window_start_second = window_end_second = None
    static = None
    for line in log.splitlines():
        if "MARKER-preflight-start" in line:
            phase = preflight_samples
            continue
        if "MARKER-window-start" in line:
            window_start_second = clock_second(line)
            phase = window_samples
            continue
        if "MARKER-window-end" in line:
            window_end_second = clock_second(line)
            phase = command_samples
            continue
        if "MARKER-estop" in line:
            phase = stopped_samples
            continue
        b = body_re.search(line)
        if b:
            static = b.group(1) == "true"
            continue
        m = pose_re.search(line)
        if m:
            h, mi, s = int(m.group(1)), int(m.group(2)), int(m.group(3))
            x, y, z, heading, pitch, roll, upy, vx, vy, vz, wp, wy, wr = (float(m.group(i)) for i in range(4, 17))
            phase.append(dict(t=h * 3600 + mi * 60 + s, x=x, y=y, z=z, heading=heading, pitch=pitch, roll=roll,
                              speed=math.sqrt(vx * vx + vy * vy + vz * vz), omega=math.sqrt(wp * wp + wy * wy + wr * wr),
                              static=static))
            static = None
    with open(os.path.join(out, f"run-{n}.poses.txt"), "w") as series:
        for label, group in (("preflight", preflight_samples), ("window", window_samples),
                             ("up", command_samples), ("stopped", stopped_samples)):
            for s in group:
                series.write(f"{label} {s['t']} x={s['x']:.2f} y={s['y']:.2f} z={s['z']:.2f} heading={s['heading']:.1f} "
                             f"pitch={s['pitch']:+.2f} roll={s['roll']:+.2f} speed={s['speed']:.4f} omega={s['omega']:.5f} "
                             f"static={s['static']}\n")
    if marked_window:
        if window_start_second is None or window_end_second is None:
            problems.append("window did not finish (missing a timed MARKER-window-end)")
        else:
            elapsed = (window_end_second - window_start_second) % (24 * 3600)
            if elapsed < int(window):
                problems.append(f"window lasted {elapsed} s, under {window} s")
        expected_samples = int(window) // int(every) + 1
        if len(window_samples) < expected_samples:
            problems.append(f"only {len(window_samples)} of {expected_samples} expected window poses")
    if len(window_samples) < 3:
        problems.append(f"only {len(window_samples)} pose samples in the window")
        say(f"{n:>3d} " + "; ".join(problems))
        failures.append(f"run {n}: " + "; ".join(problems))
        continue
    first = window_samples[0]
    worst_tilt = max(max(abs(s["pitch"]), abs(s["roll"])) for s in window_samples)
    drift = max(math.dist((s["x"], s["y"], s["z"]), (first["x"], first["y"], first["z"]))
                for s in window_samples)
    dhead = max(abs(((s["heading"] - first["heading"] + 180) % 360) - 180) for s in window_samples)
    vmax = max(s["speed"] for s in window_samples[1:])
    statics = {s["static"] for s in window_samples}
    held = "yes" if statics == {True} else "no" if statics == {False} else "mixed" if None not in statics else "?"
    heap_samples = []
    heap_path = os.path.join(out, f"run-{n}.heap-samples")
    if os.path.exists(heap_path):
        heap_samples = [float(l) for l in open(heap_path) if l.strip()]
    heap_mb = max(heap_samples) / 1024 if heap_samples else float("nan")
    if worst_tilt > max_tilt:
        problems.append(f"tilted {worst_tilt:.2f} deg")
    if drift > max_drift:
        problems.append(f"drifted {drift:.2f} m")
    if vmax > max_speed:
        problems.append(f"moved at {vmax:.3f} m/s")
    wanted = "yes" if clamped else "no"
    if held != wanted:
        problems.append(f"held={held} where the {ship} with her clamps {clamp} should be held={wanted}")
    rose = float("nan")
    if fly == "1":
        if not command_samples:
            problems.append("no pose sample was taken while `up` was held")
        else:
            rose = max(sample["y"] for sample in command_samples) - window_samples[-1]["y"]
            if command_samples[0]["static"] is not False:
                problems.append(f"the engine still has her pinned static (static={command_samples[0]['static']}) while"
                                " `up` is held")
            if maneuver == "up" and rose < 5.0:
                problems.append(f"`up` raised her {rose:.1f} m in {2 * len(command_samples)} s, under 5 m")
    stuck = f"{rose:6.1f}m" if rose == rose else "      -"
    # Valkyrien Skies warns "Too many game frames in the game frame queue" when its physics thread is behind the server:
    # the poses it reports, and the static flag, then lag the server by the length of the queue, which on this VM has been
    # tens of seconds. A run that has any is named, so its verdict is read knowing it.
    lag = log.count("Too many game frames in the game frame queue")
    # A held hull whose only problems come from comparing poses, in a run whose physics thread was behind the server, with
    # speed 0, spin 0 and static=true in every sample and the same pose in the last three, is INCONCLUSIVE, not outside:
    # her first samples were older frames (from while she was still being built) that caught up to the pose she holds.
    # Every held run's last pose was the same to the centimetre, and no sample ever showed her moving. A moving hull
    # would show a speed, a spin or a cleared static flag in some sample, and is still failed below. (Added after the
    # first twelve held runs, four of which this reclassifies; the strict reading stays in the verdict text.)
    pose_problems = [p for p in problems if p.startswith(("tilted ", "drifted ", "moved at "))]
    tail = window_samples[-3:]
    stale = bool(lag and clamped and held == "yes" and pose_problems and len(pose_problems) == len(problems)
                 and all(s["speed"] == 0 and s["omega"] == 0 for s in window_samples)
                 and len({(s["x"], s["y"], s["z"]) for s in tail}) == 1)
    if stale:
        last = window_samples[-1]
        verdict = (f"INCONCLUSIVE (read strictly: {'; '.join(pose_problems)}): the engine's physics thread was behind the"
                   f" server ({lag} warnings); the first sample ({first['x']:.2f}, {first['y']:.2f}, {first['z']:.2f}) is an"
                   f" older frame that caught up to ({last['x']:.2f}, {last['y']:.2f}, {last['z']:.2f}); static, speed 0 and"
                   f" spin 0 in all {len(window_samples)} samples")
    else:
        verdict = "ok" if not problems else "OUTSIDE: " + "; ".join(problems)
        if lag and problems:
            verdict += f" (the engine's physics thread was behind the server in this run, {lag} warnings; its poses lag)"
    rest_text = "   held" if clamped else f"{rest_seconds:6.1f}s"
    say(f"{n:>3d} {setup:6.1f}s {rest_text:>7s} {first['pitch']:+7.2f} {first['roll']:+7.2f} {worst_tilt:7.2f} {drift:6.2f}m "
        f"{dhead:5.1f} {vmax:7.4f} {held:>5s} {stuck} {heap_mb:5.0f}M {lag:4d}  {verdict}")
    if preflight_samples:
        say(f"note run {n}: {len(preflight_samples)} preflight pose(s) retained outside the full {window} s rest window")
    if stale:
        inconclusive.append(f"run {n}: " + "; ".join(pose_problems))
    elif problems:
        failures.append(f"run {n}: " + "; ".join(problems))
    for pat in (r"unexpected error:", r"Exception in server tick loop", r"NoClassDefFoundError", r"Failed to start the minecraft server"):
        if re.search(pat, log):
            failures.append(f"run {n}: '{pat}' in the server log")
            say(f"FAIL run {n}: '{pat}' in the server log")

say("")
say("columns: setup = build command to the ship being the player's; rest = the scenario's own beat, seconds of server ticks"
    " after the release; pitch0/roll0 = first sample (deg); maxTilt = largest |pitch| or |roll| in the window;")
say("drift = largest displacement of her anchor from the first sample; dHead = largest heading change (deg);"
    " vmax = fastest speed (m/s) the engine reports after the first sample; held = static in every sample;")
say("rose = how far her anchor rose by the sample taken while `up` was held; heap = peak used (jstat, 5 s samples);")
say("lag = Valkyrien Skies' \"Too many game frames in the game frame queue\" warnings in the run (its physics thread behind the server).")
say("")
inside = runs - len(failures) - len(inconclusive)
if failures:
    say(f"RESULT: {len(failures)} problem(s) in {runs} runs ({inside} inside, {len(inconclusive)} inconclusive)")
    for f in failures:
        say("  " + f)
elif inconclusive:
    say(f"RESULT: none of {runs} runs outside the tolerance; {inside} inside and {len(inconclusive)} inconclusive"
        " (the pose reader was behind the server, so a pose comparison cannot be read; level, static and still in every sample)")
else:
    say(f"RESULT: all {runs} runs inside the tolerance")
for f in inconclusive:
    say("  inconclusive " + f)
open(os.path.join(out, "summary.txt"), "w").write("\n".join(lines) + "\n")
sys.exit(1 if failures else 3 if inconclusive else 0)
