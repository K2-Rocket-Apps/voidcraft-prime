"""Shared helpers for the Issue #415 experiments: boot the packaged probe server, send it console
commands, read its log, and override the dimension type of voidcraft:space with a world datapack.

Nothing here touches the source tree. Every run directory lives under build/h415/runs/.
"""
import atexit
import json
import os
import re
import shutil
import signal
import socket
import subprocess
import sys
import time

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
# H415_HOME relocates everything the harness writes and reads (the probe server, the runs, the shared caches), so the
# same scripts can be copied to another host: the packaged probe server is build/h415/server.
HOME = os.environ.get("H415_HOME", os.path.join(ROOT, "build", "h415"))
PROBE_SERVER = os.path.join(HOME, "server")
RUNS = os.path.join(HOME, "runs")
# A copy of data/voidcraft/dimension_type/space.json as shipped at slice 1's head (a99b2040), so the scripts run on a
# host without the source tree. test_shipped_copy() compares it with the tree's own file when there is one.
SHIPPED_TYPE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "shipped-dimension-type.json")
TREE_TYPE = os.path.join(ROOT, "modules", "voidcraft-bootstrap", "src", "main", "resources", "data", "voidcraft",
                         "dimension_type", "space.json")
if not os.environ.get("JAVA_HOME"):
    sys.exit("h415: set JAVA_HOME to a JDK 17 installation (it has no default: there is no safe guess)")
JAVA = os.path.join(os.environ["JAVA_HOME"], "bin", "java")
JCMD = os.path.join(os.environ["JAVA_HOME"], "bin", "jcmd")


def free_port():
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        return probe.getsockname()[1]


def prepare_run(name, level="world", view_distance=4, simulation_distance=4, fresh=True, seed="415", extra_props=None,
                server_dir=None):
    """Create (or reuse) a run directory with the probe jar, the launcher, an accepted EULA and properties."""
    run = os.path.join(RUNS, name)
    if fresh and os.path.exists(run):
        shutil.rmtree(run)
    os.makedirs(run, exist_ok=True)
    mods = os.path.join(run, "mods")
    if os.path.lexists(mods) and server_dir is not None:
        os.unlink(mods)
    if not os.path.lexists(mods):
        os.symlink(os.path.join(server_dir or PROBE_SERVER, "mods"), mods)
    for shared in ("libraries", "versions", ".fabric"):
        # The launcher's downloaded server jar, its libraries and the remapped mod jars are the same for every
        # run, so they are kept once. Runs are sequential, so sharing them is safe.
        target = os.path.join(HOME, "shared", shared)
        os.makedirs(target, exist_ok=True)
        link = os.path.join(run, shared)
        if not os.path.lexists(link):
            os.symlink(target, link)
    launcher = os.path.join(run, "fabric-server-launch.jar")
    if not os.path.exists(launcher):
        shutil.copy(os.path.join(PROBE_SERVER, "fabric-server-launch.jar"), launcher)
    with open(os.path.join(run, "eula.txt"), "w") as handle:
        handle.write("eula=true\n")
    write_properties(run, level, view_distance, simulation_distance, seed, extra_props or {})
    return run


def write_properties(run, level, view_distance, simulation_distance, seed, extra):
    props = {
        "level-name": level,
        "level-seed": seed,
        "level-type": "minecraft\\:flat",
        "generate-structures": "false",
        "spawn-npcs": "false",
        "spawn-animals": "false",
        "spawn-monsters": "false",
        "view-distance": str(view_distance),
        "simulation-distance": str(simulation_distance),
        "max-players": "2",
        "online-mode": "false",
        "enforce-secure-profile": "false",
        "enable-status": "false",
        "server-ip": "127.0.0.1",
        "server-port": str(free_port()),
        "gamemode": "creative",
        "spawn-protection": "0",
        # the earlier runs used the server default (true); a shared host sets H415_SYNC_CHUNK_WRITES=false so a save does not fsync every chunk
        "sync-chunk-writes": os.environ.get("H415_SYNC_CHUNK_WRITES", "true"),
    }
    props.update(extra)
    with open(os.path.join(run, "server.properties"), "w") as handle:
        for key, value in props.items():
            handle.write("%s=%s\n" % (key, value))


def read_properties(run):
    props = {}
    for line in open(os.path.join(run, "server.properties")):
        if "=" in line:
            key, value = line.rstrip("\n").split("=", 1)
            props[key] = value
    return props


def test_shipped_copy():
    """True when the copy of the shipped dimension type matches the source tree's (or there is no tree)."""
    return (not os.path.exists(TREE_TYPE)) or json.load(open(TREE_TYPE)) == json.load(open(SHIPPED_TYPE))


def set_dimension_type(run, level, min_y=None, height=None, logical_height=None):
    """Override voidcraft:space's dimension type with a world datapack. With min_y and height both None the
    pack is removed, which leaves exactly what the mod's jar ships (min_y -64, height 384)."""
    pack = os.path.join(run, level, "datapacks", "h415")
    if min_y is None and height is None:
        shutil.rmtree(pack, ignore_errors=True)
        return None
    shipped = json.load(open(SHIPPED_TYPE))
    shipped["min_y"] = min_y
    shipped["height"] = height
    shipped["logical_height"] = height if logical_height is None else logical_height
    target = os.path.join(pack, "data", "voidcraft", "dimension_type")
    os.makedirs(target, exist_ok=True)
    with open(os.path.join(pack, "pack.mcmeta"), "w") as handle:
        json.dump({"pack": {"pack_format": 15, "description": "Issue 415 dimension type override"}}, handle)
    with open(os.path.join(target, "space.json"), "w") as handle:
        json.dump(shipped, handle, indent=2)
    return shipped


ALL_SERVERS = []


def kill_all():
    """Never leave a server JVM behind, whatever happened to the script that started it."""
    for server in ALL_SERVERS:
        server.kill()


atexit.register(kill_all)


class Server:
    """One dedicated-server JVM driven through its console."""

    def __init__(self, run, heap=None, jvm_extra=(), label=None, props=("-Dh415.probe=true", "-Dvoidcraft.devCommands=true")):
        self.run = run
        heap = heap or os.environ.get("H415_HEAP", "4G")
        self.heap = heap
        self.label = label or os.path.basename(run)
        self.log_path = os.path.join(run, "server-%d.log" % int(time.time() * 1000))
        self.proc = None
        self.jvm = ["-Xms" + heap, "-Xmx" + heap, "-Djava.awt.headless=true"] + list(props) + list(jvm_extra)

    def start(self, timeout=420):
        self.log = open(self.log_path, "wb")
        self.proc = subprocess.Popen([JAVA] + self.jvm + ["-jar", "fabric-server-launch.jar", "nogui"], cwd=self.run,
                                     stdin=subprocess.PIPE, stdout=self.log, stderr=subprocess.STDOUT)
        ALL_SERVERS.append(self)
        self.wait_for(r'For help, type "help"', timeout, start=0)
        return self

    @property
    def pid(self):
        return self.proc.pid

    def text(self):
        with open(self.log_path, "rb") as handle:
            return handle.read().decode("utf-8", "replace")

    def mark(self):
        return os.path.getsize(self.log_path)

    def cmd(self, text):
        self.proc.stdin.write((text + "\n").encode())
        self.proc.stdin.flush()

    def wait_for(self, pattern, timeout=120, start=None):
        """Wait until a line matching pattern appears after offset `start` (default: now). Returns the match."""
        offset = self.mark() if start is None else start
        compiled = re.compile(pattern)
        deadline = time.time() + timeout
        while time.time() < deadline:
            data = self.text().encode()[offset:].decode("utf-8", "replace")
            found = compiled.search(data)
            if found:
                return found
            if self.proc.poll() is not None:
                raise RuntimeError("server exited (%s) while waiting for %r" % (self.proc.returncode, pattern))
            time.sleep(0.2)
        raise TimeoutError("timed out waiting for %r\n--- tail ---\n%s" % (pattern, self.text()[-3000:]))

    def ask(self, command, pattern, timeout=120):
        """Send a console command and return the first match of pattern in the log after it."""
        offset = self.mark()
        self.cmd(command)
        return self.wait_for(pattern, timeout, start=offset)

    def probe(self, command, tag, timeout=300):
        """Send an h415 command and return the key=value fields of its H415 <TAG> line."""
        found = self.ask("h415 " + command, r"H415 " + tag + r"[^\n]*", timeout)
        return fields(found.group(0))

    def jcmd(self, *args):
        return subprocess.run([JCMD, str(self.pid)] + list(args), capture_output=True, text=True, timeout=120).stdout

    def stop(self, timeout=180):
        if self.proc is None or self.proc.poll() is not None:
            return
        self.cmd("stop")
        try:
            self.proc.wait(timeout=timeout)
        except subprocess.TimeoutExpired:
            self.proc.kill()
            self.proc.wait()
        self.log.close()

    def kill(self):
        """A crash: no save, no shutdown hooks."""
        if self.proc is not None and self.proc.poll() is None:
            self.proc.kill()
            self.proc.wait()
            self.log.close()
        if self in ALL_SERVERS and self.proc is not None and self.proc.poll() is not None:
            ALL_SERVERS.remove(self)


def fields(line):
    out = {}
    for token in re.findall(r"(\w+)=(\[[^\]]*\]|\S+)", line):
        out[token[0]] = token[1]
    return out


def as_int(value):
    return int(value) if value is not None else None


def region_bytes(run, level="world"):
    """Sum and count of the region files of voidcraft:space, and of the entity and poi files beside them."""
    out = {}
    base = os.path.join(run, level, "dimensions", "voidcraft", "space")
    for sub in ("region", "entities", "poi"):
        total, count = 0, 0
        path = os.path.join(base, sub)
        if os.path.isdir(path):
            for name in os.listdir(path):
                if name.endswith(".mca"):
                    total += os.path.getsize(os.path.join(path, name))
                    count += 1
        out[sub] = {"bytes": total, "files": count}
    return out


def load_average():
    return open("/proc/loadavg").read().split()[:3]


def host_summary():
    cpu = ""
    for line in open("/proc/cpuinfo"):
        if line.startswith("model name"):
            cpu = line.split(":", 1)[1].strip()
            break
    mem = ""
    for line in open("/proc/meminfo"):
        if line.startswith("MemTotal"):
            mem = line.split(":", 1)[1].strip()
            break
    java = subprocess.run([JAVA, "-version"], capture_output=True, text=True).stderr.splitlines()[0]
    return {"cpu": cpu, "cores": os.cpu_count(), "memTotal": mem, "java": java,
            "kernel": os.uname().release, "loadAverageAtStart": load_average()}


def log(message):
    print(message, file=sys.stderr, flush=True)


class Client:
    """One real development client under Xvfb, joined to a server. Software rendering: no frame time from it
    means anything, and none is recorded by these scripts."""

    def __init__(self, run, display, port, render_distance=8, username="H415", heap="3G"):
        self.run, self.display, self.port = run, display, port
        self.render_distance, self.username, self.heap = render_distance, username, heap
        self.dir = os.path.join(run, "client")
        self.xvfb = None
        self.launcher = None

    def start(self):
        os.makedirs(self.dir, exist_ok=True)
        with open(os.path.join(self.dir, "options.txt"), "w") as handle:
            handle.write("onboardAccessibility:false\npauseOnLostFocus:false\nguiScale:2\nrenderDistance:%d\n"
                         "narrator:0\ntutorialStep:none\nmaxFps:30\n" % self.render_distance)
        self.xvfb = subprocess.Popen(["Xvfb", self.display, "-screen", "0", "1280x720x24", "-nolisten", "tcp"],
                                     stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        time.sleep(2)
        env = dict(os.environ, DISPLAY=self.display)
        self.log = open(os.path.join(self.dir, "client.log"), "wb")
        self.launcher = subprocess.Popen(
            ["./gradlew", "runClient", "--no-daemon", "--console=plain", "-Dvoidcraft.runHeap=" + self.heap,
             "--args=--gameDir %s --width 1280 --height 720 --username %s --quickPlayMultiplayer 127.0.0.1:%s"
             % (self.dir, self.username, self.port)],
            cwd=ROOT, env=env, stdout=self.log, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL,
            preexec_fn=os.setsid)
        return self

    def pid(self):
        out = subprocess.run(["ps", "-eo", "pid=,args="], capture_output=True, text=True).stdout
        for line in out.splitlines():
            if "-Dfabric.dli.env=client" in line and ROOT in line:
                return int(line.split()[0])
        return None

    def jcmd(self, *args):
        return subprocess.run([JCMD, str(self.pid())] + list(args), capture_output=True, text=True,
                              timeout=180).stdout

    def stop(self):
        try:
            if self.launcher is not None:
                os.killpg(os.getpgid(self.launcher.pid), signal.SIGTERM)
        except ProcessLookupError:
            pass
        pid = self.pid()
        if pid:
            try:
                os.kill(pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
        time.sleep(3)
        if self.xvfb is not None:
            self.xvfb.kill()
        if getattr(self, "log", None):
            self.log.close()
