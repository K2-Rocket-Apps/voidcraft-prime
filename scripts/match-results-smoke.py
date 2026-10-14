#!/usr/bin/env python3
"""Issue #319/#490: two real clients plus real-font preview and maximum-roster HUD screenshots.

Run only after the normal Gradle build, with no other Gradle process using its outputs. This script
never invokes Gradle and temporarily installs its witness in GENERATED development outputs only.
The pinned runClient classpath must exist (a prior Loom runClient invocation prepares it).
"""
import argparse
import json
import os
from pathlib import Path
import re
import shutil
import socket
import subprocess
import sys
import tempfile
import time


ROOT = Path(__file__).resolve().parents[1]
WITNESS = "dev.voidcraft.adapter.fabric.client.match.MatchResultsWitness"


def quote_java(value):
    return '"' + str(value).replace("\\", "\\\\").replace('"', '\\"') + '"'


def text(path):
    return path.read_text(encoding="utf-8", errors="replace") if path.exists() else ""


def wait(log, marker, process, timeout=180):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if marker in text(log):
            return
        if process.poll() is not None:
            raise RuntimeError(f"{log.name} exited {process.returncode} before {marker}:\n{text(log)[-5000:]}")
        time.sleep(0.2)
    raise RuntimeError(f"{log.name} timed out before {marker}:\n{text(log)[-5000:]}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=ROOT / "build/reports/match-results-live")
    parser.add_argument("--preview-only", action="store_true")
    parser.add_argument("--visible", action="store_true")
    parser.add_argument("--java", default=shutil.which("java"))
    args = parser.parse_args()
    out = args.out.resolve()
    out.mkdir(parents=True, exist_ok=True)
    report = []
    processes = []
    streams = []
    metadata = ROOT / "build/resources/main/fabric.mod.json"
    original_metadata = metadata.read_bytes()
    class_root = ROOT / "build/classes/java/client"
    witness_dir = class_root / "dev/voidcraft/adapter/fabric/client/match"
    original_classes = {file: file.read_bytes() for file in witness_dir.glob("MatchResultsWitness*.class")}
    temporary = tempfile.TemporaryDirectory(prefix="voidcraft-results-319-")
    temp = Path(temporary.name)

    def check(name, success, detail=""):
        line = ("PASS " if success else "FAIL ") + name + (": " + detail if detail else "")
        print(line, flush=True)
        report.append(line)
        if not success:
            raise RuntimeError(line)

    try:
        version = subprocess.run([args.java, "-version"], capture_output=True, text=True).stderr
        check("Java 17 runtime", 'version "17.' in version, version.splitlines()[0])
        arg_file = ROOT / "build/loom-cache/argFiles/runClient"
        lines = arg_file.read_text().splitlines()
        classpath = lines[lines.index("-classpath") + 1].strip('"')
        entries = classpath.split(os.pathsep)
        check("pinned Loom launch classpath exists", all(Path(entry).exists() for entry in entries))
        source = temp / "MatchResultsWitness.java"
        source.write_bytes((ROOT / "verification/issue-319-match-results/MatchResultsWitness.java.txt").read_bytes())
        compile_args = temp / "compile.args"
        compile_args.write_text("\n".join(quote_java(value) for value in
                               ["-proc:none", "-cp", classpath, "-d", class_root, source]), encoding="utf-8")
        javac = str(Path(args.java).with_name("javac.exe" if os.name == "nt" else "javac"))
        compiled = subprocess.run([javac, "@" + str(compile_args)], cwd=ROOT, capture_output=True, text=True)
        (out / "witness-compile.log").write_text(compiled.stdout + compiled.stderr)
        check("temporary witness compiles against real client", compiled.returncode == 0,
              compiled.stderr[-3000:] if compiled.returncode else "")
        mod = json.loads(original_metadata)
        mod["entrypoints"]["client"].append(WITNESS)
        metadata.write_text(json.dumps(mod, indent=2) + "\n", encoding="utf-8")

        def launch(name, side, game_args=()):
            directory = out / name
            directory.mkdir(exist_ok=True)
            (directory / "results-witness-control.txt").unlink(missing_ok=True)
            (directory / "options.txt").write_text("guiScale:2\nonboardAccessibility:false\n"
                                                "renderDistance:2\nsimulationDistance:5\nmaxFps:30\n")
            cp = entries
            if side == "server":
                cp = [entry for entry in entries if not any(part in entry.lower().replace("\\", "/")
                      for part in ("/classes/java/client", "/resources/client", "minecraft-clientonly",
                                   "-client-", "-client/"))]
            tokens = ["-Xmx4G", "-Dfabric.dli.config=" + str(ROOT / ".gradle/loom-cache/launch.cfg"),
                      "-Dfabric.dli.env=" + side,
                      "-Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.Knot"
                      + ("Client" if side == "client" else "Server"),
                      "-Dterminal.jline=false", "-Dterminal.ansi=false",
                      "-Dvoidcraft.resultsWitnessHidden=" + str(not args.visible).lower(),
                      "-cp", os.pathsep.join(cp), "net.fabricmc.devlaunchinjector.Main", *game_args]
            if side == "client":
                tokens += ["--gameDir", str(directory)]
            command = directory / "launch.args"
            command.write_text("\n".join(quote_java(token) for token in tokens), encoding="utf-8")
            log = out / (name + ".log")
            stream = log.open("w", encoding="utf-8")
            streams.append(stream)
            environment = dict(os.environ)
            environment.pop("JAVA_TOOL_OPTIONS", None)
            environment.pop("JDK_JAVA_OPTIONS", None)
            process = subprocess.Popen([args.java, "@" + str(command)], cwd=directory, env=environment,
                                       stdin=subprocess.PIPE, stdout=stream, stderr=subprocess.STDOUT,
                                       text=True, creationflags=0x08000000 if os.name == "nt" else 0)
            processes.append(process)
            return process, log, directory

        if not args.preview_only:
            server_dir = out / "server"
            server_dir.mkdir(exist_ok=True)
            with socket.socket() as probe:
                probe.bind(("127.0.0.1", 0))
                port = probe.getsockname()[1]
            (server_dir / "eula.txt").write_text("eula=true\n")
            (server_dir / "server.properties").write_text(
                "level-name=match-results-world\nlevel-type=minecraft:flat\ngenerate-structures=false\n"
                "spawn-npcs=false\nspawn-animals=false\nspawn-monsters=false\nview-distance=2\n"
                "simulation-distance=2\nmax-players=4\nonline-mode=false\nsync-chunk-writes=false\n"
                f"enable-status=true\nserver-ip=127.0.0.1\nserver-port={port}\n")
            server, server_log, _ = launch("server", "server", ["nogui"])
            wait(server_log, "For help, type", server, 240)
            server.stdin.write("voidcraftdev scenario list\nvcmatch status\n")
            server.stdin.flush()
            wait(server_log, "Match: IDLE", server)
            check("production server has no developer suite",
                  "Unknown or incomplete command" in text(server_log)
                  or "Incorrect argument for command" in text(server_log))
            clients = [launch(name, "client", ["--username", player, "--width", "640", "--height", "480",
                       "--quickPlayMultiplayer", f"127.0.0.1:{port}"])
                       for name, player in (("client-a", "ResultsA"), ("client-b", "ResultsB"))]
            for client, log, directory in clients:
                wait(log, "RESULTS-WITNESS JOINED", client, 240)
            server.stdin.write("vcmatch start 1 10\n")
            server.stdin.flush()
            wait(server_log, "LIVE -> ENDED", server, 420)
            received = []
            for client, log, directory in clients:
                wait(log, "RESULTS-WITNESS RECEIVED", client, 120)
                wait(log, "RESULTS-WITNESS SHOT received-results", client)
                matches = re.findall(r"RESULTS-WITNESS RECEIVED match=([^ ]+) outcome=([^ ]+)"
                                     r" ships=(\d+) actors=(\d+) sha256=([0-9a-f]+)", text(log))
                check(directory.name + " receives exactly one DRAW", len(matches) == 1 and matches[0][1] == "DRAW")
                received.append(matches[0])
            check("both clients decoded identical match UUID and payload", received[0] == received[1],
                  " ".join(received[0]))
            records = list((server_dir / "match-results-world/voidcraft/matches").glob("*.json"))
            check("server archive matches public match UUID", any(file.stem == received[0][0] for file in records))
            archived = json.loads(next(file for file in records if file.stem == received[0][0]).read_text())
            check("both real clients are archived participants", len(archived["participants"]) == 2)
            for client, log, directory in clients:
                check(directory.name + " real result font/framebuffer audit",
                      re.search(r"CAPTURE received-results .*failures=0", text(log)) is not None
                      and (directory / "screenshots/received-results.png").stat().st_size > 0)
            preview, preview_log, preview_dir = clients[0]
        else:
            preview, preview_log, preview_dir = launch("preview", "client", ["--width", "640", "--height", "480"])
            wait(preview_log, "RESULTS-WITNESS INSTALLED", preview, 240)
            # Wait for the first usable rendered title screen after resource loading.
            wait(preview_log, "OpenAL initialized", preview, 240)
            time.sleep(8)

        sequence = 0

        def control(command):
            nonlocal sequence
            sequence += 1
            (preview_dir / "results-witness-control.txt").write_text(f"{sequence} {command}\n")
            wait(preview_log, f"RESULTS-WITNESS CONTROL {sequence} ", preview)

        for window_width, window_height, gui_name in ((640, 480, "320x240"), (1280, 720, "640x360")):
            control(f"size {window_width} {window_height}")
            for scenario in ("victory", "draw", "defeat"):
                tag = f"{scenario}-{gui_name}"
                control("scenario " + scenario)
                control("shot " + tag)
                wait(preview_log, "RESULTS-WITNESS SHOT " + tag, preview)
                capture = re.search(re.escape("CAPTURE " + tag)
                                    + r" .* gui=(\d+)x(\d+) .* failures=(\d+)", text(preview_log))
                screenshot = preview_dir / "screenshots" / (tag + ".png")
                expected_gui = tuple(map(int, gui_name.split("x")))
                check(tag + " real-font capture and screenshot",
                      capture is not None and tuple(map(int, capture.groups()[:2])) == expected_gui
                      and capture.group(3) == "0" and screenshot.is_file() and screenshot.stat().st_size > 0)

        for window_height, gui_height in ((616, 308), (664, 332)):
            control(f"size 1280 {window_height}")
            for fixture in ("victory", "maximum"):
                control("scenario victory" if fixture == "victory" else "max")
                tag = f"transition-640x{gui_height}-{fixture}"
                control("shot " + tag)
                wait(preview_log, "RESULTS-WITNESS SHOT " + tag, preview)
                capture = re.search(re.escape("CAPTURE " + tag)
                                    + r" .* gui=(\d+)x(\d+) .* failures=(\d+)", text(preview_log))
                screenshot = preview_dir / "screenshots" / (tag + ".png")
                check(tag + " summary transition font audit and screenshot",
                      capture is not None and tuple(map(int, capture.groups()[:2])) == (640, gui_height)
                      and capture.group(3) == "0" and screenshot.is_file() and screenshot.stat().st_size > 0)

        control("max")
        for width, height in ((640, 480), (1280, 720)):
            control(f"size {width} {height}")
            time.sleep(1)
            for page in ("SUMMARY", "SHIPS", "CREW"):
                control("page " + page)
                tag = f"maximum-{width // 2}x{height // 2}-{page.lower()}"
                control("shot " + tag)
                wait(preview_log, "RESULTS-WITNESS SHOT " + tag, preview)
                capture = re.search(re.escape("CAPTURE " + tag)
                                    + r" .* failures=(\d+)", text(preview_log))
                check(tag + " screenshot real-font capture", capture is not None and capture.group(1) == "0")
                control("audit " + tag)
                wait(preview_log, "RESULTS-WITNESS AUDIT-ALL " + tag, preview)
                check(tag + " every row font audit", re.search(
                    re.escape("AUDIT-ALL " + tag) + r" .*failures=0", text(preview_log)) is not None)
                check(tag + " screenshot", (preview_dir / "screenshots" / (tag + ".png")).stat().st_size > 0)
                if page != "SUMMARY":
                    control("audit-details " + tag + "-details")
                    wait(preview_log, "RESULTS-WITNESS AUDIT-ALL " + tag + "-details", preview)
                    check(tag + " every selected detail font audit", re.search(
                        re.escape("AUDIT-ALL " + tag + "-details") + r" .*failures=0", text(preview_log)) is not None)
                    if page == "CREW":
                        control("shot " + tag + "-detail-last")
                        wait(preview_log, "RESULTS-WITNESS SHOT " + tag + "-detail-last", preview)
                    control("page " + page)
                    control("select 0")
                    control("shot " + tag + "-detail-first")
                    wait(preview_log, "RESULTS-WITNESS SHOT " + tag + "-detail-first", preview)
                    control("page " + page)
            tag = f"maximum-{width // 2}x{height // 2}-crew-last"
            control("scroll 9999")
            control("shot " + tag)
            wait(preview_log, "RESULTS-WITNESS SHOT " + tag, preview)
        control("size 1280 720")
        control("scale 3")
        scale_log = re.search(r"RESULTS-WITNESS GUI-SCALE requested=3 gui=(\d+)x(\d+)", text(preview_log))
        check("GUI scale 3 uses the compact real GUI viewport",
              scale_log is not None and tuple(map(int, scale_log.groups())) == (427, 240))
        for page in ("SUMMARY", "SHIPS", "CREW"):
            control("page " + page)
            tag = "maximum-gui-scale-3-" + page.lower()
            control("shot " + tag)
            wait(preview_log, "RESULTS-WITNESS SHOT " + tag, preview)
            capture = re.search(re.escape("CAPTURE " + tag)
                                + r" .* gui=(\d+)x(\d+) .* failures=(\d+)", text(preview_log))
            screenshot = preview_dir / "screenshots" / (tag + ".png")
            check(tag + " real-font capture and screenshot",
                  capture is not None and tuple(map(int, capture.groups()[:2])) == (427, 240)
                  and capture.group(3) == "0" and screenshot.is_file() and screenshot.stat().st_size > 0)
            control("audit " + tag)
            wait(preview_log, "RESULTS-WITNESS AUDIT-ALL " + tag, preview)
            check(tag + " every row font audit", re.search(
                re.escape("AUDIT-ALL " + tag) + r" .*failures=0", text(preview_log)) is not None)
            if page != "SUMMARY":
                control("audit-details " + tag + "-details")
                wait(preview_log, "RESULTS-WITNESS AUDIT-ALL " + tag + "-details", preview)
                check(tag + " every selected detail font audit", re.search(
                    re.escape("AUDIT-ALL " + tag + "-details") + r" .*failures=0", text(preview_log)) is not None)
        control("page CREW")
        control("scroll 9999")
        tag = "maximum-gui-scale-3-crew-last"
        control("shot " + tag)
        wait(preview_log, "RESULTS-WITNESS SHOT " + tag, preview)
        last_capture = re.search(re.escape("CAPTURE " + tag)
                                 + r" .* first=(\d+) rows=(\d+) failures=(\d+)", text(preview_log))
        screenshot = preview_dir / "screenshots" / (tag + ".png")
        check(tag + " scrolling reaches the last crew rows",
              last_capture is not None and int(last_capture.group(1)) > 0
              and last_capture.group(2) == "64" and last_capture.group(3) == "0"
              and screenshot.is_file() and screenshot.stat().st_size > 0)
        control("select 63")
        tag = "maximum-gui-scale-3-crew-detail-last"
        control("shot " + tag)
        wait(preview_log, "RESULTS-WITNESS SHOT " + tag, preview)
        capture = re.search(re.escape("CAPTURE " + tag) + r" .* failures=(\d+)", text(preview_log))
        screenshot = preview_dir / "screenshots" / (tag + ".png")
        check(tag + " keyboard selection opens last crew details",
              capture is not None and capture.group(1) == "0"
              and screenshot.is_file() and screenshot.stat().st_size > 0)
        control("page SHIPS")
        control("select 3")
        tag = "maximum-gui-scale-3-ship-detail-last"
        control("shot " + tag)
        wait(preview_log, "RESULTS-WITNESS SHOT " + tag, preview)
        capture = re.search(re.escape("CAPTURE " + tag) + r" .* failures=(\d+)", text(preview_log))
        screenshot = preview_dir / "screenshots" / (tag + ".png")
        check(tag + " keyboard selection opens last ship details",
              capture is not None and capture.group(1) == "0"
              and screenshot.is_file() and screenshot.stat().st_size > 0)
        control("quit")
        if not args.preview_only:
            wait(server_log, "RESETTING -> IDLE", server, 120)
            check("ended match resets to IDLE automatically", "ENDED -> RESETTING" in text(server_log))
            final_record = json.loads(next(file for file in records if file.stem == received[0][0]).read_text())
            check("reset keeps frozen public statistical totals",
                  all(final_record[field] == archived[field] for field in
                      ("matchId", "outcome", "cause", "winner", "participants", "ships", "actors", "sides", "awards")))
            check("durable reset timing updated after cleanup", final_record["timings"]["resetTicks"] > 0)
            server.stdin.write("stop\n")
            server.stdin.flush()
            server.wait(timeout=120)
            check("dedicated server exits cleanly", server.returncode == 0)
    except Exception as failure:
        report.append("FAIL " + str(failure))
        print(report[-1], flush=True)
    finally:
        for process in processes:
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=15)
                except subprocess.TimeoutExpired:
                    process.kill()
        for stream in streams:
            stream.close()
        metadata.write_bytes(original_metadata)
        for file in witness_dir.glob("MatchResultsWitness*.class"):
            if file in original_classes:
                file.write_bytes(original_classes[file])
            else:
                file.unlink()
        temporary.cleanup()
        (out / "report.txt").write_text("\n".join(report) + "\n", encoding="utf-8")
    return 1 if any(line.startswith("FAIL ") for line in report) else 0


if __name__ == "__main__":
    sys.exit(main())
