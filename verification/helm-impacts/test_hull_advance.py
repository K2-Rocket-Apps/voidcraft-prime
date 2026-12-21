import unittest

import hull_advance


def flight():
    rows = []
    # A loses its bow. Its surviving centre moves two metres aft.
    # B's centre moves one metre forward on the same callback.
    for step, gap, shift, speed, first, end, ack in [
            (30, 10, 0, 8, 0, 1, 0), (36, 9, 2, 5, 1, 2, 1),
            (42, 6, 2, -1, 2, 2, 2), (48, 5, 2, 1, 2, 3, 2)]:
        rows.extend([
            f'VCPAIR LOCAL {step} {step//6}',
            f'VCERODE ACTIVE {step} 100 100 0 0 {gap} 0 0 0' + ' 0'*12,
            f'VCERODE INPUT {step} 0 0 {shift} 0 0 0' + ' 0'*12 + ' 0 0 0 1 0 0 0 1 1 1',
            f'VCPAIR RESULT {step} 10 10 0 1 {first} {end} {ack} 1 800 0 0 0',
            f'VCPAIR MOTION {step} {speed}' + ' 0'*18])
    rows.insert(1, 'VCERODE CLAIM true 30 pair')
    return rows


class HullAdvanceTest(unittest.TestCase):
    def test_first_reversal_excludes_secondary_hit_and_centre_shift(self):
        result = hull_advance.measure(flight())
        self.assertEqual((30, 42, 2, 2, 6.), (result.start, result.turn, result.failed,
                                              result.applied, result.advance))
        hull_advance.require_progress(result)

    def test_rejects_paid_but_unapplied_and_one_step_impacts(self):
        for index, before, after in [(14, '2 2 2', '2 2 1'), (10, '36 5', '36 -5')]:
            rows = flight()
            rows[index] = rows[index].replace(before, after)
            with self.assertRaises(ValueError):
                hull_advance.require_progress(hull_advance.measure(rows))

    def test_missing_callback_fault_or_corrupt_pose_cannot_pass(self):
        for i, before, after in [(6, '36 6', '36 9'), (8, '0 0 0 1', '0 0 0 0'),
                                 (7, '100 100', 'nan 100'), (15, 'MOTION', 'STALE')]:
            rows = flight()
            rows[i] = rows[i].replace(before, after)
            with self.assertRaises(ValueError):
                hull_advance.measure(rows)
        with self.assertRaises(ValueError):
            hull_advance.measure(flight() + ['VCERODE FAULT pair'])

    def test_unrelated_claim_or_missing_owned_interval(self):
        for event in ['VCERODE CLAIM true 1 pair', 'VCERODE CLAIM true 30 ground',
                      'VCERODE CLAIM false 30 pair', 'VCERODE CLAIM true 30 pair\nVCERODE MISSING 36']:
            with self.subTest(event=event), self.assertRaises(ValueError):
                rows = flight()
                rows[1] = event
                hull_advance.measure(rows)

    def test_rejects_free_or_fictitious_failures(self):
        for bad in ['0 0', '10 12', '-1 1']:
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                hull_advance.measure([line.replace('RESULT 30 10 10', 'RESULT 30 ' + bad) for line in flight()])

    def test_rotating_the_new_origin_does_not_count_as_advancing(self):
        # A half turn maps the two-metre origin shift to negative Z.
        rows = flight()
        rows[13] = rows[13].replace('0 0 0 1 0 0 0 1 1 1', '0 1 0 0 0 0 0 1 1 1')
        self.assertEqual(hull_advance.measure(rows).advance, 2.)

    def test_no_silent_clock_gaps_or_late_claims(self):
        original = flight()
        for rows in (original + ['VCPAIR LOCAL 54 9'], original + ['VCPAIR REJECTION'],
                     original[:1] + original[2:6] + original[1:2] + original[6:],
                     original[1:2] + original[:1] + original[2:],
                     original[:6] + ['VCPAIR LOCAL 35 6'] +
                     [r.replace('LOCAL 36 6', 'LOCAL 36 7').replace('LOCAL 42 7', 'LOCAL 42 8')
                      .replace('LOCAL 48 8', 'LOCAL 48 9') for r in original[6:]],
                     [r.replace('RESULT 30 10 10 0 1 0 1 0', 'RESULT 30 10 10 0 1 0 1 1') for r in original]):
            with self.subTest(last=rows[-1]), self.assertRaises(ValueError):
                hull_advance.measure(rows)

    def test_peak_precedes_first_outward_reading(self):
        rows = [r.replace('ACTIVE 36 100 100 0 0 9', 'ACTIVE 36 100 100 0 0 4') for r in flight()]
        result = hull_advance.measure(rows)
        self.assertEqual((result.peak_advance, result.advance), (8., 6.))
        with self.assertRaises(ValueError):
            hull_advance.require_progress(hull_advance.measure([r.replace('MOTION 36 5', 'MOTION 36 0') for r in rows]))
