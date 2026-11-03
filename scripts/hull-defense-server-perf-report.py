#!/usr/bin/env python3
"""Writes scripts/hull-defense-server-perf.sh's summary from a finished run (ADR-0148, Issue #548).

Usage: hull-defense-server-perf-report.py <out> <strakes> <heap> <gradle status> <window s> <fire s> <fly s>
                                          <fire energy> <breach energy> <java>

Reads server.log (CombatTickProbe's COMBATTICK lines, the console's replies), state.txt, gc.log and jstat.txt from
<out>, prints the summary and writes it to <out>/summary.txt. Exits 1 when the run itself failed (a ship did not
spawn, a window is missing, the server did not exit cleanly, a hull-field exception was logged); targets never set
the exit status.
"""

import datetime
import os
import re
import sys

STEADY = ("polarized", "fire", "breach", "fields", "camouflage", "cloaked", "cloak-fly")
WINDOWS = ("warmup", "build", "settle", "baseline", "polarizing") + STEADY + ("decloak", "despawn")


def main():
    out, count, heap, gradle_status, window, fire, fly, fire_energy, breach_energy, java_bin = sys.argv[1:11]
    count = int(count)
    log_lines = open(os.path.join(out, "server.log"), errors="replace").read().splitlines()
    log = "\n".join(log_lines)
    state = dict(l.strip().split("=", 1) for l in open(os.path.join(out, "state.txt")) if "=" in l)
    lines, failures = [], []

    def say(text=""):
        # No trailing spaces: the summary is committed as evidence, and the repository's whitespace check reads it.
        text = text.rstrip()
        lines.append(text)
        print(text)

    def check(ok, what):
        say(("ok   " if ok else "FAIL ") + what)
        if not ok:
            failures.append(what)

    def target(ok, what):
        say(("MET     " if ok else "NOT MET ") + what)

    memory = os.popen("free -g").read().split()
    say(f"# {count} USS Strake(s) and one Endeavour, hull fields on a dedicated server (ADR-0148, Issue #548)")
    say(f"# host: {os.uname().nodename}, {os.cpu_count()} CPUs, {memory[7] if len(memory) > 7 else '?'} GB RAM, "
        f"{os.uname().release}")
    say(f"# java: {next((l for l in os.popen(java_bin + ' -version 2>&1').read().splitlines() if 'version' in l), '?')}")
    say(f"# server heap -Xmx{heap}; standing windows {window} s; fire and breach {fire} s at {fire_energy} and "
        f"{breach_energy} energy a strike; cloaked burn {fly} s")
    say(f"# load average (1, 5, 15 min) at the start: {state.get('LOADAVG_START', '?')}; at the end: "
        f"{state.get('LOADAVG_END', '?')}")
    check(gradle_status == "0", f"the server exited cleanly (gradle status {gradle_status})")
    check("SPAWN_TIMEOUT" not in state, f"all {count + 1} ships spawned"
          + (f" (timed out at {state['SPAWN_TIMEOUT']})" if "SPAWN_TIMEOUT" in state else ""))
    check("DESPAWN_TIMEOUT" not in state, "every ship was despawned")
    ships = state.get("SHIP_KEYS", "").split()
    say(f"ships: {' '.join('ship#' + s for s in ships)}")
    if "T_COMMAND" in state and "T_BUILT" in state:
        say(f"build: {float(state['T_BUILT']) - float(state['T_COMMAND']):.1f} s for {count + 1} ships")
    say(f"exterior-shell scan: every ship reported a scanned shell within {state.get('POLARIZE_SCAN_SECONDS', '?')} s "
        "of POLARIZE (polled every 3 s)")

    strikes = {k[len("STRIKES_"):]: int(v) for k, v in state.items() if k.startswith("STRIKES_")}
    queued = len(re.findall(r"strike \w+ cell .*: damage hit at .*: queued", log))
    refused = len(re.findall(r"strike \w+ cell .*: damage hit at .*: refused", log))
    say(f"strikes: {strikes.get(fire_energy, 0)} at {fire_energy} and {strikes.get(breach_energy, 0)} at "
        f"{breach_energy} sent; {queued} queued to the damage engine, {refused} refused")
    check(queued > 0, "the damage engine took the strikes")

    def inspect_after(marker, until=None):
        """The `inspect defense` replies between two state.txt line numbers: their field and write lines."""
        start = int(state.get(marker, "0"))
        end = int(state[until]) if until and until in state else len(log_lines)
        tail = log_lines[start:end]
        fields = [l for l in tail if re.search(r"\bfield \d+ (FORMING|STABLE|UNSTABLE|COLLAPSED)", l)]
        writes = [re.search(r"field blocks written=(\d+) orphans removed=(\d+)", l) for l in tail]
        writes = [w for w in writes if w]
        return fields, writes

    fields, writes = inspect_after("INSPECT_AFTER_BREACH_LINE", "INSPECT_CLOAKED_LINE")
    by_phase = {}
    for l in fields:
        phase = re.search(r"field \d+ (\w+)", l).group(1)
        by_phase[phase] = by_phase.get(phase, 0) + 1
    say("after the breach window: " + (", ".join(f"{v} {k}" for k, v in sorted(by_phase.items())) or "no field")
        + (f"; field blocks written {writes[-1].group(1)}" if writes else ""))
    check(bool(fields), "the breach window opened holes that breach fields sealed")
    cloaked_start = int(state.get("INSPECT_CLOAKED_LINE", "0"))
    cloaked_end = int(state.get("INSPECT_END_LINE", str(len(log_lines))))
    cloaked = [l for l in log_lines[cloaked_start:cloaked_end] if "stealth mode=CLOAK phase=ACTIVE" in l]
    check(len(cloaked) == count + 1, f"the cloak held ACTIVE ({len(cloaked)} of {count + 1} ships reported it)")
    end_fields, end_writes = inspect_after("INSPECT_END_LINE")
    live_end = [l for l in end_fields if not re.search(r"COLLAPSED", l)]
    check(not live_end, f"no field stands after `fields clear` ({len(live_end)})")
    say(f"at the end: {len(live_end)} field(s) still standing after `fields clear`"
        + (f"; orphans removed {end_writes[-1].group(2)}" if end_writes else ""))
    errors = [l for l in log_lines if re.search(r"(Exception|ERROR)", l) and re.search(r"(?i)hull.?field|defense", l)]
    check(not errors, f"no hull-field exception or error in the server log ({len(errors)})")
    for l in errors[:5]:
        say("  " + l[:220])

    say()
    say("server ticks by window (the whole server tick, ms):")
    say(f"{'window':11s} {'ticks':>7s} {'mean':>8s} {'p50':>8s} {'p95':>8s} {'p99':>8s} {'max':>9s} {'>1s':>4s}"
        f"  {'p95 vs baseline':>16s}")
    windows = {}
    pattern = (r"\[(\d\d):(\d\d):(\d\d)\][^\n]*COMBATTICK window=(\S+) ticks=(\d+) meanms=([\d.]+) p50ms=([\d.]+) "
               r"p95ms=([\d.]+) p99ms=([\d.]+) maxms=([\d.]+) over1000ms=(\d+)")
    rows = []
    for m in re.finditer(pattern, log):
        windows[m.group(4)] = {"end": int(m.group(1)) * 3600 + int(m.group(2)) * 60 + int(m.group(3)),
                               "ticks": int(m.group(5)), "mean": float(m.group(6)), "p50": float(m.group(7)),
                               "p95": float(m.group(8)), "p99": float(m.group(9)), "max": float(m.group(10)),
                               "over": int(m.group(11))}
        rows.append(m.group(4))
    base = windows.get("baseline")
    # Minecraft saves the world every 6,000 server ticks: a long tick in the window holding one is the save's, not this
    # mod's. The probe counts every tick from the first, so the windows' running total places it.
    running = 0
    saves = {}
    for name in rows:
        first, running = running, running + windows[name]["ticks"]
        marks = [t for t in range(6000, running + 1, 6000) if t > first]
        if marks:
            saves[name] = marks
    for name in rows:
        w = windows[name]
        versus = ""
        if base and name in STEADY:
            versus = f"{w['p95'] - base['p95']:+.2f} ({w['p95'] / base['p95']:.2f}x)" if base["p95"] else ""
        say(f"{name:11s} {w['ticks']:7d} {w['mean']:8.3f} {w['p50']:8.3f} {w['p95']:8.3f} {w['p99']:8.3f} "
            f"{w['max']:9.3f} {w['over']:4d}  {versus:>16s}"
            + (f"   <- holds the world autosave at tick {', '.join(map(str, saves[name]))}" if name in saves else ""))
    for name in WINDOWS:
        check(name in windows, f"the {name} window was measured")

    pauses = []
    gc_path = os.path.join(out, "gc.log")
    if os.path.exists(gc_path):
        for l in open(gc_path, errors="replace"):
            m = re.match(r"\[(\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d)[^\]]*\].*Pause [^\n]*?([\d.]+)ms$", l.strip())
            if m:
                t = datetime.datetime.strptime(m.group(1), "%Y-%m-%dT%H:%M:%S")
                pauses.append((t.hour * 3600 + t.minute * 60 + t.second, float(m.group(2))))
        say()
        say("G1 pauses by window (count, total ms, longest ms):")
        previous = None
        for name in rows:
            w = windows[name]
            inside = [ms for at, ms in pauses if (previous is None or at > previous) and at <= w["end"]]
            say(f"  {name:11s} {len(inside):4d} {sum(inside):9.1f} {max(inside, default=0.0):8.1f}"
                + (f"   <- {w['over']} tick(s) over 1 s" if w["over"] else ""))
            previous = w["end"]
    else:
        say()
        say("G1 log: NOT MEASURED (no gc.log was written)")

    heap_used = 0.0
    for r in (l.split() for l in open(os.path.join(out, "jstat.txt")) if l.strip() and not l.startswith("S0C")):
        try:
            heap_used = max(heap_used, sum(float(x) for x in (r[2], r[3], r[5], r[7])))
        except (ValueError, IndexError):
            continue
    say(f"heap: peak used {heap_used / 1024:.0f} MB of -Xmx{heap} (jstat, 5 s samples)")

    say()
    say("targets (decided only on the reference server, the R710; any other host decides nothing):")
    steady = [w for w in STEADY if w in windows]
    worst = max(steady, key=lambda w: windows[w]["p95"], default=None)
    target(worst is not None and windows[worst]["p95"] <= 50.0,
           f"every steady window's p95 at most 50 ms (worst: {worst} {windows[worst]['p95'] if worst else '?'} ms)")
    over = sum(windows[w]["over"] for w in windows if w != "warmup")
    target(over == 0, f"no tick over 1,000 ms from the build window on ({over})")
    if base and steady:
        say(f"(the largest steady p95 above the baseline's: {max(windows[w]['p95'] for w in steady) - base['p95']:+.2f}"
            " ms; the baseline is the same ships with their hull fields off)")
    say("NOT MEASURED  per-player bandwidth: needs clients (scripts/hull-defense-multiplayer-smoke.sh)")
    say("NOTE          every window ran on the superflat overworld's ground, not in voidcraft:space")

    with open(os.path.join(out, "summary.txt"), "w") as handle:
        handle.write("\n".join(lines) + "\n")
    sys.exit(1 if failures else 0)


if __name__ == "__main__":
    main()
