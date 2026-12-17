import unittest
from weather import check


class ProjectedWeatherTest(unittest.TestCase):
    def setUp(self):
        self.flight = [
            'ASCENTTOUR KEY voidcraft.helm.forward pressed',
            'HELMWEATHER resident',
            'HELMWEATHER skipped -1822.0 -2301.0',
            'HELMWEATHER sentinel',
            'ASCENTTOUR DONE',
        ]

    def test_a_slow_projected_heightmap_is_a_failure(self):
        for caller in ('occlude', 'useBiomeAtWorldPos'):
            rows = self.flight[:2] + ['HELMCHUNK 1 6471561241 -115 -150 minecraft:full true '
                                      'ServerLevel.wrapOperation$zhm000$valkyrienskies$' + caller] + self.flight[2:]
            with self.assertRaisesRegex(ValueError, 'weather'):
                check(rows)

    def test_negative_replays_require_both_resident_and_deferred_calls(self):
        for i in range(len(self.flight)):
            with self.subTest(i=i), self.assertRaises(ValueError):
                check(self.flight[:i] + self.flight[i+1:])

    def test_an_occluded_column_cannot_substitute_for_a_deferred_call(self):
        with self.assertRaises(ValueError):
            check(self.flight[:2] + self.flight[3:])

    def test_a_second_transform_into_shipyard_space_invalidates_the_flight(self):
        self.flight[2] = 'HELMWEATHER skipped 2.8665638965122968E7 -1.2296950415243775E7'
        with self.assertRaisesRegex(ValueError, 'projection'):
            check(self.flight)

    def test_unrelated_calls_cannot_be_attributed_to_weather(self):
        rows = self.flight[:2] + ['HELMCHUNK 1 88000001 -115 -150 minecraft:full true Level.getBlockState',
                                 'HELMCHUNK 1 99000001 -115 -150 minecraft:full false '
                                 'ServerLevel.wrapOperation$foo$valkyrienskies$occlude'] + self.flight[2:]
        self.assertEqual((1, 1, 1), check(rows))
