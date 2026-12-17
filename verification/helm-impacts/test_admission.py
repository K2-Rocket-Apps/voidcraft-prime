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
