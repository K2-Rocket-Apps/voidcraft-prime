"""Read the dedicated-server range output. Fail incomplete runs, keep misses and refusals visible."""
import json
import math
from pathlib import Path
import re
import runpy
import sys


def read_case(folder, log, case):
    rows = list(map(json.loads, (folder / case["report"]).read_text().splitlines()))
    start, end = rows[0], rows[-1]
    if (end["type"] != "end" or end["reason"] != "complete" or end["ticks"] != start["ticks"]
            or any(end[k] for k in ("dropped", "contactsDropped", "writerDropped"))):
        raise ValueError(f"Incomplete trace {case}")
    ships = start["bodies"]
    mode = case["label"].split("-")[1]
    pair = mode not in ("cliff", "wall", "mountain")
    if (len(ships) != (2 if pair else 1) or start["command"] != case["request"]
            or start["dimension"] != case["dimension"]):
        raise ValueError(f"Wrong launch {case}")
    tag = "collision started report=" + case["report"]
    before, after = log.split(tag, 1)
    before = before.rsplit("collision reset ships=", 1)[-1]
    after = after.split("collision reset ships=", 1)[0]
    up = "true" if mode == "shield" else "false"
    if not all(f"collision shields ship={ship} up={up}" in before for ship in ships):
        raise ValueError(f"Unverified shields {case}")
    physics = {}
    for ship in ships:
        steps = [r for r in rows if r["type"] == "physics" and r["ship"] == ship]
        if not steps or any(b["step"] != a["step"] + 1 for a, b in zip(steps, steps[1:])):
            raise ValueError(f"Missing physics steps {case}")
        physics[ship] = {r["step"]: r for r in steps}
    hits = [r for r in rows if r["type"] == "collisionWitness" and r["classification"] == "VALIDATED"
            and [r["ship"]] + ([r["shipB"]] if r.get("shipB") is not None else []) == ships]
    # Irregular slopes can produce several simultaneous witnesses. Match the inspector's
    # selected callback and cell rather than treating the first (often vertical) patch as primary.
    selected = re.search(r"witness #645: step=(\d+) .*?selected-cell-A=cell\((-?\d+), (-?\d+), (-?\d+)\)", after)
    first = hits[0] if hits else None
    if selected:
        for hit in hits:
            if hit["globalStep"] == int(selected[1]) and [hit["bodyA"]["cell"][k] for k in "xyz"] == list(
                    map(int, selected.group(2, 3, 4))):
                first = hit
                break
    speed = int(case["label"].split("-")[-1])
    problems = []
    if not first:
        problems.append("no validated witness")
    elif mode not in ("mountain", "rotate", "glance") and first["worldNormal"]["z"] > -0.99:
        problems.append("wrong contact normal")
    elif mode not in ("mountain", "rotate", "glance") and abs(first["closingSpeed"] - speed) > speed * 0.02:
        problems.append("closing speed differs from command by over 2%")
    if len(ships) == 2 and any(r["type"] == "collisionWitness" and r["classification"] == "VALIDATED"
                               and r.get("shipB") is None for r in rows):
        problems.append("terrain contact during pair run")
    if any(r["type"] == "witnessStats" and r["ringDropped"] for r in rows):
        problems.append("witness ring overflow")
    result = {"case": case["label"], "report": case["report"], "ticks": end["ticks"],
              "closing": round(first["closingSpeed"], 4) if first else None}
    if first:
        result["normal"] = [round(first["worldNormal"][k], 5) for k in "xyz"]
    result["problems"] = problems
    if mode == "pair" and speed >= 30 and first:
        # Use the same witness as the energy and geometry report, even if another strike follows.
        timing = Path(__file__).resolve().parents[1] / "helm-impacts" / "contact_timing.py"
        try:
            result["timing"] = runpy.run_path(str(timing))["measure"](rows, primary=first)
        except (KeyError, ValueError) as error:
            result["timingError"] = str(error)
    if mode == "shield":
        pattern = r"kinetic shields #672: held=(\d+) overloaded=(\d+)"
        initial = re.findall(pattern, log.split(tag, 1)[0])
        final = re.search(pattern, after)
        if final:
            previous = initial[-1] if initial else (0, 0)
            result["kinetic"] = {name: int(value) - int(start) for name, value, start
                                 in zip(("held", "overloaded"), final.groups(), previous)}
    auth = re.search(r"authorization #664: (.+)", after)
    if auth:
        result["authorization"] = auth[1]
        if auth[1].startswith("RECOVERY"):
            problems.append("launch recovery suppressed the impact")
    timings = [r for r in rows if r["type"] == "timing"]
    for key in ("wholeNs", "collisionNs"):
        if timings:
            samples = sorted(r[key] / 1e6 for r in timings)
            result[key[:-2] + "Ms"] = {f"p{q}": round(samples[math.ceil(q * len(samples) / 100) - 1], 3)
                                       for q in (50, 95, 99, 100)}
            result[key[:-2] + "Ms"].update(samples=len(samples), over50=sum(x > 50 for x in samples))
    timed = re.search(r"collision tick: window=(\d+) mean=([\d.]+) p95=([\d.]+) max=([\d.]+)", after)
    if timed:
        result["windowTicks"] = int(timed[1])
        result["p95ms"] = float(timed[3])
        result["maxMs"] = float(timed[4])
    kinematics = re.search(r"kinematics #646: .* closing=([\d.]+) sliding=([\d.]+) effective-mass=([\d.]+)", after)
    if kinematics:
        result["sliding"] = float(kinematics[2])
        result["effectiveKg"] = float(kinematics[3])
        if first and abs(first["closingSpeed"] - float(kinematics[1])) > 0.001:
            problems.append("first witness and selected solve differ")
    solve = re.search(r"physics J #646: available=([\d.]+).*?authorized=(\d+) basis=(\w+)", after)
    if solve:
        result["idealJ"] = float(solve[1])
        result["authorizedJ"] = int(solve[2])
        result["basis"] = solve[3]
    response = re.search(r"response J: relative-pre=([\d.]+) relative-post=([\d.]+) external=([-\d.]+) "
                         r"loss=(\d+) slide=(\d+) normal=(\d+)", after)
    if response:
        result["responseJ"] = dict(zip(("pre", "post", "external", "loss", "slide", "normal"),
                                      [float(x) for x in response.groups()]))
    ledgers = []
    for m in re.finditer(r"(?:open|ended) (ce-\d+-\d+) \w+ ship#(\d+)@\d+ vs (\S+) state=(\w+).*?"
                         r"J generated=(\d+) pending=(\d+) reserved=(\d+) consumed=(\d+) released\{([^}]*)\}", after):
        if int(m[2]) not in ships:
            continue
        released = sum(map(int, re.findall(r"=(\d+)", m[9])))
        if int(m[5]) != sum(map(int, m.group(6, 7, 8))) + released:
            raise ValueError(f"Unbalanced ledger {case}")
        ledgers.append(dict(separated="separated=true" in m[0], id=m[1], opponent=m[3], state=m[4],
                            generated=int(m[5]), pending=int(m[6]), reserved=int(m[7]),
                            consumed=int(m[8]), released=released,
                            reasons={k: int(v) for k, v in re.findall(r"(\w+)=(\d+)", m[9])}))
    # Opening and post-expiry inspections refer to the same ledger. Keep both snapshots for audit.
    distinct = {entry["id"]: entry for entry in ledgers}
    if len(distinct) < len(ledgers):
        result["snapshots"] = ledgers
        ledgers = list(distinct.values())
    if len(ledgers) > 1:
        # A later OBSERVED touch can never own the primary solve or any of the material work.
        inactive = [e for e in ledgers if e["generated"] == 0]
        if len(inactive) < len(ledgers):
            result["otherTouches"] = inactive
            ledgers = [e for e in ledgers if e not in inactive]
    if len(ledgers) != 1:
        problems.append("expected a single episode, check secondary contacts")
    elif not ledgers[0]["separated"] or ledgers[0]["reserved"]:
        problems.append("contact still active or unsettled at inspection")
    if not solve or not kinematics:
        problems.append("missing contact solve")
    result["episodes"] = ledgers
    # The bounded diagnostic history can be printed more than once. Deduplicate identical strikes.
    shocks = set(re.findall(r"tick=(\d+) episode=(ce-\d+-\d+) shock (.+?) joules=(\d+)", after))
    episode_ids = {entry["id"] for entry in ledgers}
    result["shockJ"] = sum(int(joules) for _, key, _, joules in shocks if key in episode_ids)
    result["bodies"] = []
    for i, ship in enumerate(ships):
        blocks = [r for r in rows if r["type"] == "blocks" and r["ship"] == ship]
        if len(blocks) != end["ticks"]:
            raise ValueError(f"Missing census {case}")
        commits = [r for r in rows if r["type"] == "crush" and r["ship"] == ship]
        strikes = [strike for r in commits for strike in r["components"]]
        body = dict(ship=ship, initial=blocks[0]["count"], netLost=blocks[0]["count"] - blocks[-1]["count"],
                    cells=sum(r["cells"] for r in commits), opened=sum(r["opened"] for r in commits),
                    bowDepth=max((r["bowDepth"] for r in commits), default=0),
                    spent=sum(r["spent"] for r in commits), commits=len(commits),
                    struck=len({s["key"] for s in strikes}), disabled=len({s["key"] for s in strikes if s["before"] and not s["after"]}))
        defense = re.search(rf"defense ship#{ship}: polarize=(\w+).*?(?=components: live=)", after, re.S)
        if defense:
            body["polarization"] = defense[1]
            body["sealed"] = sum(map(int, re.findall(r"field \d+ STABLE cells=(\d+)", defense[0])))
        if (body.get("polarization") != "off") != (mode == "polarized") or not body.get("polarization"):
            problems.append(f"ship {ship} polarization state unverified")
        if commits:
            body.update(area=commits[0]["area"], pressurePa=round(commits[0]["pressure"]),
                        stop=commits[-1]["stop"], peakUnits=max(r["units"] for r in commits))
            body["firstTick"] = commits[0].get("tick")
            body["lastTick"] = commits[-1].get("tick")
            cells = [cell for r in commits for cell in r.get("destroyed", [])]
            if "changes" in commits[0]:
                if any(sum(x["work"] for x in r["changes"]) + r["shockJ"] != r["spent"] for r in commits):
                    problems.append(f"ship {ship} material work and shock do not reconcile")
                body["shockJ"] = sum(r["shockJ"] for r in commits)
                body["removed"] = body["opened"]
                body["scrapeJ"] = sum(r["spent"] for r in commits if r["scrape"])
                body["failureTicks"] = len({r["tick"] for r in commits if r["opened"]})
                if len({(r["episode"], r["slice"]) for r in commits}) != len(commits):
                    problems.append(f"ship {ship} repeated commit")
                if any(len(r["destroyed"]) != r["opened"] for r in commits):
                    problems.append(f"ship {ship} removal count disagrees with coordinates")
                remaining = {tuple(x["cell"][k] for k in "xyz"): x["after"]
                             for r in commits for x in r["changes"]}
                body["damagedSurvivors"] = sorted(v for v in remaining.values() if v)
            if cells:
                body["extent"] = [max(c[k] for c in cells) - min(c[k] for c in cells) + 1 for k in "xyz"]
        if strikes:
            body["healthLost"] = sum(s["before"] - s["after"] for s in strikes)
        if first:
            witness = first["bodyA" if ship == first["ship"] else "bodyB"]
            pre = physics[ship][witness["preStep"]]
            post = physics[ship][witness["postStep"]]
            body.update(step=witness["preStep"], preResponse=witness["preResponseStep"],
                        responseStep=witness["postStep"], mass=pre["mass"],
                        velocityPre=pre["velocity"], velocityResponse=physics[ship][witness["preResponseStep"]]["velocity"],
                        velocityPost=post["velocity"], spinBefore=pre["spin"], spinAfter=post["spin"],
                        vzPre=round(pre["velocity"][2], 4), vzPost=round(post["velocity"][2], 4),
                        spinPost=round(math.hypot(*post["spin"]), 4),
                        translationalJ=round(0.5 * pre["mass"] * math.hypot(*pre["velocity"]) ** 2),
                        translationalAfterJ=round(0.5 * post["mass"] * math.hypot(*post["velocity"]) ** 2))
        for name, pattern in [("live", r"components: live=(\d+)"), ("networks", r"power: networks=(\d+)")]:
            matches = [re.findall(pattern, section) for section in (before, after)]
            if any(len(values) != len(ships) for values in matches):
                problems.append(f"ship {ship} incomplete {name} probes")
            body[name] = [int(values[i]) if len(values) == len(ships) else None for values in matches]
        forces = re.findall(r"4 achieved:F=\([^,]+,[^,]+,([-\d.]+)\)", after)
        body["forwardN"] = float(forces[len(ships) + i]) if len(forces) == 2 * len(ships) else None
        if body["forwardN"] is None:
            problems.append(f"ship {ship} missing forward probe")
        result["bodies"].append(body)
    if any("shockJ" in body for body in result["bodies"]):
        result["shockJ"] = sum(b.get("shockJ", 0) for b in result["bodies"])
    if sum(b["spent"] for b in result["bodies"]) != sum(l["consumed"] for l in ledgers):
        problems.append("commit trace and episode work disagree")
    return result


def acceptance(row):
    """Full-size range regression guards. These are observations, never runtime damage thresholds."""
    mode, speed = row["case"].split("-")[1:]
    bodies = row["bodies"]
    if not row.get("wholeMs"):
        yield "missing server timing"
    if mode == "pair" and int(speed) >= 30:
        if "timing" not in row:
            yield "missing axial approach timing"
        elif row["timing"]["paidDuringApproach"] <= .5:
            yield "most work followed the approach"
    if int(speed) == 2 and mode != "cliff" and any(b["spent"] for b in bodies):
        yield "settling contact damaged a hull"
    if mode == "polarized" and any(b["spent"] for b in bodies):
        yield "polarized contact requires a defense receipt"
    if mode in ("rotate", "glance", "shield", "polarized"):
        if any(e["reserved"] or e["pending"] or "expired" in e["reasons"] for e in row["episodes"]):
            yield "unresolved impact energy"
    if mode == "shield":
        kinetic = row.get("kinetic", {})
        if not kinetic or sum(kinetic.values()) <= 0:
            yield "no kinetic shield outcome"
        if any(b["spent"] for b in bodies) and not kinetic.get("overloaded"):
            yield "hull work without an observed shield overload"
    if int(speed) >= 30 and mode in ("pair", "parked", "offset", "wall", "cliff", "mountain", "strake"):
        if any(b.get("removed", 0) <= 2 or b["commits"] < 2 or b["bowDepth"] < 2 for b in bodies):
            yield "impact failed to progress beyond the exterior fittings"
        if any(b.get("failureTicks", 0) < 2 for b in bodies):
            yield "no progressive removals on distinct ticks"
        if any(b["disabled"] == 0 for b in bodies):
            yield "no subsystem failures"
        if any(e["reserved"] or e["pending"] or "expired" in e["reasons"] for e in row["episodes"]):
            yield "unresolved impact energy"
        if int(speed) >= 100 and mode in ("wall", "mountain") and any(b.get("forwardN") != 0 for b in bodies):
            yield "catastrophic direct terrain impact retained propulsion"
        if any(e["reasons"].get("backpressure") for e in row["episodes"]):
            yield "checkpoint or episode capacity exceeded"
        if sum(b["spent"] for b in bodies) > row.get("responseJ", {}).get("loss", 0):
            yield "damage exceeds measured loss"


def main(path):
    manifest = json.loads(path.read_text())
    log = (path.parent / manifest["serverLog"]).read_text()
    results = [read_case(path.parent, log, case) for case in manifest["cases"]
               if case["label"].startswith("endeavour-")]
    if not results:
        raise ValueError("No Endeavour cases")
    if "--acceptance" in sys.argv:
        for row in results:
            row["problems"].extend(acceptance(row))
    print(json.dumps(results, indent=2))
    if "--check" in sys.argv:
        failed = False
        for row in results:
            for issue in row["problems"]:
                # Gravity and drag change the approach. Retain the actual speed, flag the deviation.
                warning = row["case"].startswith("endeavour-cliff-") and issue.startswith("closing speed differs")
                print("WARN" if warning else "FAIL", row["case"], row["closing"], issue, file=sys.stderr)
                failed |= not warning
        return int(failed)


if __name__ == "__main__":
    sys.exit(main(Path(sys.argv[1])))
