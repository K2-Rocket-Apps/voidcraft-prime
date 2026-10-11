#!/usr/bin/env python3
"""Judge the evidence scripts/space-discovery-smoke.sh collected for Issue #38 slice 3.

Every assertion prints PASS or FAIL and the exit status is non-zero if any failed. The judge reads only what the run
wrote: the server logs, the two clients' witness logs, the screenshots, and the bytes of space-objects.dat before and
after. It never decides from the script's own expectations: each number it compares against comes from the server's
own answer or from a constant of the design (0.3 m/s^2, 96 m, 20,000 m), and a phase or stage that was not run is
reported as skipped, never as passed.

Usage: space-discovery-judge.py REPORT_DIR CLIENT_A_DIR CLIENT_B_DIR STAGES PHASES STATUS_A STATUS_B STATUS_C1
       STATUS_C2 STATUS_C3
"""
import math
import os
import re
import sys

(report_dir, client_a_dir, client_b_dir, stages, phases, status_a, status_b, status_c1, status_c2,
 status_c3) = sys.argv[1:11]

PLAYER_A = "SpaceWitnessA"
PLAYER_B = "SpaceWitnessB"
PLAYER_C = "SpaceWitnessC"
CURRENT = "voidcraft:cradle_current"
VESSEL = "voidcraft:harness_vessel"
FIELD_RADIUS = 96.0
STRENGTH = 0.3

results = []


def check(description, passed, detail=""):
    results.append((bool(passed), description, detail))
    print(("PASS " if passed else "FAIL ") + description + ((" -- " + detail) if detail else ""))


def skipped(description):
    print("SKIP " + description)


def read(name):
    try:
        return open(os.path.join(report_dir, name), encoding="utf-8", errors="replace").read()
    except OSError:
        return ""


def capture(log_text, label):
    lines, inside = [], False
    for line in log_text.splitlines():
        if re.search(r"SPACE-DISCOVERY-BEGIN-" + re.escape(label) + r"\s*$", line):
            lines, inside = [], True
        elif re.search(r"SPACE-DISCOVERY-END-" + re.escape(label) + r"\s*$", line):
            inside = False
        elif inside:
            lines.append(line)
    return lines


PAIRS = re.compile(r"(\w+)=(\S+)")


def witness(client_text, kind, tag):
    """The last witness line of a kind for a tag, as a dictionary of its key=value pairs (empty when absent)."""
    found = {}
    for line in client_text.splitlines():
        match = re.search(r"DISCOVERY-WITNESS " + kind + r" " + re.escape(tag) + r"(?: (.*))?$", line)
        if match:
            found = dict(PAIRS.findall(match.group(1) or ""))
            found["_line"] = line
    return found


def objects_of(sky):
    """{key: (kind, level)} for the anomaly and vessel entries a sky line reports."""
    table = {}
    text = sky.get("objects", "-")
    if text != "-":
        for entry in text.split(","):
            key, kind, level = entry.rsplit(":", 2)
            table[key] = (kind, level)
    return table


def held_of(sky):
    """{key: first tick} for every key any sky held since the mark."""
    table = {}
    text = sky.get("heldSinceMark", "-")
    if text != "-":
        for entry in text.split(","):
            key, tick = entry.rsplit("@", 1)
            table[key] = int(tick)
    return table


def first_sky_holds(sky, key):
    """Whether the first usable sky a client was ever sent held a key, and was the first or second it received (the
    poll starts when the player exists, so one sky can precede it: that one is the omission for another dimension)."""
    return (key in sky.get("firstAvailableKeys", "-").split(",")
            and 0 < int(number(sky.get("firstAvailableReceived"))) <= 2)


def sessions(client_text):
    """The client log split at each JVM start, so a tag is read from the right session."""
    parts = re.split(r"(?=DISCOVERY-WITNESS harness installed)", client_text)
    return [part for part in parts if "DISCOVERY-WITNESS harness installed" in part]


server_a = read("space-discovery-a.log")
server_b = read("space-discovery-b.log")
client_a = read("space-discovery-client-a.log")
client_b = read("space-discovery-client-b.log")


def number(text, default=0.0):
    try:
        return float(text)
    except (TypeError, ValueError):
        return default


def times_and_positions(lines, names):
    """The samples a burst of `time query gametime` and `data get entity <name> Pos` commands logged, per name."""
    samples = {name: [] for name in names}
    tick = None
    for line in lines:
        match = re.search(r"The time is (\d+)", line)
        if match:
            tick = int(match.group(1))
            continue
        match = re.search(r"(\w+) has the following entity data: \[([^\]]*)\]", line)
        if match and tick is not None and match.group(1) in samples:
            values = [float(part.strip().rstrip("d")) for part in match.group(2).split(",")]
            samples[match.group(1)].append((tick, values[0], values[1], values[2]))
    return samples


def solve(matrix, vector):
    """Gauss-Jordan on a tiny system."""
    size = len(vector)
    rows = [row[:] + [vector[i]] for i, row in enumerate(matrix)]
    for column in range(size):
        pivot = max(range(column, size), key=lambda r: abs(rows[r][column]))
        rows[column], rows[pivot] = rows[pivot], rows[column]
        for r in range(size):
            if r != column:
                factor = rows[r][column] / rows[column][column]
                rows[r] = [a - factor * b for a, b in zip(rows[r], rows[column])]
    return [rows[i][size] / rows[i][i] for i in range(size)]


def fit_acceleration(series):
    """Least-squares p(t) = c0 + c1 t + c2 t^2 over (seconds, metres); the acceleration is 2 c2."""
    ts = [t for t, _ in series]
    ss = [s for _, s in series]
    powers = [[sum(t ** (i + j) for t in ts) for j in range(3)] for i in range(3)]
    rhs = [sum(s * t ** i for t, s in zip(ts, ss)) for i in range(3)]
    c0, c1, c2 = solve(powers, rhs)
    return 2.0 * c2, c1


def parse_direction(lines):
    for line in lines:
        match = re.search(r"pushes weightless players at ([0-9.]+) m/s\^2 along \((-?[0-9.]+), 0, (-?[0-9.]+)\)", line)
        if match:
            return float(match.group(1)), float(match.group(2)), float(match.group(3))
    return None


def shot_exists(directory, name):
    return os.path.isfile(os.path.join(directory, "screenshots", name + ".png"))


DISCOVERIES = re.compile(r"space discoveries: records=(\d+) players=(\d+) noLongerDeclared=(\d+) refusedAtCap=(\d+) "
                         r"durable=(\d+)/(\d+)")
VESSELS = re.compile(r"space vessels: declared=(\d+) bound=(\d+) tracked=(\d+) outsideEnvelope=(\d+) nakedEyeRange=(\d+)")


def discoveries(lines):
    for line in lines:
        match = DISCOVERIES.search(line)
        if match:
            keys = ("records", "players", "noLongerDeclared", "refusedAtCap", "used", "capacity")
            return dict(zip(keys, map(int, match.groups())))
    return None


def vessels(lines):
    for line in lines:
        match = VESSELS.search(line)
        if match:
            keys = ("declared", "bound", "tracked", "outside", "range")
            return dict(zip(keys, map(int, match.groups())))
    return None


def sha_of(name):
    text = read(name).strip()
    return text.split()[0] if text else ""


# =========================================================================================================
# Stage A
# =========================================================================================================

if "A" in stages:
    print("== stage A")
    check("stage A: the server exited cleanly", status_a == "0", "status " + status_a)
    check("stage A: the default pack and the operator's one curated rock (the fly phase's) booted with nothing refused: "
          "4 types, 5 curated",
          re.search(r"Voidcraft space content: types=4 .*curated=5 .*refused=0", server_a) is not None)
    d0 = discoveries(capture(server_a, "d0"))
    check("stage A: a fresh world has no discoveries and an empty shared cap",
          d0 == {"records": 0, "players": 0, "noLongerDeclared": 0, "refusedAtCap": 0, "used": 0, "capacity": 65536},
          str(d0))
    v0 = vessels(capture(server_a, "v0"))
    check("stage A: the operator's one vessel is declared and bound to nothing",
          v0 is not None and v0["declared"] == 1 and v0["bound"] == 0 and v0["tracked"] == 0
          and v0["range"] == 20000, str(v0))
    direction = parse_direction(capture(server_a, "inspect_current"))
    check("stage A: `space objects inspect` names the field's push: 0.30 m/s^2 along a horizontal unit vector",
          direction is not None and abs(direction[0] - STRENGTH) < 1e-9
          and abs(math.hypot(direction[1], direction[2]) - 1.0) < 2e-3, str(direction))
    check("stage A: both real clients joined",
          "DISCOVERY-WITNESS JOINED" in client_a and "DISCOVERY-WITNESS JOINED" in client_b)

    sessions_a = sessions(client_a)
    sessions_b = sessions(client_b)
    first_a = sessions_a[0] if sessions_a else ""
    first_b = sessions_b[0] if sessions_b else ""

    # --- discovery ---------------------------------------------------------------------------------------
    if "discovery" in phases:
        print("-- discovery")
        for who, text in (("A", first_a), ("B", first_b)):
            sky = witness(text, "SKY", "s1")
            report = witness(text, "REPORT", "s1")
            check("stage A s1: %s is a spectator in voidcraft:space, 400 m from the field, with a usable sky" % who,
                  report.get("dimension") == "voidcraft:space" and report.get("mode") == "SPECTATOR"
                  and sky.get("available") == "true", str(sky.get("_line", ""))[-160:])
            check("stage A s1: %s's client received skies (so an empty answer is not an absent one) and was never "
                  "told the hidden anomaly" % who,
                  int(number(sky.get("skiesSinceMark"))) >= 2 and sky.get("heldSinceMark") == "-"
                  and sky.get("missed") == "0" and CURRENT not in objects_of(sky), str(sky.get("_line", ""))[-200:])
        check("stage A s1: the server has no discovery", (discoveries(capture(server_a, "d1")) or {}).get("records") == 0)
        near = " ".join(capture(server_a, "near1"))
        check("stage A s1: `space objects near` lists the anomaly as hidden",
              re.search(re.escape(CURRENT) + r" anomaly .*hidden: told only to a player who has entered its field",
                        near) is not None, near[:200])

        # The discovery.
        enter = capture(server_a, "enter")
        ticks = [int(m.group(1)) for line in enter for m in [re.search(r"The time is (\d+)", line)] if m]
        found = re.search(r"Voidcraft space: " + PLAYER_A + " discovered " + re.escape(CURRENT) + r" at tick (\d+)",
                          server_a)
        check("stage A s2: the server logs A's discovery once, on the tick of the teleport or the next",
              found is not None and len(ticks) == 2 and ticks[0] <= int(found.group(1)) <= ticks[1] + 2
              and len(re.findall(r"Voidcraft space: " + PLAYER_A + " discovered " + re.escape(CURRENT) + " at tick", server_a)) == 1,
              "bracket %s, discovery %s" % (ticks, found.group(1) if found else None))
        sky_a = witness(first_a, "SKY", "s2")
        held_a = held_of(sky_a)
        check("stage A s2: A's own client holds the anomaly, SIMULATED inside the field, within a few ticks of the "
              "server's decision (not at the next refresh)",
              objects_of(sky_a).get(CURRENT) == ("ANOMALY", "SIMULATED") and found is not None
              and CURRENT in held_a and -3 <= held_a[CURRENT] - int(found.group(1)) <= 10,
              "held %s, discovered at %s" % (held_a.get(CURRENT), found.group(1) if found else None))
        sky_b = witness(first_b, "SKY", "s2")
        check("stage A s2: B's client has NEVER held it, and every sky B was sent was counted (nothing skipped)",
              sky_b.get("heldSinceMark") == "-" and sky_b.get("missed") == "0" and CURRENT not in objects_of(sky_b)
              and int(number(sky_b.get("skiesSinceMark"))) >= 2, str(sky_b.get("_line", ""))[-200:])
        d2 = discoveries(capture(server_a, "d2"))
        d2_lines = capture(server_a, "d2")
        check("stage A s2: the server counts one discovery, A's, and none for B",
              d2 is not None and d2["records"] == 1 and d2["players"] == 1
              and any(PLAYER_A in line and ": 1 discovered" in line for line in d2_lines)
              and not any(PLAYER_B in line for line in d2_lines), " | ".join(d2_lines)[:200])
        check("stage A s2: `space discoveries <A>` names the anomaly and `<B>` says B has found nothing",
              any(("discovered " + CURRENT) in line for line in capture(server_a, "d2a"))
              and any("has discovered nothing" in line for line in capture(server_a, "d2b")))

        # The glow from 600 m, and what a client that was not told draws.
        for who, text in (("A", first_a), ("B", first_b)):
            sky = witness(text, "SKY", "s3")
            check("stage A s3: %s's client received skies at 600 m from the centre" % who,
                  int(number(sky.get("skiesSinceMark"))) >= 2 and sky.get("missed") == "0",
                  str(sky.get("_line", ""))[-160:])
        sky_a3 = witness(first_a, "SKY", "s3")
        level = objects_of(sky_a3).get(CURRENT, ("", ""))
        check("stage A s3: A's sky holds the anomaly as a glyph (NEAR_FIELD or SHELL), B's holds nothing",
              level[0] == "ANOMALY" and level[1] in ("NEAR_FIELD", "SHELL")
              and CURRENT not in objects_of(witness(first_b, "SKY", "s3")), str(level))
        pa = witness(first_a, "PIXELS", "s3")
        pb = witness(first_b, "PIXELS", "s3")
        violet_a = number(pa.get("violet"))
        violet_b = number(pb.get("violet"))
        check("stage A s3: the glow is in A's framebuffer and not in B's, looking the same way",
              violet_a >= 300 and violet_a > 10 * (violet_b + 1), "A violet=%d, B violet=%d" % (violet_a, violet_b))
        check("stage A s3: the screenshots were kept",
              shot_exists(client_a_dir, "a_s3_glow") and shot_exists(client_b_dir, "b_s3_noglow")
              and shot_exists(client_a_dir, "a_s2_inside"))
    else:
        skipped("discovery phase")

    # --- push --------------------------------------------------------------------------------------------
    if "push" in phases:
        print("-- push")
        check("stage A push: the field's centre is clear air",
              any("Test passed" in line for line in capture(server_a, "air_centre")))
        near_centre = capture(server_a, "near_centre")
        others = [line for line in near_centre if re.search(r"\S+:\S+ (asteroid|station|derelict|vessel) ", line)]
        check("stage A push: no rock, station or wreck is within 140 m of the field's centre", not others,
              " | ".join(others)[:200])
        check("stage A push: B's box holds water at its standing cell",
              any("Test passed" in line for line in capture(server_a, "water_box")))
        before = witness(first_b, "SKY", "s4_before")
        check("stage A push: B had not held the anomaly when it was last asked before entering the field",
              before.get("heldSinceMark") == "-" and CURRENT not in objects_of(before), str(before.get("_line", ""))[-160:])
        start = capture(server_a, "push_start")
        start_ticks = [int(m.group(1)) for line in start for m in [re.search(r"The time is (\d+)", line)] if m]
        found_b = re.search(r"Voidcraft space: " + PLAYER_B + " discovered " + re.escape(CURRENT) + r" at tick (\d+)",
                            server_a)
        check("stage A push: B discovers the field when it is put in its box, on the tick of the teleport or the next",
              found_b is not None and len(start_ticks) == 2 and start_ticks[0] <= int(found_b.group(1)) <= start_ticks[1] + 2,
              "bracket %s, discovery %s" % (start_ticks, found_b.group(1) if found_b else None))
        sky_b4 = witness(first_b, "SKY", "s4")
        check("stage A push: and then B's own client holds it",
              CURRENT in objects_of(sky_b4) and CURRENT in held_of(sky_b4), str(sky_b4.get("_line", ""))[-200:])
        d4 = capture(server_a, "d4")
        check("stage A push: the server counts two discoveries, one each",
              (discoveries(d4) or {}).get("records") == 2 and any(PLAYER_A in line and ": 1 discovered" in line for line in d4)
              and any(PLAYER_B in line and ": 1 discovered" in line for line in d4), " | ".join(d4)[:200])

        samples = times_and_positions(capture(server_a, "push"), (PLAYER_A, PLAYER_B))
        series_a = samples[PLAYER_A]
        series_b = samples[PLAYER_B]
        check("stage A push: the sampler read both players at least 14 times", len(series_a) >= 14 and len(series_b) >= 14,
              "%d and %d samples" % (len(series_a), len(series_b)))
        if direction is not None and len(series_a) >= 14:
            _, dx, dz = direction
            norm = math.hypot(dx, dz)
            dx, dz = dx / norm, dz / norm
            t0, x0, y0, z0 = series_a[0]
            along = [((t - t0) / 20.0, (x - x0) * dx + (z - z0) * dz) for t, x, y, z in series_a]
            across = [abs(-(x - x0) * dz + (z - z0) * dx) for t, x, y, z in series_a]
            rise = [abs(y - y0) for t, x, y, z in series_a]
            acceleration, v0 = fit_acceleration(along)
            check("stage A push: A, weightless in the field, accelerates at 0.3 m/s^2 within 20% along the direction "
                  "the server printed",
                  abs(acceleration - STRENGTH) <= 0.2 * STRENGTH,
                  "fitted %.4f m/s^2, initial %.3f m/s over %.1f m" % (acceleration, v0, along[-1][1]))
            check("stage A push: A's motion is along that direction (under 1 m across it, under 0.5 m vertically)",
                  max(across) < 1.0 and max(rise) < 0.5, "across %.3f, vertical %.3f" % (max(across), max(rise)))
        else:
            check("stage A push: A's fit could run", False, "no direction or too few samples")
        if len(series_b) >= 14:
            _, bx, by, bz = series_b[0]
            drift = max(math.hypot(x - bx, z - bz) for _, x, y, z in series_b)
            check("stage A push: B, in water so not weightless, is not pushed (under 0.5 m in 15 s)", drift < 0.5,
                  "moved %.3f m" % drift)
        health = [capture(server_a, label) for label in ("health_a", "health_b", "health_a2")]
        check("stage A push: A and B kept full health (20)",
              all(any(re.search(r"entity data: 20(\.0)?f?$", line.strip()) for line in lines) for lines in health),
              str(health)[:240])
        control = times_and_positions(capture(server_a, "control"), (PLAYER_A,))[PLAYER_A]
        if len(control) >= 14:
            _, cx0, cy0, cz0 = control[0]
            still = max(math.sqrt((x - cx0) ** 2 + (y - cy0) ** 2 + (z - cz0) ** 2) for _, x, y, z in control)
            check("stage A push: the control, A weightless outside the field, does not move (under 0.05 m in 15 s)",
                  still < 0.05, "moved %.4f m" % still)
        else:
            check("stage A push: the control sampled", False, "%d samples" % len(control))
        check("stage A push: the server never rewound anyone, in the whole stage",
              "rewound" not in server_a, "")
        check("stage A push: nobody suffocated, drowned or died",
              not re.search(r"(suffocat|drowned|was slain|died|fell out of the world)", server_a), "")
        check("stage A push: the screenshots were kept", shot_exists(client_a_dir, "a_s4_field")
              and shot_exists(client_b_dir, "b_s4_box"))
    else:
        skipped("push phase")

    # --- vessel ------------------------------------------------------------------------------------------
    if "vessel" in phases:
        print("-- vessel")
        check("stage A vessel: a real ship was assembled in space", "test ship assembled" in server_a)
        ships = re.findall(r"ship#(\d+)", " ".join(capture(server_a, "shiplist")))
        ship = ships[-1] if ships else "?"
        bind = " ".join(capture(server_a, "bind"))
        check("stage A vessel: the declared vessel was bound to that ship", ("bound " + VESSEL + " to ship#" + ship) in bind,
              bind[:160])
        check("stage A vessel: binding it again is harmless",
              (VESSEL + " is already bound to ship#" + ship) in " ".join(capture(server_a, "bind_again")))
        check("stage A vessel: binding an undeclared vessel is refused and says what to do",
              'refused: no vessel voidcraft:nothing_declared is declared; declare it under "vessels"'
              in " ".join(capture(server_a, "bind_bad")))
        v1 = capture(server_a, "v1")
        check("stage A vessel: the ship resolves through the Ship API, tracked, with a pose and an extent",
              (vessels(v1) or {}).get("tracked") == 1 and any(re.search(r"resolves at \(.*\) extent radius", line)
                                                              for line in v1), " | ".join(v1)[:240])
        pose = re.search(r"resolves at \((-?[0-9.]+), (-?[0-9.]+), (-?[0-9.]+)\) extent radius ([0-9.]+) m", " ".join(v1))
        for tag, who_a, who_b in (("s6a", True, True), ("s6b", False, True)):
            sky_a6 = witness(first_a, "SKY", tag)
            sky_b6 = witness(first_b, "SKY", tag)
            label = "19,980 m" if tag == "s6a" else "20,040 m (A) and 19,980 m (B)"
            check("stage A vessel %s: at %s the clients' skies agree with the 20,000 m naked-eye range" % (tag, label),
                  (VESSEL in objects_of(sky_a6)) == who_a and (VESSEL in objects_of(sky_b6)) == who_b
                  and sky_a6.get("missed") == "0" and sky_b6.get("missed") == "0"
                  and int(number(sky_a6.get("skiesSinceMark"))) >= 2,
                  "A %s, B %s" % (objects_of(sky_a6).get(VESSEL), objects_of(sky_b6).get(VESSEL)))
        sky_a6c = witness(first_a, "SKY", "s6c")
        sky_b6c = witness(first_b, "SKY", "s6c")
        check("stage A vessel s6c: A, standing on the plate, never held the vessel in any sky sent since it stepped aboard, "
              "while B, 19,980 m away, does",
              VESSEL not in held_of(sky_a6c) and VESSEL not in objects_of(sky_a6c) and VESSEL in objects_of(sky_b6c)
              and int(number(sky_a6c.get("skiesSinceMark"))) >= 2 and sky_a6c.get("missed") == "0",
              "A held %s objects %s; B %s" % (held_of(sky_a6c), objects_of(sky_a6c), objects_of(sky_b6c)))
        check("stage A vessel s6d: unbound, the vessel drops out of B's sky and `space vessels` says it is unbound",
              VESSEL not in objects_of(witness(first_b, "SKY", "s6d"))
              and any("declared unbound" in line for line in capture(server_a, "v2")),
              " | ".join(capture(server_a, "v2"))[:200])
        check("stage A vessel s6e: bound again, it is back in B's sky and `space vessels` resolves it",
              VESSEL in objects_of(witness(first_b, "SKY", "s6e"))
              and any("resolves at" in line for line in capture(server_a, "v3")),
              " | ".join(capture(server_a, "v3"))[:200])
        check("stage A vessel: the screenshots were kept", shot_exists(client_a_dir, "a_s6_aboard")
              and shot_exists(client_a_dir, "a_s6_vessel_far"))
    else:
        skipped("vessel phase")

    # --- fly ---------------------------------------------------------------------------------------------
    if "fly" in phases and "vessel" in phases:
        print("-- fly")
        FLY_ROCK = "voidcraft:fly_rock"
        sky_a0 = witness(first_a, "SKY", "f0")
        sky_b0 = witness(first_b, "SKY", "f0")
        check("stage A fly f0: before it moves, A (19,500 m west) holds the vessel and B (20,500 m east) does not",
              VESSEL in objects_of(sky_a0) and VESSEL not in objects_of(sky_b0) and sky_a0.get("missed") == "0",
              "A %s, B %s" % (objects_of(sky_a0).get(VESSEL), objects_of(sky_b0).get(VESSEL)))
        fa0 = " ".join(capture(server_a, "fa0"))
        check("stage A fly: nothing holds the rock before the ship comes, with both players 19 km away",
              FLY_ROCK not in fa0 or not re.search(re.escape(FLY_ROCK) + r" \w+ (ACTIVE|ACTIVATING)", fa0), fa0[:200])
        check("stage A fly: the fixture was given engines and the autopilot took the goto",
              "installed fixture on " in server_a and any(
                  re.search(r"autopilot GOTO on ship#\d+ to \(", line) for line in capture(server_a, "fgoto")),
              " | ".join(capture(server_a, "fgoto"))[:200])
        poll_logs = [(i, " ".join(capture(server_a, "fa%d" % i))) for i in range(1, 101)]
        poll_logs = [(i, text) for i, text in poll_logs if text]
        held_by_hull = [i for i, text in poll_logs if re.search(
            re.escape(FLY_ROCK) + r" \w+ ACTIVE HULL_RANGE \S+ \S+ \S+ realized=true", text)]
        check("stage A fly: while the hull passed 150 m off its line the server held the rock ACTIVE with the cause "
              "HULL_RANGE, and built it (realized), with no player near",
              bool(held_by_hull), "polls %d, held in %s" % (len(poll_logs), held_by_hull[:6]))
        poses = []
        for i in range(1, 101):
            text = " ".join(capture(server_a, "fv%d" % i))
            match = re.search(r"resolves at \((-?[0-9.]+), ", text)
            if match:
                poses.append(float(match.group(1)))
        start = float(pose.group(1)) if pose else (poses[0] if poses else 0.0)
        check("stage A fly: the ship really moved: the vessel's pose advanced by 1,000 m or more from where the vessel "
              "phase read it, never backwards",
              len(poses) >= 3 and poses[-1] - start >= 1000.0 and all(b >= a - 1.0 for a, b in zip(poses, poses[1:])),
              "from %s to %s over %d polls" % (start, poses[-1:], len(poses)))
        sky_a1 = witness(first_a, "SKY", "f1")
        sky_b1 = witness(first_b, "SKY", "f1")
        check("stage A fly f1: once it has moved on, A has lost the vessel and B holds it: the naked-eye range crossed by a "
              "moving hull, in both directions, and neither client skipped a sky",
              VESSEL not in objects_of(sky_a1) and VESSEL in objects_of(sky_b1)
              and sky_a1.get("missed") == "0" and sky_b1.get("missed") == "0"
              and int(number(sky_a1.get("skiesSinceMark"))) >= 1,
              "A %s, B %s" % (objects_of(sky_a1).get(VESSEL), objects_of(sky_b1).get(VESSEL)))
        fa_end = " ".join(capture(server_a, "fa_end"))
        check("stage A fly: once the hull is 650 m from the rock and the grace has passed, the rock is no longer held",
              not re.search(re.escape(FLY_ROCK) + r" \w+ (ACTIVE|ACTIVATING|RELEASING)", fa_end), fa_end[:200])
        check("stage A fly: the vessel stayed tracked all the way (`space vessels` tracked=1 at the end)",
              (vessels(capture(server_a, "fv_end")) or {}).get("tracked") == 1, " | ".join(capture(server_a, "fv_end"))[:200])
    elif "fly" in phases:
        check("stage A fly: the fly phase needs the vessel phase before it", False)
    else:
        skipped("fly phase")

    # --- reconnect ---------------------------------------------------------------------------------------
    if "reconnect" in phases:
        print("-- reconnect")
        joins = len(re.findall(PLAYER_A + r" joined the game", server_a))
        check("stage A reconnect: A joined the server twice", joins == 2, "%d joins" % joins)
        second_a = sessions_a[1] if len(sessions_a) > 1 else ""
        after = witness(second_a, "SKY", "s7_after")
        first_tick = held_of(after).get(CURRENT)
        check("stage A reconnect: A's new session was told the anomaly it discovered in the first usable sky it was "
              "sent after joining, and holds it",
              CURRENT in objects_of(after) and first_tick is not None and after.get("available") == "true"
              and first_sky_holds(after, CURRENT),
              str(after.get("_line", ""))[-200:])
        after_b = witness(first_b, "SKY", "s7_b_after")
        before_b = witness(first_b, "SKY", "s7_before")
        check("stage A reconnect: B's session is unchanged by it (the same objects of the new kinds in its sky before "
              "and after, no skipped sky)",
              objects_of(after_b) == objects_of(before_b) and after_b.get("missed") == "0"
              and after_b.get("available") == "true", str(after_b.get("_line", ""))[-200:])
        d_after = capture(server_a, "d7_after")
        check("stage A reconnect: the server still counts the same discoveries after the reconnect",
              (discoveries(d_after) or {}).get("records") == 2, " | ".join(d_after)[:200])
        check("stage A reconnect: the screenshot was kept", shot_exists(client_a_dir, "a_s7_reconnected"))
    else:
        skipped("reconnect phase")

    d_end = discoveries(capture(server_a, "d_end"))
    v_end = vessels(capture(server_a, "v_end"))
    check("stage A: the server stopped on the console command and saved", "Stopping server" in server_a
          and "All dimensions are saved" in server_a)
    check("stage A: the discovery and binding counts at the end are recorded for stage B",
          d_end is not None and v_end is not None, "%s %s" % (d_end, v_end))
else:
    skipped("stage A")

# =========================================================================================================
# Stage B
# =========================================================================================================

if "B" in stages:
    print("== stage B")
    d_end = discoveries(capture(server_a, "d_end"))
    v_end = vessels(capture(server_a, "v_end"))
    check("stage B: the server exited cleanly", status_b == "0", "status " + status_b)
    boot = re.search(r"space object state: (\d+) records, \d+ for a generation this build lacks; (\d+) discoveries, "
                     r"(\d+) vessel bindings", server_b)
    check("stage B: the boot line reports the discoveries and bindings stage A ended with",
          boot is not None and d_end is not None and v_end is not None and int(boot.group(2)) == d_end["records"]
          and int(boot.group(3)) == v_end["bound"], "%s vs %s %s" % (boot.groups() if boot else None, d_end, v_end))
    d0 = discoveries(capture(server_b, "d0"))
    v0 = vessels(capture(server_b, "v0"))
    check("stage B: `space discoveries` lists them from the file", d0 is not None and d_end is not None
          and d0["records"] == d_end["records"], str(d0))
    check("stage B: `space vessels` shows the vessel still declared and still bound to its ship (tracked or not "
          "depends on whether the ship is loaded yet, and is asserted after it is held loaded below)",
          v0 is not None and v0["bound"] == 1 and v0["declared"] == 1, str(v0))
    sessions_a_b = sessions(client_a)
    sessions_c = sessions(client_b)
    last_a = sessions_a_b[-1] if sessions_a_b else ""
    last_c = sessions_c[-1] if sessions_c else ""
    sky_a = witness(last_a, "SKY", "sb1")
    sky_c = witness(last_c, "SKY", "sb1")
    check("stage B sb1: A, discovered before the restart, was told the anomaly in the first usable sky it was sent "
          "(the file restored the discovery) and holds it",
          CURRENT in objects_of(sky_a) and CURRENT in held_of(sky_a) and first_sky_holds(sky_a, CURRENT),
          str(sky_a.get("_line", ""))[-200:])
    check("stage B sb1: C, who has never discovered anything, holds nothing, in skies it was sent (at least two) and "
          "none it missed",
          sky_c.get("heldSinceMark") == "-" and CURRENT not in objects_of(sky_c)
          and sky_c.get("firstAvailableKeys") == "-"
          and int(number(sky_c.get("skiesSinceMark"))) >= 2 and sky_c.get("missed") == "0",
          str(sky_c.get("_line", ""))[-200:])
    enter = capture(server_b, "enter_c")
    ticks = [int(m.group(1)) for line in enter for m in [re.search(r"The time is (\d+)", line)] if m]
    found = re.search(r"Voidcraft space: " + PLAYER_C + " discovered " + re.escape(CURRENT) + r" at tick (\d+)", server_b)
    check("stage B: C enters the field and the server records it on the tick of the teleport or the next",
          found is not None and len(ticks) == 2 and ticks[0] <= int(found.group(1)) <= ticks[1] + 2,
          "bracket %s, discovery %s" % (ticks, found.group(1) if found else None))
    sky_c2 = witness(last_c, "SKY", "sb2")
    check("stage B: and C's client holds it now, which it had not before",
          CURRENT in objects_of(sky_c2), str(sky_c2.get("_line", ""))[-200:])
    d2 = capture(server_b, "db2")
    check("stage B: the server counts one more discovery (C's), every earlier one kept",
          d0 is not None and (discoveries(d2) or {}).get("records") == d0["records"] + 1
          and any(PLAYER_C in line and ": 1 discovered" in line for line in d2), " | ".join(d2)[:240])
    vb1 = capture(server_b, "vb1")
    check("stage B: the bound ship resolves again once it is loaded", (vessels(vb1) or {}).get("tracked") == 1
          and any("resolves at" in line for line in vb1), " | ".join(vb1)[:240])
    sky_a3 = witness(last_a, "SKY", "sb3")
    check("stage B: A, 19,980 m away, is told the vessel", VESSEL in objects_of(sky_a3),
          str(sky_a3.get("_line", ""))[-200:])
    check("stage B: the screenshots were kept", shot_exists(client_a_dir, "a_sb1_restart")
          and shot_exists(client_b_dir, "b_sb1_undiscovered"))
else:
    skipped("stage B")

# =========================================================================================================
# Stage C
# =========================================================================================================

if "C" in stages:
    print("== stage C")
    for tag, world, status, log in (
            ("corrupt", "voidcraft-space-disc-corrupt", status_c1, read("space-discovery-c1.log")),
            ("newer schema 4", "voidcraft-space-disc-newer", status_c2, read("space-discovery-c2.log"))):
        before = sha_of("space-discovery.%s-before.sha" % world)
        after = sha_of("space-discovery.%s-after.sha" % world)
        check("stage C %s: the server booted and stopped cleanly" % tag, status == "0", "status " + status)
        check("stage C %s: the file is left byte for byte" % tag, before != "" and before == after,
              "before %s after %s" % (before[:12], after[:12]))
        check("stage C %s: procedural placement is off and the log says why" % tag,
              "procedural=off" in log or "procedural placement is off" in log)
        check("stage C %s: the curated anomaly is still listed (hidden)" % tag,
              re.search(re.escape(CURRENT) + r" anomaly .*hidden", log) is not None)
    log = read("space-discovery-c3.log")
    world = "voidcraft-space-disc-legacy"
    before = sha_of("space-discovery.%s-before.sha" % world)
    after = sha_of("space-discovery.%s-after.sha" % world)
    check("stage C schema 2: the server booted and stopped cleanly", status_c3 == "0", "status " + status_c3)
    check("stage C schema 2: the hand-built file is read: one record, no discoveries, no bindings",
          re.search(r"space object state: 1 records, 0 for a generation this build lacks; 0 discoveries, "
                    r"0 vessel bindings", log) is not None)
    check("stage C schema 2: `space activity` reports the record",
          re.search(r"space activity: tick=\d+ held=\d+/\d+ deferred=\d+ chunks=\d+/\d+ records=1/65536", log)
          is not None)
    check("stage C schema 2: nothing changed, so nothing was written: the file is left byte for byte",
          before != "" and before == after, "before %s after %s" % (before[:12], after[:12]))
else:
    skipped("stage C")

failed = [description for passed, description, _ in results if not passed]
summary = "%d assertions, %d passed, %d failed" % (len(results), len(results) - len(failed), len(failed))
print(summary)
with open(os.path.join(report_dir, "space-discovery-judgement.txt"), "w", encoding="utf-8") as out:
    for passed, description, detail in results:
        out.write(("PASS " if passed else "FAIL ") + description + ((" -- " + detail) if detail else "") + "\n")
    out.write(summary + "\n")
sys.exit(1 if failed else 0)
