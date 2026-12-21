import base64
import unittest
from client_delivery import survey, require_timely


def frame(k, speed, left, right):
    def mask(bits):
        return base64.b64encode(bytes([bits])).decode()
    return f'HELMHULL {k} {speed} {mask(left)} {mask(right)}'


class ClientDelivery(unittest.TestCase):
    def test_probe_only_installs_once_in_an_existing_pair_tour(self):
        from client_delivery import instrument
        source = """    private static void watch(Minecraft client) {
        watchTicks++;
    }"""
        result = instrument(source)
        self.assertEqual(1, result.count("if (pair() && second) replicatedHulls(client);"))
        self.assertIn("getChunkNow", result)
        self.assertEqual(1, result.count("VCSTREAM CLIENT "))
        self.assertEqual(1, result.count("HELMPOSE "))
        self.assertIn("getRenderTransform().getShipToWorld()", result)
        self.assertNotIn("KiteAxial", result)
        for invalid in (source + source, result, ""):
            with self.assertRaises(ValueError):
                instrument(invalid)

    losses = ['VCERODE LOSS 4 0 0 -28669965 128 12290026',
              'VCERODE LOSS 4 1 1 -28665869 128 12290027',
              'VCERODE LOSS 10 2 1 -28665869 128 12290026']

    def test_separate_server_and_replication_delay_on_integrated_clock(self):
        from client_delivery import timing
        # Render thread receives failure 1 before failure 0. A late server
        # batch must not count as transport lag or hide an earlier failure.
        rows = [frame(1, 80, 3, 3), frame(2, -1, 3, 1), frame(3, -2, 2, 0)]
        stamps = ["VCSTREAM CLIENT 1 1", "VCERODE EDIT 10 0 1 0 23 8 2",
                  "VCSTREAM CLIENT 30 2", "VCERODE EDIT 15 1 0 1 24 8 7", "VCSTREAM CLIENT 55 3",
                  "VCERODE EDIT 40 2 0 1 25 9 1"]
        # Delivery timestamps are flushed after the fact. One batch can straddle the turn.
        result = timing(self.losses + rows + stamps, 3, 2)
        self.assertEqual((2, 1, 1, 25), result)
        self.assertEqual((2, 1, 1, 25), timing(self.losses + rows + stamps, 2, 2))
        for i, invalid in [(0, ""), (2, "VCSTREAM CLIENT 1 2"), (3, "VCERODE EDIT 15 0 0 1 24 8 7"),
                           (4, "VCSTREAM CLIENT 55 2"), (3, "VCERODE EDIT 8 1 0 1 24 8 7"),
                           (1, "VCERODE EDIT 10 0 0 1 23 8 2"), (4, "VCSTREAM CLIENT 55 4"), (5, "")]:
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                timing(self.losses + rows + stamps[:i] + [invalid] + stamps[i+1:], 3, 2)

    def test_later_scrape_and_receipts_arriving_after_frames(self):
        rows = [frame(1, 80, 3, 3), frame(2, 10, 2, 1), frame(3, -1, 2, 0)]
        result = survey(rows + self.losses, 2, 2)
        self.assertEqual((result.visible, result.pending, result.at_turn, result.final), (2, 0, 3, 3))
        require_timely(result)

    def test_orbit145_idle_tick_requires_intact_approach_before_first_change(self):
        idle = frame(1, 0, 3, 3)
        second = frame(2, .1999, 3, 3)
        end = frame(3, -.1, 2, 0)
        observed = survey([idle, second, end] + self.losses, 3, 2)
        self.assertEqual((3, 3, 0), (observed.at_turn, observed.visible, observed.pending))
        for invalid in ([idle, frame(2, 0, 3, 3), end],
                        [idle, frame(2, .2, 2, 3), end],
                        [frame(1, -.01, 3, 3), second, end],
                        [frame(1, 0, 3, 2), second, end],
                        [idle, frame(2, 0, 6, 3), end],
                        [idle, frame(3, 1, 3, 3), frame(4, -.1, 2, 0)]):
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                survey(invalid + self.losses, 3, 2)

    def test_final_census_cannot_erase_late_loss(self):
        rows = [frame(1, 80, 3, 3), frame(2, -1, 3, 1), frame(3, -2, 2, 0)]
        result = survey(self.losses + rows, 2, 2)
        self.assertEqual((result.visible, result.pending, result.final), (1, 1, 3))
        with self.assertRaises(ValueError):
            require_timely(result)

    def test_no_credit_for_missing_chunk_changed_identity_or_wrong_cell(self):
        start = frame(1, 80, 3, 3)
        end = frame(3, -1, 2, 0)
        for frames in [[end], [start, 'HELMHULL 2 10 missing', end], [start, frame(2, -1, 1, 0)],
                       [start, end, frame(4, -2, 3, 0)], [start, frame(2, 2, 2, 0)],
                       [start, frame(2, -1, 2, 1)], [start, frame(2, -1, 6, 0)],
                       [start, frame(1, -1, 2, 0)], [start, frame(2, 'nan', 2, 0)]]:
            with self.subTest(frames=frames), self.assertRaises(ValueError):
                survey(self.losses + frames, 2, 2)
