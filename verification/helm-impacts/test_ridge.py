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
                         'ShipCrashDriver', 'VsShipAdapter', 'TerrainFracture', 'ContactEpisodeBook']:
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
            self.book = (target / files[-1].relative_to(root)).read_text()
            self.driver = (target / files[-4].relative_to(root)).read_text()
            self.tracker = (target / files[3].relative_to(root)).read_text()
            self.adapter = (target / files[-3].relative_to(root)).read_text()
            self.bootstrap = (target / files[2].relative_to(root)).read_text()
            self.fracture = (target / files[-2].relative_to(root)).read_text()
            return (bridge / 'PlanetAscentTour.java').read_text()

    def test_world_creation_waits_for_client_resource_loading(self):
        for options in ([], ['--low-ridge'], ['--space-pair']):
            with self.subTest(options=options):
                route = self.generate(*options)
                init = route.split('private static void createWorld(Minecraft client) {')[1]
                before_launch = init.split('client.createWorldOpenFlows()')[0]
                self.assertRegex(before_launch, r'if \(client.getOverlay\(\) != null\) \{\s*return;')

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

    def test_later_response_trace_carries_an_independent_window_and_ceiling(self):
        self.generate()
        start = self.book.index('episode.continuing += impacts.size();')
        end = self.book.index('event(EventKind.PULSE_SUPPRESSED', start)
        trace = self.book[start:end]
        for field in ('HELMSUPPRESSED ', 'episode.id', 'episode.first.callback()', 'at.callback()',
                      'beforeResponse().callback()', 'after().callback()', 'ImpactBudget.measure(',
                      'sharing', '.loss()', '.slide()', '.normal()', '.point()'):
            self.assertIn(field, trace)
        self.assertNotIn('admitPulse(', trace)

    def test_rock_receipt_follows_a_successful_world_edit(self):
        self.generate('--ridge')
        self.assertIn('HELMEXCAVATION ', self.fracture)
        self.assertLess(self.fracture.index('!edit.get().remove()'), self.fracture.index('HELMEXCAVATION '))

    def test_witness_logs_both_material_points_after_the_response(self):
        self.generate()
        self.assertIn(' departure=', self.bootstrap)
        self.assertIn('body.after().kinematics()', self.bootstrap)
        self.assertIn('frame().toWorld(body.point())', self.bootstrap)
        self.assertIn('angularVelocityRadiansPerSecond().cross', self.bootstrap)
        self.assertIn('w.impulseResidual()', self.bootstrap)

    def test_space_pair_uses_voidcraft_keys_instead_of_engine_ids(self):
        route = self.generate('--space-pair')
        self.assertIn('execute in voidcraft:space run tp @s 0 120 0 0 0', route)
        self.assertIn('voidcraftdev collide shields 1 off', route)
        self.assertIn('voidcraftdev collide shields 2 off', route)
        self.assertNotIn('collide shields " + endeavourId', route)
        self.assertIn('System.getenv("WATCH_LENGTH")', route)
        self.assertIn('voidcraft.helm.forward', route)

    def test_free_pair_removes_all_57_rows_of_both_stock_pads(self):
        route = self.generate('--free-pair')
        self.assertIn('centre - 22', route)
        self.assertIn('centre + 34', route)
        self.assertIn('minecraft:air replace minecraft:packed_ice', route)
        self.assertIn('voidcraftdev collide shields 2 off', route)
        self.assertNotIn('minecraft:air replace minecraft:packed_ice', self.generate('--space-pair'))

    def test_support_proof_includes_the_contact_cell_and_committed_edits(self):
        self.generate()
        self.assertIn('" anchor=" + w.bodyA().cell()', self.bootstrap)
        self.assertIn('"HELMCHANGE "', self.adapter)
        self.assertLess(self.adapter.index('record.collisionEdit('), self.adapter.index('"HELMCHANGE "'))

    def test_match_removal_start_against_both_native_samples(self):
        self.generate()
        self.assertIn('"HELMCUT " + beganRemoval', self.adapter)
        self.assertLess(self.adapter.index('record.collisionEdit('), self.adapter.index('"HELMCUT "'))
        self.assertIn('"HELMNATIVE " + callback', self.tracker)
        self.assertIn('before.sample().capturedNanos() + " " + after.sample().capturedNanos()', self.tracker)

    def test_finished_client_stops_through_minecraft(self):
        route = self.generate()
        self.assertIn('client.stop()', route[route.index('LOGGER.info("{} DONE"'):])

    def test_explain_why_the_pair_stopped_against_an_unspent_balance(self):
        self.generate()
        self.assertIn('"HELMSPLIT " + id + " " + now', self.driver)
        self.assertIn('crushedA + " " + crushedB + " " + what', self.driver)
        self.assertIn('"HELMPAGE " + id + " " + now', self.driver)
        self.assertIn('planA.stop()', self.driver)
        self.assertIn('planB.stop()', self.driver)

    def test_ridge_records_camera_and_mesh_availability_separately_from_residency(self):
        route = self.generate()
        self.assertIn('HELMVIEW ', route)
        self.assertIn('client.gameRenderer.getMainCamera()', route)
        self.assertIn('client.level.hasChunkAt(probe)', route)
        self.assertIn('client.levelRenderer.isChunkCompiled(probe)', route)
        self.assertIn('client.levelRenderer.getChunkStatistics()', route)
        self.assertIn('client.player.getBoundingBox()', route)
