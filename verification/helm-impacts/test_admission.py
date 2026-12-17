import unittest
from admission import verify


def trace(initial=0, after=4, bodies='1/2', late=False):
    def frame(tick, cells):
        return (f'HELMTRACE {tick} ship crash #669: committed={cells} joulesA={cells} joulesB={cells} '
                f'cellsA={cells} cellsB={cells} ground crash #651: committed=1 joules=1 cells=1')
    return ['ASCENTTOUR KEY voidcraft.helm.forward pressed',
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
