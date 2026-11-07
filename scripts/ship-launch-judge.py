#!/usr/bin/env python3
"""Judge for scripts/ship-launch-repro.sh (Issue #599).

Reads the server log and decides, per hull, from the server's own output:

  * each phase's pose (`inspect flight` line 9) after the `say LAUNCH <ship> <phase>` mark;
  * every FLIGHTTRACE incident the physics-step recorder wrote (VsFlightRecorder), with the step whose
    residual (velocity change nothing Voidcraft applied, nor gravity, nor Valkyrien Skies' own drag and
    lift explains) was largest, and the velocity either side of it.

A hull FAILS when:
  1. any recorded step's residual exceeds RESIDUAL_LIMIT m/s (an unexplained impulse: the "God picked it
     up" signature), or
  2. any phase pose shows a speed above SPEED_LIMIT m/s (the programme never commands more than ~20 m/s), or
  3. after `dropped`/`droppedlate` (support off, she fell and struck the ground) she is more than
     REBOUND_LIMIT m above where she rests after landing, or rising faster than 1 m/s, or
  4. she never reported a pose in some phase (lost, unloaded, or the run ended early).

With --soak (LAUNCH_MODE=soak) the phases are the soak's marks: a hull FAILS on 1 or 2 above, on a pose
higher than SOAK_CEILING m above the ground or one never reported after the soak ended, and every
FLIGHTTRACE SUMMARY line's largest residual is printed so a quiet run is seen to have been recorded.

Usage: ship-launch-judge.py [--soak] <log> <ship> [<ship> ...]
Exit: 0 only when every hull passes.
"""
import re
import sys

RESIDUAL_LIMIT = 3.0
SPEED_LIMIT = 40.0
REBOUND_LIMIT = 4.0
SOAK_CEILING = 260.0
SUMMARY = re.compile(r"FLIGHTTRACE SUMMARY ship=(\d+) steps=(\d+) max_residual=([0-9.]+) at_step=(\d+) max_speed=([0-9.]+)")
PHASES = ["rest", "climbed", "hover", "cruised", "descending", "grounded", "grounded2", "scraped", "settled",
          "tilted", "tiltground", "tiltsettled", "dropheight", "dropped", "droppedlate"]

MARK = re.compile(r"\[Server\] LAUNCH (\S+) (\S+)")
POSE = re.compile(r"9 pose: at \(([-0-9.]+), ([-0-9.]+), ([-0-9.]+)\).*\| v \(([-+0-9.]+), ([-+0-9.]+), ([-+0-9.]+)\) m/s")
SHIP = re.compile(r"\[Server\] LAUNCH (\S+) SHIP (\d+)")
INCIDENT = re.compile(r"FLIGHTTRACE INCIDENT ship=(\d+) cause=(\S+) trigger_step=(\d+) mass=([0-9.]+).*worst_residual=([0-9.]+) worst_step=(\d+)")
STEP = re.compile(r"FLIGHTTRACE STEP ship=(\d+) step=(\d+) rel=(-?\d+).* vel=([-0-9.]+),([-0-9.]+),([-0-9.]+).*"
                  r"residual=([-0-9.NaN]+),([-0-9.NaN]+),([-0-9.NaN]+) \|res\|=([-0-9.NaN]+)")


def main(argv):
    soak = len(argv) > 1 and argv[1] == "--soak"
    if soak:
        argv = argv[:1] + argv[2:]
    if len(argv) < 3:
        print(__doc__)
        return 2
    log_path, ships = argv[1], argv[2:]
    with open(log_path, encoding="utf-8", errors="replace") as handle:
        lines = handle.read().splitlines()

    poses = {}
    current = None
    engine_by_kind = {}
    incidents = []
    steps = {}
    summaries = {}
    for line in lines:
        m = SHIP.search(line)
        if m:
            continue
        m = MARK.search(line)
        if m:
            current = (m.group(1), m.group(2))
            continue
        m = SUMMARY.search(line)
        if m:
            summaries.setdefault(int(m.group(1)), []).append((float(m.group(3)), float(m.group(5))))
            continue
        m = POSE.search(line)
        if m and current is not None and current not in poses:
            poses[current] = tuple(float(v) for v in m.groups())
            continue
        m = INCIDENT.search(line)
        if m:
            incidents.append({"engine": int(m.group(1)), "cause": m.group(2), "trigger": int(m.group(3)),
                              "mass": float(m.group(4)), "worst": float(m.group(5)),
                              "worst_step": int(m.group(6)), "kind": current[0] if current else "?",
                              "phase": current[1] if current else "?"})
            continue
        m = STEP.search(line)
        if m:
            steps[(int(m.group(1)), int(m.group(2)))] = m.groups()

    if soak:
        return judge_soak(ships, poses, incidents, steps, summaries)
    verdict = 0
    for kind in ships:
        failures = []
        print(f"== {kind}")
        for phase in PHASES:
            pose = poses.get((kind, phase))
            if pose is None:
                failures.append(f"no pose after {phase}")
                print(f"  {phase:12s} (no pose)")
                continue
            x, y, z, vx, vy, vz = pose
            speed = (vx * vx + vy * vy + vz * vz) ** 0.5
            print(f"  {phase:12s} y={y:9.2f} v=({vx:+8.3f},{vy:+8.3f},{vz:+8.3f}) |v|={speed:7.3f}")
            if speed > SPEED_LIMIT:
                failures.append(f"{phase}: speed {speed:.1f} m/s > {SPEED_LIMIT}")
        settled = poses.get((kind, "droppedlate"))
        dropped = poses.get((kind, "dropped"))
        if settled and dropped:
            if settled[1] - dropped[1] > REBOUND_LIMIT or settled[4] > 1.0:
                failures.append(f"after the drop she rose from y={dropped[1]:.2f} to {settled[1]:.2f}"
                                f" (vy {settled[4]:+.2f} m/s)")
        mine = [i for i in incidents if i["kind"] == kind]
        for incident in mine:
            worst = steps.get((incident["engine"], incident["worst_step"]))
            detail = ""
            if worst:
                detail = (f" vel=({worst[3]},{worst[4]},{worst[5]}) residual=({worst[6]},{worst[7]},{worst[8]})")
            print(f"  INCIDENT phase={incident['phase']} cause={incident['cause']} worst_residual="
                  f"{incident['worst']:.3f} m/s at step {incident['worst_step']}{detail}")
            if incident["worst"] > RESIDUAL_LIMIT:
                failures.append(f"unexplained impulse {incident['worst']:.2f} m/s in one step during "
                                f"{incident['phase']}")
        if not mine:
            print("  no flight-trace incident")
        if failures:
            verdict = 1
            for failure in failures:
                print(f"  FAIL {kind}: {failure}")
        else:
            print(f"  PASS {kind}")
    return verdict


def judge_soak(ships, poses, incidents, steps, summaries):
    verdict = 0
    for engine, windows in sorted(summaries.items()):
        worst = max(w[0] for w in windows)
        fastest = max(w[1] for w in windows)
        print(f"recorder: engine ship {engine}: {len(windows)} windows of 20 s, largest residual {worst:.3f} m/s,"
              f" fastest {fastest:.2f} m/s")
    for incident in incidents:
        worst = steps.get((incident["engine"], incident["worst_step"]))
        detail = f" vel=({worst[3]},{worst[4]},{worst[5]}) residual=({worst[6]},{worst[7]},{worst[8]})" if worst else ""
        print(f"INCIDENT engine ship {incident['engine']} (last mark {incident['kind']} {incident['phase']})"
              f" cause={incident['cause']} worst_residual={incident['worst']:.3f} m/s at step"
              f" {incident['worst_step']}{detail}")
        if incident["worst"] > RESIDUAL_LIMIT:
            print(f"FAIL engine ship {incident['engine']}: unexplained impulse {incident['worst']:.2f} m/s in one step")
            verdict = 1
    for kind in ships:
        failures = []
        mine = {phase: pose for (k, phase), pose in poses.items() if k == kind}
        ground = min((p[1] for p in mine.values()), default=None)
        print(f"== {kind}: {len(mine)} soak poses")
        for phase, pose in mine.items():
            speed = (pose[3] ** 2 + pose[4] ** 2 + pose[5] ** 2) ** 0.5
            if speed > SPEED_LIMIT:
                failures.append(f"{phase}: speed {speed:.1f} m/s at y={pose[1]:.1f}")
            if ground is not None and pose[1] - ground > SOAK_CEILING:
                failures.append(f"{phase}: y={pose[1]:.1f}, {pose[1] - ground:.0f} m above her lowest pose")
        if "soakend" not in mine:
            failures.append("no pose after the soak ended (lost or unloaded)")
        for failure in dict.fromkeys(failures):
            print(f"  FAIL {kind}: {failure}")
        if failures:
            verdict = 1
        else:
            print(f"  PASS {kind}")
    return verdict


if __name__ == "__main__":
    sys.exit(main(sys.argv))
