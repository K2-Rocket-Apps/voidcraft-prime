#!/usr/bin/env python3
"""Judges scripts/bug-recorder-smoke.sh (Issue #607, ADR-0159) with PASS/FAIL per assertion.

Reads the reports the real client wrote (copied to <out>/reports), the client log and the server log. Writes
<out>/checks.txt and exits non-zero when any assertion failed.
"""
import json
import hashlib
import pathlib
import re
import sys
import zipfile

REQUIRED = ["recording.json", "steps.md", "summary.md", "environment.json", "perf.json", "client-log.txt",
            "server-log.txt", "regression-candidate.md"]


def load(folder):
    return json.loads((folder / "recording.json").read_text(encoding="utf-8"))


def kinds(recording, kind):
    return [event for event in recording["events"] if event["kind"] == kind]


def collision_zip_evidence(path):
    """Return the joined ZIP evidence, or None when an expected event is missing."""
    try:
        with zipfile.ZipFile(path) as archive:
            recording = json.loads(archive.read("recording.json"))
            steps = archive.read("steps.md").decode("utf-8")
        events = recording["events"]
        for index, opened in enumerate(events):
            if opened.get("kind") != "server.collision_open":
                continue
            fields = opened.get("fields", {})
            identity = fields.get("episode")
            if not identity or not fields.get("ship_a") or not fields.get("ship_b"):
                continue
            helm = any(event.get("kind") == "server.button"
                       and event.get("fields", {}).get("console") == "voidcraft:helm"
                       and event.get("fields", {}).get("ship")
                       and event.get("server_tick", -1) <= opened.get("server_tick", -1)
                       for event in events[:index])
            for closed in events[index + 1:]:
                if (closed.get("kind") == "server.collision_close"
                        and closed.get("fields", {}).get("episode") == identity
                        and closed.get("fields", {}).get("ship_a") == fields["ship_a"]
                        and closed.get("fields", {}).get("ship_b") == fields["ship_b"]
                        and closed.get("server_tick", -1) >= opened.get("server_tick", 0)
                        and helm and "Helm" in steps and identity in steps
                        and "server collision open" in steps and "server collision close" in steps):
                    return {"episode": identity, "ship_a": fields["ship_a"], "ship_b": fields["ship_b"],
                            "open_tick": opened["server_tick"], "close_tick": closed["server_tick"],
                            "zip_sha256": hashlib.sha256(path.read_bytes()).hexdigest()}
    except (OSError, KeyError, ValueError, zipfile.BadZipFile):
        return None
    return None


def collision_zip_valid(path):
    return collision_zip_evidence(path) is not None


def main():
    out = pathlib.Path(sys.argv[1])
    external = "--external" in sys.argv
    collision_only = "--collision-only" in sys.argv
    reports = out / "reports"
    client_log = (out / "client.log").read_text(errors="replace") if (out / "client.log").exists() else ""
    server_log = (out / "server.log").read_text(errors="replace") if (out / "server.log").exists() else ""
    checks = []

    def check(ok, label, detail=""):
        checks.append(("PASS" if ok else "FAIL") + " " + label + (": " + detail if detail else ""))

    folders = sorted([f for f in reports.iterdir() if f.is_dir()]) if reports.is_dir() else []
    recordings = {f: load(f) for f in folders if (f / "recording.json").exists()}
    originals = [f for f in recordings if not recordings[f].get("replay_of")]
    replays = [f for f in recordings if recordings[f].get("replay_of")]
    if external:
        check(bool(replays), "an external replay wrote its report", str([r.name for r in replays]))
        for folder in replays:
            text = (folder / "replay-comparison.md").read_text() if (folder / "replay-comparison.md").exists() else ""
            check(bool(text), "replay-comparison.md written", folder.name)
            print(text)
        finish(out, checks)
        return

    normal = [f for f in originals if recordings[f]["scope"] == "NORMAL" and kinds(recordings[f], "button")]
    check(bool(normal), "a Normal recording with console presses was exported", str([f.name for f in originals]))
    if normal:
        folder = normal[0]
        recording = recordings[folder]
        missing = [name for name in REQUIRED if not (folder / name).exists()]
        check(not missing, "the report folder holds every file", "missing " + str(missing) if missing else folder.name)
        zips = list(folder.glob("bug-report-*.zip"))
        check(len(zips) == 1, "one bug-report ZIP")
        if zips:
            names = set(zipfile.ZipFile(zips[0]).namelist())
            check(set(REQUIRED) <= names, "the ZIP holds every file", str(sorted(names)))
        buttons = kinds(recording, "button")
        presses = kinds(recording, "server.button")
        submits = kinds(recording, "server.submit")
        drains = kinds(recording, "server.drain")
        if not collision_only:
            check(len(buttons) >= 7, "seven or more console presses recorded on the client", str(len(buttons)))
        complete = 0
        for button in buttons:
            action = button["action"]
            pressed = [p for p in presses if p["action"] == action]
            own = [s for s in submits if s["action"] == action]
            drained = [s for s in own if any(d["fields"]["session"] == s["fields"]["session"]
                                             and d["fields"]["sequence"] == s["fields"]["sequence"] for d in drains)]
            complete += 1 if pressed and own and len(drained) == len(own) else 0
        check(complete == len(buttons), "every press is joined to the console it reached, its submit and its drain",
              "%d of %d" % (complete, len(buttons)))
        ships = {p["fields"]["ship"] for p in presses}
        consoles = {p["fields"]["console"] for p in presses}
        if not collision_only:
            check(len(ships) >= 2, "presses reached two ships", str(sorted(ships)))
        check({"voidcraft:tactical", "voidcraft:helm"} <= consoles, "Tactical and Helm consoles", str(sorted(consoles)))
        check(bool(kinds(recording, "server.fire_result")), "a fire result was recorded",
              str(len(kinds(recording, "server.fire_result"))))
        check(bool(kinds(recording, "use.block")) and bool(kinds(recording, "screen.open")),
              "block use and screen opening recorded")
        check(bool(kinds(recording, "server.snapshot")), "the server snapshot of the starting conditions")
        check(bool(kinds(recording, "server.tick")) and bool(kinds(recording, "perf.client")),
              "per-second tick and frame samples")
        steps = (folder / "steps.md").read_text()
        check(re.search(r"^\d+\. In \w+Screen \(voidcraft:tactical console", steps, re.M) is not None
              and "press button 32" in steps and "- server: " in steps and "drained" in steps,
              "steps.md is numbered and names the server's answer")
        summary = (folder / "summary.md").read_text()
        check("the beam fires and the console says HIT" in summary and "nothing obvious happened" in summary,
              "summary.md puts expected beside observed")
        check("Steps copied to the clipboard" in client_log, "Copy Reproduction Steps reached the clipboard")
        if collision_only:
            evidence = collision_zip_evidence(zips[0]) if zips else None
            check(evidence is not None,
                  "the ZIP co-records a real collision and Helm presses (causation is not asserted)",
                  json.dumps(evidence, sort_keys=True) if evidence else "missing joined ZIP evidence")
    if collision_only:
        check("Server trace refused" in client_log, "a deopped player is refused the server trace")
        finish(out, checks)
        return
    chat = [str(path) for path in reports.rglob("*") if path.is_file() and path.suffix != ".zip"
            and "[CHAT]" in path.read_text(errors="replace")]
    check(not chat, "no chat line in any report", str(chat))
    lumen = [str(path) for path in reports.rglob("recording.json")
             if '"voidcraft:lumen_request"' in path.read_text() and '"data"' in path.read_text()]
    check(not lumen, "no Lumen request contents recorded", str(lumen))

    check(bool(replays), "the replay wrote its own report", str([f.name for f in replays]))
    for folder in replays:
        comparison = folder / "replay-comparison.md"
        text = comparison.read_text() if comparison.exists() else ""
        match = re.search(r"matched on (\d+) of (\d+) actions", text)
        check(match is not None, "replay-comparison.md states what matched", match.group(0) if match else "")
        check("**Determinism: not claimed.**" in text, "the comparison does not claim determinism")
        original = next((recordings[f] for f in originals if recordings[f]["id"] == recordings[folder]["replay_of"]),
                        None)
        if original:
            check(len(kinds(recordings[folder], "button")) == len(kinds(original, "button")),
                  "the replay pressed every button the original pressed",
                  "%d of %d" % (len(kinds(recordings[folder], "button")), len(kinds(original, "button"))))
            check(bool(kinds(recordings[folder], "server.submit")), "the server decided the replay's presses again")
        print(text)

    detailed = [f for f in originals if recordings[f]["scope"] == "DETAILED"]
    check(bool(detailed) and bool(kinds(recordings[detailed[0]], "menu.data")),
          "the Detailed scope recorded console data changes",
          str(len(kinds(recordings[detailed[0]], "menu.data"))) if detailed else "no detailed recording")
    refused = "Server trace refused" in client_log
    check(refused, "a deopped player is refused the server trace by name")

    frames = dict(re.findall(r"FRAMES (\w+) (n=\d+ p50=[\d.]+ p95=[\d.]+ p99=[\d.]+ max=[\d.]+)", client_log))
    ticks = {}
    for label in ("off", "normal", "detailed"):
        marker = "[Server] TICK " + label
        if marker in server_log:
            tail = server_log[server_log.rindex(marker):]
            line = re.search(r"server whole tick: [^\n]*", tail)
            if line:
                ticks[label] = line.group(0)
    overhead = []
    for label in ("off", "normal", "detailed"):
        overhead.append("%-8s frames %s | %s" % (label, frames.get(label, "not measured"),
                                                 ticks.get(label, "tick not measured")))
    p95 = {label: float(re.search(r"p95=([\d.]+)", value).group(1)) for label, value in frames.items()}
    if "off" in p95:
        for label in ("normal", "detailed"):
            if label in p95:
                budget = p95["off"] + max(2.0, 0.25 * p95["off"])
                check(p95[label] <= budget, "frame p95 while recording %s stays within off + max(2 ms, 25%%)" % label,
                      "%.2f vs %.2f" % (p95[label], p95["off"]))
    (out / "overhead.txt").write_text("\n".join(overhead) + "\n")
    print("\n".join(overhead))
    finish(out, checks)


def finish(out, checks):
    (out / "checks.txt").write_text("\n".join(checks) + "\n")
    print("\n".join(checks))
    failed = [c for c in checks if c.startswith("FAIL")]
    print("%d checks, %d failed" % (len(checks), len(failed)))
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
