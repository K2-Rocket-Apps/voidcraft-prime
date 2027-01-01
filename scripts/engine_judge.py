"""Compare the server solver trace with each client frame of the Phase 3 crash replay."""

import argparse
from contextlib import ExitStack
from decimal import Decimal
import json
import math
from pathlib import Path
import re
import sys


def require(ok, message):
    if not ok:
        raise ValueError(message)


def unique(pairs):
    fields = {}
    for key, value in pairs:
        require(key not in fields, f"duplicate field {key}")
        fields[key] = value
    return fields


def nonfinite(value):
    raise ValueError(f"non-finite number {value}")


def decode(line):
    return json.loads(line, object_pairs_hook=unique, parse_constant=nonfinite)


def records(stream):
    for number, line in enumerate(stream, 1):
        try:
            record = decode(line)
            require(isinstance(record, dict), "expected a JSON object")
        except ValueError as error:
            raise ValueError(f"{stream.name} line {number} {error}") from error
        yield record


def integer(value, name):
    require(type(value) is int and value >= 0, f"invalid {name}")
    return value


def number(value, name, signed=False):
    require(type(value) in (int, float) and math.isfinite(value) and (signed or value >= 0),
            f"invalid {name}")
    return value


def identifiers(names, label):
    require(isinstance(names, list) and names and
            all(isinstance(n, str) and re.fullmatch(r"[a-zA-Z0-9_-]{1,64}", n) for n in names) and
            len(set(n.lower() for n in names)) == len(names), f"invalid {label} names")


def ship_ids(ids):
    require(isinstance(ids, list) and ids and
            all(isinstance(i, str) and re.fullmatch("[a-f0-9]{32}", i) for i in ids) and
            len(set(ids)) == len(ids), "invalid ship ids")
    return set(ids)


def plan_for(folder):
    plan = decode((folder / "run.json").read_text(encoding="utf-8"))
    require(isinstance(plan, dict), "invalid run plan")
    identifiers([plan["run"]], "run")
    require(re.fullmatch("[a-f0-9]{40}", plan["commit"]), "invalid commit")
    identifiers(plan["clients"], "client")
    require(len(plan["clients"]) == 2, "expected two clients")
    require(integer(plan["firstStep"], "first step") <= integer(plan["lastStep"], "last step"),
            "reversed step range")
    require(isinstance(plan["scenes"], dict), "invalid scenes")
    identifiers(list(plan["scenes"]), "scene")
    for ids in plan["scenes"].values():
        require(len(ship_ids(ids)) >= 2, "a ram needs two ships")
    return plan


def at_step(row, step):
    require(integer(row["step"], "step") == step, f"expected step {step}, saw {row['step']}")


def stamp(row, plan, step):
    require(row is not None, f"missing step {step}")
    at_step(row, step)
    for field in ("commit", "run"):
        require(row[field] == plan[field], f"stale {field}")
    require(isinstance(row["scenes"], dict) and row["scenes"].keys() == plan["scenes"].keys(),
            "missing or unexpected scene")
    return integer(row["tick"], "tick")


def validate_hull(ship, step):
    at_step(ship, step)
    for field in ("cells", "looks", "blockEntities"):
        require(re.fullmatch("[a-f0-9]{64}", ship[field]), f"invalid {field} digest")
    pose = ship["pose"]
    require(isinstance(pose, list) and len(pose) == 7, "invalid pose")
    for v in pose:
        number(v, "pose", signed=True)
    require(abs(math.hypot(*pose[3:]) - 1) <= 1e-6, "non-unit rotation")
    require(isinstance(ship["depth"], dict), "invalid depth")
    for index, depth in ship["depth"].items():
        require(index in PROBES, f"unknown depth sample {index}")
        number(depth, "depth")


def validate_scene(scene, step):
    at_step(scene, step)
    ships = scene["ships"]
    require(isinstance(ships, dict), "invalid ships")
    ids = ship_ids(list(ships))
    for ship in ships.values():
        validate_hull(ship, step)
    return ids


def compare_hull(reference, actual, repeat):
    for field in ("cells", "looks", "blockEntities"):
        require(reference[field] == actual[field], f"{field} differ")
    a, b = reference["pose"], actual["pose"]
    # Apply the inclusive cutoffs to the reported decimals. Float subtraction can fail at 1.1 - 1.0.
    squared = sum((Decimal(str(x)) - Decimal(str(y))) ** 2 for x, y in zip(a[:3], b[:3]))
    require(squared <= Decimal("0.0001"), f"position off by {math.sqrt(squared):.9g} m")
    # q and -q describe the same rotation. Use the shorter chord to resolve tiny errors.
    minus = math.dist(a[3:], b[3:])
    plus = math.dist(a[3:], [-v for v in b[3:]])
    angle = math.degrees(4 * math.atan2(min(minus, plus), max(minus, plus)))
    require(angle <= 0.05, f"rotation off by {angle:.9g} degrees")
    expected = {} if repeat else reference["depth"]
    observed = actual["depth"]
    require(observed.keys() == expected.keys(), "missing or unexpected depth samples")
    return sum(abs(Decimal(str(observed[i])) - Decimal(str(v))) <= Decimal("0.1") for i, v in expected.items())


PROBES = {str(i) for i in range(256)}
WORK = ("crushed", "torn", "rubbed")


def validate_work(record):
    integer(record["cellsLost"], "cellsLost")
    require(math.isfinite(sum(number(record[k], k) for k in WORK)), "non-finite work")


def patch_keys(patches, step, members):
    require(isinstance(patches, list), "invalid effects")
    keys = []
    for patch in patches:
        at_step(patch, step)
        require(patch["shipA"] in members, "invalid shipA")
        other = patch.get("shipB")
        require(other is None or (other in members and other != patch["shipA"]), "invalid shipB")
        require(integer(patch["sectionA"], "sectionA") < 1 << 21, "invalid sectionA")
        require(integer(patch["cellA"], "cellA") < 4096, "invalid cellA")
        validate_work(patch)
        keys.append(json.dumps(patch, sort_keys=True, allow_nan=False))
    return sorted(keys)


def check_groups(scene, step, ids):
    groups = scene["groups"]
    require(isinstance(groups, dict), "invalid contact groups")
    keys = []
    impact = False
    accounted = set()
    for leader, group in groups.items():
        members = ship_ids(group["members"])
        require(leader in members and members <= ids and members.isdisjoint(accounted),
                "invalid ship membership in contact groups")
        accounted.update(members)
        patches = group["patches"]
        require(len(patches) <= 24, "patch limit exceeded")
        keys.extend(patch_keys(patches, step, members))
        impact |= any(p.get("shipB") and any(p[k] for k in WORK) for p in patches)
        left = group["leftOut"]
        count = integer(left["count"], "leftOut count")
        validate_work(left)
        require(count or not any(left[k] for k in (*WORK, "cellsLost")), "work without omitted patches")
        for channel in WORK:
            expected = number(group["ledger"][channel], "ledger")
            total = math.fsum([left[channel], *(p[channel] for p in patches)])
            require(abs(expected - total) <= 1e-6 * total + 1e-6,
                    f"ledger {channel} expected {expected}, accounted for {total}")
    return sorted(keys), impact


class Recording:
    """Check each displayed step against the current solver row, with one frame of lookahead."""

    def __init__(self, name, stream, plan):
        self.name = name
        self.plan = plan
        self.stream = stream
        self.row = next(stream, None)
        self.last_frame = None
        self.frames = 0
        self.matches = dict.fromkeys(plan["scenes"], 0)

    def read(self, solved, effects):
        step = solved["step"]
        repeat = False
        while self.row is not None and self.row.get("step") == step:
            row = self.row
            require(row["client"] == self.name, f"wrong client {self.name}")
            frame = integer(row["frame"], "frame")
            require(self.last_frame is None or frame == self.last_frame + 1,
                    f"skipped or repeated frame {frame} on {self.name}")
            require(stamp(row, self.plan, step) == solved["tick"], f"wrong tick on {self.name}")
            for name, scene in row["scenes"].items():
                reference = solved["scenes"][name]["ships"]
                try:
                    ids = validate_scene(scene, step)
                    require(ids == reference.keys(), "wrong ship list")
                    for key, ship in scene["ships"].items():
                        self.matches[name] += compare_hull(reference[key], ship, repeat)
                    expected = [] if repeat else effects[name]
                    require(isinstance(scene["effects"], list) and len(scene["effects"]) == len(expected),
                            "wrong effect count")
                    require(patch_keys(scene["effects"], step, ids) == expected, "wrong or missing effect")
                except (KeyError, ValueError, TypeError) as error:
                    raise ValueError(f"{self.name} frame {frame} {name} {error}") from error
            self.last_frame = frame
            self.frames += 1
            repeat = True
            self.row = next(self.stream, None)
        require(repeat, f"missing frame for {self.name} at step {step}")

    def finish(self):
        require(self.row is None, f"extra frames on {self.name}")
        for scene, count in self.matches.items():
            require(100 * count >= 98 * len(PROBES), f"{self.name} {scene} depth {count}/{len(PROBES)}")


def check(folder):
    plan = plan_for(folder)
    samples = {scene: set() for scene in plan["scenes"]}
    impacts = set()
    patches = 0
    with ExitStack() as files:
        def open_trace(path):
            return records(files.enter_context(path.open(encoding="utf-8")))

        solver = open_trace(folder / "solver.jsonl")
        clients = [Recording(c, open_trace(folder / c / "drawn.jsonl"), plan) for c in plan["clients"]]
        tick = -1
        for step in range(plan["firstStep"], plan["lastStep"] + 1):
            row = next(solver, None)
            require(stamp(row, plan, step) >= tick, f"tick reversed at step {step}")
            tick = row["tick"]
            effects = {}
            for name, scene in row["scenes"].items():
                ids = validate_scene(scene, step)
                if step == plan["firstStep"]:
                    require(ids == set(plan["scenes"][name]), f"wrong starting ships in {name}")
                for ship in scene["ships"].values():
                    require(samples[name].isdisjoint(ship["depth"]), f"duplicate depth sample in {name}")
                    samples[name].update(ship["depth"])
                effects[name], impact = check_groups(scene, step, ids)
                if impact:
                    impacts.add(name)
                patches += len(effects[name])
            for client in clients:
                client.read(row, effects)
        require(next(solver, None) is None, "extra solver rows")
        for scene in samples:
            require(samples[scene] == PROBES, f"incomplete depth samples in {scene}")
            require(scene in impacts, f"no crash work between ships in {scene}")
        for client in clients:
            client.finish()
        return {"steps": plan["lastStep"] - plan["firstStep"] + 1, "patches": patches,
                "frames": sum(c.frames for c in clients), "probes": len(PROBES) * len(samples) * len(clients),
                "depthMatches": {c.name: c.matches for c in clients}, "run": plan["run"], "commit": plan["commit"]}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path)
    args = parser.parse_args()
    try:
        result = check(args.folder)
    except (OSError, KeyError, ValueError, TypeError, OverflowError) as error:
        print(f"FAIL {error}", file=sys.stderr)
        return 1
    print(json.dumps(result, sort_keys=True))
    return 0


if __name__ == "__main__":
    sys.exit(main())
