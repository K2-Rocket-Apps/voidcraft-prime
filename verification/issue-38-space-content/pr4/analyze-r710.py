#!/usr/bin/env python3
"""Every derived number that ADR-0109's "Slice 4 as built" quotes from a reference-server run, printed from the run's own files.

Usage: python3 -I verification/issue-38-space-content/pr4/analyze-r710.py <run directory>   (pr4/r710 or pr4/r710-vessels)

It reads what scripts/space-content-r710-run.sh saved there: the per-stage `<stage>-stats.txt` and `<stage>-activity.txt`, the
per-second `<step>-fine.txt`, `gc.log`, `server-console.log`, `summary.txt` and `vessel-saves.txt`. Nothing is estimated from
anywhere else, so a number in the ADR that this does not print is not from the committed run.
"""
import datetime
import glob
import os
import re
import statistics
import sys


def read(path):
    with open(path, encoding="utf-8", errors="replace") as handle:
        return handle.read()


def num(text, pattern, group=1, cast=float):
    match = re.search(pattern, text)
    return cast(match.group(group)) if match else None


def seconds_of(directory, step):
    """The per-second samples of a fine file, as dicts, in order."""
    path = os.path.join(directory, step + "-fine.txt")
    if not os.path.exists(path):
        return []
    parts = re.split(r"S4-BEGIN-%s-fine-(\d+)" % re.escape(step), read(path))
    rows = []
    for index in range(1, len(parts), 2):
        block = parts[index + 1]
        cost = re.search(r"space cost: samples=(\d+) p50Us=([\d.]+) p95Us=([\d.]+) maxUs=([\d.]+)", block)
        whole = re.search(
            r"server whole tick: samples=(\d+) p50Ms=([\d.]+) p95Ms=([\d.]+) maxMs=([\d.]+) over50Ms=(\d+)", block)
        placed = re.search(r"placed=(\d+)", block)
        mspt = re.search(r"msptP50=([\d.]+)", block)
        chunks = re.search(r"voidcraft:space=(\d+)", block)
        if cost and whole and placed:
            rows.append(dict(n=int(parts[index]), step_ms=(float(cost.group(2)) / 1000, float(cost.group(3)) / 1000,
                                                           float(cost.group(4)) / 1000),
                             ticks=int(whole.group(1)), whole=(float(whole.group(2)), float(whole.group(3)),
                                                               float(whole.group(4))),
                             over=int(whole.group(5)), placed=int(placed.group(1)),
                             backlog=num(block, r"backlog=(\d+)", cast=int),
                             mspt50=float(mspt.group(1)) if mspt else None,
                             chunks=int(chunks.group(1)) if chunks else None))
    return rows


def pauses(directory):
    rows = []
    pattern = re.compile(r"\[(\d{4}-\d\d-\d\dT[\d:.]+)\+0000\]\[[\d.]+s\] GC\((\d+)\) Pause (\w+).*? ([\d.]+)ms$")
    young = re.compile(r"Pause Young.*? (\d+)M->(\d+)M\(\d+M\)")
    path = os.path.join(directory, "gc.log")
    if not os.path.exists(path):
        return rows
    for line in read(path).split("\n"):
        match = pattern.search(line.strip())
        if match:
            when = datetime.datetime.fromisoformat(match.group(1))
            before_after = young.search(line)
            rows.append(dict(when=when, kind=match.group(3), ms=float(match.group(4)),
                             before=int(before_after.group(1)) if before_after else None,
                             after=int(before_after.group(2)) if before_after else None))
    return rows


def console_times(directory, date):
    times = {}
    path = os.path.join(directory, "server-console.log")
    if not os.path.exists(path):
        return times
    for line in read(path).split("\n"):
        match = re.match(r"\[(\d\d:\d\d:\d\d)\].*S4-(BEGIN|END)-([\w-]+)\s*$", line)
        if match:
            times[(match.group(2), match.group(3))] = datetime.datetime.combine(
                date, datetime.time.fromisoformat(match.group(1)))
    return times


def main(directory):
    print("== run", directory)
    summary = read(os.path.join(directory, "summary.txt")) if os.path.exists(os.path.join(directory, "summary.txt")) else ""
    for line in summary.split("\n"):
        if line.startswith(("host", "held", "vessel", "FAIL", "failures", "NOTE")) or " standing after" in line:
            print("summary:", line[:200])
    gc = pauses(directory)
    young = [p for p in gc if p["kind"] == "Young"]
    if gc:
        date = gc[0]["when"].date()
        every = sorted(p["ms"] for p in gc)
        ys = sorted(p["ms"] for p in young)
        print("gc: %d pauses, %d young; >=50 ms: %d of all, >=100 ms: %d; young median %.1f p95 %.1f max %.1f ms; all max %.1f" % (
            len(gc), len(young), sum(1 for p in every if p >= 50), sum(1 for p in every if p >= 100),
            statistics.median(ys), ys[int(len(ys) * 0.95)], ys[-1], every[-1]))
    else:
        date = datetime.date(2026, 10, 10)
    times = console_times(directory, date)
    # Stage stats: space step, whole tick, network, chunks.
    marker = {k[1]: v for k, v in console_times(directory, date).items() if k[0] == "BEGIN"}.get("vessels0-stats")
    if marker and young:
        before = sorted(p["ms"] for p in young if p["when"] < marker)
        if before:
            print("gc, before the vessel stages: %d young, median %.1f p95 %.1f max %.1f ms" % (
                len(before), statistics.median(before), before[int(len(before) * 0.95)], before[-1]))
    print("-- stages (space step p50/p95/max us; whole tick p50/p95/max ms, ticks over 50 ms; network B/s, largest sky; chunks)")
    for path in sorted(glob.glob(os.path.join(directory, "*-stats.txt"))):
        stage = os.path.basename(path)[:-10]
        text = read(path)
        cost = re.search(r"space cost: samples=(\d+) p50Us=([\d.]+) p95Us=([\d.]+) maxUs=([\d.]+)", text)
        whole = re.search(r"server whole tick: samples=(\d+) p50Ms=([\d.]+) p95Ms=([\d.]+) maxMs=([\d.]+) over50Ms=(\d+)", text)
        sky = re.search(r"windowTicks=(\d+) sent=\d+ bytes=(\d+) bytesPerTick=[\d.]+ maxSkyBytes=(\d+)", text)
        chunks = num(text, r"voidcraft:space=(\d+)", cast=int)
        cache = re.search(r"cells=(\d+)/(\d+) hits=\d+ misses=\d+ hitRate=([\d.]+) lastCellsVisited=(\d+) cellCapHits=(\d+)", text)
        print("  %-18s %s | %s | %s | chunks %s%s" % (
            stage,
            "step %s/%s/%s" % (cost.group(2), cost.group(3), cost.group(4)) if cost else "-",
            "whole %s/%s/%s over50 %s of %s" % (whole.group(2), whole.group(3), whole.group(4), whole.group(5), whole.group(1))
            if whole else "-",
            "%.1f B/s, largest %s" % (int(sky.group(2)) / (int(sky.group(1)) / 20.0), sky.group(3)) if sky else "-",
            chunks, " | cache %s/%s hit %s lastVisited %s capHits %s" % cache.groups() if cache else ""))
    # Fine steps: the builds and the four budgets.
    print("-- fine steps: the seconds the placer worked (placed rose over the second before)")
    for step in ("build32", "build64", "b512", "b1024", "b2048", "b4096", "vessels4", "vessels8", "vessels32"):
        rows = seconds_of(directory, step)
        if not rows:
            continue
        working = [r for i, r in enumerate(rows) if i > 0 and r["placed"] > rows[i - 1]["placed"]]
        quiet = [r for r in rows if r["backlog"] == 0]
        if working:
            blocks = rows[-1]["placed"] - rows[0]["placed"]
            print("  %-9s %2d of %2d seconds working, %d blocks: step p50 %.1f p95 %.1f (medians of seconds), worst step %.1f ms; "
                  "whole p50 %.1f p95 %.1f, worst second's p95 %.1f, worst max %.1f; over 50 ms: %d of %d ticks (%.1f%%)" % (
                      step, len(working), len(rows), blocks,
                      statistics.median(r["step_ms"][0] for r in working), statistics.median(r["step_ms"][1] for r in working),
                      max(r["step_ms"][2] for r in working),
                      statistics.median(r["whole"][0] for r in working), statistics.median(r["whole"][1] for r in working),
                      max(r["whole"][1] for r in working), max(r["whole"][2] for r in working),
                      sum(r["over"] for r in working), sum(r["ticks"] for r in working),
                      100.0 * sum(r["over"] for r in working) / max(1, sum(r["ticks"] for r in working))))
            # per-block cost: the median step p50 over the blocks a working second placed
            per_second = [((r["placed"] - rows[i]["placed"]) / max(1, r["ticks"]), r["step_ms"][0])
                          for i, r in enumerate(rows[1:], 0) if r["placed"] > rows[i]["placed"]]
            costs = [ms * 1000.0 / per_tick for per_tick, ms in per_second if per_tick >= 100]
            if costs:
                print("            the `server:` line's p50 (vanilla's ring) %.1f ms against the whole tick's p50 %.1f ms (medians over the "
                  "working seconds)" % (statistics.median(r["mspt50"] for r in working if r["mspt50"] is not None),
                                        statistics.median(r["whole"][0] for r in working)))
            print("            µs a block (a working second's p50 step over the blocks a tick of it placed): median %.2f, "
                      "from %.2f to %.2f over %d seconds" % (statistics.median(costs), min(costs), max(costs), len(costs)))
        if quiet and step.startswith(("b", "build")):
            print("            quiet seconds %d: whole p50 %.1f p95 %.1f max %.1f; over 50 ms %d of %d" % (
                len(quiet), statistics.median(r["whole"][0] for r in quiet), statistics.median(r["whole"][1] for r in quiet),
                max(r["whole"][2] for r in quiet), sum(r["over"] for r in quiet), sum(r["ticks"] for r in quiet)))
        if step == "build32" and rows:
            print("            first seconds: step max %s ms, whole max %s ms" % (
                [round(r["step_ms"][2], 1) for r in rows[:3]], [round(r["whole"][2], 1) for r in rows[:3]]))
        # Classify the seconds that held a tick over 50 ms. A stop-the-world pause of P ms inside a tick makes that tick at
        # least P ms long, and a pause is inside exactly one tick, so a pause can explain a second only when it is at least 30
        # ms, ended within that second (the console stamps are whole seconds: from 1.6 s before the stamp to 0.4 s after), is no
        # longer than the second's longest tick (with 5% of room), and has not already been given to another second.
        if any(r["over"] for r in rows):
            counts = dict(pause=0, unload=0, start=0, other=0)
            claimed = set()
            long_ticks = dict(pause=0, other=0)
            for index, row in enumerate(rows):
                if not row["over"]:
                    continue
                at = times.get(("END", "%s-fine-%d" % (step, row["n"])))
                near = [(abs((p["when"] - at).total_seconds()), id(p)) for p in gc
                        if at and at - datetime.timedelta(seconds=1.6) <= p["when"] <= at + datetime.timedelta(seconds=0.4)
                        and p["ms"] >= 30 and p["ms"] <= row["whole"][2] * 1.05 and id(p) not in claimed]
                fell = index > 0 and row["chunks"] is not None and rows[index - 1]["chunks"] is not None \
                    and rows[index - 1]["chunks"] - row["chunks"] >= 100
                if near:
                    claimed.add(min(near)[1])
                    counts["pause"] += 1
                    long_ticks["pause"] += 1
                elif fell:
                    counts["unload"] += 1
                elif row["n"] <= 3:
                    counts["start"] += 1
                else:
                    counts["other"] += 1
            print("            %s: seconds with a tick over 50 ms: %s (a pause of 30 ms or more that fits inside the second's "
                  "longest tick and is given to one second only, else chunks falling by 100 or more, else the first three "
                  "seconds, else unexplained)" % (step, counts))
    # The collector per stage, and the heap after a young collection.
    marks = [(k[1][:-6], v) for k, v in times.items() if k[0] == "BEGIN" and k[1].endswith("-stats")]
    marks.sort(key=lambda item: item[1])
    if marks and young:
        print("-- young collections per stage window (the 60 s before each stats mark): count, pause median, heap after (MiB), "
              "allocation MiB/s")
        for name, when in marks:
            if name not in ("idle", "steady32", "steady64", "fly", "leave"):
                continue
            window = [p for p in young if when - datetime.timedelta(seconds=60) <= p["when"] <= when] if name != "fly" else \
                [p for p in young if dict(marks).get("steady64", when) <= p["when"] <= when]
            if len(window) >= 2:
                span = (window[-1]["when"] - window[0]["when"]).total_seconds() or 1.0
                index = {id(p): i for i, p in enumerate(young)}
                alloc = sum(p["before"] - young[index[id(p)] - 1]["after"] for p in window[1:] if index[id(p)] > 0)
                print("  %-9s %3d collections, pause median %.0f ms, heap after median %d (min %d, max %d), allocation %.0f MiB/s" % (
                    name, len(window), statistics.median(p["ms"] for p in window),
                    statistics.median(p["after"] for p in window), min(p["after"] for p in window),
                    max(p["after"] for p in window), alloc / span))
    # The flight alone: from the end of the reload that ends the budget sets to the fly stats.
    start = times.get(("END", "reload-fly"))
    stop = times.get(("BEGIN", "fly-stats"))
    if start and stop and young:
        window = [p for p in young if start <= p["when"] <= stop]
        if len(window) >= 2:
            span = (window[-1]["when"] - window[0]["when"]).total_seconds() or 1.0
            index = {id(p): i for i, p in enumerate(young)}
            alloc = sum(p["before"] - young[index[id(p)] - 1]["after"] for p in window[1:] if index[id(p)] > 0)
            print("-- the flight alone: %d collections, pause median %.0f ms, heap after median %d MiB (max %d), allocation %.0f MiB/s" % (
                len(window), statistics.median(p["ms"] for p in window), statistics.median(p["after"] for p in window),
                max(p["after"] for p in window), alloc / span))
    # Vessel saves and flight length.
    saves = os.path.join(directory, "vessel-saves.txt")
    if os.path.exists(saves):
        values = [int(m.group(1)) for m in re.finditer(r"saved in (\d+) ms", read(saves))]
        if values:
            print("-- vessel saves: %d, first eight %d..%d ms, the rest %s ms, total %d ms, longest %d ms" % (
                len(values), min(values[:8]), max(values[:8]),
                "%d..%d" % (min(values[8:]), max(values[8:])) if len(values) > 8 else "-", sum(values), max(values)))
    fly = times.get(("BEGIN", "fly-stats")), times.get(("BEGIN", "steady64-stats"))
    if fly[0] and fly[1]:
        fly_text = read(os.path.join(directory, "fly-stats.txt"))
        window_ticks = num(fly_text, r"windowTicks=(\d+)", cast=int)
        print("-- flight: %d ticks = %.0f s of server time between the stats marks; 120 jumps of 100 m, so %.0f m/s on average"
              % (window_ticks, window_ticks / 20.0, 12000.0 / (window_ticks / 20.0)))


if __name__ == "__main__":
    main(sys.argv[1])
