import unittest

from vertical_flight import ground, require_motion


def supported():
    trace = []
    for k in range(0, 726, 6):
        # The 120 measured intervals support a stationary 6 kg load. The last
        # row provides the final measured input. These are parser controls only.
        trace.append(f'LAND INPUT {k} ' + '0 '*24 + '6 4 ' + '0 '*6 + '1')
        trace.append(f'LAND SPRING {k} 0 0 0')
        trace.append(f'LAND STATIC {k} 0 1 ' + '0 '*15)
    return trace


class Ground(unittest.TestCase):
    def test_terrain_claim_tracks_the_falling_ship_among_observers(self):
        from vertical_flight import check_terrain_owner
        rows = ['LAND CLAIM true 30 0.8 0 6 0 0 0', 'LAND INPUT 30',
                'LAND WITNESS 30 7 false 0', 'LAND WITNESS 30 6 true 0',
                'LAND INPUT 36', 'LAND WITNESS 36 6 true 0']
        check_terrain_owner(rows)
        for bad in [rows[:3]+rows[4:], rows+rows[-1:], rows[:-1], rows+['LAND MISSING 36'],
                    rows+['LAND WITNESS 36 7 true 0'], rows+['LAND WITNESS 30 7 false 0'],
                    rows[:-1]+['LAND WITNESS 36 6 true 1'], rows[:-1]+['LAND WITNESS 42 6 true 0'],
                    rows[:-1]+['LAND WITNESS 36 7 true 0']]:
            with self.assertRaises(ValueError):
                check_terrain_owner(bad)

    def test_recheck_support_from_next_measurement(self):
        rows = ground(supported())
        self.assertEqual((len(rows), rows[-1].kind), (120, 'support'))
        require_motion(rows)

    def test_disabled_aerodynamics_is_only_a_diagnostic(self):
        with self.assertRaises(ValueError):
            ground(["LAND AIR_DISABLED 1"] + supported())

    def test_tow_or_incomplete_hold_does_not_count(self):
        for trace in [supported() + ['LAND TOW 6 0 100 0'], supported()[:-3],
                      supported()[:5] + supported()[6:], supported() + ['LAND FAULT stale']]:
            with self.assertRaises(ValueError):
                ground(trace)

    def test_missing_measurement_and_unexplained_impulse(self):
        trace = supported()
        with self.assertRaises(ValueError):
            ground(trace[3:6] + trace[3:])
        trace[3] = trace[3].replace('6 0 0 0 0', '6 0 0 0 1', 1)
        with self.assertRaises(ValueError):
            require_motion(ground(trace))


class MappedIdentity(unittest.TestCase):
    def test_confirmed_ownership_and_motion_are_distinct(self):
        from vertical_flight import check_terrain_owner
        rows = ['LAND CLAIM true 30 0.8 0 6 0 0 0', 'LAND INPUT 30',
                'LAND MAPPED 30 6 true 0 29 30', 'LAND IDENTITY 30 6 true 29 30',
                'LAND WITNESS 30 6 true 0']
        check_terrain_owner(rows)
        for bad in [rows[:2]+rows[3:], rows[:3]+rows[4:], rows+rows[3:4],
                    [l.replace('6 true 29 30', '6 false 29 30') for l in rows],
                    [l.replace('6 true 29 30', '6 true 28 30') for l in rows],
                    [l.replace('6 true 0 29', '6 false 0 29') for l in rows],
                    [l.replace('IDENTITY 30 6', 'IDENTITY 30 7') for l in rows],
                    [l.replace('29 30', '29 28') for l in rows]]:
            with self.subTest(rows=bad), self.assertRaises(ValueError):
                check_terrain_owner(bad)
