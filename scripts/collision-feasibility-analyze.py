#!/usr/bin/env python3
"""Issue #644 (A1, ADR-0165): print every number ADR-0165 quotes, from raw collision range recordings.

Usage: python3 scripts/collision-feasibility-analyze.py <feasibility-manifest.json> [...]
       python3 scripts/collision-feasibility-analyze.py --compare <manifest-a.json> <manifest-b.json>
       python3 scripts/collision-feasibility-analyze.py --census <manifest.json> [...]

Each manifest is written by `scripts/collision-range-drive.py a1-...` beside its recordings. Nothing here judges a
recording as passing; it measures. Velocity responses are measured from the engine's own per-step body state, and
engine contact events are counted exactly as the engine reported them (schema 3 "contact" rows).
"""
import gzip
import json
import statistics
import math
import pathlib
import re
import sys

# The range's fixed geometry (CollisionFixtures, scripts/collision-range-drive.py): walls are 33 wide, 17 tall.
THICKNESS = {"wall": 3, "thin": 1}


def read_text(path):
    """A recording as written, or as committed under verification/ (gzipped beside its manifest)."""
    if not path.exists() and path.with_name(path.name + ".gz").exists():
        return gzip.decompress(path.with_name(path.name + ".gz").read_bytes()).decode("utf-8")
    return path.read_text()


def load(path):
    rows = [json.loads(line) for line in read_text(path).splitlines() if line.strip()]
    start, end = rows[0], rows[-1]
    bodies = {}
    for row in rows:
        if row["type"] == "physics":
            bodies.setdefault(row["ship"], []).append(row)
    contacts = [r for r in rows if r["type"] == "contact"]
    return start, end, bodies, contacts


def norm(v):
    return math.sqrt(sum(x * x for x in v))


def sub(a, b):
    return [x - y for x, y in zip(a, b)]


def backend_of(manifest):
    env = json.loads(read_text(manifest.parent / manifest_data(manifest)["environment"]))
    text = json.dumps(env.get("backendConfig", ""))
    found = re.search(r'physicsBackend = \\"([A-Z_]+)\\"', text)
    return found[1] if found else "unknown", env.get("commit", "?")


def manifest_data(manifest):
    return json.loads(manifest.read_text())


def axis_index(axis):
    return {"x": 0, "y": 1, "z": 2}[axis]


def response(samples, speed, axis, launch_floor=None):
    """Index of the launch (first step at the commanded speed) and of the first measured response after it."""
    i = axis_index(axis)
    launch = None
    floor = launch_floor if launch_floor is not None else 0.5 * speed
    for k, r in enumerate(samples):
        if speed > 0 and abs(r["velocity"][i]) >= floor:
            launch = k
            break
    if launch is None:
        return None, None
    threshold = max(0.75, 0.2 * speed)
    for k in range(launch + 1, len(samples)):
        if norm(sub(samples[k]["velocity"], samples[k - 1]["velocity"])) > threshold:
            return launch, k
    return launch, None


def describe_contacts(contacts, bodies=None):
    if not contacts:
        return "engine contact events: none"
    phases = {}
    for c in contacts:
        phases[c["phase"]] = phases.get(c["phase"], 0) + 1
    pairs = sorted({(c["a"], c["b"]) for c in contacts})
    first = min(contacts, key=lambda c: c["globalStep"])
    point = first["points"][0] if first["points"] else None
    sep = [p["separation"] for c in contacts for p in c["points"]]
    steps = {c["globalStep"] for c in contacts}
    doubled = sum(1 for g in steps if len({c["phase"] for c in contacts if c["globalStep"] == g}) > 1)
    text = (f"engine contact events: {dict(sorted(phases.items()))} pairs={pairs} stepsWithEvents={len(steps)} "
            f"stepsWithTwoPhases={doubled} "
            f"maxPointsPerEvent={max(c['pointCount'] for c in contacts)} "
            f"firstStart(globalStep)={first['globalStep']} phase={first['phase']}")
    if point:
        text += (f" firstPoint pos={[round(x, 3) for x in point['position']]} "
                 f"normal={[round(x, 3) for x in point['normal']]} sep={point['separation']:.4f} "
                 f"relVel={[round(x, 3) for x in point['velocity']]}")
    if sep:
        text += f" separation min/max={min(sep):.4f}/{max(sep):.4f}"
    if bodies:
        # Which body states bracket the first event, by the common callback counter and by capture time.
        for ship, samples in sorted(bodies.items()):
            before = [r for r in samples if r["globalStep"] <= first["globalStep"]]
            after = [r for r in samples if r["globalStep"] > first["globalStep"]]
            if before and after:
                text += (f" | ship {ship}: event between steps {before[-1]['globalStep']} and {after[0]['globalStep']}"
                         f" (captured {before[-1]['elapsedNanos'] <= first['elapsedNanos'] <= after[0]['elapsedNanos']}"
                         f" in order) v {[round(x, 3) for x in before[-1]['velocity']]}"
                         f" -> {[round(x, 3) for x in after[0]['velocity']]}")
    return text


def wall_case(label, start, bodies, contacts, kind):
    ship = start["bodies"][0]
    samples = bodies[ship]
    axis, plane, speed = start["axis"], start["plane"], start["speed"]
    i = axis_index(axis)
    launch, hit = response(samples, speed, axis)
    out = [f"{label}: commanded={speed} m/s mass={samples[0]['mass']:.0f} kg steps={len(samples)}"]
    if launch is None:
        out.append("  NO LAUNCH MEASURED")
        return out
    thickness = THICKNESS[kind]
    far = plane + thickness
    deepest = max(r["bounds"][3 + i] for r in samples[launch:]) - plane
    beyond = [r for r in samples[launch:] if r["bounds"][i] >= far]
    pre_v = samples[hit - 1]["velocity"][i] if hit else samples[-1]["velocity"][i]
    if hit is None:
        verdict = "TUNNELLED (no response; hull passed the far face)" if beyond else "no response measured"
        out.append(f"  measured pre={pre_v:.3f} {verdict}; deepest hull past near face={deepest:.3f} m")
        out.append("  " + describe_contacts(contacts, bodies))
        return out
    post = samples[hit]["velocity"][i]
    gap_before = plane - samples[hit - 1]["bounds"][3 + i]
    moved = norm(sub(samples[hit]["position"], samples[launch]["position"]))
    if gap_before > 1.0 and abs(post) < 0.05:
        out.append(f"  LAUNCH ERASED: v{axis} {samples[hit - 1]['velocity'][i]:.3f} -> {post:.3f}"
                   f" m/s at step {samples[hit]['globalStep']}, {moved:.2f} m from the launch point, "
                   f"{gap_before:.3f} m short of the wall; nothing was touched")
        out.append("  " + describe_contacts(contacts, bodies))
        return out
    settle = samples[min(hit + 5, len(samples) - 1)]["velocity"][i]
    e = -post / pre_v if pre_v else float("nan")
    gap_at_response = plane - samples[hit - 1]["bounds"][3 + i]
    out.append(f"  pre={pre_v:.3f} post={post:.3f} post+5={settle:.3f} restitution={e:.3f} "
               f"responseStep={samples[hit]['globalStep']} hullGapBeforeResponse={gap_at_response:.3f} m "
               f"deepestPastNearFace={deepest:.3f} m passedFarFace={'YES' if beyond else 'no'}")
    window = samples[hit:hit + 60]  # one second after the response, so runs of different lengths compare
    spin = max(norm(r["spin"]) for r in window)
    peak = max(norm(r["velocity"]) for r in window)
    out.append(f"  first second after response: peak |v|={peak:.3f} peak |w|={spin:.3f} rad/s")
    out.append("  " + describe_contacts(contacts, bodies))
    return out


def ship_case(label, start, bodies, contacts):
    a, b = start["bodies"]
    sa, sb = bodies.get(a, []), bodies.get(b, [])
    out = [f"{label}: commanded={start['speed']} m/s bodies={a},{b} massA={sa[0]['mass']:.0f} "
           f"massB={sb[0]['mass']:.0f} steps={len(sa)}/{len(sb)}"]
    by_step = {r["globalStep"]: r for r in sb}
    pairs = [(r, by_step[r["globalStep"]]) for r in sa if r["globalStep"] in by_step]
    if len(pairs) < 3:
        out.append("  too few common steps")
        return out
    i = axis_index(start["axis"])
    rel = [ra["velocity"][i] - rb["velocity"][i] for ra, rb in pairs]
    # A is the launched body: its launch is the first step at half the commanded speed, measured on A alone.
    launch = next((k for k, (ra, _) in enumerate(pairs)
                   if norm(ra["velocity"]) >= 0.5 * max(start["speed"], 0.5)), None)
    hit = None
    if launch is not None:
        threshold = max(0.75, 0.2 * max(start["speed"], 1))
        for k in range(launch + 1, len(pairs)):
            dva = norm(sub(pairs[k][0]["velocity"], pairs[k - 1][0]["velocity"]))
            if dva > threshold:
                hit = k
                break
    gap = min(aabb_gap(ra["bounds"], rb["bounds"]) for ra, rb in pairs[launch or 0:])
    if hit is None:
        out.append(f"  no response measured; closest hull-box approach={gap:.3f} m (negative = boxes overlap)")
        out.append("  " + describe_contacts(contacts, bodies))
        return out
    ma, mb = sa[0]["mass"], sb[0]["mass"]
    # Post is read 30 steps (0.5 s) after the first response: a rotating or glancing contact lasts several steps.
    late = min(hit + 30, len(pairs) - 1)
    (a0, b0), (a1, b1) = pairs[hit - 1], pairs[late]
    pre, post = rel[hit - 1], rel[late]
    p0 = [ma * x + mb * y for x, y in zip(a0["velocity"], b0["velocity"])]
    p1 = [ma * x + mb * y for x, y in zip(a1["velocity"], b1["velocity"])]
    impulse = [ma * (x - y) for x, y in zip(a1["velocity"], a0["velocity"])]
    # Restitution is read one step after the response, as for walls; +30 shows whether the contact lasted.
    e = -rel[hit] / pre if pre else float("nan")
    e30 = -post / pre if pre else float("nan")
    held = max(norm(r["velocity"]) for _, r in pairs[:late + 1])
    out.append(f"  relative pre={pre:.3f} post(+1)={rel[hit]:.3f} post(+30)={post:.3f} restitution={e:.3f} "
               f"(+30: {e30:.3f}) responseStep={pairs[hit][0]['globalStep']} closestBoxApproach={gap:.3f} m")
    if held < 0.05:
        out.append(f"  TARGET HELD: the struck body never moved (peak |vB| {held:.3f} m/s); not a free collision")
    out.append(f"  momentum before={[round(x) for x in p0]} after={[round(x) for x in p1]} kg*m/s "
               f"derived impulse on A={[round(x) for x in impulse]} N*s |J|={norm(impulse):.0f}")
    wa = max(norm(r["spin"]) for r, _ in pairs[hit:hit + 60])
    wb = max(norm(r["spin"]) for _, r in pairs[hit:hit + 60])
    out.append(f"  first second after response: peak |wA|={wa:.3f} |wB|={wb:.3f} rad/s")
    out.append("  " + describe_contacts(contacts, bodies))
    return out


def aabb_gap(a, b):
    """Separation of two world boxes [minx,miny,minz,maxx,maxy,maxz]; negative is overlap depth."""
    return max(max(b[k] - a[k + 3], a[k] - b[k + 3]) for k in range(3))


def drop_case(label, start, bodies, contacts):
    ship = start["bodies"][0]
    samples = bodies[ship]
    vy = [r["velocity"][1] for r in samples]
    k = min(range(len(vy)), key=lambda j: vy[j])
    post = max(vy[k:k + 6]) if k + 1 < len(vy) else float("nan")
    e = -post / vy[k] if vy[k] else float("nan")
    rest = samples[-60:]
    support = start["plane"]
    out = [f"{label}: mass={samples[0]['mass']:.0f} kg steps={len(samples)} impact vy={vy[k]:.3f} "
           f"rebound vy (next 5 steps)={post:.3f} restitution={e:.3f}",
           f"  settled: |v|max(last60)={max(norm(r['velocity']) for r in rest):.4f} "
           f"hull bottom - support={min(r['bounds'][1] for r in rest) - support:.4f} m "
           f"peak |w|={max(norm(r['spin']) for r in samples):.4f}",
           "  " + describe_contacts(contacts, bodies)]
    return out


def rest_case(label, start, bodies, contacts):
    out = []
    for ship, samples in bodies.items():
        y = [r["position"][1] for r in samples]
        out.append(f"{label}: ship={ship} steps={len(samples)} |v|max={max(norm(r['velocity']) for r in samples):.5f}"
                   f" |w|max={max(norm(r['spin']) for r in samples):.5f} y drift={max(y) - min(y):.5f} m "
                   f"mass={samples[0]['mass']:.0f}")
    out.append("  " + describe_contacts(contacts, bodies))
    return out


def free_case(label, start, bodies, contacts):
    """A launch into open space: is the commanded velocity kept, and does the body move by it?"""
    samples = bodies[start["bodies"][0]]
    launch = next((k for k, r in enumerate(samples) if norm(r["velocity"]) > 1), None)
    out = [f"{label}: commanded={start['speed']} m/s mass={samples[0]['mass']:.0f} kg steps={len(samples)}"]
    if launch is None:
        out.append("  the launch velocity was never observed")
        return out
    marks = []
    for after in (0, 1, 10, 60):
        k = min(launch + after, len(samples) - 1)
        moved = norm(sub(samples[k]["position"], samples[launch]["position"]))
        marks.append(f"+{after}: |v|={norm(samples[k]['velocity']):.3f} moved={moved:.2f} m")
    out.append("  " + "; ".join(marks))
    out.append("  " + describe_contacts(contacts, bodies))
    return out


def flight_case(label, start, bodies, contacts):
    """Large hulls and open runs: whatever happened, with every step whose velocity change exceeds 3 g."""
    out = []
    for ship, samples in bodies.items():
        dt = samples[1]["deltaSeconds"] if len(samples) > 1 else 1 / 60
        jumps = []
        for p, q in zip(samples, samples[1:]):
            dv = norm(sub(q["velocity"], p["velocity"]))
            if dv > 3 * 9.81 * dt and norm(p["velocity"]) > 0.01:
                jumps.append((q["globalStep"], round(dv, 3), [round(x, 2) for x in q["velocity"]]))
        vy = max(r["velocity"][1] for r in samples)
        moving = next((r for r in samples if norm(r["velocity"]) > 0.5), None)
        if moving:
            v = moving["velocity"]
            angle = math.degrees(math.atan2(-v[1], math.hypot(v[0], v[2])))
            out.append(f"{label}: first motion {angle:.1f} degrees below horizontal")
        out.append(f"{label}: ship={ship} mass={samples[0]['mass']:.0f} kg steps={len(samples)} "
                   f"peak |v|={max(norm(r['velocity']) for r in samples):.3f} peak vy={vy:.3f} "
                   f"peak |w|={max(norm(r['spin']) for r in samples):.3f} "
                   f"final pos={[round(x, 2) for x in samples[-1]['position']]} "
                   f"final v={[round(x, 3) for x in samples[-1]['velocity']]}")
        out.append(f"  steps with |dv| > 3 g*dt after launch: {len(jumps)}; first five: {jumps[:5]}")
        masses = sorted({round(r["mass"], 1) for r in samples})
        if len(masses) > 1:
            first_change = next(k for k in range(1, len(samples)) if samples[k]["mass"] != samples[k - 1]["mass"])
            before, after = samples[first_change - 1], samples[first_change]
            out.append(f"  mass changed {before['mass']:.1f} -> {after['mass']:.1f} kg at step {after['globalStep']}: "
                       f"v {[round(x, 4) for x in before['velocity']]} -> {[round(x, 4) for x in after['velocity']]}"
                       f" w {[round(x, 4) for x in before['spin']]} -> {[round(x, 4) for x in after['spin']]}"
                       f" momentum {before['mass'] * norm(before['velocity']):.0f} -> "
                       f"{after['mass'] * norm(after['velocity']):.0f} kg*m/s")
    out.append("  " + describe_contacts(contacts, bodies))
    return out


def timing(bodies):
    lines = []
    for ship, samples in bodies.items():
        steps = [b["globalStep"] - a["globalStep"] for a, b in zip(samples, samples[1:])]
        dts = sorted({round(r["deltaSeconds"], 6) for r in samples})
        lines.append(f"ship {ship}: per-body steps consecutive={all(b['step'] == a['step'] + 1 for a, b in zip(samples, samples[1:]))}"
                     f" globalStep stride={sorted(set(steps))[:4]} deltaSeconds={dts[:3]}")
    return lines


VOLATILE = [r"range-\d+-\d+\.jsonl", r"responseStep=\d+", r"firstStart\(globalStep\)=\d+",
            r"between steps \d+ and \d+", r"ship#?\s?\d+", r"bodies=\d+,\d+", r"== .*",
            r"steps=\d+(/\d+)?", r"\([a-z_:?]+, #\)", r"ship=\d+", r"\(\d+, ", r"at step \d+"]


def stable(lines):
    """A recording's measured lines without its identifiers, so two runs of one case can be compared."""
    kept = []
    for line in lines:
        if line.strip().startswith(("timing:", "recorder:")):
            continue
        for pattern in VOLATILE:
            line = re.sub(pattern, "#", line)
        kept.append(line)
    return kept


def compare(first, second):
    """Prints, per case label present in both manifests, IDENTICAL or the differing measured lines."""
    a, b = (dict(analyse(pathlib.Path(name))) for name in (first, second))
    same = 0
    for label in a:
        if label not in b:
            continue
        x, y = stable(a[label]), stable(b[label])
        if x == y:
            same += 1
            print(f"IDENTICAL {label}")
        else:
            print(f"DIFFERENT {label}")
            for left, right in zip(x, y):
                if left != right:
                    print("  - " + left.strip())
                    print("  + " + right.strip())
    print(f"{same} of {len(set(a) & set(b))} common cases identical")
    return 0


def analyse(manifest):
    data = manifest_data(manifest)
    backend, _ = backend_of(manifest)
    for case in data["cases"]:
        path = manifest.parent / case["report"]
        start, end, bodies, contacts = load(path)
        label = f"[{backend}] {case['label']} ({case['dimension']}, {case['report']})"
        kind = case["label"]
        if end.get("reason") != "complete" or end.get("dropped") or end.get("contactsDropped"):
            yield kind, [f"{label}: INCOMPLETE OR LOST TELEMETRY {end}"]
            continue
        if kind.startswith(("wall-", "space-wall-", "overworld-wall-")):
            lines = wall_case(label, start, bodies, contacts, "wall")
        elif kind.startswith("thin-"):
            lines = wall_case(label, start, bodies, contacts, "thin")
        elif kind.startswith("ships-") and len(start["bodies"]) == 2:
            lines = ship_case(label, start, bodies, contacts)
        elif kind.startswith(("ground-drop", "slide-settle")):
            lines = drop_case(label, start, bodies, contacts)
        elif kind.startswith("ground-rest") or kind.endswith("-rest"):
            lines = rest_case(label, start, bodies, contacts)
        elif kind.startswith("free-"):
            lines = free_case(label, start, bodies, contacts)
        else:
            lines = flight_case(label, start, bodies, contacts)
        lines.append("  timing: " + "; ".join(timing(bodies)))
        lines.append(f"  recorder: costNanos={end['costNanos']} maxCostNanos={end['maxCostNanos']} "
                     f"contactsUnselected={end.get('contactsUnselected')}")
        yield kind, lines


def census(names):
    """Totals across manifests, per backend: recordings, engine events, points, separations, telemetry and cost."""
    per = {}
    for name in names:
        manifest = pathlib.Path(name)
        backend, _ = backend_of(manifest)
        b = per.setdefault(backend, {"boots": 0, "recordings": 0, "phases": {}, "maxPoints": 0, "sep": [],
                                     "dropped": 0, "unselected": 0, "means": [], "maxTick": (0, ""),
                                     "rowsPerTick": (0.0, "")})
        b["boots"] += 1
        for case in manifest_data(manifest)["cases"]:
            start, end, bodies, contacts = load(manifest.parent / case["report"])
            b["recordings"] += 1
            for c in contacts:
                b["phases"][c["phase"]] = b["phases"].get(c["phase"], 0) + 1
                b["maxPoints"] = max(b["maxPoints"], c["pointCount"])
                b["sep"].extend(p["separation"] for p in c["points"])
            b["dropped"] += end.get("contactsDropped", 0) + end.get("dropped", 0)
            b["unselected"] += end.get("contactsUnselected", 0)
            b["means"].append(end["costNanos"] / max(1, end["ticks"]))
            if end["maxCostNanos"] > b["maxTick"][0]:
                b["maxTick"] = (end["maxCostNanos"], case["label"])
            rate = len(contacts) / max(1, end["ticks"])
            if rate > b["rowsPerTick"][0]:
                b["rowsPerTick"] = (rate, case["label"])
    for backend, b in sorted(per.items()):
        means = sorted(b["means"])
        sep = f"{min(b['sep']):.4f} to {max(b['sep']):.4f}" if b["sep"] else "none"
        print(f"{backend}: boots={b['boots']} recordings={b['recordings']} events={dict(sorted(b['phases'].items()))}"
              f" maxPointsPerEvent={b['maxPoints']} separation={sep} telemetryDropped={b['dropped']}"
              f" contactsUnselected={b['unselected']}")
        print(f"  recorder game-thread cost: median per-recording mean {statistics.median(means) / 1e6:.3f} ms, "
              f"worst tick {b['maxTick'][0] / 1e6:.1f} ms ({b['maxTick'][1]}); most contact rows per tick "
              f"{b['rowsPerTick'][0]:.3f} ({b['rowsPerTick'][1]})")
    return 0


def main():
    if len(sys.argv) < 2:
        print(__doc__)
        return 2
    if sys.argv[1] == "--compare":
        return compare(sys.argv[2], sys.argv[3])
    if sys.argv[1] == "--census":
        return census(sys.argv[2:])
    lost = 0
    for name in sys.argv[1:]:
        manifest = pathlib.Path(name)
        backend, commit = backend_of(manifest)
        print(f"== {manifest.name} backend={backend} commit={commit}")
        for _, lines in analyse(manifest):
            lost += any("INCOMPLETE OR LOST TELEMETRY" in line for line in lines)
            print("\n".join(lines))
    if lost:
        print(f"{lost} recording(s) incomplete or lost telemetry: nothing measured from them may be quoted")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
