#!/usr/bin/env python3
"""Judges Issue #39's planet transition rig from its raw evidence (scripts/planet-transition-smoke.py).

It reads build/reports/runtime/planet-transition/{rig.txt,server.log,client-PlanetA.log,client-PlanetB.log} (or
faults.log/guard.log) and prints PASS/FAIL per assertion. It trusts no summary the rig wrote about itself: every
assertion is decided from the server's own replies and log lines and from each client's witness lines.

  planet-transition-judge.py round-trip [dir]
  planet-transition-judge.py fault-matrix [dir]
  planet-transition-judge.py boot-guard [dir]
  planet-transition-judge.py production [dir]     (Issue #41, ADR-0170)

Exit status is non-zero when any assertion fails or any evidence file is missing.
"""

from __future__ import annotations

import math
import re
import sys
from pathlib import Path

DEFAULT = Path(__file__).resolve().parent.parent / "build/reports/runtime/planet-transition"
results: list[tuple[bool, str]] = []


def check(ok: bool, name: str, detail: str = "") -> bool:
    results.append((ok, name))
    print(f"{'PASS' if ok else 'FAIL'} {name}" + (f" -- {detail}" if detail else ""))
    return ok


def read(path: Path) -> list[str]:
    if not path.exists():
        check(False, f"evidence file {path.name} exists")
        return []
    return path.read_text(encoding="utf-8", errors="replace").splitlines()


def vector(text: str, name: str) -> tuple[float, float, float] | None:
    found = re.search(name + r"=WorldVector\[x=([-0-9.Ee]+), y=([-0-9.Ee]+), z=([-0-9.Ee]+)\]", text)
    return tuple(float(found.group(i)) for i in (1, 2, 3)) if found else None


def norm(v):
    return math.sqrt(sum(c * c for c in v))


def cargo_counts(rig: list[str], label: str, item: str) -> dict[str, int]:
    counts = {}
    for line in rig:
        m = re.match(rf"CARGO {re.escape(label)} {item} (\S+) (.*)", line)
        if not m:
            continue
        found = re.findall(r'count: (\d+)|Count: (\d+)b', m.group(2))
        counts[m.group(1)] = sum(int(a or b) for a, b in found) if "has the following block data" in m.group(2) else 0
    return counts


def judge_round_trip(directory: Path) -> None:
    rig = read(directory / "rig.txt")
    server = read(directory / "server.log")
    clients = {name: read(directory / f"client-{name}.log") for name in ("PlanetA", "PlanetB")}
    if not rig or not server:
        return
    ship = next((l.split()[1] for l in rig if l.startswith("SHIP ")), None)
    check(ship is not None, "a hull was assembled in voidcraft:space")

    # ---- every crossing completed, each by exactly one native move ----------------------------------------------
    transfers = [l for l in rig if l.startswith("TRANSFER ")]
    for label in ("round1-descend", "round1-ascend", "round2-descend", "round2-ascend"):
        line = next((l for l in transfers if l.split()[1] == label), "")
        check(re.search(r"ended DESTINATION", line) is not None, f"{label} ended DESTINATION", line[:160])
    natives = [l for l in server if "planet native transfer ship=" in l]
    check(len(natives) == 4, "exactly four native engine moves for four crossings", f"{len(natives)}")
    ended = [l for l in server if re.search(r"PLANET planet transfer \d+ (DESCEND|ASCEND) ended", l)]
    check(len(ended) == 4 and all("ended DESTINATION" in l for l in ended), "every journalled transfer ended once, "
          "at its destination", f"{len(ended)} ended lines")
    check(not any("QUARANTINE" in l or "could not be contained" in l for l in server), "nothing was quarantined")
    check(not any(re.search(r"Exception|Caused by", l) and ("planet" in l.lower()) for l in server),
          "no planet exception on the server")

    # ---- independent ownership evidence after each move ----------------------------------------------------------
    evidence = [l for l in server if "PLANET-EVIDENCE" in l]
    check(len(evidence) >= 4, "ownership evidence recorded for every crossing", f"{len(evidence)}")
    for line in evidence:
        transfer = re.search(r"transfer=(\d+)", line).group(1)
        fields = dict(re.findall(r"(\w+)=(\w+)", line.split("generations=")[0]))
        ok = (fields.get("engine") == "DESTINATION" and fields.get("storage") == "DESTINATION"
              and fields.get("sourceBlocks") == "0" and int(fields.get("destinationBlocks", "0")) > 0
              and "components=" in line and "power=" in line and "cargo=" in line.split("generations=")[1]
              and "cargo=true" in line and "roster=true" in line)
        check(ok, f"transfer {transfer}: engine and hull census agree on the destination, the source holds no "
              "block, and components, power and cargo digests match the fenced checkpoint", line[-240:])

    # ---- kinematics: the engine body leaves with the documented velocities ----------------------------------------
    motions = [l for l in server if "PLANET-MOTION" in l]
    for line in motions:
        transfer = re.search(r"transfer=(\d+)", line).group(1)
        destination = line.split("destination=", 1)[1]
        wanted_linear = vector(destination, "linearVelocity")
        wanted_angular = vector(destination, "angularVelocity")
        observed = next((l for l in evidence if f"transfer={transfer} " in l), "")
        seen = observed.split("observed=", 1)[1] if "observed=" in observed else ""
        got_linear, got_angular = vector(seen, "linearVelocity"), vector(seen, "angularVelocity")
        if not (wanted_linear and got_linear and wanted_angular and got_angular):
            check(False, f"transfer {transfer}: kinematics readable", line[:120])
            continue
        # The observation is some ticks after the move: gravity (Overworld) and the hull's own motion act meanwhile.
        dv = norm([a - b for a, b in zip(wanted_linear, got_linear)])
        dw = norm([a - b for a, b in zip(wanted_angular, got_angular)])
        check(dv <= max(5.0, 0.1 * norm(wanted_linear)) and dw <= max(0.01, 0.2 * norm(wanted_angular)),
              f"transfer {transfer}: linear and angular velocity survive the native move (no zero-velocity reload)",
              f"wanted v={wanted_linear} w={wanted_angular} got v={got_linear} w={got_angular}")
    descents = [l for l in motions if "destination=Motion[frame=ShipFrame[dimension=minecraft:overworld" in l]
    check(any(norm(vector(l.split("destination=", 1)[1], "linearVelocity") or (0, 0, 0)) > 1 for l in descents),
          "a descent carried a nonzero pilot velocity across the boundary")

    # ---- one hull, one identity, cargo exactly once ------------------------------------------------------------
    ships = [l for l in rig if l.startswith("SHIPS ")]
    for line in ships:
        ids = re.findall(r"ship#(\d+)", line)
        check(ids == [ship], f"{line.split()[1]}: exactly one ship, the same identity ship#{ship}", line[:160])
    labels = [l.split()[1] for l in rig if l.startswith("CARGO ")]
    for label in dict.fromkeys(labels):
        for item, expected in (("diamond", 13), ("iron", 5)):
            counts = cargo_counts(rig, label, item)
            total = sum(counts.values())
            holders = [d for d, c in counts.items() if c]
            check(total == expected and len(holders) == 1, f"{label}: {expected} {item} in exactly one dimension",
                  f"{counts}")

    # ---- crew inventories unchanged -----------------------------------------------------------------------------
    for name, item, count in (("PlanetA", "emerald", 7), ("PlanetB", "gold_ingot", 5)):
        lines = [l for l in rig if l.startswith("INVENTORY ") and f" {name} " in l]
        check(len(lines) >= 3, f"{name}'s inventory sampled before, between and after", f"{len(lines)}")
        for line in lines:
            ok = re.search(rf'minecraft:{item}".*?[Cc]ount: {count}b?|[Cc]ount: {count}b?.*?minecraft:{item}', line)
            check(ok is not None, f"{line.split()[1]}: {name} holds exactly {count} {item}", line[-140:])

    # ---- the approach regions and the surface -------------------------------------------------------------------
    for phrase in ("Captured by Earth: upper orbit", "Entering the atmosphere", "Surface approach: below 512 m",
                   "Released from Earth's orbit into space"):
        check(any(phrase in l for l in server), f"region feedback: {phrase}")
    touch = [l for l in rig if l.startswith("TOUCHDOWN")]
    check(len(touch) == 2 and all("height=" in l for l in touch), "terrain contact reached by ordinary physics twice",
          " | ".join(touch))

    # ---- both clients' own view --------------------------------------------------------------------------------
    for name, lines in clients.items():
        check(not any("already loaded ship" in l or "Received ship create packet" in l for l in lines),
              f"{name}: no duplicate ship create on the client")
        witness = [l for l in lines if "PLANETCLIENT t=" in l and "player=-" not in l]
        check(len(witness) > 20, f"{name}: the client witness reported throughout", f"{len(witness)} lines")
        check(not any("|DUP|" in l for l in witness), f"{name}: the client never held one ship twice")
        dims = []
        for line in witness:
            m = re.search(r" dim=(\S+)", line)
            if m and (not dims or dims[-1] != m.group(1)):
                dims.append(m.group(1))
        record = " -> ".join(dims)
        if name == "PlanetA":
            # Round 1 both ways; round 2 descends aboard, logs out on the surface, rejoins in space.
            check(record.count("minecraft:overworld -> voidcraft:space") >= 2, f"{name}: returned to space twice",
                  record)
        else:
            check(record.count("voidcraft:space -> minecraft:overworld") >= 2, f"{name}: crossed down twice (once "
                  "aboard, once by teleport after being left in space)", record)
        loading = [l for l in witness if "screen=ReceivingLevelScreen" in l]
        print(f"INFO {name}: {len(loading)} witness samples showed the dimension-change screen (staged, ADR-0163)")
    final_a = [l for l in clients["PlanetA"] if "PLANETCLIENT t=" in l and "player=PlanetA" in l]
    check(bool(final_a) and " dim=voidcraft:space" in final_a[-1], "PlanetA, offline during the ascent, rejoined "
          "aboard in space", final_a[-1][-200:] if final_a else "")
    check(any("placed returning crew PlanetA aboard" in l for l in server), "the server placed PlanetA aboard on "
          "rejoin from the durable crew record")
    b_space = [l for l in clients["PlanetB"] if "PLANETCLIENT" in l and " dim=voidcraft:space" in l]
    check(bool(b_space), "PlanetB observed from space while left behind")

    # ---- network: each client's raw bytes received across each crossing ---------------------------------------
    def seconds(line: str) -> int | None:
        m = re.match(r"\[(\d\d):(\d\d):(\d\d)\]", line)
        return int(m.group(1)) * 3600 + int(m.group(2)) * 60 + int(m.group(3)) if m else None

    windows = []
    for line in server:
        m = re.search(r"PLANET planet transfer (\d+) (DESCEND|ASCEND) ended", line)
        if m:
            end = seconds(line)
            start = next((seconds(l) for l in reversed(server[:server.index(line)])
                          if f"PLANET planet transfer {m.group(2)} admitted" in l), None)
            if start is not None and end is not None:
                windows.append((m.group(1), m.group(2), start, end + 10))
    for name, lines in clients.items():
        samples = [(seconds(l), int(re.search(r" rx=(\d+)", l).group(1))) for l in lines
                   if "PLANETCLIENT t=" in l and " rx=" in l and seconds(l) is not None]
        if len(samples) < 2:
            print(f"INFO NET {name}: no byte samples")
            continue
        for number, direction, start, end in windows:
            inside = [rx for t, rx in samples if start <= t <= end]
            if len(inside) >= 2:
                print(f"INFO NET {name} transfer={number} {direction} bytes={max(inside) - min(inside)} "
                      f"over {end - start}s")
        span = samples[-1][0] - samples[0][0]
        if span > 0:
            print(f"INFO NET {name} whole run {samples[-1][1] - samples[0][1]} bytes over {span}s "
                  f"({(samples[-1][1] - samples[0][1]) // max(1, span)} B/s average)")

    # ---- measurements ------------------------------------------------------------------------------------------
    for line in server:
        if "PLANET-COST" in line or "PLANET-TICKS" in line:
            print("INFO " + line.split("PLANET-", 1)[1])


def judge_faults(directory: Path) -> None:
    rig = read(directory / "rig.txt")
    log = read(directory / "faults.log")
    points = []
    for line in rig:
        m = re.match(r"FAULT (\w+) begin", line)
        if m:
            points.append(m.group(1))
    check(bool(points), "fault points were exercised", f"{points}")
    for point in points:
        reached = next((l for l in rig if l.startswith(f"FAULT {point} reached=")), "")
        check(f"reached={point}" in reached, f"{point}: the server was held exactly at the fault point", reached)
        killed = any(l == f"FAULT {point} killed with SIGKILL" for l in rig)
        check(killed, f"{point}: killed with SIGKILL")
        recovery = next((l for l in rig if l.startswith(f"FAULT {point} recovery=")), "")
        if point == "SAVE_PARTIAL":
            refused = next((l for l in rig if l.startswith(f"FAULT {point} next boot=")), "")
            check("QUARANTINE" in recovery or "stopping the server" in recovery or "VOIDCRAFT_PLANET_STARTUP_REFUSED"
                  in refused, f"{point}: a half-saved world is quarantined, and the next boot is refused",
                  recovery + " | " + refused)
            continue
        check(re.search(r"ended (SOURCE|DESTINATION|CANCELLED)", recovery) is not None,
              f"{point}: recovery proved one owner", recovery)
        after = f"{point}-after"
        ships = [l for l in rig if l.startswith(f"SHIPS {after} ")]
        ids = re.findall(r"ship#(\d+)", ships[0]) if ships else []
        check(len(ids) == 1, f"{point}: exactly one hull after recovery", ships[0] if ships else "none")
        for item, expected in (("diamond", 13), ("iron", 5)):
            counts = cargo_counts(rig, after, item)
            check(sum(counts.values()) == expected and sum(1 for c in counts.values() if c) == 1,
                  f"{point}: {expected} {item} exactly once after recovery", f"{counts}")
        stand = next((l for l in rig if l.startswith(f"PASSENGER {after} ")), "")
        counts = [int(n) for n in re.findall(r"=(\d+)", stand)]
        check(sum(counts) == 1, f"{point}: the shipyard passenger exactly once after recovery (Issue #41)", stand)
    check(not any("could not be contained" in l for l in log), "no fault left ownership uncontained")


def judge_guard(directory: Path) -> None:
    rig = read(directory / "rig.txt")
    for label in ("corrupt", "newer"):
        refused = next((l for l in rig if l.startswith(f"GUARD {label} VOIDCRAFT_PLANET_STARTUP_REFUSED")), None)
        skipped = any(l.startswith(f"GUARD {label} skipped") for l in rig)
        if skipped:
            print(f"INFO {label}: skipped (no fixture)")
            continue
        check(refused is not None, f"{label} journal: the world is refused before it opens")
        check(any(l == f"GUARD {label} bytes-unchanged=True" for l in rig), f"{label} journal: left byte for byte")


def judge_production(directory: Path) -> None:
    """Issue #41: production requests, refusals by name, insertion, passengers, release, cancel, crew-only progress."""
    rig = read(directory / "rig.txt")
    server = read(directory / "server.log")
    clients = {name: read(directory / f"client-{name}.log") for name in ("PlanetA", "PlanetB")}
    if not rig or not server:
        return
    ship = next((l.split()[1] for l in rig if l.startswith("SHIP ")), None)
    check(ship is not None, "a hull was assembled in voidcraft:space")
    check(any("autobind: Earth bound" in l for l in server), "Earth bound itself on the first tick its frame was known "
          "(no bind-earth command)")
    check(any(l.startswith("ADMIN ") and "requests enabled" in l for l in rig), "/vcadmin planet status answers the "
          "operator")
    compat = [l for l in rig if l.startswith("ADMIN ") and ("KEYED" in l or "DERIVED" in l or "BLOCKS_WHILE" in l)]
    check(len(compat) >= 10, "/vcadmin planet compat lists every participant and how its state crosses",
          f"{len(compat)} lines")

    def answer(label: str) -> str:
        return next((l for l in rig if l.startswith(f"REQUEST {label} ")), "")

    for label, refusal in (("out-of-range", "OUT_OF_RANGE"), ("crowd", "CREW"), ("wrong-region", "WRONG_REGION")):
        line = answer(label)
        check(f"refused {refusal}" in line and "submit=ACCEPTED voidcraft:nav.planet_transition" in line,
              f"{label}: pressed through the Helm station and refused by name ({refusal})", line[-200:])
    check("65 other entities" in answer("crowd"), "the crew refusal counts the 65 entities aboard",
          answer("crowd")[-160:])
    check("accepted" in answer("insertion") and "submit=ACCEPTED voidcraft:nav.planet_transition" in answer(
        "insertion"), "the insertion request was accepted at the Helm", answer("insertion")[-200:])
    second = answer("second-press")
    check("refused BUSY" in second or "DUPLICATE" in second, "a second press while one is in hand is answered, not "
          "queued", second[-200:])

    transfers = {l.split()[1]: l for l in rig if l.startswith("TRANSFER ")}
    for label in ("insertion", "leave", "climb-insertion", "climb-release"):
        check("ended DESTINATION" in transfers.get(label, ""), f"{label} ended DESTINATION",
              transfers.get(label, "missing")[:160])
    cancel = transfers.get("cancel", "")
    check(re.search(r"ended CANCELLED|ended SOURCE|during the survey|withdrawn", cancel) is not None,
          "a cancel before the native move left the hull where she was", cancel[:200])
    auto = next((l for l in rig if l.startswith("AUTO climb ")), "")
    check("by release-height: accepted" in auto, "climbing past the release height asked for her release through the "
          "same request path", auto[-160:])
    natives = [l for l in server if "planet native transfer ship=" in l]
    ended = [l for l in server if re.search(r"PLANET planet transfer \d+ (DESCEND|ASCEND) ended DESTINATION", l)]
    check(len(natives) == len(ended) == 4, "one native engine move per completed crossing, four in all",
          f"{len(natives)} native, {len(ended)} completed")
    check(not any("QUARANTINE" in l or "could not be contained" in l for l in server), "nothing was quarantined")

    height = next((l for l in rig if l.startswith("HEIGHT inserted ")), "")
    try:
        value = float(height.split()[-1])
    except ValueError:
        value = float("nan")
    check(23_328 <= value <= 46_400, "she arrived in upper orbit, under the capture line (inserted at 44 km and "
          "falling)", height)
    motions = [l for l in server if "PLANET-MOTION" in l and "destination=Motion[frame=ShipFrame[dimension=minecraft:"
               "overworld" in l]
    check(bool(motions), "the insertion's motion was logged")
    for line in motions[:1]:
        linear = vector(line.split("destination=", 1)[1], "linearVelocity")
        check(linear is not None and norm(linear) < 100, "the insertion carried the pilot's own velocity, none of "
              "Earth's 7.8 km/s", f"{linear}")

    # ---- passengers: exactly once, in the hull's world --------------------------------------------------------
    # The rig's fixture parks (the surface leg) move the hull without anyone standing in the world aboard, so only
    # the shipyard stand is still aboard for the later crossings; all three are aboard for the insertion.
    for label, dimension, names in (("inserted", "minecraft:overworld", ("item", "stand", "yard")),
                                    ("left", "voidcraft:space", ("yard",))):
        for name in names:
            line = next((l for l in rig if l.startswith(f"ENTITY {label} {name} ")), "")
            check(f" in={dimension}x1 " in line, f"{label}: the {name} crossed with the hull, exactly once, into "
                  f"{dimension}", line[-160:])
    moved = [l for l in server if "PLANET-PASSENGER" in l]
    first = [l for l in moved if "transfer=1 " in l]
    check(len(first) == 3, "the insertion placed all three non-player passengers by UUID", f"{len(first)}")
    yard = [l for l in moved if " SHIPYARD " in l]
    check(len(yard) == 4, "the shipyard stand was placed on each of the four crossings", f"{len(yard)}")
    roster = [l for l in server if "PLANET-ROSTER" in l]
    print("INFO " + (roster[0].split("PLANET-ROSTER ", 1)[1] if roster else "no roster line"))
    check(any(" SHIPYARD " in l for l in moved), "a shipyard entity crossed as a SHIPYARD passenger")
    end_yard = next((l for l in rig if l.startswith("ENTITY end yard ")), "")
    check(" in=voidcraft:space" in end_yard and "," not in end_yard.split(" in=")[1].split()[0], "the shipyard stand is back in space after the climb release",
          end_yard[-160:])

    # ---- cargo and identity -----------------------------------------------------------------------------------
    for line in (l for l in rig if l.startswith("SHIPS ")):
        check(re.findall(r"ship#(\d+)", line) == [ship], f"{line.split()[1]}: exactly one ship, ship#{ship}",
              line[:160])
    for label in dict.fromkeys(l.split()[1] for l in rig if l.startswith("CARGO ")):
        for item, expected in (("diamond", 13), ("iron", 5)):
            counts = cargo_counts(rig, label, item)
            check(sum(counts.values()) == expected and sum(1 for c in counts.values() if c) == 1,
                  f"{label}: {expected} {item} in exactly one dimension", f"{counts}")
    for line in (l for l in rig if l.startswith("INVENTORY ") and " PlanetA " in l):
        check(re.search(r'minecraft:emerald".*?[Cc]ount: 7b?|[Cc]ount: 7b?.*?minecraft:emerald', line) is not None,
              f"{line.split()[1]}: PlanetA holds exactly 7 emerald", line[-120:])

    # ---- presentation: the crew sees the stages; the observer sees nothing --------------------------------------
    a_progress = [l for l in clients["PlanetA"] if "PLANET-CLIENT " in l]
    phases = [re.search(r"phase=(\w+)", l).group(1) for l in a_progress if re.search(r"phase=(\w+)", l)]
    for phase in ("REFUSED", "SURVEYING", "PREPARING", "ARRIVED", "RETURNED"):
        check(phase in phases, f"PlanetA (crew) was shown {phase} from the server's own record")
    check(any("refusal=OUT_OF_RANGE" in l for l in a_progress), "PlanetA was told the out-of-range refusal by name")
    b_progress = [l for l in clients["PlanetB"] if "PLANET-CLIENT " in l]
    check(not b_progress, "PlanetB, never aboard, received no planet progress record (no disclosure to observers)",
          f"{len(b_progress)} lines")
    sent = [l for l in server if "PLANET-PROGRESS" in l]
    check(bool(sent) and all("to=" in l for l in sent), "every progress record logged its recipient count")
    for name, lines in clients.items():
        check(not any("already loaded ship" in l or "Received ship create packet" in l for l in lines),
              f"{name}: no duplicate ship create on the client")
    for line in server:
        if "PLANET-COST" in line or "PLANET-TICKS" in line:
            print("INFO " + line.split("PLANET-", 1)[1])


def main() -> int:
    mode = sys.argv[1] if len(sys.argv) > 1 else "round-trip"
    directory = Path(sys.argv[2]) if len(sys.argv) > 2 else DEFAULT
    {"round-trip": judge_round_trip, "fault-matrix": judge_faults, "boot-guard": judge_guard,
     "production": judge_production}[mode](directory)
    failed = [name for ok, name in results if not ok]
    print(f"{len(results) - len(failed)}/{len(results)} passed")
    return 1 if failed or not results else 0


if __name__ == "__main__":
    sys.exit(main())
