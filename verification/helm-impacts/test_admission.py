import unittest
from admission import verify


def trace(initial=0, after=4, bodies='1/2', late=False):
    def frame(tick, cells):
        return (f'HELMTRACE {tick} ship crash #669: committed={cells} joulesA={cells} joulesB={cells} '
                f'cellsA={cells} cellsB={cells} ground crash #651: committed=1 joules=1 cells=1')
    return ['ASCENTTOUR KEY voidcraft.helm.forward pressed',
            'HELMSTEP 88 1 2 2 2 2000 p[x=0 y=0 z=0] v[x=0 y=0 z=0] v[x=0 y=0 z=48]',
            'HELMSTEP 88 2 2 2 2 2000 p[x=0 y=0 z=0] v[x=0 y=0 z=100] v[x=0 y=0 z=-10]',
            frame(9, initial), f'HELMHIT 88 MEASURED 100 bodies={bodies}',
            frame(10, initial if late else after), frame(11, initial if late else after), frame(29, after)]


class AdmissionTest(unittest.TestCase):
    def test_same_response_and_new_receipt(self):
        verify(trace(), 'pair', 90)

    def test_rejects_an_earlier_receipt(self):
        with self.assertRaises(SystemExit):
            verify(trace(initial=4), 'pair', 90)

    def test_rejects_delayed_damage(self):
        with self.assertRaises(SystemExit):
            verify(trace(late=True), 'pair', 90)

    def test_ground_witness_at_pair_callback_is_not_a_pair_strike(self):
        with self.assertRaises(SystemExit):
            verify(trace(bodies='2/ground'), 'pair', 90)

    def test_unidentified_witness_is_inconclusive(self):
        with self.assertRaises(SystemExit):
            verify(trace(bodies=''), 'pair', 90)

    def test_a_later_strike_cannot_hide_dropped_callbacks_during_approach(self):
        rows = trace()
        rows.insert(1, "HELMTRACE 8 {OVERRUN=125}")
        with self.assertRaises(SystemExit):
            verify(rows, 'pair', 90)

    def test_initial_world_creation_overrun_does_not_invalidate_an_intact_flight(self):
        verify(["HELMTRACE 2 {OVERRUN=9}"] + trace(), 'pair', 90)


def axial(first, last):
    rows = trace()
    for i, amount in ((5, first), (6, first), (7, last)):
        rows[i] = rows[i].replace('joulesA=4 joulesB=4', f'joulesA={amount} joulesB={amount}')
    return rows


class ImmediateReboundTest(unittest.TestCase):
    def test_one_paid_fitting_cannot_mask_most_work_after_rebound(self):
        with self.assertRaisesRegex(SystemExit, 'after rebound'):
            verify(axial(1, 1000), 'pair', 90)

    def test_majority_by_end_of_response_tick_survives_this_necessary_check(self):
        verify(axial(8, 10), 'pair', 90)

    def test_inconsistent_cumulative_work_is_not_temporal_evidence(self):
        with self.assertRaisesRegex(SystemExit, 'regressed'):
            verify(axial(12, 10), 'pair', 90)

    def test_a_later_tick_cannot_replace_missing_response_tick_counters(self):
        rows = axial(8, 10)
        rows[5] = rows[5].replace('joulesA=8', 'unreported')
        with self.assertRaisesRegex(SystemExit, 'missing response'):
            verify(rows, 'pair', 90)

    def test_target_motion_must_be_observed(self):
        rows = axial(8, 10)
        del rows[1]
        with self.assertRaisesRegex(SystemExit, 'missing pair'):
            verify(rows, 'pair', 90)


def vertical(pair_step=88, fall_step=101, target=True, stale=False):
    def frame(tick, ship, ground):
        return (f'HELMTRACE {tick} ship crash #669: committed={ship} joulesA={ship} joulesB={ship} '
                f'cellsA={ship} cellsB={ship} ground crash #651: committed={ground} joules={ground} cells={ground}')

    def step(callback, who, before, after, revision=2):
        return (f'HELMSTEP {callback} {who} 2 2 {revision} 2000 p[x=0 y=0 z=0] '
                f'v[x=0 y={before} z=0] v[x=0 y={after} z=0]')

    rows = ['ASCENTTOUR KEY voidcraft.helm.up pressed'] * 2
    if target:
        rows.append(step(pair_step, 1, 10, 55, 4 if stale else 2))
    rows += [step(pair_step, 2, 77, 58), frame(9, 0, 0), f'HELMHIT {pair_step} MEASURED 67 bodies=1/2',
             frame(10, 2, 0), frame(11, 4, 0), step(fall_step, 1, -35, 1), frame(20, 4, 0),
             f'HELMHIT {fall_step} MEASURED 35 bodies=1/ground', frame(21, 4, 2), frame(22, 4, 4)]
    return rows


class VerticalFlightTest(unittest.TestCase):
    def test_both_impacts_in_order(self):
        verify(vertical(), 'vertical', 30)

    def test_pre_strike_ground_contact_cannot_stand_in_for_the_fall(self):
        with self.assertRaisesRegex(SystemExit, 'fall must follow'):
            verify(vertical(fall_step=70), 'vertical', 30)

    def test_missing_upper_body_at_underside_response(self):
        with self.assertRaisesRegex(SystemExit, 'missing or ambiguous motion'):
            verify(vertical(target=False), 'vertical', 30)

    def test_stale_upper_body_even_if_totals_increase(self):
        with self.assertRaisesRegex(SystemExit, 'geometry changed'):
            verify(vertical(stale=True), 'vertical', 30)


class RevisionTest(unittest.TestCase):
    def test_stale_stationary_target_cannot_validate_a_ram(self):
        rows = trace()
        rows[1] = rows[1].replace('88 1 2 2 2', '88 1 2 2 4')
        with self.assertRaisesRegex(SystemExit, 'geometry changed for ship 1'):
            verify(rows, 'pair', 90)

    def test_zero_generation_is_unavailable_even_if_all_three_fields_match(self):
        rows = trace()
        rows[2] = rows[2].replace('88 2 2 2 2', '88 2 0 0 0')
        with self.assertRaisesRegex(SystemExit, 'invalid geometry revision'):
            verify(rows, 'pair', 90)

    def test_changed_mountain_ship_at_response_cannot_use_increasing_totals(self):
        rows = trace(bodies='2/ground')
        rows[2] = rows[2].replace('88 2 2 2 2', '88 2 57 58 58')
        rows[3] = rows[3].replace('committed=1 joules=1 cells=1', 'committed=0 joules=0 cells=0')
        with self.assertRaisesRegex(SystemExit, 'geometry changed'):
            verify(rows, 'mountain', 90)


def mountain(first, last):
    rows = trace(bodies='2/ground')
    for i, amount in ((3, 0), (5, first), (6, first), (7, last)):
        rows[i] = rows[i].replace('committed=1 joules=1 cells=1',
                                  f'committed={amount} joules={amount} cells={amount}')
    return rows


class MountainTimingTest(unittest.TestCase):
    def test_rock_reversal_with_almost_all_work_late_is_a_failure(self):
        with self.assertRaisesRegex(SystemExit, 'mountain work.*after rebound'):
            verify(mountain(181333336, 60060971672), 'mountain', 90)

    def test_credit_only_the_response_tick(self):
        rows = mountain(1, 100)
        rows[6] = rows[7].replace('HELMTRACE 29', 'HELMTRACE 11')
        with self.assertRaisesRegex(SystemExit, 'mountain work.*after rebound'):
            verify(rows, 'mountain', 90)

    def test_new_work_during_response_meets_only_the_timing_check(self):
        verify(mountain(8, 10), 'mountain', 90)

    def test_mountain_work_cannot_regress(self):
        with self.assertRaisesRegex(SystemExit, 'mountain work counters regressed'):
            verify(mountain(10, 9), 'mountain', 90)
