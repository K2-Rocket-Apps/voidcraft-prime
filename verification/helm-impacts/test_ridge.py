"""Exercise the disposable client generator against the real source templates."""
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest


class RidgeTest(unittest.TestCase):
    def generate(self, *options):
        root = Path(__file__).resolve().parents[2]
        with tempfile.TemporaryDirectory() as tmp:
            target = Path(tmp)
            subprocess.run(['git', 'init', '--quiet', tmp], check=True)
            template = 'verification/planet-ascent-helm/PlanetAscentTour.java.txt'
            files = [root / template]
            for name in ['VoidcraftClientBootstrap', 'VoidcraftBootstrap', 'CollisionWitnessTracker',
                         'ContactEpisodeBook']:
                file, = (root / 'modules').glob(f'*/src/main/java/**/{name}.java')
                files.append(file)
            for file in files:
                copy = target / file.relative_to(root)
                copy.parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(file, copy)
            bridge = (target / files[1].relative_to(root)).parent / 'bridge'
            bridge.mkdir()
            subprocess.run([sys.executable, str(Path(__file__).with_name('instrument.py')), tmp, *options],
                           check=True)
            return (bridge / 'PlanetAscentTour.java').read_text()

    def test_east_ridge_replays_recorded_helm_settings(self):
        route = self.generate('--ridge')
        for command in ('tp @s -2172 150 -3490', 'spawn endeavour5 -2172 143 -3490',
                        'forceload add -2304 ', 'waitTicks = 720;', 'voidcraft.helm.forward'):
            self.assertIn(command, route)
        self.assertEqual(2, route.count('System.getenv("POWER_SHARE")'))

    def test_lower_climb_reproduces_the_later_ridge_flights_without_changing_controls(self):
        standard = self.generate('--ridge')
        lower = self.generate('--low-ridge')
        self.assertIn('mountain() ? 108 : -10', standard)
        self.assertIn('mountain() ? 96 : -10', lower)
        self.assertEqual(standard.replace('mountain() ? 108 : -10', 'mountain() ? 96 : -10'), lower)

    def test_original_route_unchanged(self):
        route = self.generate()
        self.assertIn('spawn endeavour5 -2208 143 -3490', route)
        self.assertNotIn('POWER_SHARE', route)
