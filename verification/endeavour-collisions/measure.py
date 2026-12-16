"""Read the dedicated-server range output. Fail incomplete runs, keep misses and refusals visible."""
import json
import math
from pathlib import Path
import re
import sys


def read_case(folder, log, case):
    rows = list(map(json.loads, (folder / case["report"]).read_text().splitlines()))
    start, end = rows[0], rows[-1]
    if (end["type"] != "end" or end["reason"] != "complete" or end["ticks"] != start["ticks"]
            or any(end[k] for k in ("dropped", "contactsDropped", "writerDropped"))):
        raise ValueError(f"Incomplete trace {case}")
    ships = start["bodies"]
    pair = case["label"].startswith("endeavour-pair-")
    if (len(ships) != (2 if pair else 1) or start["command"] != case["request"]
            or start["dimension"] != case["dimension"]):
        raise ValueError(f"Wrong launch {case}")
    tag = "collision started report=" + case["report"]
    before, after = log.split(tag, 1)
    before = before.rsplit("collision reset ships=", 1)[-1]
    after = after.split("collision reset ships=", 1)[0]
    if not all(f"collision shields ship={ship} up=false" in before for ship in ships):
        raise ValueError(f"Unverified shields {case}")
    physics = {}
    for ship in ships:
        steps = [r for r in rows if r["type"] == "physics" and r["ship"] == ship]
        if not steps or any(b["step"] != a["step"] + 1 for a, b in zip(steps, steps[1:])):
            raise ValueError(f"Missing physics steps {case}")
        physics[ship] = {r["step"]: r for r in steps}
    hits = [r for r in rows if r["type"] == "collisionWitness" and r["classification"] == "VALIDATED"
            and [r["ship"]] + ([r["shipB"]] if r.get("shipB") is not None else []) == ships]
    first = hits[0] if hits else None
    speed = int(case["label"].split("-")[-1])
    problems = []
    if not first:
        problems.append("no validated witness")
    elif first["worldNormal"]["z"] > -0.99:
        problems.append("wrong contact normal")
    elif abs(first["closingSpeed"] - speed) > speed * 0.02:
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
                            consumed=int(m[8]), released=released))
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
                    struck=len({s["key"] for s in strikes}), disabled=len({s["key"] for s in strikes if not s["after"]}))
        defense = re.search(rf"defense ship#{ship}: polarize=(\w+).*?(?=components: live=)", after, re.S)
        if defense:
            body["polarization"] = defense[1]
            body["sealed"] = sum(map(int, re.findall(r"field \d+ STABLE cells=(\d+)", defense[0])))
        if body.get("polarization") != "off":
            problems.append(f"ship {ship} polarization off unverified")
        if commits:
            body.update(area=commits[0]["area"], pressurePa=round(commits[0]["pressure"]),
                        stop=commits[-1]["stop"], peakUnits=max(r["units"] for r in commits))
        if strikes:
            body["healthLost"] = sum(s["before"] - s["after"] for s in strikes)
        if first:
            witness = first["bodyA" if ship == first["ship"] else "bodyB"]
            pre = physics[ship][witness["preStep"]]
            post = physics[ship][witness["postStep"]]
            body.update(step=witness["preStep"], preResponse=witness["preResponseStep"],
                        responseStep=witness["postStep"], mass=pre["mass"],
                        vzPre=round(pre["velocity"][2], 4), vzPost=round(post["velocity"][2], 4),
                        spinPost=round(math.hypot(*post["spin"]), 4),
                        translationalJ=round(0.5 * pre["mass"] * math.hypot(*pre["velocity"]) ** 2),
                        translationalAfterJ=round(0.5 * post["mass"] * math.hypot(*post["velocity"]) ** 2))
        for name, pattern in [("live", r"components: live=(\d+)"), ("networks", r"power: networks=(\d+)")]:
            body[name] = [int(re.findall(pattern, section)[i]) for section in (before, after)]
        forces = re.findall(r"4 achieved:F=\([^,]+,[^,]+,([-\d.]+)\)", after)
        body["forwardN"] = float(forces[len(ships) + i]) if len(forces) == 2 * len(ships) else None
        if body["forwardN"] is None:
            problems.append(f"ship {ship} missing forward probe")
        result["bodies"].append(body)
    if sum(b["spent"] for b in result["bodies"]) != sum(l["consumed"] for l in ledgers):
        problems.append("commit trace and episode work disagree")
    return result


def main(path):
    manifest = json.loads(path.read_text())
    log = (path.parent / manifest["serverLog"]).read_text()
    results = [read_case(path.parent, log, case) for case in manifest["cases"]
               if case["label"].startswith("endeavour-")]
    if not results:
        raise ValueError("No Endeavour cases")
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
