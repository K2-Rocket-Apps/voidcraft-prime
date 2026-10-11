from __future__ import annotations

import importlib.util
import hashlib
import json
import contextlib
import io
import sys
import tempfile
import textwrap
import threading
import time
import unittest
from unittest.mock import patch
from pathlib import Path


REPOSITORY = Path(__file__).resolve().parents[2]
SCRIPT = REPOSITORY / "scripts" / "client_evidence.py"
SPEC = importlib.util.spec_from_file_location("client_evidence", SCRIPT)
assert SPEC is not None and SPEC.loader is not None
client_evidence = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = client_evidence
SPEC.loader.exec_module(client_evidence)


IMPORT_ANCHOR = "import net.fabricmc.api.ClientModInitializer;\n"
REGISTER_ANCHOR = "        ThrusterLoopClient.registerAll();\n"
FAKE_HOST_ENV = {"DISPLAY": ":voidcraft-test"}


@contextlib.contextmanager
def windows_process_api():
    """Supply Windows-only API shapes while testing that branch on any host."""
    class StartupInfo:
        dwFlags = 0
        wShowWindow = 0

    with patch.multiple(
        client_evidence.subprocess, create=True,
        STARTUPINFO=StartupInfo, STARTF_USESHOWWINDOW=1, SW_HIDE=0,
        CREATE_NO_WINDOW=0x08000000, CREATE_NEW_PROCESS_GROUP=0x00000200,
    ):
        yield


SCREENSHOT_NAMES = (
    "gallery-overview",
    "section-close",
    "section-medium",
    "section-far",
    "section-night",
    "scene-interior",
    "scene-exterior",
    "scene-worst",
    "block-reactor_core",
)


def make_child(
    mode: str,
    renderer: str = "NVIDIA GeForce RTX 4070 Laptop GPU",
    marker_tag: str = "BLOCKAUDIT",
    shot_names: tuple[str, ...] = SCREENSHOT_NAMES,
    world_name: str = "block-render-audit",
    reported_shots: tuple[str, ...] | None = None,
    reported_path: str | None = None,
) -> list[str]:
    script = textwrap.dedent(
        f"""
        import pathlib, sys, time
        mode = {mode!r}
        renderer = {renderer!r}
        marker_tag = {marker_tag!r}
        shot_names = {shot_names!r}
        reported_shots = {reported_shots!r}
        reported_path = {reported_path!r}
        world_name = {world_name!r}
        root = pathlib.Path.cwd()
        java_root = root / 'modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client'
        staged = java_root / 'audit/Harness.java'
        bootstrap = java_root / 'VoidcraftClientBootstrap.java'
        options = (root / 'run/options.txt').read_text()
        if (
            not staged.exists()
            or 'Harness.register();' not in bootstrap.read_text()
            or 'enableVsync:false' not in options
        ):
            raise SystemExit(41)
        if __import__('os').environ.get('BLOCKAUDIT_DISPLAY') != 'host':
            raise SystemExit(42)
        if mode == 'interactive-review':
            shot_dir = root / 'run' / 'screenshots'
            shot_dir.mkdir(parents=True, exist_ok=True)
            (shot_dir / 'owner-review.png').write_bytes(b'owner screenshot')
            world_path = root / 'run' / 'saves' / world_name
            world_path.mkdir(parents=True, exist_ok=True)
            print(marker_tag + " host renderer='" + renderer + "' vendor='NVIDIA Corporation' gl='4.6'")
            print(
                marker_tag + ' REVIEW_READY world=' + world_name
                + ' ship=test-ship engineShip=42 registered=51', flush=True,
            )
            while not (root / 'close-client').exists():
                time.sleep(0.05)
            raise SystemExit(0)
        if mode == 'timeout':
            (root / 'child-started').write_text('yes')
            time.sleep(30)
        if mode == 'failure':
            print('simulated child failure')
            raise SystemExit(23)
        if mode == 'failed-marker':
            print(marker_tag + ' FAILED simulated assertion', flush=True)
            time.sleep(30)
        shot_dir = root / 'run' / 'screenshots'
        shot_dir.mkdir(parents=True, exist_ok=True)
        for name in shot_names:
            (shot_dir / (name + '.png')).write_bytes(b'PNG:' + name.encode())
        world_path = root / 'run' / 'saves' / world_name
        world_path.mkdir(parents=True, exist_ok=True)
        (world_path / 'generated.dat').write_bytes(b'new world')
        print(marker_tag + " host renderer='" + renderer + "' vendor='NVIDIA Corporation' gl='4.6'")
        if marker_tag == 'BLOCKAUDIT':
            print('BLOCKAUDIT blocks 1 reactor_core')
            for scene in ('interior', 'exterior', 'worst'):
                print(
                    'BLOCKAUDIT FRAMES scene=' + scene +
                    ' n=20 meanMs=10 p50Ms=9 p95Ms=13 p99Ms=15 maxMs=16 '
                    'fps=100 over50=0 settled=true'
                )
        else:
            for name in reported_shots if reported_shots is not None else shot_names:
                path = reported_path or ('run/screenshots/' + name + '.png')
                print(
                    marker_tag + ' SHOT ' + name
                    + ' bytes=123 path=' + path, flush=True
                )
        if mode == 'timeout-after-shot':
            time.sleep(30)
        if mode == 'failed-after-shot':
            print(marker_tag + ' FAILED simulated assertion', flush=True)
            time.sleep(30)
        if mode != 'no-done':
            print(marker_tag + ' DONE', flush=(mode == 'hang-after-done'))
        if mode == 'hang-after-done':
            time.sleep(30)
        """
    )
    return [sys.executable, "-c", script]


class ClientEvidenceTests(unittest.TestCase):
    def test_machinery_capture_collects_named_shots_and_restores_custom_world(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root, harness, output, bootstrap = self.make_tree(Path(temp))
            world_name = "machinery-kit-capture"
            world = root / "run/saves" / world_name
            world.mkdir()
            (world / "level.dat").write_bytes(b"existing-machinery-world")
            shots = ("reactor-active", "reactor-offline")
            capture = client_evidence.run_capture(
                tree=root,
                harness=harness,
                output=output,
                package_name="dev.voidcraft.adapter.fabric.client.audit",
                class_name="Harness",
                marker_tag="MACHINERYKIT",
                world_name=world_name,
                expected_shots=shots,
                display="host",
                environ=FAKE_HOST_ENV,
                expected_renderer="NVIDIA",
                command_builder=lambda _root: make_child(
                    "success", marker_tag="MACHINERYKIT", shot_names=shots,
                    world_name=world_name,
                ),
                check_java=False,
            )

            self.assertEqual((capture / "reactor-active.png").read_bytes(), b"PNG:reactor-active")
            self.assertEqual((capture / "reactor-offline.png").read_bytes(), b"PNG:reactor-offline")
            self.assertIn("MACHINERYKIT DONE", (capture / "client.log").read_text())
            self.assertEqual((world / "level.dat").read_bytes(), b"existing-machinery-world")
            self.assertFalse((world / "generated.dat").exists())
            self.assert_restored(root, bootstrap, output)

    def test_unsafe_package_is_rejected_before_any_path_is_touched(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root, harness, output, bootstrap = self.make_tree(Path(temp))
            escape = Path(temp) / "Harness.java"

            with self.assertRaisesRegex(client_evidence.EvidenceError, "Invalid Java package"):
                client_evidence.run_capture(
                    tree=root,
                    harness=harness,
                    output=output,
                    package_name="../outside",
                    class_name="Harness",
                    display="host",
                    environ=FAKE_HOST_ENV,
                    command_builder=lambda _root: self.fail("client must not start for an unsafe package"),
                    check_java=False,
                )

            self.assertFalse(escape.exists())
            self.assert_restored(root, bootstrap, output)

    def test_unsafe_world_name_is_rejected_before_any_path_is_touched(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root, harness, output, bootstrap = self.make_tree(Path(temp))

            with self.assertRaisesRegex(client_evidence.EvidenceError, "Invalid managed capture world"):
                client_evidence.run_capture(
                    tree=root,
                    harness=harness,
                    output=output,
                    marker_tag="MACHINERYKIT",
                    world_name="../../outside",
                    display="host",
                    environ=FAKE_HOST_ENV,
                    command_builder=lambda _root: self.fail("client must not start for an unsafe world name"),
                    check_java=False,
                )

            self.assert_restored(root, bootstrap, output)

    def test_missing_bootstrap_preserves_preexisting_harness(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root, harness, output, bootstrap = self.make_tree(Path(temp))
            harness_destination = (
                root / "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/"
                "adapter/fabric/client/audit/Harness.java"
            )
            original_harness = harness_destination.read_bytes()
            bootstrap.unlink()

            with self.assertRaisesRegex(client_evidence.EvidenceError, "bootstrap is missing"):
                self.run_config(root, harness, output)

            self.assertEqual(harness_destination.read_bytes(), original_harness)
            self.assertFalse(bootstrap.exists())
            self.assertFalse((root / ".client-evidence.lock").exists())

    def test_missing_bootstrap_anchor_restores_preexisting_harness(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root, harness, output, bootstrap = self.make_tree(Path(temp))
            harness_destination = (
                root / "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/"
                "adapter/fabric/client/audit/Harness.java"
            )
            original_harness = harness_destination.read_bytes()
            bootstrap.write_bytes(b"public class Bootstrap {}\n")

            with self.assertRaisesRegex(client_evidence.EvidenceError, "import anchor is missing"):
                self.run_config(root, harness, output)

            self.assertEqual(harness_destination.read_bytes(), original_harness)
            self.assertEqual(bootstrap.read_bytes(), b"public class Bootstrap {}\n")
            self.assertFalse((root / ".client-evidence.lock").exists())

    def test_missing_registration_anchor_restores_preexisting_harness(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root, harness, output, bootstrap = self.make_tree(Path(temp))
            harness_destination = (
                root / "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/"
                "adapter/fabric/client/audit/Harness.java"
            )
            original_harness = harness_destination.read_bytes()
            bootstrap.write_bytes((IMPORT_ANCHOR + "\npublic class Bootstrap {}\n").encode())

            with self.assertRaisesRegex(client_evidence.EvidenceError, "registration anchor is missing"):
                self.run_config(root, harness, output)

            self.assertEqual(harness_destination.read_bytes(), original_harness)
            self.assertEqual(bootstrap.read_bytes(), (IMPORT_ANCHOR + "\npublic class Bootstrap {}\n").encode())
            self.assertFalse((root / ".client-evidence.lock").exists())

    def test_existing_capture_lock_blocks_without_removing_foreign_lock(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root, harness, output, bootstrap = self.make_tree(Path(temp))
            lock = root / ".client-evidence.lock"
            lock.write_bytes(b"held by another capture")
            harness_destination = (
                root / "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/"
                "adapter/fabric/client/audit/Harness.java"
            )
            original_harness = harness_destination.read_bytes()

            with self.assertRaisesRegex(client_evidence.EvidenceError, "another client evidence capture"):
                self.run_config(root, harness, output)

            self.assertEqual(lock.read_bytes(), b"held by another capture")
            self.assertEqual(harness_destination.read_bytes(), original_harness)
            expected_bootstrap = (
                IMPORT_ANCHOR + "\npublic class Bootstrap {\n"
                + REGISTER_ANCHOR + "    }\n"
            ).encode()
            self.assertEqual(bootstrap.read_bytes(), expected_bootstrap)

    def test_unsafe_machinery_shot_fails_and_restores_sources_and_custom_world(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root, harness, output, bootstrap = self.make_tree(Path(temp))
            world_name = "machinery-kit-capture"
            world = root / "run/saves" / world_name
            world.mkdir()
            (world / "level.dat").write_bytes(b"existing-machinery-world")
            unsafe_shots = ("../outside",)

            with self.assertRaisesRegex(client_evidence.EvidenceError, "unsafe screenshot"):
                client_evidence.run_capture(
                    tree=root,
                    harness=harness,
                    output=output,
                    marker_tag="MACHINERYKIT",
                    world_name=world_name,
                    package_name="dev.voidcraft.adapter.fabric.client.audit",
                    class_name="Harness",
                    display="host",
                    environ=FAKE_HOST_ENV,
                    command_builder=lambda _root: make_child(
                        "success", marker_tag="MACHINERYKIT", shot_names=("reactor-active",),
                        reported_shots=unsafe_shots,
                        world_name=world_name,
                    ),
                    check_java=False,
                )

            self.assertEqual((world / "level.dat").read_bytes(), b"existing-machinery-world")
            self.assertFalse((world / "generated.dat").exists())
            self.assertFalse((Path(temp) / "outside.png").exists())
            self.assert_restored(root, bootstrap, output)

    def test_machinery_markers_require_safe_shots_and_the_named_renderer(self) -> None:
        log = (
            "MACHINERYKIT host renderer='NVIDIA RTX'\n"
            "MACHINERYKIT SHOT reactor-active bytes=123 path=run/screenshots/reactor-active.png\n"
            "MACHINERYKIT DONE\n"
        )
        markers, shots = client_evidence._validate_markers(
            log, "NVIDIA", marker_tag="MACHINERYKIT",
            expected_shots=("reactor-active",),
        )
        self.assertTrue(markers.done)
        self.assertEqual(shots, ("reactor-active",))
        with self.assertRaisesRegex(client_evidence.EvidenceError, "required capture"):
            client_evidence._validate_markers(
                log, "NVIDIA", marker_tag="MACHINERYKIT",
                expected_shots=("reactor-offline",),
            )
        with self.assertRaisesRegex(client_evidence.EvidenceError, "unsafe screenshot"):
            client_evidence._validate_markers(
                log.replace("reactor-active", "../outside"), "NVIDIA",
                marker_tag="MACHINERYKIT",
            )
        with self.assertRaisesRegex(client_evidence.EvidenceError, "missing screenshot name"):
            client_evidence._validate_markers(
                "MACHINERYKIT host renderer='NVIDIA RTX'\n"
                "MACHINERYKIT SHOT bytes=123 path=run/screenshots/unknown.png\n"
                "MACHINERYKIT DONE\n",
                "NVIDIA", marker_tag="MACHINERYKIT",
            )

    def test_machinery_world_and_sources_restore_after_child_failure(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root, harness, output, bootstrap = self.make_tree(Path(temp))
            world = root / "run/saves/machinery-kit-capture"
            world.mkdir()
            (world / "level.dat").write_bytes(b"existing-machinery-world")
            with self.assertRaisesRegex(client_evidence.EvidenceError, "code 23"):
                client_evidence.run_capture(
                    tree=root, harness=harness, output=output,
                    package_name="dev.voidcraft.adapter.fabric.client.audit",
                    class_name="Harness", marker_tag="MACHINERYKIT",
                    world_name="machinery-kit-capture", display="host",
                    environ=FAKE_HOST_ENV,
                    command_builder=lambda _root: make_child("failure"),
                    check_java=False,
                )
            self.assertEqual((world / "level.dat").read_bytes(), b"existing-machinery-world")
            self.assert_restored(root, bootstrap, output)

    def test_platform_command_uses_wrapper_argument_vector_without_shell(self) -> None:
        with tempfile.TemporaryDirectory(prefix="repo path with spaces ") as temp:
            root = Path(temp)
            wrapper_jar = root / "gradle/wrapper/gradle-wrapper.jar"
            wrapper_jar.parent.mkdir(parents=True)
            wrapper_jar.write_bytes(b"wrapper")
            (root / "gradlew").write_bytes(b"#!/bin/sh\n")
            windows_command = client_evidence.build_command(root, platform_name="Windows")
            self.assertEqual(
                windows_command[1:4],
                ["-classpath", str(wrapper_jar), "org.gradle.wrapper.GradleWrapperMain"],
            )
            self.assertEqual(windows_command[4:], ["runClient", "--no-daemon", "--console=plain"])
            self.assertEqual(
                client_evidence.build_command(root, platform_name="Linux"),
                [str(root / "gradlew"), "runClient", "--no-daemon", "--console=plain"],
            )

    def make_tree(self, parent: Path) -> tuple[Path, Path, Path, Path]:
        root = parent / "repo with spaces"
        java_root = root / "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client"
        bootstrap = java_root / "VoidcraftClientBootstrap.java"
        bootstrap.parent.mkdir(parents=True)
        bootstrap.write_bytes((IMPORT_ANCHOR + "\npublic class Bootstrap {\n" + REGISTER_ANCHOR + "    }\n").encode())
        harness = parent / "Harness.java.txt"
        harness.write_bytes(b"package dev.voidcraft.adapter.fabric.client.audit;\npublic final class Harness {}\n")
        run = root / "run"
        run.mkdir(parents=True)
        options = run / "options.txt"
        options.write_bytes(b"existing-options\n")
        screenshot_dir = run / "screenshots"
        screenshot_dir.mkdir()
        (screenshot_dir / "keep.png").write_bytes(b"existing-screenshot")
        world = run / "saves/block-render-audit"
        world.mkdir(parents=True)
        (world / "level.dat").write_bytes(b"existing-world")
        output = parent / "evidence output"
        output.mkdir()
        (output / "existing.txt").write_bytes(b"existing-output")
        asset_index = (
            root / "modules/voidcraft-client/src/main/resources/assets/voidcraft/"
            "asset_pipeline_index.json"
        )
        asset_index.parent.mkdir(parents=True)
        asset_index.write_bytes(b'{"test":"asset index"}\n')
        harness_destination = java_root / "audit/Harness.java"
        harness_destination.parent.mkdir(parents=True)
        harness_destination.write_bytes(b"pre-existing-java-source\n")
        return root, harness, output, bootstrap

    def run_config(
        self, root: Path, harness: Path, output: Path, *, mode: str = "success",
        timeout: float = 5.0, expected_renderer: str | None = "NVIDIA",
        marker_tag: str = "BLOCKAUDIT",
        shot_names: tuple[str, ...] = SCREENSHOT_NAMES,
        reported_shots: tuple[str, ...] | None = None,
        reported_path: str | None = None,
    ) -> int:
        return client_evidence.run_capture(
            tree=root,
            harness=harness,
            output=output,
            package_name="dev.voidcraft.adapter.fabric.client.audit",
            class_name="Harness",
            import_anchor=IMPORT_ANCHOR,
            register_anchor=REGISTER_ANCHOR,
            marker_tag=marker_tag,
            timeout=timeout,
            display="host",
            environ=FAKE_HOST_ENV,
            expected_renderer=expected_renderer,
            command_builder=lambda _root: make_child(
                mode, marker_tag=marker_tag, shot_names=shot_names,
                reported_shots=reported_shots, reported_path=reported_path,
            ),
            check_java=False,
        )

    def assert_restored(self, root: Path, bootstrap: Path, output: Path) -> None:
        expected_bootstrap = IMPORT_ANCHOR + "\npublic class Bootstrap {\n" + REGISTER_ANCHOR + "    }\n"
        self.assertEqual(bootstrap.read_bytes(), expected_bootstrap.encode())
        self.assertEqual((root / "run/options.txt").read_bytes(), b"existing-options\n")
        self.assertEqual((root / "run/screenshots/keep.png").read_bytes(), b"existing-screenshot")
        self.assertEqual((root / "run/saves/block-render-audit/level.dat").read_bytes(), b"existing-world")
        self.assertEqual((output / "existing.txt").read_bytes(), b"existing-output")
        harness_path = (
            root / "modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/"
            "adapter/fabric/client/audit/Harness.java"
        )
        self.assertEqual(harness_path.read_bytes(), b"pre-existing-java-source\n")
        self.assertFalse(any((root / "run").glob(".client-evidence-backup-*")))

    def test_windows_helpers_are_hidden_without_suppressing_the_client_window(self) -> None:
        with windows_process_api():
            options = client_evidence._hidden_process_kwargs("Windows")
            self.assertTrue(options["creationflags"] & client_evidence.subprocess.CREATE_NO_WINDOW)
            self.assertTrue(options["creationflags"] & client_evidence.subprocess.CREATE_NEW_PROCESS_GROUP)
            startup = options["startupinfo"]
            self.assertTrue(startup.dwFlags & client_evidence.subprocess.STARTF_USESHOWWINDOW)
            self.assertEqual(startup.wShowWindow, client_evidence.subprocess.SW_HIDE)

    def test_client_process_uses_an_argument_vector_without_shell(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            log = Path(temp) / "client.log"
            real_popen = client_evidence.subprocess.Popen
            real_startupinfo = getattr(client_evidence.subprocess, "STARTUPINFO", None)
            observed: dict[str, object] = {}

            def checked_popen(command, **kwargs):
                observed["command"] = command
                observed["shell"] = kwargs["shell"]
                observed["startupinfo"] = kwargs.pop("startupinfo")
                observed["creationflags"] = kwargs.pop("creationflags")
                # The Windows branch is simulated; launch the real child with host defaults.
                backend = (
                    patch.object(client_evidence.subprocess, "STARTUPINFO", real_startupinfo)
                    if real_startupinfo is not None else contextlib.nullcontext()
                )
                with backend:
                    return real_popen(command, **kwargs)

            with windows_process_api(), patch.object(
                client_evidence.subprocess, "Popen", side_effect=checked_popen,
            ):
                client_evidence._run_process(
                    [sys.executable, "-c", "pass"], Path(temp), log, 5,
                    "Windows", {}, "host",
                )

            self.assertIsInstance(observed["command"], list)
            self.assertIs(observed["shell"], False)
            self.assertEqual(observed["creationflags"], 0x08000200)
            self.assertEqual(observed["startupinfo"].dwFlags, 1)
            self.assertEqual(observed["startupinfo"].wShowWindow, 0)

    def test_success_captures_harness_evidence_and_restores_existing_files(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root, harness, output, bootstrap = self.make_tree(Path(temp))

            evidence = self.run_config(root, harness, output)

            self.assert_restored(root, bootstrap, output)
            for name in SCREENSHOT_NAMES:
                self.assertEqual((evidence / f"{name}.png").read_bytes(), b"PNG:" + name.encode())
            log = (evidence / "client.log").read_text(encoding="utf-8")
            self.assertIn("BLOCKAUDIT DONE", log)
            self.assertIn("BLOCKAUDIT host renderer='NVIDIA GeForce RTX 4070 Laptop GPU'", log)
            self.assertIn("scene=worst", (evidence / "frames.txt").read_text(encoding="utf-8"))
            metadata = json.loads((evidence / "host.json").read_text(encoding="utf-8"))
            provenance = metadata["provenance"]
            self.assertEqual(
                provenance["staged_harness_sha256"],
                hashlib.sha256(harness.read_bytes()).hexdigest(),
            )
            index_path = (
                root / "modules/voidcraft-client/src/main/resources/assets/voidcraft/"
                "asset_pipeline_index.json"
            )
            self.assertEqual(
                provenance["asset_pipeline_index_sha256"],
                hashlib.sha256(index_path.read_bytes()).hexdigest(),
            )
            self.assertIsNone(provenance["git_head"])

    def test_failed_capture_preserves_shot_and_receipts_without_using_logged_path(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root, harness, output, bootstrap = self.make_tree(Path(temp))

            with self.assertRaisesRegex(client_evidence.EvidenceError, "Harness reported failure"):
                self.run_config(
                    root, harness, output, mode="failed-after-shot",
                    marker_tag="MACHINERYKIT", shot_names=("reactor-active",),
                    reported_shots=("reactor-active",),
                    reported_path="../../outside.png",
                )

            capture = next(output.glob("capture-issue426-*"))
            self.assertEqual(
                (capture / "reactor-active.png").read_bytes(), b"PNG:reactor-active",
            )
            shots = (capture / "shots.txt").read_text(encoding="utf-8")
            self.assertIn("MACHINERYKIT SHOT reactor-active bytes=123", shots)
            self.assertIn("MACHINERYKIT FAILED simulated assertion", shots)
            self.assertFalse((output / "outside.png").exists())
            self.assert_restored(root, bootstrap, output)

    def test_failure_receipt_write_error_does_not_skip_restoration_or_mask_failure(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root, harness, output, bootstrap = self.make_tree(Path(temp))
            original_write_text = Path.write_text

            def fail_shot_receipt(path, *args, **kwargs):
                if path.name == "shots.txt":
                    raise OSError("simulated evidence disk-full")
                return original_write_text(path, *args, **kwargs)

            with patch.object(Path, "write_text", fail_shot_receipt):
                with self.assertRaisesRegex(
                    client_evidence.EvidenceError, "Harness reported failure",
                ):
                    self.run_config(
                        root, harness, output, mode="failed-after-shot",
                        marker_tag="MACHINERYKIT", shot_names=("reactor-active",),
                        reported_shots=("reactor-active",),
                    )

            self.assert_restored(root, bootstrap, output)

    def test_unsafe_reported_shot_name_is_never_copied(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root, harness, output, bootstrap = self.make_tree(Path(temp))

            with self.assertRaisesRegex(client_evidence.EvidenceError, "unsafe screenshot name"):
                self.run_config(
                    root, harness, output, marker_tag="MACHINERYKIT",
                    reported_shots=("../outside",), reported_path="../../outside.png",
                )

            capture = next(output.glob("capture-issue426-*"))
            self.assertTrue((capture / "shots.txt").is_file())
            self.assertFalse((capture / "outside.png").exists())
            self.assertFalse((output / "outside.png").exists())
            self.assert_restored(root, bootstrap, output)

    def test_timeout_preserves_completed_safe_shot_and_tagged_receipts(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root, harness, output, bootstrap = self.make_tree(Path(temp))

            with self.assertRaisesRegex(client_evidence.EvidenceError, "timed out"):
                self.run_config(
                    root, harness, output, mode="timeout-after-shot", timeout=0.2,
                    marker_tag="MACHINERYKIT", shot_names=("reactor-active",),
                    reported_shots=("reactor-active",),
                    reported_path="../../outside.png",
                )

            capture = next(output.glob("capture-issue426-*"))
            self.assertEqual(
                (capture / "reactor-active.png").read_bytes(), b"PNG:reactor-active",
            )
            self.assertIn(
                "MACHINERYKIT SHOT reactor-active",
                (capture / "shots.txt").read_text(encoding="utf-8"),
            )
            self.assertTrue((capture / "frames.txt").is_file())
            self.assertFalse((output / "outside.png").exists())
            self.assert_restored(root, bootstrap, output)

    def test_failed_child_restores_source_options_screenshots_and_world(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root, harness, output, bootstrap = self.make_tree(Path(temp))

            with self.assertRaisesRegex(client_evidence.EvidenceError, "exited with code 23"):
                self.run_config(root, harness, output, mode="failure")

            self.assert_restored(root, bootstrap, output)

    def test_timeout_restores_source_options_screenshots_and_world(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root, harness, output, bootstrap = self.make_tree(Path(temp))

            with self.assertRaisesRegex(client_evidence.EvidenceError, "timed out"):
                self.run_config(root, harness, output, mode="timeout", timeout=0.2, expected_renderer=None)

            self.assert_restored(root, bootstrap, output)

    def test_done_marker_stops_a_client_that_keeps_running(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root, harness, output, bootstrap = self.make_tree(Path(temp))

            evidence = self.run_config(
                root, harness, output, mode="hang-after-done", timeout=5.0,
            )

            self.assertIn("BLOCKAUDIT DONE", (evidence / "client.log").read_text())
            self.assert_restored(root, bootstrap, output)

    def test_interactive_review_waits_for_close_and_retains_world_and_screenshot(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root, harness, output, bootstrap = self.make_tree(Path(temp))
            world_name = "machinery-kit-review-test"
            results: list[Path] = []
            errors: list[BaseException] = []
            stdout = io.StringIO()

            def review() -> None:
                try:
                    results.append(client_evidence.run_capture(
                        tree=root,
                        harness=harness,
                        output=output,
                        package_name="dev.voidcraft.adapter.fabric.client.audit",
                        class_name="Harness",
                        import_anchor=IMPORT_ANCHOR,
                        register_anchor=REGISTER_ANCHOR,
                        display="host",
                        environ=FAKE_HOST_ENV,
                        marker_tag="MACHINERYKIT",
                        world_name=world_name,
                        interactive=True,
                        interactive_ready_prefix=f"REVIEW_READY world={world_name} ",
                        command_builder=lambda _root: make_child(
                            "interactive-review", marker_tag="MACHINERYKIT",
                            shot_names=(), world_name=world_name,
                        ),
                        check_java=False,
                    ))
                except BaseException as failure:
                    errors.append(failure)

            with contextlib.redirect_stdout(stdout):
                thread = threading.Thread(target=review)
                thread.start()
                world = root / "run" / "saves" / world_name
                deadline = time.monotonic() + 5
                try:
                    while time.monotonic() < deadline:
                        if "MACHINERYKIT REVIEW_READY world=" in stdout.getvalue():
                            break
                        time.sleep(0.02)
                    self.assertIn("MACHINERYKIT REVIEW_READY world=", stdout.getvalue())
                    self.assertTrue(thread.is_alive(), "interactive client exited at the ready marker")
                    (world / "owner-input.dat").write_bytes(b"owner changes")
                finally:
                    (root / "close-client").write_text("closed")
                    thread.join(timeout=5)

            self.assertFalse(thread.is_alive(), "interactive runner did not finish after the client closed")
            self.assertFalse(errors, repr(errors))
            self.assertEqual(len(results), 1)
            capture = results[0]
            self.assertIn("REVIEW_READY", (capture / "client.log").read_text(encoding="utf-8"))
            self.assertEqual((capture / "owner-review.png").read_bytes(), b"owner screenshot")
            self.assertEqual((world / "owner-input.dat").read_bytes(), b"owner changes")
            self.assert_restored(root, bootstrap, output)

    def test_interactive_review_refuses_existing_world_without_touching_it(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root, harness, output, bootstrap = self.make_tree(Path(temp))
            world_name = "machinery-kit-review-existing"
            world = root / "run" / "saves" / world_name
            world.mkdir(parents=True)
            saved = world / "owner-world.dat"
            saved.write_bytes(b"existing owner world")

            with self.assertRaisesRegex(client_evidence.EvidenceError, "already exists"):
                client_evidence.run_capture(
                    tree=root,
                    harness=harness,
                    output=output,
                    package_name="dev.voidcraft.adapter.fabric.client.audit",
                    class_name="Harness",
                    import_anchor=IMPORT_ANCHOR,
                    register_anchor=REGISTER_ANCHOR,
                    display="host",
                    environ=FAKE_HOST_ENV,
                    marker_tag="MACHINERYKIT",
                    world_name=world_name,
                    interactive=True,
                    interactive_ready_prefix=f"REVIEW_READY world={world_name} ",
                    command_builder=lambda _root: make_child(
                        "interactive-review", marker_tag="MACHINERYKIT",
                        shot_names=(), world_name=world_name,
                    ),
                    check_java=False,
                )

            self.assertEqual(saved.read_bytes(), b"existing owner world")
            self.assert_restored(root, bootstrap, output)

    def test_failed_marker_stops_client_and_fails_validation(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root, harness, output, bootstrap = self.make_tree(Path(temp))

            with self.assertRaisesRegex(client_evidence.EvidenceError, "Harness reported failure"):
                self.run_config(root, harness, output, mode="failed-marker")

            self.assert_restored(root, bootstrap, output)

    def test_done_without_expected_nvidia_renderer_is_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root, harness, output, bootstrap = self.make_tree(Path(temp))

            with self.assertRaisesRegex(
                client_evidence.EvidenceError,
                "renderer marker did not contain expected.*NVIDIA",
            ):
                self.run_config(root, harness, output, expected_renderer="NVIDIA Blackwell Workstation")

            self.assert_restored(root, bootstrap, output)

    def test_missing_done_marker_is_rejected_and_state_is_restored(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root, harness, output, bootstrap = self.make_tree(Path(temp))

            with self.assertRaisesRegex(client_evidence.EvidenceError, "does not contain BLOCKAUDIT DONE"):
                self.run_config(root, harness, output, mode="no-done", expected_renderer=None)

            self.assert_restored(root, bootstrap, output)

    def test_host_display_does_not_silently_fall_back_to_software_rendering(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root, harness, output, bootstrap = self.make_tree(Path(temp))
            builder = lambda _root: self.fail("client must not start when host display is unavailable")

            with self.assertRaisesRegex(client_evidence.EvidenceError, "live DISPLAY"):
                client_evidence.run_capture(
                    tree=root,
                    harness=harness,
                    output=output,
                    package_name="dev.voidcraft.adapter.fabric.client.audit",
                    class_name="Harness",
                    import_anchor=IMPORT_ANCHOR,
                    register_anchor=REGISTER_ANCHOR,
                    timeout=1,
                    display="host",
                    expected_renderer=None,
                    command_builder=builder,
                    platform_name="Linux",
                    environ={},
                )

            self.assert_restored(root, bootstrap, output)


if __name__ == "__main__":
    unittest.main()
