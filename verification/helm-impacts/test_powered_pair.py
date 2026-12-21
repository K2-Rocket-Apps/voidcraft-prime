import unittest

import powered_pair


class Work(unittest.TestCase):
    def setUp(self):
        self.lines = []
        for step, local, speed, mass in [(10, 1, 10, 2), (16, 2, 9, 1)]:
            self.lines.extend([
                f'VCPAIR LOCAL {step} {local}',
                f'VCERODE HOST {step} 0 0 0 0 0 0 2 2',
                f'VCERODE EXTERNAL {step} {mass} 2 120 0 0 0 0 0',
                f'VCERODE INPUT {step} ' + '0 '*18 + '0 0 0 1 0 0 0 1 2 2',
                f'VCPAIR MOTION {step} 1 {0 if local==1 else 9.475/60} 0 0 0 0 0 {speed} ' + '0 '*11,
                f'VCLOAD ADD {local} {step} 1 F 120 0 0',
                f'VCLOADMAP {step} 6 1 120 0 0 0 0 0',
                f'VCLOADMAP {step} 7 2 0 0 0 0 0 0',
                f'VCLOAD ADD {local} {step} 1 F -240 0 0',
                f'VCLOAD END {local} {step} 1 {1/60}'])

    def test_native_work_includes_thrust_and_mass_rebuild(self):
        result = powered_pair.measure(self.lines, (1, 2), 10, 16)
        self.assertEqual(100, result['initial'])
        self.assertAlmostEqual(19, result['external'])
        self.assertAlmostEqual(-38, result['response'])
        self.assertAlmostEqual(-40.5, result['rebuild'])
        self.assertEqual(40.5, result['final'])
        self.assertAlmostEqual(0, result['residual'])

    def test_no_silent_reclassification_or_unmeasured_turn(self):
        for bad in [self.lines[:-9], self.lines[:6]+self.lines[7:],
                    [s.replace('6 1 120', '6 1 121') for s in self.lines],
                    [s.replace('1 F -240', '1 F -220') for s in self.lines]]:
            with self.assertRaises(ValueError):
                powered_pair.measure(bad, (1, 2), 10, 16)

    def test_two_sided_work_excludes_kinetic_energy_carried_out_by_lost_mass(self):
        # 2 kg moving at 10 m/s meets 2 kg at rest. A 4 Ns contact
        # transfers momentum. The first body loses 1 kg at 8 m/s.
        lines = []
        for k, x, mass, v, u in [(10, 1, 2, 10, 0), (16, 2, 1, 8, 2)]:
            lines.extend([
                f'VCPAIR LOCAL {k} {x}',
                f'VCERODE HOST {k} 0 0 0 0 0 0 2 2',
                f'VCERODE EXTERNAL {k} {mass} 2 0 0 0 0 0 0',
                f'VCERODE INPUT {k} ' + '0 '*18 + '0 0 0 1 0 0 0 1 2 2',
                f'VCERODE ACTIVE {k} {mass} 2 ' + '0 '*6 + f'{v} 0 0 {u} ' + '0 '*8,
                f'VCPAIR RESULT {k} 32 32 32 1 0 1 0 0 0 4 0 0',
                f'VCLOADMAP {k} 6 1 0 0 0 0 0 0',
                f'VCLOADMAP {k} 7 2 0 0 0 0 0 0'])
        result = powered_pair.survivors(lines, (1, 2), 10, 16)
        self.assertEqual(32, result['work'])
        self.assertEqual(32, result['exported'])
        self.assertEqual(0, result['transport'])
        self.assertEqual(36, result['final'])
        for old, new in [('32 32 32', '32 32 31'), ('32 32 32', '31 31 32'),
                         ('0 0 0 4 0 0', '0 0 0 5 0 0')]:
            with self.assertRaises(ValueError):
                powered_pair.survivors([s.replace(old, new) for s in lines], (1, 2), 10, 16)

    def test_classic_path_uses_twenty_accelerating_samples_and_the_old_mass_origin(self):
        from scheduled_loads import classic_path
        path = classic_path(self.lines, (1, 2), 1, 1)
        self.assertEqual(20, len(path[1]))
        self.assertAlmostEqual(9.95 / 1200, path[1][0][0][0])
        self.assertAlmostEqual(9.475 / 60, path[1][-1][0][0])
        self.assertEqual([0.] * 9 + [1.], path[1][0][1])
        for bad in ([s.replace('1 F -240', '1 F -220') for s in self.lines],
                    [s.replace('LOCAL 16 2', 'LOCAL 16 3') for s in self.lines]):
            with self.assertRaises(ValueError):
                classic_path(bad, (1, 2), 1, 1)
        with self.assertRaises(ValueError):
            classic_path(self.lines, (1, 2), 1, 2)
