"""Failure-restoration and client-class boundary checks for the Windows probe."""
import tempfile
import unittest
import subprocess
import sys
from pathlib import Path
from unittest.mock import patch

import windows_server_qualification as probe


class WindowsServerQualificationTest(unittest.TestCase):
    def test_launch_preflight_failure_preserves_existing_properties_and_releases_lock(self):
        with tempfile.TemporaryDirectory() as directory:
            tree = Path(directory)
            (tree / 'run').mkdir()
            (tree / 'gradle').mkdir()
            for name in ('gradle.lockfile', 'gradle.properties', 'gradle/verification-metadata.xml'):
                (tree / name).write_bytes(b'approved\n')
            properties = tree / 'run/server.properties'
            original = b'level-name=existing-owner-world\r\nonline-mode=true\r\n'
            properties.write_bytes(original)
            with patch.object(probe.sys, 'platform', 'win32'), patch.object(
                    probe.client_evidence, 'build_command', side_effect=RuntimeError('no wrapper')):
                with self.assertRaisesRegex(RuntimeError, 'no wrapper'):
                    probe.qualify(tree=tree)
            self.assertEqual(properties.read_bytes(), original)
            self.assertFalse((tree / '.client-evidence.lock').exists())

    def test_all_owned_client_module_prefixes_are_detected(self):
        for name in ('dev.voidcraft.client.BridgeScreen',
                     'dev.voidcraft.adapter.vs.client.VsClientShipTransforms',
                     'dev.voidcraft.adapter.fabric.client.model.StaticMeshModels'):
            with self.subTest(name=name):
                self.assertTrue(probe.has_client_class(f'[1.1s][info][class,load] {name} source: file.jar'))
        self.assertFalse(probe.has_client_class(
            '[1.1s][info][class,load] dev.voidcraft.adapter.vs.VsShipAdapter source: file.jar'))

    def test_optimized_python_is_refused_before_properties_can_be_changed(self):
        with tempfile.TemporaryDirectory() as directory:
            tree = Path(directory)
            (tree / 'run').mkdir()
            properties = tree / 'run/server.properties'
            properties.write_bytes(b'owner-settings\n')
            result = subprocess.run([
                sys.executable, '-O', '-c',
                'import sys; from pathlib import Path; sys.path.insert(0, sys.argv[1]); '
                'import windows_server_qualification as p; p.qualify(tree=Path(sys.argv[2]))',
                str(Path(__file__).parent.resolve()), str(tree),
            ], capture_output=True, text=True, timeout=15,
                **probe.client_evidence._hidden_process_kwargs(sys.platform))
            self.assertNotEqual(result.returncode, 0)
            self.assertIn('Optimized Python disables qualification assertions', result.stderr)
            self.assertEqual(properties.read_bytes(), b'owner-settings\n')
            self.assertFalse((tree / '.client-evidence.lock').exists())


if __name__ == '__main__':
    unittest.main()
