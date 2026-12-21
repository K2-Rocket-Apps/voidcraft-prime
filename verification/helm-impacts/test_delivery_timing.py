import unittest

from delivery_timing import timings


class TimingTest(unittest.TestCase):
    def setUp(self):
        self.log = [
            "VCSENDTIME 3107 100",
            "VCRECEIVE 3107 105 110 112",
            "VCSENDTIME 3109 114",
            "VCRECEIVE 3109 120 140 147",
            "VCRENDERTIME SECONDARY 3109 148 156 159 161",
            "VCRENDERTIME MAIN 3109 162 166 170 179",
            "VCRENDERTIME MAIN 3109 200 210 220 240",
            "VCSENDTIME 3110 245",
        ]

    def test_first_main_submission_splits_queue_mesh_and_draw_costs(self):
        r = timings(self.log)
        self.assertEqual(3, r.sent)
        self.assertEqual(2, r.received)
        self.assertEqual(1, len(r.main))
        self.assertEqual((3109, 6, 20, 7, 15, 4, 4, 9), r.main[0])
        self.assertEqual(65, sum(r.main[0][1:]))

    def test_mixed_or_reordered_histories_do_not_measure_delivery(self):
        for bad in [self.log[1:], self.log[:3] + self.log[4:], self.log[:5],
                    self.log + [self.log[1]], self.log + ['VCRECEIVE 3110 244 246 247'],
                    self.log + ['VCRENDERTIME MAIN 3107 249 250 251 253'],
                    self.log + ['VCRENDERTIME MAIN 3109 249 250 251 250']]:
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                timings(bad)
