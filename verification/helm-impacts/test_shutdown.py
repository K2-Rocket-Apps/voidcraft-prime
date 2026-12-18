"""A finished tour is not proof that the integrated world was saved."""
from pathlib import Path
import os
import subprocess
import tempfile
import unittest


class ShutdownTest(unittest.TestCase):
    def launch(self, result):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for name, cmd in [('Xvfb', 'exec sleep 12'), ('gradlew', """
echo 'ASCENTTOUR DONE'
sleep 2
case "$RESULT" in
    failure) exit 7 ;;
    missing) exit 0 ;;
esac
mkdir -p run/saves/helm-crash-save
echo data >run/saves/helm-crash-save/level.dat
if [ "$RESULT" != stale ]; then echo 'All dimensions are saved'; fi
echo 'saved by integrated server'
""")]:
                tool = root / name
                tool.write_text('#!/bin/bash\n' + cmd + '\n')
                tool.chmod(0o700)
            run = subprocess.run(['bash', Path(__file__).with_name('run.sh').resolve(), 'vertical', 'save'],
                                 cwd=root, timeout=10, capture_output=True,
                                 env=dict(os.environ, RESULT=result, PATH=tmp + ':' + os.environ['PATH']))
            return run.returncode, (root / 'build/helm/save/client.log').read_text()

    def test_wait_for_world_flush_before_returning(self):
        code, log = self.launch('saved')
        self.assertEqual(0, code)
        self.assertIn('saved by integrated server', log)

    def test_done_cannot_mask_a_failed_shutdown(self):
        self.assertNotEqual(0, self.launch('failure')[0])

    def test_missing_level_file_fails_the_capture(self):
        self.assertNotEqual(0, self.launch('missing')[0])

    def test_level_from_world_creation_is_insufficient(self):
        self.assertNotEqual(0, self.launch('stale')[0])
