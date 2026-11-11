#!/usr/bin/env python3
"""Issue #526: the Voidcraft key, the Voidcraft menu and Lumen's screens in a real client, photographed and audited.

Run only after the normal Gradle build (`classes clientClasses`) and one `runClient` launch, which writes Loom's
launch files, with no other Gradle process using the outputs. This script never invokes Gradle: it compiles the
temporary witness (verification/lumen-ui/LumenUiWitness.java.txt) against the pinned runClient classpath into the
GENERATED client classes, adds its entrypoint to the GENERATED fabric.mod.json, and restores both on exit.

Each phase is a launch, and they share one game directory under --out, never the repository's run/ folder:

  menu   no world: the title screen with the Voidcraft key at each size, the real key pressed, and every menu page
         at each size, scrolled through and audited; the computer's name typed on the General page and saved.
  checks no world (not run unless named): what a frame cannot show, judged in the client. Turning Keep history off at
         the title screen deletes the profile's conversations, per ship and the old per-server files; the Cloud
         page's key field narrates only its length and gives nothing to copy; text typed and not entered survives a
         resize (the key on Cloud, the name on General); a Voice slider dragged and let go of off its track saves
         once, on release, and not while it is held.
  world  a superflat world: /voidcraftdev space go, /voidcraftdev ship spawn endeavour, the player walked to her
         Computer Station and right-clicking it; typed orders, the consoles panel's Take key, a line opened, the G
         overlay, and the pause menu with its Voidcraft key, at each size. The second launch has a fresh offline
         profile, so it also shows the first launch's settings carried over.

Every frame is audited with the client's own font (LUMENUI CAPTURE/AUDIT-ALL lines); report.txt has PASS/FAIL.
"""
import argparse
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import time

ROOT = Path(__file__).resolve().parents[1]
WITNESS = "dev.voidcraft.adapter.fabric.client.menu.LumenUiWitness"
OWNER = (1920, 1080, 4)
MATRIX = ((1920, 1080, 4), (1920, 1080, 3), (1920, 1080, 2), (1280, 720, 2))
SECTIONS = ("LUMEN_GENERAL", "LUMEN_AI", "LUMEN_CLOUD", "LUMEN_LOCAL", "LUMEN_VOICE", "ACCESSIBILITY", "GRAPHICS",
            "TRANSPORTER", "CONTROLS", "CREW", "ABOUT")


def quote_java(value):
    return '"' + str(value).replace("\\", "\\\\").replace('"', '\\"') + '"'


def text(path):
    return path.read_text(encoding="utf-8", errors="replace") if path.exists() else ""


def tag(size):
    width, height, scale = size
    return f"{width}x{height}@{scale}"


class Client:
    """One development client, driven through the witness's control file."""

    def __init__(self, out, game_dir, name, tokens, report):
        self.out = out
        self.game_dir = game_dir
        self.log = out / (name + ".log")
        self.sequence = 0
        self.report = report
        command = game_dir / (name + ".args")
        command.write_text("\n".join(quote_java(token) for token in tokens[1:]), encoding="utf-8")
        environment = dict(os.environ)
        environment.pop("JAVA_TOOL_OPTIONS", None)
        environment.pop("JDK_JAVA_OPTIONS", None)
        self.stream = self.log.open("w", encoding="utf-8")
        (game_dir / "lumen-ui-control.txt").unlink(missing_ok=True)
        self.process = subprocess.Popen([tokens[0], "@" + str(command)], cwd=game_dir, env=environment,
                                        stdin=subprocess.DEVNULL, stdout=self.stream, stderr=subprocess.STDOUT,
                                        creationflags=0x08000000 if os.name == "nt" else 0)

    def wait(self, marker, timeout=180, start=0):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            found = text(self.log).find(marker, start)
            if found >= 0:
                return found
            if self.process.poll() is not None:
                raise RuntimeError(f"client exited {self.process.returncode} before {marker}:\n{text(self.log)[-4000:]}")
            time.sleep(0.2)
        raise RuntimeError(f"timed out before {marker}:\n{text(self.log)[-4000:]}")

    def control(self, command, settle=0.0):
        self.sequence += 1
        start = len(text(self.log))
        (self.game_dir / "lumen-ui-control.txt").write_text(f"{self.sequence} {command}\n", encoding="utf-8")
        self.wait(f"LUMENUI CONTROL {self.sequence} ", start=max(0, start - 200))
        if settle:
            time.sleep(settle)
        return start

    def shot(self, name):
        start = self.control("shot " + name)
        self.wait("LUMENUI SHOT " + name, start=start)
        line = re.search(r"LUMENUI CAPTURE " + re.escape(name) + r" screen=(\S+) gui=(\d+)x(\d+) scale=(\S+) cut=(\d+)"
                         r" failures=(\d+)", text(self.log)[start:])
        png = self.game_dir / "screenshots" / (name + ".png")
        return line, png

    def audit(self, name):
        start = self.control("audit " + name)
        self.wait("LUMENUI AUDIT-ALL " + name + " ", start=start)
        return re.search(r"LUMENUI AUDIT-ALL " + re.escape(name) + r" screen=(\S+) gui=(\d+)x(\d+) frames=(\d+)"
                         r" cut=(\d+) failures=(\d+)", text(self.log)[start:])

    def stop(self):
        if self.process.poll() is None:
            try:
                self.control("quit")
                self.process.wait(timeout=60)
            except Exception:
                pass
        if self.process.poll() is None and os.name == "nt":
            subprocess.run(["taskkill", "/PID", str(self.process.pid), "/T", "/F"], capture_output=True)
        if self.process.poll() is None:
            self.process.kill()
        self.stream.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--out", type=Path, default=ROOT / "build/reports/lumen-ui")
    parser.add_argument("--phases", default="menu,world")
    parser.add_argument("--visible", action="store_true")
    parser.add_argument("--java", default=shutil.which("java"))
    parser.add_argument("--sizes", default=",".join(tag(size) for size in MATRIX),
                        help="window sizes and GUI scales, such as 1920x1080@4,1280x720@2")
    parser.add_argument("--sections", default=",".join(SECTIONS), help="menu pages, such as LUMEN_VOICE,LUMEN_LOCAL")
    parser.add_argument("--fullscreen-check", action="store_true", help="toggle fullscreen during the Graphics audit")
    args = parser.parse_args()
    sizes = [tuple(int(part) for part in re.split(r"[x@]", size)) for size in args.sizes.split(",")]
    sections = args.sections.split(",")
    out = args.out.resolve()
    game_dir = out / "client"
    game_dir.mkdir(parents=True, exist_ok=True)
    report = []
    clients = []
    metadata = ROOT / "build/resources/main/fabric.mod.json"
    original_metadata = metadata.read_bytes()
    class_root = ROOT / "build/classes/java/client"
    witness_dir = class_root / "dev/voidcraft/adapter/fabric/client/menu"
    original_classes = {file: file.read_bytes() for file in witness_dir.glob("LumenUiWitness*.class")}
    temporary = tempfile.TemporaryDirectory(prefix="voidcraft-lumen-ui-")
    temp = Path(temporary.name)

    def check(name, success, detail=""):
        line = ("PASS " if success else "FAIL ") + name + (": " + detail if detail else "")
        print(line, flush=True)
        report.append(line)
        return success

    def captured(client, name):
        line, png = client.shot(name)
        ok = line is not None and line.group(6) == "0" and png.exists() and png.stat().st_size > 0
        detail = (f"{line.group(1)} gui {line.group(2)}x{line.group(3)} scale {line.group(4)} cut {line.group(5)}"
                  f" failures {line.group(6)}") if line else "no capture line"
        check("frame " + name, ok, detail)

    def audited(client, name):
        line = client.audit(name)
        ok = line is not None and line.group(6) == "0"
        detail = (f"{line.group(1)} gui {line.group(2)}x{line.group(3)} frames {line.group(4)} cut {line.group(5)}"
                  f" failures {line.group(6)}") if line else "no audit line"
        check("audit " + name, ok, detail)

    try:
        version = subprocess.run([args.java, "-version"], capture_output=True, text=True).stderr
        check("Java 17 runtime", 'version "17.' in version, version.splitlines()[0])
        lines = (ROOT / "build/loom-cache/argFiles/runClient").read_text().splitlines()
        classpath = lines[lines.index("-classpath") + 1].strip('"')
        entries = classpath.split(os.pathsep)
        check("pinned Loom launch classpath exists", all(Path(entry).exists() for entry in entries))
        source = temp / "LumenUiWitness.java"
        source.write_bytes((ROOT / "verification/lumen-ui/LumenUiWitness.java.txt").read_bytes())
        compile_args = temp / "compile.args"
        compile_args.write_text("\n".join(quote_java(value) for value in
                                          ["-proc:none", "-cp", classpath, "-d", class_root, source]), encoding="utf-8")
        javac = str(Path(args.java).with_name("javac.exe" if os.name == "nt" else "javac"))
        compiled = subprocess.run([javac, "@" + str(compile_args)], cwd=ROOT, capture_output=True, text=True)
        (out / "witness-compile.log").write_text(compiled.stdout + compiled.stderr)
        if not check("temporary witness compiles against the real client", compiled.returncode == 0,
                     compiled.stderr[-3000:] if compiled.returncode else ""):
            raise RuntimeError("witness did not compile")
        mod = json.loads(original_metadata)
        mod["entrypoints"]["client"].append(WITNESS)
        metadata.write_text(json.dumps(mod, indent=2) + "\n", encoding="utf-8")
        (game_dir / "options.txt").write_text("guiScale:4\nonboardAccessibility:false\npauseOnLostFocus:false\n"
                                              "renderDistance:6\nsimulationDistance:6\nmaxFps:60\nnarrator:0\n"
                                              "tutorialStep:none\nsoundCategory_master:0.0\n")

        def launch(name):
            tokens = [args.java, "-Xmx4G", "-Dfabric.dli.config=" + str(ROOT / ".gradle/loom-cache/launch.cfg"),
                      "-Dfabric.dli.env=client", "-Dfabric.dli.main=net.fabricmc.loader.impl.launch.knot.KnotClient",
                      "-Dvoidcraft.devCommands=true",
                      "-Dvoidcraft.lumenUiHidden=" + str(not args.visible).lower(),
                      "-cp", classpath, "net.fabricmc.devlaunchinjector.Main",
                      "--gameDir", str(game_dir), "--width", "1920", "--height", "1080"]
            client = Client(out, game_dir, name, tokens, report)
            clients.append(client)
            client.wait("LUMENUI INSTALLED", 300)
            client.wait("Sound engine started", 300)
            time.sleep(6)
            return client

        phases = args.phases.split(",")
        # The carry-over check reads the name the menu phase types; a world phase run alone has none to carry.
        typed_name = "menu" in phases and "LUMEN_GENERAL" in sections
        if "menu" in phases:
            client = launch("menu")
            settings = re.search(r"LUMENUI SETTINGS file=(\S+) name=(\S+)", text(client.log))
            for size in sizes:
                client.control("size {} {} {}".format(*size), 1.0)
                client.control("title", 2.0)
                captured(client, "title-" + tag(size))
                check("Voidcraft key on the title screen at " + tag(size),
                      re.search(r"VOIDCRAFT-KEY title-" + re.escape(tag(size)) + r" TitleScreen", text(client.log))
                      is not None)
                start = client.control("press-voidcraft", 1.0)
                check("the Voidcraft key opens the menu at " + tag(size),
                      "screen=VoidcraftMenuScreen" in text(client.log)[start:])
                start = client.control("check navigation", 0.3)
                check("navigation focus and clicks at " + tag(size),
                      "CHECK navigation PASS" in text(client.log)[start:])
                for section in sections:
                    client.control("page " + section, 0.6)
                    name = "menu-" + section.lower() + "-" + tag(size)
                    audited(client, name)
                    captured(client, name)
                    if size == OWNER:
                        # The whole page at the owner's GUI, a column's height at a time.
                        for step in range(1, 6):
                            client.control("scroll 180", 0.5)
                            captured(client, f"{name}-{step}")
                        client.control("scroll -100000", 0.3)
            if "GRAPHICS" in sections and args.fullscreen_check:
                client.control("page GRAPHICS", 0.5)
                start = client.control("fullscreen", 2.0)
                check("entered fullscreen", "FULLSCREEN true" in text(client.log)[start:])
                audited(client, "menu-graphics-fullscreen")
                captured(client, "menu-graphics-fullscreen")
                start = client.control("fullscreen", 2.0)
                check("returned to windowed mode", "FULLSCREEN false" in text(client.log)[start:])
                audited(client, "menu-graphics-windowed-again")
            if "GRAPHICS" in sections:
                start = client.control("check graphics", 0.5)
                check("graphics preset and custom controls", "CHECK graphics-change PASS" in text(client.log)[start:])
                start = client.control("check graphics-controls", 0.5)
                check("every graphics detail control changes its own setting",
                      "CHECK graphics-controls PASS" in text(client.log)[start:])
            if "LUMEN_GENERAL" not in sections:
                client.stop()
                check("menu client exits", client.process.poll() is not None)
                phases = [phase for phase in phases if phase != "menu"]
        if "menu" in phases:
            client.control("size {} {} {}".format(*OWNER), 1.0)
            client.control("page LUMEN_GENERAL", 0.6)
            start = client.control("tab 1", 0.2)
            focus = re.findall(r"LUMENUI TAB focus=(.*)", text(client.log)[start:])
            check("Tab reaches the menu's keys", bool(focus), focus[-1] if focus else "")
            for step in range(1, 14):
                client.control("tab 1", 0.15)
            visited = re.findall(r"LUMENUI TAB focus=(.*)", text(client.log)[start:])
            check("Tab walks every control of the General page", len(set(visited)) >= 10, f"{len(set(visited))} stops")
            captured(client, "menu-keyboard-" + tag(OWNER))
            client.control("type Nova", 0.3)
            client.control("page LUMEN_AI", 0.6)
            client.control("key 256", 1.0)
            files = list((game_dir / "config/voidcraft-lumen").glob("*.json"))
            saved = any('"name":"Nova"' in text(file) for file in files)
            check("a name typed on the title screen's menu is saved", saved, ", ".join(file.name for file in files))
            client.stop()
            check("menu client exits", client.process.poll() is not None)

        if "checks" in phases:
            client = launch("checks")

            def verdicts(command, names, settle=0.3):
                start = client.control(command, settle)
                for name in names:
                    found = re.search(r"LUMENUI CHECK " + re.escape(name) + r" (PASS|FAIL) (.*)",
                                      text(client.log)[start:])
                    check(name, found is not None and found.group(1) == "PASS",
                          found.group(2) if found else "no verdict")

            # The witness's own string, never a real key: the checks prove it is never narrated or copyable.
            secret = "witness-not-a-key-0123456789"
            client.control("size {} {} {}".format(*OWNER), 1.0)
            client.control("title", 2.0)
            verdicts("check history", ["history-forgotten"])
            client.control("menu LUMEN_CLOUD", 1.0)
            verdicts("check secret " + secret, ["secret-copy", "secret-narration"])
            client.control("size 1280 720 2", 2.5)
            verdicts("check secret-kept " + str(len(secret)), ["secret-kept"])
            captured(client, "checks-cloud-resized-1280x720@2")
            client.control("page LUMEN_GENERAL", 0.6)
            client.control("check fill Vega", 0.2)
            client.control("size {} {} {}".format(*OWNER), 2.5)
            verdicts("check field Vega", ["typed-kept"])
            client.control("page LUMEN_VOICE", 0.6)
            verdicts("check slider", ["slider-drag", "slider-release"])
            captured(client, "checks-voice-after-slider-" + tag(OWNER))
            client.stop()
            check("checks client exits", client.process.poll() is not None)

        if "world" in phases:
            client = launch("world")
            if "menu" in args.phases.split(",") and "GRAPHICS" in sections:
                start = client.control("check graphics-loaded", 0.2)
                check("graphics custom profile survives client restart",
                      "CHECK graphics-loaded PASS" in text(client.log)[start:])
            settings = re.search(r"LUMENUI SETTINGS file=(\S+) name=(\S+)", text(client.log))
            if typed_name:
                check("the next launch, a fresh offline profile, carries the settings over",
                      settings is not None and settings.group(2) == "Nova",
                      settings.group(0) if settings else "no settings line")
            client.control("size {} {} {}".format(*OWNER), 1.0)
            client.control("world")
            client.wait("LUMENUI WORLD-READY", 900)
            time.sleep(10)
            check("an Endeavour was spawned and found", True)
            for size in ((1920, 1080, 4), (1920, 1080, 3), (1280, 720, 2)):
                client.control("size {} {} {}".format(*size), 1.0)
                start = client.control("station")
                client.wait("LUMENUI STATION use", 30, start)
                time.sleep(3)
                opened = re.search(r"LUMENUI STATION use .+? -> (\S+) screen=(\S+)", text(client.log)[start:])
                if not check("the Computer Station opens at " + tag(size),
                             opened is not None and opened.group(2) == "ComputerStationScreen",
                             opened.group(0) if opened else ""):
                    continue
                captured(client, "station-" + tag(size))
                client.control("type /computer_status", 3.0)
                client.control("type raise the shields", 2.0)
                captured(client, "station-typed-" + tag(size))
                if not re.search(r"Consoles ▾", text(client.log)[start:]):
                    client.control("press Consoles ▸", 1.0)
                client.control("click-text Take", 4.0)
                captured(client, "station-take-" + tag(size))
                client.control("click-text computer take control", 1.0)
                captured(client, "station-detail-" + tag(size))
                client.control("close", 1.5)
                client.control("overlay", 1.5)
                captured(client, "overlay-" + tag(size))
                client.control("close", 1.0)
                client.control("pause", 1.5)
                captured(client, "pause-" + tag(size))
                check("Voidcraft key on the pause menu at " + tag(size),
                      re.search(r"VOIDCRAFT-KEY pause-" + re.escape(tag(size)) + r" PauseScreen", text(client.log))
                      is not None)
                client.control("press-voidcraft", 1.0)
                captured(client, "pause-menu-" + tag(size))
                client.control("page GRAPHICS", 0.5)
                audited(client, "pause-graphics-" + tag(size))
                captured(client, "pause-graphics-" + tag(size))
                client.control("close", 1.0)
                client.control("close", 1.0)
            client.stop()
            check("world client exits", client.process.poll() is not None)
    except Exception as failure:
        report.append("FAIL " + str(failure).splitlines()[0])
        print(str(failure)[-3000:], flush=True)
    finally:
        for client in clients:
            client.stop()
        metadata.write_bytes(original_metadata)
        for file in witness_dir.glob("LumenUiWitness*.class"):
            if file in original_classes:
                file.write_bytes(original_classes[file])
            else:
                file.unlink()
        temporary.cleanup()
        (out / "report.txt").write_text("\n".join(report) + "\n", encoding="utf-8")
    return 1 if any(line.startswith("FAIL ") for line in report) else 0


if __name__ == "__main__":
    sys.exit(main())
