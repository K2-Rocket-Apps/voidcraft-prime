import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest


class WeatherProbeTest(unittest.TestCase):
    def test_probe_is_disposable_and_fails_before_overwriting_a_previous_install(self):
        script = Path(__file__).with_name('weather_probe.py')
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            subprocess.run(['git', 'init', '--quiet', tmp], check=True)
            config = root / 'modules/voidcraft-bootstrap/src/main/resources/voidcraft.mixins.json'
            config.parent.mkdir(parents=True)
            config.write_text('{"mixins":["LevelBlockChangeMixin"]}')
            target = root / 'modules/voidcraft-adapter-vs/src/main/java/dev/voidcraft/adapter/vs/mixin'
            target.mkdir(parents=True)
            source = target / 'ShipWeatherMixin.java'
            repo = Path(__file__).resolve().parents[2]
            source.write_text((repo / source.relative_to(root)).read_text())
            args = [sys.executable, str(script), tmp]
            subprocess.run(args, check=True)
            self.assertEqual(['LevelBlockChangeMixin', 'ChunkWatchMixin'], json.loads(config.read_text())['mixins'])
            self.assertTrue((target / 'ChunkWatchMixin.java').is_file())
            before = source.read_text()
            for mark in ('resident', 'skipped', 'sentinel'):
                self.assertIn('HELMWEATHER ' + mark, before)
            self.assertNotEqual(0, subprocess.run(args, capture_output=True).returncode)
            self.assertEqual(before, source.read_text())
