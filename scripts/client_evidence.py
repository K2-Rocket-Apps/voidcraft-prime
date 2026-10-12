#!/usr/bin/env python3
"""Run a temporary Java client evidence harness and preserve the user's run state."""

from __future__ import annotations

import argparse
import datetime as dt
import functools
import hashlib
import json
import os
import platform
import re
import shutil
import signal
import subprocess
import sys
import tempfile
import time
import uuid
from dataclasses import dataclass
from pathlib import Path
from typing import Callable, Mapping, Sequence

DEFAULT_PACKAGE = "dev.voidcraft.adapter.fabric.client.audit"
DEFAULT_CLASS = "BlockRenderAudit"
DEFAULT_IMPORT_ANCHOR = "import net.fabricmc.api.ClientModInitializer;\n"
DEFAULT_REGISTER_ANCHOR = "        ThrusterLoopClient.registerAll();\n"
DEFAULT_OPTIONS = (
    "onboardAccessibility:false\npauseOnLostFocus:false\nguiScale:2\nrenderDistance:12\n"
    "simulationDistance:12\nenableVsync:false\nmaxFps:260\ngraphicsMode:1\nao:true\n"
    "mipmapLevels:4\nnarrator:0\n"
)
FIXED_SHOTS = (
    "gallery-overview", "section-close", "section-medium", "section-far",
    "section-night", "scene-interior", "scene-exterior", "scene-worst",
)
SCENES = ("interior", "exterior", "worst")
CLIENT_ROOT = Path("modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client")


class EvidenceError(RuntimeError):
    """The client evidence run did not satisfy its capture contract."""


@dataclass(frozen=True)
class AuditMarkers:
    blocks: tuple[str, ...]
    frames: tuple[str, ...]
    renderers: tuple[str, ...]
    done: bool
    failed: tuple[str, ...]
    shots: tuple[str, ...]


def build_command(root: Path, platform_name: str | None = None) -> list[str]:
    """Return the Gradle wrapper invocation as an argument vector (never a shell string)."""
    platform_name = platform_name or platform.system()
    if platform_name.casefold().startswith("win"):
        wrapper_jar = root / "gradle/wrapper/gradle-wrapper.jar"
        if not wrapper_jar.is_file():
            raise EvidenceError(f"Gradle wrapper jar is missing: {wrapper_jar}")
        # CreateProcess cannot launch .bat files with shell=False, so invoke the
        # checked-in wrapper's Java entry point directly to retain an argv-only launch.
        return [
            _java_executable(), "-classpath", str(wrapper_jar),
            "org.gradle.wrapper.GradleWrapperMain", "runClient", "--no-daemon", "--console=plain",
        ]
    wrapper = root / "gradlew"
    if not wrapper.is_file():
        raise EvidenceError(f"Gradle wrapper is missing: {wrapper}")
    return [str(wrapper), "runClient", "--no-daemon", "--console=plain"]


def _hidden_process_kwargs(platform_name: str) -> dict[str, object]:
    if not platform_name.casefold().startswith("win"):
        return {"start_new_session": True}
    startup = subprocess.STARTUPINFO()
    startup.dwFlags |= subprocess.STARTF_USESHOWWINDOW
    startup.wShowWindow = subprocess.SW_HIDE
    return {"creationflags": subprocess.CREATE_NO_WINDOW | subprocess.CREATE_NEW_PROCESS_GROUP, "startupinfo": startup}


def _run_hidden(command: Sequence[str], timeout: float = 10) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        list(command), check=False, capture_output=True, text=True, encoding="utf-8",
        errors="replace", timeout=timeout, shell=False,
        **_hidden_process_kwargs(platform.system()),
    )


def _java_executable() -> str:
    java = Path(os.environ.get("JAVA_HOME", "")) / "bin" / ("java.exe" if os.name == "nt" else "java")
    command = str(java) if java.is_file() else shutil.which("java")
    if not command:
        raise EvidenceError("JDK 17 is required, but java was not found on PATH or under JAVA_HOME")
    return command


def _require_java17() -> str:
    result = _run_hidden([_java_executable(), "-version"])
    version_text = result.stderr + result.stdout
    match = re.search(r'version "([0-9]+)(?:\.|\")', version_text)
    if result.returncode or not match or match.group(1) != "17":
        found = match.group(1) if match else "unknown"
        raise EvidenceError(f"JDK 17 is required (found Java {found})")
    return version_text.splitlines()[0] if version_text.splitlines() else "Java 17"


def _inside(path: Path, boundary: Path) -> bool:
    try:
        path.resolve(strict=False).relative_to(boundary.resolve(strict=False))
        return True
    except ValueError:
        return False


def _assert_owned(path: Path, boundary: Path) -> None:
    if not _inside(path, boundary):
        raise EvidenceError(f"Refusing to modify a path outside the managed directory: {path}")
    if path.is_symlink():
        raise EvidenceError(f"Refusing to replace a symlink at a managed path: {path}")


def _validate_java_names(package_name: str, class_name: str) -> None:
    if not re.fullmatch(r"[A-Za-z_$][\w$]*(?:\.[A-Za-z_$][\w$]*)*", package_name):
        raise EvidenceError(f"Invalid Java package name: {package_name!r}")
    if not re.fullmatch(r"[A-Za-z_$][\w$]*", class_name):
        raise EvidenceError(f"Invalid Java class name: {class_name!r}")


def _remove_owned(path: Path, boundary: Path) -> None:
    if not path.exists() and not path.is_symlink():
        return
    if path.is_symlink():
        if not _inside(path.parent, boundary):
            raise EvidenceError(f"Refusing to unlink a symlink outside the managed directory: {path}")
        path.unlink()
        return
    _assert_owned(path, boundary)
    if path.is_dir():
        shutil.rmtree(path)
    else:
        path.unlink()


def _stage_java(
    harness: Path, destination: Path, bootstrap: Path, package_name: str,
    class_name: str, import_anchor: str, register_anchor: str,
) -> bytes:
    _validate_java_names(package_name, class_name)
    source = harness.read_bytes()
    try:
        body = source.decode("utf-8")
    except UnicodeDecodeError as exc:
        raise EvidenceError("Harness source must be UTF-8") from exc
    package_match = re.search(r"(?m)^\s*package\s+([\w.]+)\s*;", body)
    class_match = re.search(r"\b(?:class|record|interface|enum)\s+([A-Za-z_$][\w$]*)\b", body)
    if not package_match or package_match.group(1) != package_name:
        raise EvidenceError(f"Harness package does not match --package {package_name!r}")
    if not class_match or class_match.group(1) != class_name:
        raise EvidenceError(f"Harness class does not match --class-name {class_name!r}")
    original = bootstrap.read_bytes()
    try:
        text = bootstrap.read_text(encoding="utf-8")
    except UnicodeDecodeError as exc:
        raise EvidenceError("Client bootstrap must be UTF-8") from exc
    import_line = f"import {package_name}.{class_name};\n"
    if import_line not in text:
        if import_anchor not in text:
            raise EvidenceError("client bootstrap import anchor is missing")
        text = text.replace(import_anchor, import_line + import_anchor, 1)
    register_line = f"        {class_name}.register();\n"
    if register_line not in text:
        if register_anchor not in text:
            raise EvidenceError("client bootstrap registration anchor is missing")
        text = text.replace(register_anchor, register_anchor + register_line, 1)
    destination.parent.mkdir(parents=True, exist_ok=True)
    if destination.exists() or destination.is_symlink():
        raise EvidenceError(f"Refusing to overwrite an existing temporary harness: {destination}")
    destination.write_bytes(source)
    bootstrap.write_bytes(text.encode("utf-8"))
    return original


def _parse_markers(log_text: str, marker_tag: str = "BLOCKAUDIT") -> AuditMarkers:
    blocks: list[str] = []
    frames: list[str] = []
    renderers: list[str] = []
    failures: list[str] = []
    done = False
    shots: list[str] = []
    for line in log_text.splitlines():
        position = line.find(marker_tag)
        if position < 0:
            continue
        record = line[position + len(marker_tag):].strip()
        if record == "DONE":
            done = True
        elif record.startswith("FAILED"):
            failures.append(record)
        elif re.match(r"^blocks\s+\d+\s+\S", record):
            blocks = [record.split(None, 2)[2]]
        elif record.startswith("FRAMES "):
            frames.append(record)
        elif record.startswith("host renderer="):
            renderers.append(record)
        elif record.startswith("SHOT ") or (marker_tag == "BLOCKAUDIT" and record.startswith("shot ")):
            shot_fields = record[5:].split(maxsplit=1)
            shot_name = shot_fields[0] if shot_fields else ""
            if shot_name.startswith(("bytes=", "path=")):
                shot_name = ""
            shots.append(shot_name)
    names = tuple(name for line in blocks for name in line.split(",") if name)
    return AuditMarkers(names, tuple(frames), tuple(renderers), done, tuple(failures), tuple(shots))


def _validate_markers(
    log_text: str, expected_renderer: str | None, *, marker_tag: str = "BLOCKAUDIT",
    expected_shots: Sequence[str] = (), required_scenes: Sequence[str] = (),
) -> tuple[AuditMarkers, tuple[str, ...]]:
    markers = _parse_markers(log_text, marker_tag)
    if markers.failed:
        raise EvidenceError("Harness reported failure: " + "; ".join(markers.failed))
    if not markers.done:
        raise EvidenceError(f"Harness log does not contain {marker_tag} DONE")
    if marker_tag == "BLOCKAUDIT":
        if not markers.blocks:
            raise EvidenceError("Harness did not list the registered voidcraft blocks")
        scenes = (*SCENES, *required_scenes)
        for scene in scenes:
            if not any(f"scene={scene} " in frame and "settled=true" in frame for frame in markers.frames):
                raise EvidenceError(f"Harness has no settled frame sample for scene {scene}")
    if "Missing textures in model voidcraft:" in log_text:
        raise EvidenceError("Minecraft logged a missing texture for a voidcraft model")
    if expected_renderer:
        actual = "\n".join(markers.renderers)
        if expected_renderer.casefold() not in actual.casefold():
            raise EvidenceError(
                f"renderer marker did not contain expected {expected_renderer!r}; "
                f"observed {actual or 'none'}"
            )
    if marker_tag == "BLOCKAUDIT":
        shots = [*FIXED_SHOTS, *(f"block-{name}" for name in markers.blocks)]
        for shot in expected_shots:
            if shot not in markers.shots:
                raise EvidenceError(f"Harness omitted required screenshot marker: {shot}")
        shots.extend(expected_shots)
    else:
        shots = list(dict.fromkeys(markers.shots))
        if not shots:
            raise EvidenceError("Harness did not record any screenshots")
    if any(not name for name in shots):
        raise EvidenceError("Harness reported a missing screenshot name")
    if any(not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_-]*", name) for name in shots):
        raise EvidenceError("Harness reported an unsafe screenshot name")
    missing = set(expected_shots) - set(shots)
    if missing:
        raise EvidenceError("Harness omitted required capture(s): " + ", ".join(sorted(missing)))
    return markers, tuple(shots)


def _capture_directory(output: Path) -> Path:
    output.mkdir(parents=True, exist_ok=True)
    stamp = dt.datetime.now(dt.timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    capture = output / f"capture-issue426-{stamp}-{uuid.uuid4().hex[:8]}"
    capture.mkdir()
    return capture


def _check_display(display: str, platform_name: str, environ: Mapping[str, str]) -> None:
    windows = platform_name.casefold().startswith("win")
    if display == "host" and not windows and not environ.get("DISPLAY"):
        raise EvidenceError("BLOCKAUDIT_DISPLAY=host requires a live DISPLAY on Linux")
    if display not in ("host", "xvfb"):
        raise EvidenceError("display must be 'host' or 'xvfb'")
    if display == "xvfb" and windows:
        raise EvidenceError("xvfb display mode is unavailable on Windows; use the native host display")


def _stop_child(process: subprocess.Popen[bytes], platform_name: str) -> None:
    if process.poll() is not None:
        return
    if platform_name.casefold().startswith("win"):
        taskkill = shutil.which("taskkill")
        if taskkill:
            try:
                _run_hidden([taskkill, "/PID", str(process.pid), "/T", "/F"])
            except subprocess.SubprocessError:
                pass
        if process.poll() is None:
            process.kill()
    else:
        try:
            os.killpg(process.pid, signal.SIGTERM)
            process.wait(timeout=3)
        except (ProcessLookupError, subprocess.TimeoutExpired):
            try:
                os.killpg(process.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
    try:
        process.wait(timeout=5)
    except subprocess.TimeoutExpired:
        process.kill()
        process.wait()


def _run_process(
    command: Sequence[str], root: Path, log_path: Path, timeout: float,
    platform_name: str, environ: Mapping[str, str], display: str,
    marker_tag: str = "BLOCKAUDIT",
    interactive_ready_prefix: str | None = None,
) -> None:
    child_env = dict(environ)
    child_env["BLOCKAUDIT_DISPLAY"] = display
    with log_path.open("wb") as log_file:
        process = subprocess.Popen(
            list(command), cwd=root, env=child_env, stdin=subprocess.DEVNULL,
            stdout=log_file, stderr=subprocess.STDOUT, shell=False,
            **_hidden_process_kwargs(platform_name),
        )
        deadline = time.monotonic() + timeout
        ready_seen = False
        try:
            while True:
                code = process.poll()
                if code is not None:
                    break
                try:
                    log_text = log_path.read_text(encoding="utf-8", errors="replace")
                except OSError:
                    log_text = ""
                if interactive_ready_prefix is not None and not ready_seen:
                    for line in log_text.splitlines():
                        position = line.find(marker_tag)
                        if position >= 0 and line[position:].strip().startswith(
                            f"{marker_tag} {interactive_ready_prefix}"
                        ):
                            print(line[position:].strip(), flush=True)
                            ready_seen = True
                            break
                if interactive_ready_prefix is not None and ready_seen:
                    if _failed_marker_seen(log_text, marker_tag):
                        _stop_child(process, platform_name)
                        return
                    try:
                        process.wait(timeout=0.1)
                    except subprocess.TimeoutExpired:
                        pass
                    continue
                terminal_marker = _terminal_marker_seen(log_text, marker_tag)
                if terminal_marker:
                    _stop_child(process, platform_name)
                    return
                remaining = deadline - time.monotonic()
                if remaining <= 0:
                    raise EvidenceError(f"client process timed out after {timeout:g} seconds")
                try:
                    process.wait(timeout=min(0.1, remaining))
                except subprocess.TimeoutExpired:
                    pass
        finally:
            _stop_child(process, platform_name)
    if code:
        raise EvidenceError(f"client process exited with code {code}; see {log_path}")
    if interactive_ready_prefix is not None and not ready_seen:
        raise EvidenceError(f"client exited before interactive ready marker; see {log_path}")


def _terminal_marker_seen(log_text: str, marker_tag: str) -> bool:
    for line in log_text.splitlines():
        position = line.find(marker_tag)
        if position < 0:
            continue
        record = line[position:].strip()
        if record == f"{marker_tag} DONE" or record.startswith(f"{marker_tag} FAILED"):
            return True
    return False


def _failed_marker_seen(log_text: str, marker_tag: str) -> bool:
    return any(
        line[line.find(marker_tag):].strip().startswith(f"{marker_tag} FAILED")
        for line in log_text.splitlines() if marker_tag in line
    )


def _git_head(root: Path, platform_name: str) -> str | None:
    git_entry = root / ".git"
    if not git_entry.exists():
        return None
    try:
        result = subprocess.run(
            ["git", "rev-parse", "HEAD"], cwd=root, check=False,
            capture_output=True, text=True, encoding="utf-8", errors="replace",
            timeout=5, shell=False, **_hidden_process_kwargs(platform_name),
        )
    except (OSError, subprocess.SubprocessError):
        return None
    revision = result.stdout.strip()
    if result.returncode or not re.fullmatch(r"[0-9a-fA-F]{40,64}", revision):
        return None
    return revision


def _preserve_attempt_evidence(
    capture: Path, run_root: Path, log_path: Path, marker_tag: str,
    preserve_all_screenshots: bool = False,
) -> None:
    if not log_path.is_file():
        return
    try:
        log_text = log_path.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return
    marker_lines = [
        line[line.find(marker_tag):].strip()
        for line in log_text.splitlines()
        if marker_tag in line
    ]
    frame_lines = [line for line in marker_lines if line.startswith(f"{marker_tag} FRAMES ")]
    (capture / "shots.txt").write_text("\n".join(marker_lines) + "\n", encoding="utf-8")
    (capture / "frames.txt").write_text("\n".join(frame_lines) + "\n", encoding="utf-8")

    screenshot_names: set[str] = set()
    for line in marker_lines:
        if marker_tag == "BLOCKAUDIT":
            match = re.search(r"Saved screenshot as ([^\s)]+)", line)
            if match:
                name_match = re.fullmatch(r"([A-Za-z0-9][A-Za-z0-9_-]*)\.png", match.group(1))
                if name_match:
                    screenshot_names.add(name_match.group(1))
        elif line.startswith(f"{marker_tag} SHOT "):
            fields = line[len(marker_tag) + len(" SHOT "):].split(maxsplit=1)
            if fields and re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_-]*", fields[0]):
                screenshot_names.add(fields[0])

    if preserve_all_screenshots:
        screenshots = run_root / "screenshots"
        if screenshots.is_dir() and not screenshots.is_symlink():
            for source in screenshots.iterdir():
                if (source.is_file() and not source.is_symlink()
                        and source.suffix.casefold() == ".png"
                        and re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_.-]*\.png", source.name)
                        and source.stat().st_size > 0):
                    try:
                        _assert_owned(source, run_root)
                        shutil.copy2(source, capture / source.name)
                    except (EvidenceError, OSError):
                        continue

    for name in sorted(screenshot_names):
        source = run_root / "screenshots" / f"{name}.png"
        if not source.is_file() or source.stat().st_size == 0:
            continue
        try:
            _assert_owned(source, run_root)
            shutil.copy2(source, capture / f"{name}.png")
        except (EvidenceError, OSError):
            continue


def _serialize_tree_capture(function: Callable[..., Path]) -> Callable[..., Path]:
    @functools.wraps(function)
    def wrapped(*args: object, **kwargs: object) -> Path:
        tree = kwargs.get("tree")
        if tree is None:
            raise TypeError("run_capture requires the tree keyword argument")
        root = Path(tree).resolve(strict=True)
        lock_path = root / ".client-evidence.lock"
        token = uuid.uuid4().hex.encode("ascii")
        try:
            descriptor = os.open(lock_path, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
        except FileExistsError as exc:
            raise EvidenceError(f"another client evidence capture holds {lock_path}") from exc
        try:
            os.write(descriptor, token)
        except BaseException:
            os.close(descriptor)
            if lock_path.exists() and lock_path.read_bytes() == token:
                lock_path.unlink()
            raise
        try:
            return function(*args, **kwargs)
        finally:
            os.close(descriptor)
            if lock_path.exists() and lock_path.read_bytes() == token:
                lock_path.unlink()

    return wrapped


@_serialize_tree_capture
def run_capture(
    *, tree: Path | str, harness: Path | str, output: Path | str,
    package_name: str = DEFAULT_PACKAGE, class_name: str = DEFAULT_CLASS,
    import_anchor: str = DEFAULT_IMPORT_ANCHOR, register_anchor: str = DEFAULT_REGISTER_ANCHOR,
    timeout: float = 3600, display: str | None = None, expected_renderer: str | None = None,
    command_builder: Callable[[Path], Sequence[str]] = build_command,
    platform_name: str | None = None, environ: Mapping[str, str] | None = None, check_java: bool = True,
    marker_tag: str = "BLOCKAUDIT", world_name: str = "block-render-audit",
    expected_shots: Sequence[str] = (),
    required_scenes: Sequence[str] = (),
    interactive: bool = False, interactive_ready_prefix: str | None = None,
) -> Path:
    """Run one capture and return a unique evidence directory beneath ``output``."""
    root = Path(tree).resolve(strict=True)
    _validate_java_names(package_name, class_name)
    if not re.fullmatch(r"[A-Z][A-Z0-9_]*", marker_tag):
        raise EvidenceError("Invalid harness marker tag")
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_-]*", world_name):
        raise EvidenceError("Invalid managed capture world name")
    if interactive and (not interactive_ready_prefix or not re.fullmatch(
            r"REVIEW_READY world=[A-Za-z0-9][A-Za-z0-9_-]* ", interactive_ready_prefix)):
        raise EvidenceError("Interactive review requires a valid REVIEW_READY world prefix")
    harness_path = Path(harness).resolve(strict=True)
    if not harness_path.is_file():
        raise EvidenceError(f"harness is not a file: {harness_path}")
    output_root = Path(output).resolve(strict=False)
    if _inside(output_root, root / "run"):
        raise EvidenceError("output must be outside the Minecraft run directory")
    platform_name = platform_name or platform.system()
    process_env = dict(os.environ if environ is None else environ)
    display = display or process_env.get("BLOCKAUDIT_DISPLAY") or (
        "host" if platform_name.casefold().startswith("win") else "xvfb"
    )
    expected_renderer = expected_renderer or process_env.get("BLOCKAUDIT_EXPECT_RENDERER") or None
    _check_display(display, platform_name, process_env)
    java_version = _require_java17() if check_java else "Java version check skipped by caller"
    command = list(command_builder(root))
    if display == "xvfb":
        xvfb = shutil.which("xvfb-run")
        if not xvfb:
            raise EvidenceError("xvfb-run is required for xvfb display mode")
        command = [xvfb, "-a", "--server-args=-screen 0 1280x720x24", *command]

    client_root = root / CLIENT_ROOT
    bootstrap = client_root / "VoidcraftClientBootstrap.java"
    capture = _capture_directory(output_root)
    run_root = root / "run"
    _assert_owned(run_root, root)
    run_existed = run_root.exists()
    run_root.mkdir(parents=True, exist_ok=True)
    backup_root = Path(tempfile.mkdtemp(prefix=".client-evidence-backup-", dir=run_root))
    _assert_owned(backup_root, run_root)
    backup_paths: list[tuple[Path, Path]] = []
    original_bootstrap: bytes | None = None
    saves_root = run_root / "saves"
    saves_existed = saves_root.exists()
    source_root = root / "modules/voidcraft-adapter-fabric-client/src/main/java"
    dest_dir = source_root / Path(*package_name.split("."))
    destination = dest_dir / f"{class_name}.java"
    _assert_owned(source_root, root)
    _assert_owned(destination, source_root)
    dest_dir_existed = dest_dir.exists()
    backed_up_harness = False
    destination_managed = False
    launch_started = False
    managed_touched: set[Path] = set()

    def stash(path: Path, name: str) -> None:
        _assert_owned(path, run_root)
        if path.exists():
            saved = backup_root / name
            os.replace(path, saved)
            backup_paths.append((path, saved))
            managed_touched.add(path)

    try:
        if not bootstrap.is_file() or bootstrap.is_symlink():
            raise EvidenceError(f"client bootstrap is missing or not a regular file: {bootstrap}")
        _assert_owned(client_root, root)
        if destination.exists() or destination.is_symlink():
            _assert_owned(destination, source_root)
            os.replace(destination, backup_root / "original-harness.java")
            backed_up_harness = True
            destination_managed = True
        original_bootstrap = bootstrap.read_bytes()
        destination_managed = True
        _stage_java(harness_path, destination, bootstrap, package_name, class_name, import_anchor, register_anchor)
        harness_sha256 = hashlib.sha256(destination.read_bytes()).hexdigest()
        asset_index = root / "modules/voidcraft-client/src/main/resources/assets/voidcraft/asset_pipeline_index.json"
        asset_index_sha256 = (
            hashlib.sha256(asset_index.read_bytes()).hexdigest() if asset_index.is_file() else None
        )
        git_revision = _git_head(root, platform_name)
        stash(run_root / "options.txt", "options.txt")
        stash(run_root / "screenshots", "screenshots")
        saves_root.mkdir(parents=True, exist_ok=True)
        review_world = saves_root / world_name
        if interactive:
            _assert_owned(review_world, saves_root)
            if review_world.exists() or review_world.is_symlink():
                raise EvidenceError(f"interactive review world already exists: {review_world}")
        else:
            stash(review_world, world_name)
            managed_touched.add(review_world)
        managed_touched.update((run_root / "options.txt", run_root / "screenshots"))
        options = DEFAULT_OPTIONS + ("fullscreen:true\n" if interactive else "")
        (run_root / "options.txt").write_text(options, encoding="utf-8", newline="\n")
        metadata = {
            "tree": str(root), "harness": str(harness_path), "platform": platform_name,
            "python": sys.version.split()[0], "java": java_version, "display": display,
            "expected_renderer": expected_renderer, "command": command,
            "marker_tag": marker_tag, "world_name": world_name,
            "started_utc": dt.datetime.now(dt.timezone.utc).isoformat(),
            "provenance": {
                "staged_harness_sha256": harness_sha256,
                "asset_pipeline_index_sha256": asset_index_sha256,
                "git_head": git_revision,
            },
        }
        (capture / "host.json").write_text(json.dumps(metadata, indent=2) + "\n", encoding="utf-8")
        launch_started = True
        _run_process(
            command, root, capture / "client.log", timeout, platform_name,
            process_env, display, marker_tag,
            interactive_ready_prefix if interactive else None,
        )
        log_text = (capture / "client.log").read_text(encoding="utf-8", errors="replace")
        if interactive:
            if not any(
                marker_tag in line and line[line.find(marker_tag):].strip().startswith(
                    f"{marker_tag} {interactive_ready_prefix}"
                ) for line in log_text.splitlines()
            ):
                raise EvidenceError("interactive review ready marker is missing")
            if _failed_marker_seen(log_text, marker_tag):
                raise EvidenceError("Harness reported failure; see client log")
            review_markers = _parse_markers(log_text, marker_tag)
            if expected_renderer and expected_renderer.casefold() not in "\n".join(
                    review_markers.renderers).casefold():
                raise EvidenceError(f"expected renderer {expected_renderer!r} was not reported")
            if "Missing textures in model voidcraft:" in log_text:
                raise EvidenceError("Minecraft logged a missing texture for a voidcraft model")
            markers, shot_names = AuditMarkers((), (), (), False, (), ()), ()
        else:
            markers, shot_names = _validate_markers(
                log_text, expected_renderer, marker_tag=marker_tag, expected_shots=expected_shots,
                required_scenes=required_scenes,
            )
        marker_lines = [line[line.find(marker_tag):].strip() for line in log_text.splitlines() if marker_tag in line]
        frame_lines = [line for line in marker_lines if line.startswith(f"{marker_tag} FRAMES ")]
        (capture / "shots.txt").write_text("\n".join(marker_lines) + "\n", encoding="utf-8")
        (capture / "frames.txt").write_text("\n".join(frame_lines) + "\n", encoding="utf-8")
        for name in shot_names:
            source = run_root / "screenshots" / f"{name}.png"
            _assert_owned(source, run_root)
            if not source.is_file() or source.stat().st_size == 0:
                raise EvidenceError(f"required screenshot is missing or empty: {source}")
            shutil.copy2(source, capture / f"{name}.png")
        return capture
    finally:
        try:
            if launch_started:
                try:
                    _preserve_attempt_evidence(
                        capture, run_root, capture / "client.log", marker_tag,
                        preserve_all_screenshots=interactive,
                    )
                except OSError:
                    pass
        finally:
            if original_bootstrap is not None:
                bootstrap.write_bytes(original_bootstrap)
            if destination_managed:
                _remove_owned(destination, source_root)
            if backed_up_harness:
                os.replace(backup_root / "original-harness.java", destination)
            if not dest_dir_existed and dest_dir.exists() and not any(dest_dir.iterdir()):
                dest_dir.rmdir()
            for path in managed_touched:
                _remove_owned(path, run_root)
            for original, saved in reversed(backup_paths):
                if saved.exists():
                    original.parent.mkdir(parents=True, exist_ok=True)
                    os.replace(saved, original)
            _remove_owned(backup_root, run_root)
            if not saves_existed and saves_root.exists() and not any(saves_root.iterdir()):
                saves_root.rmdir()
            if not run_existed and run_root.exists() and not any(run_root.iterdir()):
                run_root.rmdir()
            if not launch_started:
                _remove_owned(capture, output_root)


def _parse_args(argv: Sequence[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tree", type=Path, default=Path.cwd(), help="repository checkout")
    parser.add_argument("--harness", required=True, type=Path, help="explicit .java.txt harness file")
    parser.add_argument("--output", type=Path, default=Path("build/reports/client-evidence"))
    parser.add_argument("--package", default=DEFAULT_PACKAGE, dest="package_name")
    parser.add_argument("--class-name", default=DEFAULT_CLASS)
    parser.add_argument("--import-anchor", default=DEFAULT_IMPORT_ANCHOR)
    parser.add_argument("--register-anchor", default=DEFAULT_REGISTER_ANCHOR)
    parser.add_argument("--timeout", type=float, default=3600)
    parser.add_argument("--display", choices=("host", "xvfb"), help="defaults from BLOCKAUDIT_DISPLAY/platform")
    parser.add_argument("--expect-renderer", help="required substring in Minecraft's BLOCKAUDIT host renderer marker")
    parser.add_argument("--marker-tag", default="BLOCKAUDIT")
    parser.add_argument("--world-name", default="block-render-audit")
    parser.add_argument("--expected-shot", action="append", default=[])
    return parser.parse_args(argv)


def main(argv: Sequence[str] | None = None) -> int:
    args = _parse_args(argv)
    root = args.tree.resolve()
    harness = args.harness if args.harness.is_absolute() else root / args.harness
    output = args.output if args.output.is_absolute() else root / args.output
    try:
        capture = run_capture(
            tree=root, harness=harness, output=output, package_name=args.package_name,
            class_name=args.class_name, import_anchor=args.import_anchor,
            register_anchor=args.register_anchor, timeout=args.timeout, display=args.display,
            expected_renderer=args.expect_renderer, marker_tag=args.marker_tag,
            world_name=args.world_name, expected_shots=args.expected_shot,
        )
    except (EvidenceError, OSError, subprocess.SubprocessError) as exc:
        print(f"FAIL: {exc}", file=sys.stderr)
        return 1
    print(f"PASS: block render evidence saved to {capture}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
