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
        observer = ["LAND IDENTITY 30 7 true 13 13", "LAND WITNESS 30 7 false 0"]
        check_terrain_owner(rows + observer)
        for invalid in (observer[:1], observer[1:], ["LAND MAPPED 30 7 false 0 13 13"] + observer):
            with self.assertRaises(ValueError):
                check_terrain_owner(rows + invalid)
        for bad in [rows[:2]+rows[3:], rows[:3]+rows[4:], rows+rows[3:4],
                    [l.replace('6 true 29 30', '6 false 29 30') for l in rows],
                    [l.replace('6 true 29 30', '6 true 28 30') for l in rows],
                    [l.replace('6 true 0 29', '6 false 0 29') for l in rows],
                    [l.replace('IDENTITY 30 6', 'IDENTITY 30 7') for l in rows],
                    [l.replace('29 30', '29 28') for l in rows]]:
            with self.subTest(rows=bad), self.assertRaises(ValueError):
                check_terrain_owner(bad)


class MeasuredMotion(unittest.TestCase):
    def test_rolling_force_requires_matching_intervals_and_successors(self):
        from pathlib import Path
        import fall_balance
        import vertical_flight
        lines = Path(__file__).with_name('keel128-landing.txt').read_text().splitlines()
        rows = fall_balance.audit(lines)
        with self.assertRaises(ValueError):
            require_motion(rows)
        dv, dw = vertical_flight.verify_landing(lines, rows, 6)
        self.assertLess(max(dv, dw), 1e-9)
        for changed, timeline in [(lines, []), (lines, rows+rows),
                                  ([l for l in lines if 'VCLOADMAP ' not in l], rows)]:
            with self.assertRaises(ValueError):
                vertical_flight.verify_landing(changed, timeline, 6)
        for axis in [6, 9]:
            altered = []
            for line in lines:
                if line.startswith('LAND INPUT 31106 '):
                    parts = line.split()
                    parts[axis] = str(float(parts[axis]) + 1e-4)
                    line = ' '.join(parts)
                altered.append(line)
            with self.assertRaises(ValueError):
                vertical_flight.verify_landing(altered, rows, 6)


class Dispatch(unittest.TestCase):
    def test_queue_matches_each_wrapped_body_exactly_once(self):
        from vertical_flight import verify_queues
        q = 'VCQUEUE 610 6 0 0'
        m = 'VCLOADMAP 610 6 1 0 0 0 0 0 0'
        rows = [q, m, q.replace(' 6 ', ' 7 '), m.replace(' 6 1 ', ' 7 2 ')]
        self.assertEqual(verify_queues(rows), 2)
        for wrong in [[], rows[:-1], rows[1:], rows[1::-1]+rows[2:], rows*2,
                      [q.replace('0 0', '0 nan')]+rows[1:], [q+' 1']+rows[1:],
                      [q.replace('0 0', '0 0.1')]+rows[1:]]:
            with self.assertRaises(ValueError):
                verify_queues(wrong)

    def test_carrier_parity_alone_does_not_prove_survivor_motion(self):
        from vertical_flight import verify_survivors
        from host_balance import Result
        a = Result(10, 1, 0, 0, 0, 0, 2e-10, -.23)
        b = Result(16, 0, 0, 0, None, None, None, None)
        self.assertEqual(verify_survivors([a,b]), (2e-10, -.23))
        for bad in (a._replace(survivor_error=.00047), a._replace(energy_error=float('nan')),
                    a._replace(survivor_error=None)):
            with self.assertRaises(ValueError):
                verify_survivors([bad,b])


class GroundRegistration(unittest.TestCase):
    def test_observer_cannot_supply_the_ground_id(self):
        from vertical_flight import check_terrain_owner
        trace = ['LAND CLAIM true 30 0.8 7 6 0 0 0', 'LAND INPUT 30',
                 'LAND WITNESS 30 6 true 0', 'LAND WITNESS 30 7 false 0']
        with self.assertRaises(ValueError):
            check_terrain_owner(trace)

    def test_ray_must_agree_with_independent_registration_and_claim(self):
        from vertical_flight import check_terrain_owner
        registry = ['VCGROUND IDS {minecraft:dimension:minecraft:overworld=0}']
        trace = ['VCGROUND HIT 30 minecraft:dimension:minecraft:overworld 0 0 true true true 4.0',
                 'LAND CLAIM true 30 0.8 0 6 0 0 0', 'LAND INPUT 30', 'LAND WITNESS 30 6 true 0']
        check_terrain_owner(registry + trace)
        for old, new in [('30', '29'), ('0 0 true', '7 0 true'), ('0 0 true', '0 7 true'),
                         ('0 0 true', '0 0 false'), ('0 0 true', '7 7 true'), ('4.0', 'nan')]:
            with self.subTest(value=new), self.assertRaises(ValueError):
                check_terrain_owner(registry + [trace[0].replace(old, new)] + trace[1:])
        for invalid in ([trace[0]] + trace, trace[1:] + trace[:1]):
            with self.assertRaises(ValueError):
                check_terrain_owner(registry + invalid)

    def test_ground_proof_is_dimension_specific_and_originates_on_the_server(self):
        from vertical_flight import check_terrain_owner
        world = 'minecraft:dimension:minecraft:overworld'
        registry = 'VCGROUND IDS {' + world + '=23, minecraft:dimension:voidcraft:space=0}'
        ray = 'VCGROUND HIT 30 ' + world + ' 23 23 true true true 4.0'
        claim = ['LAND CLAIM true 30 0.8 23 6 0 0 0', 'LAND INPUT 30', 'LAND WITNESS 30 6 true 0']
        check_terrain_owner([registry, ray] + claim)
        wrong = registry.replace('23', '27')
        for bad in ([registry], [ray], [wrong, ray], [ray, registry], [registry, ray, wrong],
                    [registry, ray.replace(world, 'minecraft:dimension:voidcraft:space')]):
            with self.subTest(trace=bad), self.assertRaises(ValueError):
                check_terrain_owner(bad + claim)
        with self.assertRaises(ValueError):
            check_terrain_owner([registry, ray] + claim + [wrong])

    def test_live_acceptance_cannot_drop_both_registry_and_ray(self):
        from vertical_flight import check_terrain_owner
        rows = ['LAND CLAIM true 30 0.8 0 6 0 0 0', 'LAND INPUT 30', 'LAND WITNESS 30 6 true 0']
        with self.assertRaises(ValueError):
            check_terrain_owner(rows, require_registry=True)


class SurvivorCensus(unittest.TestCase):
    def setUp(self):
        self.trace = ['VCERODE STOCK 0 0 1 2', 'VCERODE STOCK 0 0 2 2', 'VCERODE STOCK 0 0 3 2',
                      'VCERODE STOCK 1 4 1 2', 'VCERODE STOCK 1 4 2 2',
                      'VCERODE MASS 0 1 2 1000 Block{test:hull}',
                      'VCERODE MASS 0 2 2 1500 Block{test:computer}',
                      'VCERODE MASS 0 3 2 1200 Block{test:door}[open=false]',
                      'VCERODE MASS 4 1 2 1000 Block{test:hull}',
                      'VCERODE MASS 4 2 2 2000 Block{test:helm}',
                      'LAND HULL 0 2 2 Block{test:computer}', 'LAND HULL 0 3 2 Block{test:door}[open=true]',
                      'LAND EDIT 9 0 0 100 0 2 2 Block{test:computer}',
                      'VCERODE LOSS 5 0 1 4 2 2', 'VCERODE LOSS 5 1 0 0 1 2']
        self.saved = ['4,1,2=Block{test:hull}', '0,3,2=Block{test:door}[open=true]']

    def test_split_ground_and_ship_losses_by_identity(self):
        from vertical_flight import survivor_census
        result = survivor_census(self.trace, [1, 1], self.saved)
        self.assertEqual([{'test:hull': 1}, {'test:helm': 1}], result['pair_blocks'])
        self.assertEqual({'test:computer': 1}, result['fall_blocks'])
        self.assertEqual([1200, 1000], result['surviving_kg'])

    def test_unchanged_totals_cannot_mask_wrong_side_reused_or_replaced_cells(self):
        from vertical_flight import survivor_census
        for i, before, after in [(10, '0 2 2', '0 1 2'), (12, '0 2 2', '4 1 2'),
                                 (12, '0 2 2', '0 1 2'), (13, '0 1 4', '0 0 4'),
                                 (14, '1 0 0', '1 0 4'), (11, 'door', 'plating'),
                                 (6, '1500', 'nan'), (12, 'computer', 'helm')]:
            changed = self.trace.copy()
            changed[i] = changed[i].replace(before, after)
            with self.subTest(line=changed[i]), self.assertRaises(ValueError):
                survivor_census(changed, [1, 1], self.saved)
        for invalid in [self.saved[:1], self.saved * 2, [self.saved[0].replace('hull', 'helm'), self.saved[1]]]:
            with self.assertRaises(ValueError):
                survivor_census(self.trace, [1, 1], invalid)

    def test_missing_save_is_incomplete_evidence(self):
        from vertical_flight import survivor_census
        with self.assertRaisesRegex(ValueError, 'missing saved census'):
            survivor_census(self.trace, [1, 1], None)
