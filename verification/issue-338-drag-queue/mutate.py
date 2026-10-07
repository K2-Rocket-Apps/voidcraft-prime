#!/usr/bin/env python3
"""
Issue #338: mutation check of the VS adapter's drag-queue drain. Applies each mutation below to the adapter's main
code, one at a time, runs `./gradlew --offline :test --tests 'dev.voidcraft.adapter.vs.*'`, reports whether any test
failed (KILLED) or none did (SURVIVED), and restores the file. One JSON object a line on stdout.

    verification/issue-338-drag-queue/mutate.py [name prefix ...]     (no arguments: every mutation)

Run it from a checkout with nothing else building in it, and with the tree clean (it rewrites three source files and
puts them back; if it is killed, `git checkout --` those files). M0 changes nothing and must SURVIVE. M30 and M31 need a
running server to be seen and survive here; `scripts/capital-hull-server-compare.sh` with a short soak kills them (its
`the adapter switched ...` and `no sample held more than one pass's budget` checks), see evidence/mutations.txt. A test
that spins under a mutation is reported as HUNG after ten minutes and the Gradle JVMs of this tree are stopped.
"""
import glob
import json
import os
import re
import subprocess
import sys
import time

WT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
SRC = WT + "/modules/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs/"
Q = SRC + "VsDisabledDragQueue.java"
S = SRC + "VsCapitalDragState.java"
A = SRC + "VsShipAdapter.java"

MUT = [
    ("M0 baseline, nothing mutated", S, "package dev.voidcraft.adapter.vs;", "package dev.voidcraft.adapter.vs;"),
    # the first reviewers' surviving mutations, adapted to the current code
    ("M5a DRAIN_SLICE_NANOS 2ms->1ns", Q, "static final long DRAIN_SLICE_NANOS = 2_000_000L;",
     "static final long DRAIN_SLICE_NANOS = 1L;"),
    ("M5b DRAIN_SLICE_NANOS 2ms->unbounded", Q, "static final long DRAIN_SLICE_NANOS = 2_000_000L;",
     "static final long DRAIN_SLICE_NANOS = Long.MAX_VALUE;"),
    ("M6 forShip ignores the off property", S, "drainEnabledBy(System.getProperty(DRAIN_PROPERTY)),", "true,"),
    ("M7 forShip drops the time slice", S,
     "VsDisabledDragQueue.DRAIN_BUDGET, VsDisabledDragQueue.DRAIN_SLICE_NANOS, clock);",
     "VsDisabledDragQueue.DRAIN_BUDGET, Long.MAX_VALUE, clock);"),
    ("M15 adapter never calls capitalDrag().reconcile", A,
     "if (!record.capitalDrag().reconcile(ship.getShipAABB(), ship::getDragController, physicsFirings)) {",
     "if (true) {"),
    # the earlier set
    ("M1 drain removes nothing (peek instead of poll)", Q, "if (events.poll() == null) {",
     "if (events.peek() == null) {"),
    ("M2 per-tick drain call dropped", S, "        drain(physicsFirings);\n        return false;",
     "        return false;"),
    ("M4a DRAIN_BUDGET 32768->16384", Q, "static final int DRAIN_BUDGET = 32_768;",
     "static final int DRAIN_BUDGET = 16_384;"),
    ("M4b DRAIN_BUDGET 32768->65536", Q, "static final int DRAIN_BUDGET = 32_768;",
     "static final int DRAIN_BUDGET = 65_536;"),
    ("M9 shape: statics not excluded", Q, "if (!Modifier.isStatic(field.getModifiers()) && field.getType()",
     "if (field.getType()"),
    ("M10 removedTotal never counted", Q, "                removedTotal += removed;\n                return removed;",
     "                return removed;"),
    ("M11 limited never set", Q, "        limited = true;\n        removedTotal += removed;",
     "        removedTotal += removed;"),
    ("M12 CLOCK_CHECK_EVERY 256->512", Q, "static final int CLOCK_CHECK_EVERY = 256;",
     "static final int CLOCK_CHECK_EVERY = 512;"),
    ("M13 aerodynamics never disabled", S, "        VsCapitalAerodynamics.disable(drag);\n", ""),
    ("M14 drain off-by-one (removed < budget -> <=)", Q, "while (removed < budget) {", "while (removed <= budget) {"),
    ("M16 drainEnabled flag ignored", S, "        if (!drainEnabled) {\n            LOGGER.info(",
     "        if (false) {\n            LOGGER.info("),
    # new with the review
    ("M20 gate bypassed (drain whenever asked)", S, "if (firings < gateOpensAtFiring) {", "if (false) {"),
    ("M21 gate threshold 4->1", S, "PHYSICS_FIRINGS_BEFORE_DRAIN = 4;", "PHYSICS_FIRINGS_BEFORE_DRAIN = 1;"),
    ("M22 controller identity never compared", S, "if (now != controller) {", "if (false) {"),
    ("M23 attach does not catch what the scan throws", Q,
     "} catch (ReflectiveOperationException | RuntimeException | LinkageError refused) {",
     "} catch (ReflectiveOperationException refused) {"),
    ("M24 element shape not required", Q, "        return position && flag;", "        return true;"),
    ("M25 'false' not an off value", S, 'case "off", "false":', 'case "off":'),
    ("M26 announcement never reset", S, "            announcedBacklog = false;\n        }\n        if (passes",
     "        }\n        if (passes"),
    ("M27 gate not shut again for a replaced controller", S,
     "gateOpensAtFiring = physicsFirings.getAsLong() + PHYSICS_FIRINGS_BEFORE_DRAIN;", "gateOpensAtFiring = 0;"),
    ("M24b shape: static fields not skipped", Q, "            if (Modifier.isStatic(field.getModifiers())) {\n                continue;\n            }\n            position",
     "            position"),
    ("M24c shape: position OR flag", Q, "        return position && flag;", "        return position || flag;"),
    ("M29 gate baseline read before the flag write", S,
     ["        VsCapitalAerodynamics.disable(drag);\n        disabled = true;",
      "gateOpensAtFiring = physicsFirings.getAsLong() + PHYSICS_FIRINGS_BEFORE_DRAIN;"],
     ["        long early = physicsFirings.getAsLong();\n        VsCapitalAerodynamics.disable(drag);\n        disabled = true;",
      "gateOpensAtFiring = early + PHYSICS_FIRINGS_BEFORE_DRAIN;"]),
    ("M30 adapter never counts a physics firing", A, "        physicsFirings.incrementAndGet();\n", ""),
    ("M31 reconcileLifecycle never calls disableCapitalAerodynamics", A,
     "            disableCapitalAerodynamics(ship, record, physicsFirings::get);\n", ""),
    ("M32 switch value not trimmed", S, "value.strip().toLowerCase(Locale.ROOT)", "value.toLowerCase(Locale.ROOT)"),
    ("M33 time slice compares > instead of <", Q, "clock.getAsLong() - started >= sliceNanos", "clock.getAsLong() - started < sliceNanos"),
    ("M34 replaced controller gate is open at once", S,
     "            switchOff(now, physicsFirings);\n            return true;\n        }\n        drain(physicsFirings);",
     "            switchOff(now, () -> 0L);\n            return true;\n        }\n        drain(physicsFirings);"),
    ("M28 typo treated as off", S, "                return true;\n        }\n    }", "                return false;\n        }\n    }"),
]

only = sys.argv[1:]


def results():
    total = skipped = failed_count = 0
    failed = []
    for path in glob.glob(WT + "/build/test-results/test/TEST-dev.voidcraft.adapter.vs.*.xml"):
        text = open(path, errors="replace").read()
        m = re.search(r'<testsuite name="([^"]+)" tests="(\d+)" skipped="(\d+)" failures="(\d+)" errors="(\d+)"', text)
        total += int(m.group(2))
        skipped += int(m.group(3))
        failed_count += int(m.group(4)) + int(m.group(5))
        suite = m.group(1).split(".")[-1]
        for tc in re.finditer(r'<testcase name="([^"]+)" classname="[^"]+"[^>]*?(/>|>(.*?)</testcase>)', text, re.S):
            if tc.group(3) and ("<failure" in tc.group(3) or "<error" in tc.group(3)):
                failed.append(suite + "." + tc.group(1))
    return total, skipped, failed_count, failed


def run(name, path, old, new):
    original = open(path).read()
    olds = old if isinstance(old, list) else [old]
    news = new if isinstance(new, list) else [new]
    mutated = original
    for o, n in zip(olds, news):
        if o not in mutated:
            return {"status": "NOT-APPLIED"}
        mutated = mutated.replace(o, n, 1)
    open(path, "w").write(mutated)
    try:
        for stale in glob.glob(WT + "/build/test-results/test/*.xml"):
            os.remove(stale)
        try:
            proc = subprocess.run(["./gradlew", "--offline", ":test", "--tests", "dev.voidcraft.adapter.vs.*",
                                   "--console=plain"], cwd=WT, capture_output=True, text=True, timeout=600)
        except subprocess.TimeoutExpired:
            # stop this tree's java processes by pid (never by name), then report the hang
            for pid in os.listdir("/proc"):
                if pid.isdigit():
                    try:
                        if os.readlink("/proc/%s/cwd" % pid) == WT and "java" in open("/proc/%s/cmdline" % pid).read():
                            os.kill(int(pid), 9)
                    except OSError:
                        pass
            return {"status": "HUNG (a test spun for ten minutes)"}
        total, skipped, failed_count, failed = results()
        output = proc.stdout + proc.stderr
        if failed_count:
            status = "KILLED"
        elif proc.returncode != 0:
            status = "COMPILE-ERROR" if total == 0 and "error:" in output and "FAILED" in output \
                else "GRADLE-ERROR"
        elif total == skipped:
            status = "NO-TESTS"
        else:
            status = "SURVIVED"
        return {"status": status,
                "rc": proc.returncode, "tests": total, "failed": failed_count, "failing": failed}
    finally:
        open(path, "w").write(original)


for name, path, old, new in MUT:
    if only and not any(name.startswith(o) for o in only):
        continue
    started = time.time()
    outcome = run(name, path, old, new)
    outcome["mutation"] = name
    outcome["secs"] = int(time.time() - started)
    print(json.dumps(outcome), flush=True)
