#!/usr/bin/env python3
"""Issue #40's live acceptance for planet visuals: one real development client with its own singleplayer world (the
integrated server holds the space content), loaded with the showcase pack, on whatever display and GPU the machine has
(Windows or Linux).

It needs a client and nothing else (`runServer` cannot resolve its libraries on Windows from the committed lock state),
and what it decides, with PASS/FAIL per assertion, it decides from the client's own log:
  * the client's GL renderer is recorded (a software renderer is flagged, never hidden);
  * every body of the showcase is aimed at and its frame is not blank, and `/voidcraftsky` (the client's own record of
    its frame) names every surface category the pack holds;
  * the level of detail by distance: Gaia is simple at 1,200 km and full at 400 and 120 km, growing by perspective; Luna and
    Jove are full cubes close up;
  * culling: looking straight up from the middle of the system culls bodies as off screen, and standing 150 km from Gaia
    on the line from Glare culls Glare as occluded and still draws Gaia;
  * a real resource reload with a wrong-size map on the pack list, and the external (third-person) view;
  * the server's `space bodies` names the nine bodies and refuses no look;
  * the frame rate is sampled at the home view, and the log holds no space-sky error or shader failure.

It does NOT judge whether a picture is good; the screenshots are kept for a person to look at.

Like every evidence harness here it installs a client-side witness for the run and removes it afterwards.
Run nothing else under Gradle meanwhile.

Usage: python scripts/planet-visuals-live.py [--tag NAME] [--keep] [--props "-Dvoidcraft.space.bodyDetail=simple"]
"""
import argparse
import math
import os
import re
import shutil
import struct
import subprocess
import sys
import time
import zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PACK = ROOT / "verification/issue-40-planets/showcase-pack.json"
WITNESS_SOURCE = ROOT / "verification/issue-40-planets/PlanetVisualsWitness.java.txt"
CLIENT_SRC = ROOT / "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
WITNESS_DEST = CLIENT_SRC / "PlanetVisualsWitness.java"
BOOTSTRAP = CLIENT_SRC / "VoidcraftClientBootstrap.java"
NEEDLE = "public void onInitializeClient() {"
WORLD = "PlanetsLive"

# The showcase system: root at the centre of sector (5, 0, 0), 1,000,000 m a sector, planets compressed 100,000:1.
ROOT_X = 5_000_000.0
GAIA = {"orbit": 510_000.0, "period": 17_000, "phase": 8_000}
GLARE = {"orbit": 1_020_000.0, "period": 38_000, "phase": 20_000}
JOVE = {"orbit": 1_170_000.0, "period": 52_000, "phase": 30_000}
LUNA = {"orbit": 95_000.0, "period": 3_600, "phase": 900}
CATEGORIES = {"terran", "desert", "frozen", "volcanic", "oceanic", "barren", "irradiated", "gas_giant", "stellar"}
BODIES = ["prism/ember", "prism/dune", "prism/gaia", "prism/gaia/luna", "prism/aqua", "prism/rime", "prism/glare",
          "prism/jove"]

results = []


def check(ok, text):
    results.append((bool(ok), text))
    print(("PASS " if ok else "FAIL ") + text, flush=True)


def gradlew():
    return str(ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew"))


def write_png(path, width, height):
    """A solid grey PNG, with nothing but the standard library."""
    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)
    rows = b"".join(b"\x00" + b"\x80\x80\x80" * width for _ in range(height))
    path.write_bytes(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0))
                     + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b""))


MATRIX_MODS = ROOT / "build/matrix-mods"


def fetch_mod(project):
    """The newest release of a Modrinth project for Fabric 1.20.1, into MATRIX_MODS (outside the repository's Gradle
    graph, never committed), checked against the hash Modrinth publishes."""
    import hashlib
    import json
    import urllib.parse
    import urllib.request
    MATRIX_MODS.mkdir(parents=True, exist_ok=True)
    query = urllib.parse.urlencode({"game_versions": json.dumps(["1.20.1"]), "loaders": json.dumps(["fabric"])})
    request = urllib.request.Request(f"https://api.modrinth.com/v2/project/{project}/version?{query}",
                                     headers={"User-Agent": "voidcraft-prime-issue-40-matrix"})
    versions = [v for v in json.load(urllib.request.urlopen(request, timeout=60)) if v["version_type"] == "release"]
    primary = [f for f in versions[0]["files"] if f["primary"]][0]
    target = MATRIX_MODS / primary["filename"]
    if not target.exists():
        data = urllib.request.urlopen(urllib.request.Request(primary["url"], headers={"User-Agent": "voidcraft-prime"}),
                                      timeout=120).read()
        if hashlib.sha512(data).hexdigest() != primary["hashes"]["sha512"]:
            sys.exit(f"{primary['filename']} does not match the hash Modrinth publishes")
        target.write_bytes(data)
    return target


def install_mods(client_dir, mode):
    """The repository's own renderer claim (scripts/space-renderer-matrix.sh): vanilla, vanilla with Sodium, and vanilla
    with Sodium and Iris with its shaders off. No shader pack is claimed."""
    mods = client_dir / "mods"
    mods.mkdir(parents=True, exist_ok=True)
    shutil.copy(fetch_mod("sodium"), mods)
    if mode == "sodium-iris":
        shutil.copy(fetch_mod("iris"), mods)
        config = client_dir / "config"
        config.mkdir(parents=True, exist_ok=True)
        (config / "iris.properties").write_text("enableShaders=false\nshaderPack=\n")


def prepare_client(client_dir, bad_map):
    """Options for a run with nobody at the keyboard: vsync off, so the frame rate measures headroom and not the
    monitor, and (for the full scenario) a resource pack holding one map of the wrong size, which the sky must name once
    per reload and then ignore."""
    # pauseOnLostFocus off: singleplayer pauses its integrated server when the window loses focus, which stops the game
    # time every assertion here is measured against (a run lost its focus to another window and read a world standing
    # still).
    options = ["enableVsync:false", "maxFps:260", "onboardAccessibility:false", "pauseOnLostFocus:false"]
    if bad_map:
        pack = client_dir / "resourcepacks" / "badmap"
        target = pack / "assets/voidcraft/textures/space/body/voidcraft/prism"
        target.mkdir(parents=True, exist_ok=True)
        (pack / "pack.mcmeta").write_text('{"pack": {"pack_format": 15, "description": "a map of the wrong size"}}')
        write_png(target / "gaia.png", 10, 10)
        options.append('resourcePacks:["vanilla","file/badmap"]')
    (client_dir / "options.txt").write_text("\n".join(options) + "\n")


def kill_tree(process):
    if process is None or process.poll() is not None:
        return
    if os.name == "nt":
        subprocess.run(["taskkill", "/F", "/T", "/PID", str(process.pid)], capture_output=True)
    else:
        # The process was started as the leader of its own session, so its whole tree (Gradle, the client JVM and the
        # single-use daemon Gradle forks) goes with it.
        import signal
        try:
            os.killpg(os.getpgid(process.pid), signal.SIGTERM)
        except ProcessLookupError:
            pass


def position_at(body, tick):
    """A body's offset from what it orbits at a game tick (CelestialEphemeris, a flat circular orbit)."""
    angle = 2.0 * math.pi * (((tick + body["phase"]) % body["period"]) / body["period"])
    return body["orbit"] * math.cos(angle), body["orbit"] * math.sin(angle)


def gaia_at(tick):
    x, z = position_at(GAIA, tick)
    return ROOT_X + x, z


def glare_at(tick):
    x, z = position_at(GLARE, tick)
    return ROOT_X + x, z


def jove_at(tick):
    x, z = position_at(JOVE, tick)
    return ROOT_X + x, z


def luna_at(tick):
    gx, gz = gaia_at(tick)
    x, z = position_at(LUNA, tick)
    return gx + x, gz + z


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--tag", default="live")
    parser.add_argument("--keep", action="store_true", help="keep the screenshots under verification/")
    parser.add_argument("--scenario", choices=("full", "cap-disc", "cubes-off"), default="full",
                        help="cap-disc: run with -Dvoidcraft.space.bodyDetail=disc; cubes-off: with "
                             "-Dvoidcraft.space.cubeBodies=off; each checks its own path only")
    parser.add_argument("--mods", choices=("none", "sodium", "sodium-iris"), default="none",
                        help="the renderer variant: vanilla, with Sodium, or with Sodium and Iris with shaders off "
                             "(fetched into build/matrix-mods, never committed)")
    parser.add_argument("--props", default="", help='extra -D properties for every JVM, e.g. "-Dvoidcraft.space.bodyDetail=simple"')
    args = parser.parse_args()

    report = ROOT / "build/reports/planet-visuals" / args.tag
    report.mkdir(parents=True, exist_ok=True)
    client_dir = ROOT / "run" / "planet-visuals-witness"
    shutil.rmtree(client_dir, ignore_errors=True)
    client_dir.mkdir(parents=True, exist_ok=True)
    prepare_client(client_dir, bad_map=args.scenario == "full")
    if args.mods != "none":
        install_mods(client_dir, args.mods)
    control = client_dir / "planet-witness-control.txt"
    control.write_text("")
    client_log = report / "client.log"
    client_log.write_text("")

    if WITNESS_DEST.exists() or "PlanetVisualsWitness.register()" in BOOTSTRAP.read_text(encoding="utf-8"):
        sys.exit("a previous planet-visuals witness is still installed; restore it first")
    original = BOOTSTRAP.read_bytes()
    text = original.decode("utf-8")
    if text.count(NEEDLE) != 1:
        sys.exit("client bootstrap initializer signature was not unique")
    client = None
    try:
        shutil.copy(WITNESS_SOURCE, WITNESS_DEST)
        BOOTSTRAP.write_bytes(text.replace(NEEDLE, NEEDLE + "\n        PlanetVisualsWitness.register();", 1)
                              .encode("utf-8"))

        def tail():
            return client_log.read_text(encoding="utf-8", errors="replace")

        def wait_for(pattern, seconds):
            deadline = time.time() + seconds
            while time.time() < deadline:
                if re.search(pattern, tail()):
                    return True
                time.sleep(1.0)
            return False

        print("==> starting the client", flush=True)
        # The dev commands are registered from a property read when the mod initialises, which is before any client
        # code can set it, and Gradle does not forward -D to the client JVM: JAVA_TOOL_OPTIONS reaches every JVM the
        # run starts, the integrated server's included.
        environment = dict(os.environ)
        scenario_props = {"cap-disc": "-Dvoidcraft.space.bodyDetail=disc",
                          "cubes-off": "-Dvoidcraft.space.cubeBodies=off"}.get(args.scenario, "")
        environment["JAVA_TOOL_OPTIONS"] = " ".join(filter(None, [
            environment.get("JAVA_TOOL_OPTIONS", ""), "-Dvoidcraft.devCommands=true", scenario_props, args.props]))
        with client_log.open("w") as out:
            client = subprocess.Popen(
                [gradlew(), "runClient", "--no-daemon", "--console=plain",
                 f"--args=--gameDir {client_dir} --width 1600 --height 900 --username PlanetWitness"],
                cwd=ROOT, stdout=out, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL, text=True, env=environment,
                start_new_session=os.name != "nt")
            if not wait_for(r"PLANET-WITNESS JOINED", 1500):
                check(False, "the client made its world and joined it")
                return finish(report, args, client_dir)
            check(True, "the client made its world and joined it")

            sequence = 0

            def witness(*words, wait=60):
                nonlocal sequence
                sequence += 1
                with control.open("a") as f:
                    f.write(f"{sequence} {' '.join(str(w) for w in words)}\n")
                return wait_for(rf"PLANET-WITNESS {sequence} ", wait)

            def command(text_, privileged=False):
                witness("scmd" if privileged else "cmd", text_)
                time.sleep(0.6)

            def game_time():
                witness("report", "t")
                return int(re.findall(r"REPORT t pos=.* gametime=(\d+)", tail())[-1])

            def stand(x, y, z):
                command(f"execute in voidcraft:space run tp @s {x:.1f} {y:.1f} {z:.1f}")

            def inspect(tag):
                witness("sky", tag)
                command("voidcraftsky")
                time.sleep(1.5)

            # The operator's content: the showcase pack replaces nothing of Sol's, it adds a second system.
            world = client_dir / "saves" / WORLD / "voidcraft"
            world.mkdir(parents=True, exist_ok=True)
            shutil.copy(PACK, world / "space-content.json")
            command("gamemode spectator @s")
            command("gamerule spectatorsGenerateChunks false")
            command("voidcraftdev space content reload", privileged=True)
            time.sleep(4)
            witness("hidegui", "on")

            # The home view: inside the system, every planet round the camera.
            stand(ROOT_X + 60_000.5, 128.5, 0.5)
            time.sleep(10)
            witness("report", "home")
            if args.scenario != "full":
                # A setting that turns detail down: the same home view as the full scenario, its frame inspected and
                # its frame rate sampled for the comparison.
                witness("look", "voidcraft:prism/ember")
                time.sleep(2.5)
                witness("shot", f"{args.scenario}-home")
                witness("pixels", f"{args.scenario}-home")
                inspect(args.scenario)
                witness("look", "voidcraft:prism/gaia")
                witness("fps", "home", 8)
                time.sleep(11)
                witness("report", "done")
                return finish_variant(report, args, client_dir)
            for name in BODIES:
                slug = name.replace("/", "-")
                witness("look", f"voidcraft:{name}")
                time.sleep(2.5)
                witness("shot", f"cat-{slug}")
                witness("pixels", f"cat-{slug}")
                inspect(f"cat-{slug}")
            witness("look", "voidcraft:prism")
            time.sleep(2)
            witness("shot", "cat-prism")
            witness("pixels", "cat-prism")
            inspect("cat-prism")

            # The frame rate with the home sky as it is, and the server's own account of every body.
            witness("look", "voidcraft:prism/gaia")
            witness("fps", "home", 8)
            time.sleep(11)
            command("voidcraftdev space bodies", privileged=True)
            time.sleep(2)

            # A real resource reload, with one resource-pack map of the wrong size on the pack list: the sky must
            # reload everything, name the bad map, ignore it, and draw Gaia from its generated map all the while.
            witness("reload", "r1")
            wait_for(r"PLANET-WITNESS RELOADED r1", 180)
            time.sleep(8)
            witness("look", "voidcraft:prism/gaia")
            time.sleep(2.0)
            witness("shot", "after-reload")
            witness("pixels", "after-reload")
            inspect("after-reload")

            # The external view: the same sky drawn from a camera behind the player. Same bodies, same tiers, one turn.
            witness("view", "third")
            time.sleep(2.5)
            witness("look", "voidcraft:prism/gaia")
            time.sleep(1.0)
            witness("shot", "third-person")
            inspect("third")
            witness("view", "first")

            # Culling by the view: straight up from the middle of the system.
            witness("aim", 0, -90)
            time.sleep(2.5)
            inspect("up")

            # The level of detail by distance. The observer stands on the line from the star through Gaia, so it is
            # always inside the system (and so inside the sectors the server tells about it): 1,200 km from Gaia is
            # on the star's far side, 400 and 120 km are between the star and Gaia.
            for label, distance in (("far", 1_200_000.0), ("mid", 400_000.0), ("near", 120_000.0)):
                t = game_time() + 100
                gx, gz = gaia_at(t)
                length = math.hypot(gx - ROOT_X, gz)
                ux, uz = (gx - ROOT_X) / length, gz / length
                stand(gx - ux * distance, 128.5, gz - uz * distance)
                time.sleep(3.5)
                witness("look", "voidcraft:prism/gaia")
                time.sleep(1.0)
                witness("shot", f"lod-{label}")
                witness("pixels", f"lod-{label}")
                inspect(f"lod-{label}")

            # Close to Luna, on the side away from Gaia: Luna is then hundreds of pixels across.
            t = game_time() + 100
            gx, gz = gaia_at(t)
            lx, lz = luna_at(t)
            length = math.hypot(lx - gx, lz - gz)
            stand(lx + (lx - gx) / length * 30_000.0, 128.5, lz + (lz - gz) / length * 30_000.0)
            time.sleep(3.5)
            witness("look", "voidcraft:prism/gaia/luna")
            time.sleep(1.0)
            witness("shot", "lod-luna")
            witness("pixels", "lod-luna")
            inspect("lod-luna")

            # The gas giant, which the home sky is too crowded to present: 200 km from Jove toward the star.
            t = game_time() + 100
            jx, jz = jove_at(t)
            length = math.hypot(jx - ROOT_X, jz)
            stand(jx - (jx - ROOT_X) / length * 200_000.0, 128.5, jz - jz / length * 200_000.0)
            time.sleep(3.5)
            witness("look", "voidcraft:prism/jove")
            time.sleep(1.0)
            witness("shot", "lod-jove")
            witness("pixels", "lod-jove")
            inspect("lod-jove")

            # Occlusion: stand 150 km from Gaia on the line from Glare through Gaia, so Glare is behind it. Both are
            # presented from there; Gaia's solid disc (15 degrees) is wider than the corner of the square that draws
            # Glare (about 7 degrees), with the margin the planets' motion needs, and the alignment is predicted for
            # the middle of the window the shot takes. (A nearer or larger background body, such as Dune, leaves too
            # little margin: a drawing's reach is its cube's circumscribed sphere, not its inscribed radius.)
            t = game_time() + 90
            gx, gz = gaia_at(t)
            dx, dz = glare_at(t)
            ux, uz = gx - dx, gz - dz
            length = math.hypot(ux, uz)
            stand(gx + ux / length * 150_000.0, 128.5, gz + uz / length * 150_000.0)
            time.sleep(3.0)
            witness("look", "voidcraft:prism/gaia")
            time.sleep(0.8)
            witness("shot", "occluded")
            inspect("occluded")
            witness("report", "done")
    finally:
        kill_tree(client)
        BOOTSTRAP.write_bytes(original)
        if WITNESS_DEST.exists():
            WITNESS_DEST.unlink()
    return finish(report, args, client_dir)


def finish(report, args, client_dir):
    log = (report / "client.log").read_text(encoding="utf-8", errors="replace")
    pixels = re.findall(r"PIXELS (\S+) width=\d+ height=\d+ lit=\d+ litFraction=([0-9.]+) .*renderer=(.*)$", log, re.M)
    renderers = sorted({renderer.strip() for _, _, renderer in pixels})
    if args.mods != "none":
        loaded = [m for m in ("sodium", "iris") if re.search(rf"^\s+- {m} \S+", log, re.M)]
        wanted = ["sodium"] if args.mods == "sodium" else ["sodium", "iris"]
        check(loaded == wanted, f"the loader's mod list holds {wanted} and the run used them: {loaded}")
    check(bool(renderers), f"the client's GL renderer was recorded: {renderers}")
    check(not any("llvmpipe" in r.lower() or "software" in r.lower() for r in renderers),
          "the renderer is a real GPU, not a software rasteriser")
    categories_seen = [p for p in pixels if p[0].startswith("cat-")]
    check(len(categories_seen) == len(BODIES) + 1, f"a frame was measured for every body and the star: "
          f"{len(categories_seen)} of {len(BODIES) + 1}")
    for name, lit, _ in categories_seen:
        check(float(lit) > 0.0005, f"{name}: the frame is not blank (lit fraction {float(lit):.4f})")
    failed_steps = re.findall(r"PLANET-WITNESS \d+ (.*) -> FAILED (.*)", log)
    check(not failed_steps, f"no witness step failed ({failed_steps[:2]})")
    check(not re.search(r"NO SUCH BODY", log), "every body the pack names was in the client's sky to aim at")

    inspected = re.findall(r"SKYINSPECT   (voidcraft:\S+) (\S+) rank (\d+): ([0-9.]+) px across, (\w+), (\w+), "
                           r"turned ([0-9.]+) rad, night (\d+)%", log)
    seen = {category for _, category, *_ in inspected}
    check(seen >= CATEGORIES, f"/voidcraftsky named every surface category: missing {sorted(CATEGORIES - seen)}")
    check(bool(re.search(r"SKYINSPECT sky frame \d+ \(main view\)", log)), "/voidcraftsky printed the main view's frame")

    def block_of(tag):
        start = log.find(f"PLANET-WITNESS SKY {tag} ")
        if start < 0:
            return ""
        end = log.find("PLANET-WITNESS SKY ", start + 10)
        return log[start:end if end >= 0 else start + 12000]

    def tier_of(tag, key):
        """The pixels, detail and outcome of one body in the /voidcraftsky block printed after `tag`'s sky line."""
        found = re.search(rf"SKYINSPECT   {re.escape(key)} \S+ rank \d+: ([0-9.]+) px across, (\w+), (\w+),",
                          block_of(tag))
        return (float(found.group(1)), found.group(2), found.group(3)) if found else None

    gaia, luna = "voidcraft:prism/gaia", "voidcraft:prism/gaia/luna"
    far_gaia, mid_gaia, near_gaia = tier_of("lod-far", gaia), tier_of("lod-mid", gaia), tier_of("lod-near", gaia)
    close_luna = tier_of("lod-luna", luna)
    jove = tier_of("lod-jove", "voidcraft:prism/jove")
    # One body, three distances: the same cube is simple, then full, with its size growing by perspective alone.
    check(far_gaia and far_gaia[1] == "SIMPLE" and far_gaia[2] == "CUBE",
          f"far: Gaia is simple and a cube ({far_gaia})")
    check(mid_gaia and mid_gaia[1] == "FULL", f"mid: Gaia is full ({mid_gaia})")
    check(near_gaia and near_gaia[1] == "FULL", f"near: Gaia is full ({near_gaia})")
    check(far_gaia and mid_gaia and near_gaia and far_gaia[0] < mid_gaia[0] < near_gaia[0],
          f"Gaia grows as the observer closes in: {far_gaia and far_gaia[0]} < {mid_gaia and mid_gaia[0]} < "
          f"{near_gaia and near_gaia[0]} px")
    check(close_luna and close_luna[1] == "FULL" and close_luna[2] == "CUBE",
          f"close: Luna, a moon, is full and drawn as a cube ({close_luna})")
    check(jove and jove[1] == "FULL" and jove[2] == "CUBE",
          f"close: Jove, the ringed gas giant the home sky is too crowded to present, is a full cube ({jove})")
    up = block_of("up")
    # The star's glare reaches nearly into view from the horizon, and the nearest planet's drawing is wide, so not every
    # body is culled; the ones whose whole drawing is well below the horizon are. Counted over the client's own log
    # lines only: Minecraft logs each reply a second time as chat, which would double every count.
    culled_up = re.findall(r"SKYINSPECT   (voidcraft:\S+) \S+ rank \d+: .*CULLED_OFF_SCREEN", up)
    check(len(set(culled_up)) >= 3, f"looking straight up culls bodies as off screen ({len(set(culled_up))} bodies)")
    behind, front = tier_of("occluded", "voidcraft:prism/glare"), tier_of("occluded", gaia)
    check(behind is not None and behind[2] == "CULLED_OCCLUDED",
          f"standing 150 km from Gaia on the line from Glare, Glare is culled as occluded ({behind})")
    check(front is not None and front[2] == "CUBE", f"and Gaia, in front, is still drawn ({front})")

    fps = re.search(r"FPS home ticks=(\d+) min=(\d+) mean=([0-9.]+) max=(\d+)", log)
    check(fps is not None, f"the frame rate was sampled at the home view: {fps.group(0) if fps else 'none'}")
    if fps:
        check(float(fps.group(3)) >= 30.0, f"the home view holds a playable frame rate (mean {fps.group(3)} fps)")
        print(f"FRAMERATE full: mean {fps.group(3)} fps = {1000.0 / float(fps.group(3)):.3f} ms a frame "
              f"(vsync off, 1600x900)")
    pass_ms = sorted(float(m) for m in re.findall(r"celestial pass ([0-9.]+) ms", log))
    if pass_ms:
        print(f"celestial pass CPU time over {len(pass_ms)} printed frames: median {pass_ms[len(pass_ms) // 2]:.3f} ms, "
              f"max {pass_ms[-1]:.3f} ms")

    bodies = re.findall(r"\[CHAT\] .*?(voidcraft:prism\S*) (\w+) (\w+) \(look (admitted|REFUSED)", log)
    names = {b[0] for b in bodies}
    check(len(names) == 9, f"the server's `space bodies` named all nine bodies ({len(names)})")
    refused = re.findall(r"look refused: (.*)", log)
    check(all(b[3] == "admitted" for b in bodies) and not refused,
          f"and every look was admitted, none refused ({refused[:1]})")
    check("Voidcraft space content: types=" in log, "the server loaded space content")

    # Only the logger's own WARN and ERROR lines: the inspection report says "0 failed" on every healthy frame.
    # The one warning the run asks for: a resource-pack map of the wrong size, named when the map is loaded.
    warnings = re.findall(r"/(?:WARN|ERROR)\] \(voidcraft/space-sky\) (.*)", log)
    bad_map = [w for w in warnings if "voidcraft:textures/space/body/voidcraft/prism/gaia.png is 10 x 10" in w
               and "the generated map is used" in w]
    problems = [w for w in warnings if w not in bad_map]
    check(not problems and "shader did not load" not in log, f"no space-sky warning or error but the one asked for, "
          f"and no shader failure ({problems[:2]})")
    check("PLANET-WITNESS RELOADED r1" in log, "the resources were reloaded (shaders, packs and the sky's maps)")
    check(2 <= len(bad_map) <= 6, f"the wrong-size map was named once per load, not once per frame: {len(bad_map)} "
          "times over the first load and the reload")
    after_gaia = tier_of("after-reload", gaia)
    check(after_gaia is not None and after_gaia[2] == "CUBE",
          f"after the reload Gaia is drawn again from its generated map, the bad one ignored ({after_gaia})")
    # The external view is the same pass over the same state: the same bodies at the same tiers, one turn by game time.
    first, third = tier_of("after-reload", gaia), tier_of("third", gaia)
    check(first and third and first[1:] == third[1:] and abs(first[0] - third[0]) < 0.1 * first[0],
          f"third person: Gaia is the same tier and outcome as first person and about as large ({first}, {third})")
    third_block = block_of("third")
    shown = re.search(r"SKYINSPECT sky frame \d+ \(main view\): game time (\d+) \+ ([0-9.]+).*", third_block)
    turned = re.search(r"SKYINSPECT   voidcraft:prism/gaia \S+ rank \d+: [0-9.]+ px across, \w+, \w+, turned ([0-9.]+) rad",
                       third_block)
    if shown and turned:
        want = 2.0 * math.pi * ((int(shown.group(1)) % 2400) + float(shown.group(2))) / 2400.0
        check(abs(float(turned.group(1)) - want) < 0.01, f"and turned by the game time alone: {turned.group(1)} rad "
              f"against {want:.3f} at game time {shown.group(1)} + {shown.group(2)}")
    else:
        check(False, "third person: /voidcraftsky reported a frame and Gaia's turn")
    after_pixels = re.findall(r"PIXELS after-reload .*litFraction=([0-9.]+)", log)
    check(bool(after_pixels) and float(after_pixels[-1]) > 0.0005, "and the frame after the reload is not blank")

    shots = client_dir / "screenshots"
    kept = sorted(p.name for p in shots.glob("*.png")) if shots.is_dir() else []
    check(len(kept) >= 10, f"{len(kept)} screenshots were taken")
    if args.keep and kept:
        target = ROOT / "verification/issue-40-planets/live" / args.tag
        target.mkdir(parents=True, exist_ok=True)
        try:
            from PIL import Image
        except ImportError:
            Image = None
        for name in kept:
            if Image is None:
                shutil.copy(shots / name, target / name)
                continue
            # 960-pixel JPEGs, as every other visual record here keeps them: the full frames are a megabyte each.
            with Image.open(shots / name) as frame:
                frame = frame.convert("RGB")
                frame.resize((960, round(960 * frame.height / frame.width))).save(
                    target / (Path(name).stem + ".jpg"), quality=82)
    failed = [text for ok, text in results if not ok]
    summary = report / "summary.txt"
    summary.write_text("\n".join(("PASS " if ok else "FAIL ") + text for ok, text in results) + "\n")
    print(f"\n{len(results) - len(failed)} passed, {len(failed)} failed; evidence in {report}")
    return 1 if failed else 0


def finish_variant(report, args, client_dir):
    """A setting that turns detail down, through the real setting, on a real GPU.

    cap-disc (-Dvoidcraft.space.bodyDetail=disc): every planet and moon is its plain disc and no map is painted for it.
    cubes-off (-Dvoidcraft.space.cubeBodies=off): nothing is a cube, a star included, and no map is painted at all.
    """
    log = (report / "client.log").read_text(encoding="utf-8", errors="replace")
    name = args.scenario
    pixels = re.findall(rf"PIXELS {name}-home width=\d+ height=\d+ lit=\d+ litFraction=([0-9.]+) .*renderer=(.*)$",
                        log, re.M)
    check(bool(pixels) and "llvmpipe" not in pixels[-1][1].lower(), f"a real GPU drew the frame: {pixels[-1:]}")
    check(bool(pixels) and float(pixels[-1][0]) > 0.0005, "the frame is not blank")
    start = log.find(f"PLANET-WITNESS SKY {name} ")
    block = log[start:start + 12000] if start >= 0 else ""
    rows = re.findall(r"SKYINSPECT   (voidcraft:\S+) (\S+) rank \d+: ([0-9.]+) px across, (\w+), (\w+),", block)
    others = [row for row in rows if row[1] != "stellar"]
    stars = [row for row in rows if row[1] == "stellar"]
    check(len(others) >= 4, f"the sky presented {len(others)} planets and moons to inspect")
    maps = re.search(r"SKYINSPECT textures: (\d+) body maps held", block)
    culled = ("CULLED_OFF_SCREEN", "CULLED_OCCLUDED")
    if name == "cap-disc":
        # Culling comes first: a body outside the view is not drawn at all, so it reports its cull and still its tier.
        check(all(row[3] == "DISC" for row in others) and not any(row[4] == "CUBE" for row in others),
              f"every planet and moon is the disc tier, whatever its size, and none is drawn as a cube: "
              f"{[(r[0], r[2], r[3], r[4]) for r in others if r[3] != 'DISC' or r[4] == 'CUBE']}")
        capped = ("DISC_SMALL", "DISC_CAPPED")
        check(any(row[4] in capped for row in others) and all(row[4] in capped + culled for row in others),
              f"the ones in view are drawn as their plain disc: {sorted({r[4] for r in others})}")
        check(any(row[4] == "DISC_CAPPED" for row in others),
              "and a body big enough to be more says the setting capped it, not that it was small")
        check(stars and stars[0][3] == "FULL" and stars[0][4] == "STAR", f"the star is always whole ({stars[:1]})")
        check(maps and int(maps.group(1)) <= 1,
              f"no map was painted for a disc: {maps.group(1) if maps else 'none'} held (the star's alone)")
    else:
        check(all(row[4] in ("DISC_SETTING",) + culled for row in rows) and any(row[4] == "DISC_SETTING"
              for row in rows), f"with cube bodies off every body in view is its plain disc: "
              f"{sorted({r[4] for r in rows})}")
        check(maps and int(maps.group(1)) == 0, f"and no map is painted: {maps.group(1) if maps else 'none'} held")
    fps = re.search(r"FPS home ticks=(\d+) min=(\d+) mean=([0-9.]+) max=(\d+)", log)
    check(fps is not None, f"the frame rate was sampled at the same home view: {fps.group(0) if fps else 'none'}")
    if fps:
        print(f"FRAMERATE {name}: mean {fps.group(3)} fps = {1000.0 / float(fps.group(3)):.3f} ms a frame "
              f"(vsync off, 1600x900)")
    pass_ms = sorted(float(m) for m in re.findall(r"celestial pass ([0-9.]+) ms", log))
    if pass_ms:
        print(f"celestial pass CPU time over {len(pass_ms)} printed frames: median {pass_ms[len(pass_ms) // 2]:.3f} ms")
    problems = re.findall(r"/(?:WARN|ERROR)\] \(voidcraft/space-sky\) (.*)", log)
    check(not problems, f"no space-sky warning or error ({problems[:2]})")
    failed = [text for ok, text in results if not ok]
    (report / "summary.txt").write_text("\n".join(("PASS " if ok else "FAIL ") + text for ok, text in results) + "\n")
    print(f"\n{len(results) - len(failed)} passed, {len(failed)} failed; evidence in {report}")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
