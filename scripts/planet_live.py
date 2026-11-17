"""Shared process plumbing for Issue #39's planet transition live rig (scripts/planet-transition-smoke.py).

A dedicated server started by ``./gradlew runServer`` in a fresh world under ``run/``, driven through its console's
standard input, with every line of its output kept in one log the judge reads afterwards. Nothing here decides a
result; it starts, feeds and stops processes and waits for lines.
"""

from __future__ import annotations

import os
import re
import signal
import socket
import subprocess
import threading
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RUN = ROOT / "run"


def free_port() -> int:
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        return probe.getsockname()[1]


class Server:
    """One dedicated server process and its console."""

    def __init__(self, world: str, log: Path, port: int, extra_jvm: list[str] | None = None):
        self.world = world
        self.log = log
        self.port = port
        self.extra_jvm = extra_jvm or []
        self.process: subprocess.Popen | None = None
        self.lines: list[str] = []
        self._lock = threading.Lock()

    def write_properties(self, fresh: bool) -> None:
        RUN.mkdir(parents=True, exist_ok=True)
        (RUN / "eula.txt").write_text("eula=true\n")
        if fresh:
            import shutil
            shutil.rmtree(RUN / self.world, ignore_errors=True)
        (RUN / "server.properties").write_text(
            f"level-name={self.world}\nlevel-type=minecraft\\:flat\ngenerate-structures=false\n"
            "spawn-npcs=false\nspawn-animals=false\nspawn-monsters=false\nview-distance=6\n"
            "simulation-distance=4\nmax-players=4\nonline-mode=false\nsync-chunk-writes=true\n"
            f"enable-status=false\nserver-ip=127.0.0.1\nserver-port={self.port}\nspawn-protection=0\n")

    def start(self) -> None:
        args = ["./gradlew", "runServer", "--no-daemon", "--offline", "--console=plain",
                "-Dvoidcraft.devCommands=true", *self.extra_jvm]
        self.log.parent.mkdir(parents=True, exist_ok=True)
        handle = self.log.open("a", encoding="utf-8")
        handle.write(f"\n==== start {time.strftime('%H:%M:%S')} {' '.join(args)}\n")
        handle.flush()
        self.process = subprocess.Popen(args, cwd=ROOT, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                        stderr=subprocess.STDOUT, text=True, bufsize=1, start_new_session=True)

        def pump() -> None:
            assert self.process and self.process.stdout
            for line in self.process.stdout:
                handle.write(line)
                handle.flush()
                with self._lock:
                    self.lines.append(line.rstrip("\n"))
            handle.close()

        threading.Thread(target=pump, daemon=True).start()

    def send(self, command: str) -> None:
        assert self.process and self.process.stdin
        with self.log.open("a", encoding="utf-8") as handle:
            handle.write(f">>> {command}\n")
        try:
            self.process.stdin.write(command + "\n")
            self.process.stdin.flush()
        except (BrokenPipeError, OSError):
            pass  # The server stopped itself (a quarantine halts it); its log already says why.

    def mark(self) -> int:
        with self._lock:
            return len(self.lines)

    def wait(self, pattern: str, timeout: float, since: int = 0) -> re.Match | None:
        compiled = re.compile(pattern)
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            with self._lock:
                window = self.lines[since:]
            for line in window:
                found = compiled.search(line)
                if found:
                    return found
            if self.process and self.process.poll() is not None:
                with self._lock:
                    window = self.lines[since:]
                for line in window:
                    found = compiled.search(line)
                    if found:
                        return found
                return None
            time.sleep(0.25)
        return None

    def ask(self, command: str, pattern: str, timeout: float = 20) -> re.Match | None:
        since = self.mark()
        self.send(command)
        return self.wait(pattern, timeout, since)

    def stop(self, timeout: float = 120) -> int:
        if not self.process:
            return 0
        if self.process.poll() is None:
            try:
                self.send("stop")
            except (BrokenPipeError, OSError):
                pass
            try:
                self.process.wait(timeout)
            except subprocess.TimeoutExpired:
                self.kill()
        return self.process.returncode

    def kill(self) -> None:
        """SIGKILL the Minecraft server JVM itself first (no shutdown hook, so no save), then Gradle's group.

        Gradle forks a single-use daemon outside this process group; killing only the group can leave the server
        JVM alive with nowhere to log, or let it run its shutdown hooks and save the world, which would not be a
        crash. The dev launch marks the server JVM with -Dfabric.dli.env=server, and only one runs at a time here.
        """
        subprocess.run(["pkill", "-KILL", "-f", "fabric.dli.env=server"], check=False)
        if self.process and self.process.poll() is None:
            os.killpg(os.getpgid(self.process.pid), signal.SIGKILL)
            self.process.wait(30)
        deadline = time.monotonic() + 60
        while time.monotonic() < deadline:
            alive = subprocess.run(["pgrep", "-f", "fabric.dli.env=server"], capture_output=True).returncode == 0
            if not alive:
                with self.log.open("a", encoding="utf-8") as handle:
                    handle.write(f"==== server JVM gone after SIGKILL {time.strftime('%H:%M:%S')}\n")
                return
            time.sleep(0.5)
        raise SystemExit("FAIL: the server JVM survived SIGKILL")

    def alive(self) -> bool:
        return bool(self.process) and self.process.poll() is None
