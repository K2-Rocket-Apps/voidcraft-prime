#!/usr/bin/env python3
"""
Issue #338: how long the engine's physics thread spent inside the drag controller's physTick around the moment
the VS adapter disabled it, read from one run of scripts/capital-hull-server-compare.sh.

    physics-thread-in-phystick.py <run directory> [more run directories]

Each run directory holds the run's server.log and the Java Flight Recording server.jfr (CAPITAL_OUT). The JFR's
jdk.ExecutionSample events are one sample every 10 ms of running Java, so a count of samples is a count of 10 ms
slices the thread spent running Java, not wall time; a span is wall time from its first sample to its last.

For each run it prints:
  * when the adapter disabled the controller (the "aerodynamics off" line) and when the build and idle windows closed;
  * from 30 s before the disable to the end of the idle window: the physics thread's samples, and how many had
    org.valkyrienskies.core.impl.shadow.Eh.physTick (the pinned drag controller) on their stack;
  * the longest span of consecutive such samples with no physics-thread sample outside physTick between them, with
    its start and end, and where the disable falls in it. (Pauses of the whole JVM, a collection for one, leave gaps
    in the samples without ending the span: nothing was seen outside physTick.)
It names the controller's class once, as a string, because that is what a stack frame calls it.
"""
import re
import subprocess
import sys

PHYSTICK = "shadow.Eh.physTick"


def seconds(text):
    h, m, s = text.split(":")
    return int(h) * 3600 + int(m) * 60 + float(s)


def clock(value):
    value = value % 86400
    return "%02d:%02d:%06.3f" % (value // 3600, (value % 3600) // 60, value % 60)


def unwrap(value, reference):
    """The same time of day, on the day that puts it nearest the reference time."""
    return value + 86400 * round((reference - value) / 86400)


def analyse(run):
    log = open(run + "/server.log", errors="replace").read()

    def logged(pattern):
        m = re.search(r"\[(\d\d:\d\d:\d\d)\][^\n]*" + pattern, log)
        return seconds(m.group(1)) if m else None

    disabled = logged("aerodynamics off")
    built = logged("COMBATTICK window=build ")
    idle = logged("COMBATTICK window=idle ")
    if disabled is None or idle is None:
        print(run + ": no 'aerodynamics off' line or no closed idle window in the log")
        return
    text = subprocess.run(["jfr", "print", "--events", "jdk.ExecutionSample", "--stack-depth", "24",
                           run + "/server.jfr"], capture_output=True, text=True, errors="replace").stdout
    samples = []
    for block in text.split("jdk.ExecutionSample")[1:]:
        when = re.search(r"startTime = (\d\d:\d\d:\d\d\.\d+)", block)
        thread = re.search(r'sampledThread = "([^"]*)"', block)
        if when and thread and thread.group(1) == "Physics thread":
            samples.append((seconds(when.group(1)), PHYSTICK in block))
    # The stamps are times of day, and a run can cross midnight: put every time on the day nearest the disable.
    idle = unwrap(idle, disabled)
    samples = sorted((unwrap(stamp, disabled), flagged) for stamp, flagged in samples)
    window = [s for s in samples if disabled - 30 <= s[0] <= idle]
    inside = [s for s in window if s[1]]
    print(run)
    print("  disabled at %s (%+.0f s from the build window closing); idle window closed at %s"
          % (clock(disabled), disabled - built if built else float("nan"), clock(idle)))
    print("  physics-thread samples from 30 s before the disable to the end of idle: %d, inside physTick %d (%.1f s"
          " of running Java)" % (len(window), len(inside), len(inside) / 100.0))
    span = []
    best = []
    for stamp, flagged in window:
        if not flagged:
            span = []
            continue
        span.append(stamp)
        if span[-1] - span[0] > (best[-1] - best[0] if best else -1):
            best = list(span)
    if best:
        print("  longest continuous span inside physTick: %s to %s = %.1f s wall, %d samples; the disable is %+.1f s"
              " from its start, its end %+.1f s from the disable"
              % (clock(best[0]), clock(best[-1]), best[-1] - best[0], len(best), disabled - best[0],
                 best[-1] - disabled))
    else:
        print("  no samples inside physTick in that window")


for argument in sys.argv[1:]:
    analyse(argument.rstrip("/"))
