#!/usr/bin/env python3
"""Negative evidence must fail the same judge used by the live server run."""
import copy
import importlib.util
import pathlib
import re
import threading
import types
import unittest

spec = importlib.util.spec_from_file_location("judge", pathlib.Path(__file__).with_name("collision-range-judge.py"))
judge = importlib.util.module_from_spec(spec)
spec.loader.exec_module(judge)


class CollisionJudgeTest(unittest.TestCase):
    def timed_records(self, catch_up=False, stall=False):
        rows = self.records()
        start = dict(rows[0], schema=2, ticks=200)
        physics = []
        for t in range(1, 201):
            sample = copy.deepcopy(rows[1 if t == 1 else 2])
            tick = min(200, t + 44) if catch_up and t > 116 else t
            elapsed = t * 20_000_000 + (2_100_000_000 if stall and t > 116 else 0)
            sample.update(step=t, tick=tick, elapsedNanos=elapsed)
            physics.append(sample)
        blocks = [dict(rows[3], tick=t) for t in range(1, 201)]
        return [start, *physics, *blocks, dict(rows[-1], ticks=200,
                elapsedNanos=physics[-1]['elapsedNanos'] + 20_000_000)]

    def test_monotonic_coverage_distinguishes_game_catchup_from_a_real_pause(self):
        caught_up = self.timed_records(catch_up=True)
        self.assertTrue(judge.judge(caught_up)['passed'])
        caught_up[0]['schema'] = 1
        self.assertFalse(judge.judge(caught_up)['passed'], 'old evidence retains its original strict verdict')
        stalled = judge.judge(self.timed_records(stall=True))
        self.assertEqual([('ship 1 physics covers recording', False)], [c for c in stalled['checks'] if not c[1]])
        sparse = self.timed_records()
        sparse[0].update(case='rest', ticks=10000)
        sparse[-1].update(ticks=10000, elapsedNanos=500_000_000_000)
        sparse[3:201] = []
        for sample in sparse[1:3]:
            sample['velocity'] = [0, 0, 0]
        sparse[3:-1] = [dict(sparse[3], tick=t) for t in range(1, 10001)]
        sparse_result = judge.judge(sparse)
        self.assertEqual([('ship 1 physics covers recording', False)],
                         [c for c in sparse_result['checks'] if not c[1]])

    def test_schema_three_must_account_for_every_engine_contact_event(self):
        rows = self.timed_records()
        rows[0]['schema'] = 3
        rows[-1].update(contactsDropped=0, contactsUnselected=0)
        rows.insert(-1, {'type': 'contact', 'phase': 'start', 'tick': 5, 'globalStep': 9, 'elapsedNanos': 1,
                         'a': 'engine#3', 'b': 'ship#1', 'pointCount': 1, 'points': []})
        self.assertTrue(judge.judge(rows)['passed'], 'contact rows are evidence; they never decide the case')
        for mutate in (lambda r: r[-1].update(contactsDropped=1), lambda r: r[-1].pop('contactsDropped')):
            with self.subTest(mutation=mutate):
                broken = copy.deepcopy(rows)
                mutate(broken)
                self.assertIn(('no engine contact telemetry lost', False), judge.judge(broken)['checks'])
        malformed = ('engine contact rows are well formed and name a recorded body', False)
        for mutate in (lambda c: c.update(a='ship#99', b='engine#3'), lambda c: c.update(phase='later'),
                       lambda c: c.update(pointCount=0, points=[{'position': [0, 0, 0], 'normal': [0, 1, 0],
                                                                  'velocity': [0, 0, 0], 'separation': 0}])):
            with self.subTest(mutation=mutate):
                broken = copy.deepcopy(rows)
                mutate(broken[-2])
                self.assertIn(malformed, judge.judge(broken)['checks'])

    def test_schema_two_cannot_hide_missing_invalid_or_nonmonotonic_times(self):
        self.assertTrue(judge.judge(self.timed_records())['passed'])
        mutations = [lambda r: r[1].pop('elapsedNanos'), lambda r: r[-1].pop('elapsedNanos'),
                     lambda r: r[1].update(elapsedNanos=-1), lambda r: r[2].update(elapsedNanos=1),
                     lambda r: r[1].update(elapsedNanos=True),
                     lambda r: r[0].update(schema=4),
                     lambda r: r[1].update(elapsedNanos=r[-1]['elapsedNanos'] + 1)]
        for mutate in mutations:
            with self.subTest(mutation=mutate):
                rows = self.timed_records()
                mutate(rows)
                self.assertFalse(judge.judge(rows)['passed'])

    def test_driver_waits_for_active_lifecycle_before_using_a_discovered_hull(self):
        driver_spec = importlib.util.spec_from_file_location(
            "driver", pathlib.Path(__file__).with_name("collision-range-drive.py"))
        driver = importlib.util.module_from_spec(driver_spec)
        driver_spec.loader.exec_module(driver)
        server = object.__new__(driver.Server)
        server.lines = []
        server.condition = threading.Condition()
        server.process = types.SimpleNamespace(poll=lambda: None)
        active = threading.Event()

        def activate():
            with server.condition:
                server.lines.append("lifecycle ship 17 ACTIVE\n")
                active.set()
                server.condition.notify_all()

        timer = threading.Timer(.35, activate)
        self.addCleanup(timer.cancel)

        def collide(request, dimension, expect=None):
            if request.startswith("hull "):
                timer.start()
                return re.search(expect, "collision hull engine=8 material=hull_plate")
            offset = len(server.lines)
            server.lines.append("collision hull engine=8 ship=ship#17\n")
            return offset

        server.collide = collide
        self.assertEqual("17", server.hull())
        self.assertTrue(active.is_set(), "a DISCOVERED handle cannot yet be launched or reset as an ACTIVE ship")

    def records(self):
        return [
            {"type": "start", "case": "speed", "speed": 10, "ticks": 3, "bodies": [1],
             "plane": 20, "axis": "z", "direction": 1},
            {"type": "physics", "ship": 1, "step": 1, "tick": 1,
             "position": [0, 80, 18], "velocity": [0, 0, 10], "spin": [0, 0, 0], "mass": 122500,
             "bounds": [-3.5, 79.5, 14.5, 3.5, 80.5, 21.5]},
            {"type": "physics", "ship": 1, "step": 2, "tick": 2,
             "position": [0, 80, 18], "velocity": [0, 0, 0], "spin": [0, 0, 0], "mass": 122500,
             "bounds": [-3.5, 79.5, 14.5, 3.5, 80.5, 21.5]},
            *[{"type": "blocks", "ship": 1, "tick": t, "count": 49, "digest": "abc"}
              for t in range(1, 4)],
            {"type": "end", "ticks": 3, "dropped": 0, "writerDropped": 0, "costNanos": 20000},
        ]

    def test_contact_speed_uses_measured_velocity(self):
        rows = self.records()
        self.assertTrue(judge.judge(rows)["passed"])
        rows[1]["velocity"][2] = 5
        self.assertFalse(judge.judge(rows)["passed"])

    def test_missing_or_overflowing_evidence_fails_closed(self):
        for mutate in [lambda r: r.pop(), lambda r: r[-1].update(dropped=1),
                       lambda r: r[-1].update(writerDropped=1), lambda r: r.pop(2),
                       lambda r: r[1].update(mass=float("nan")), lambda r: r.pop(3)]:
            rows = copy.deepcopy(self.records())
            mutate(rows)
            self.assertFalse(judge.judge(rows)["passed"])

    def test_diagonal_speed_is_not_mistaken_for_its_axial_component(self):
        rows = self.records()
        rows[1]["velocity"] = [50 ** .5, 0, 50 ** .5]
        self.assertTrue(judge.judge(rows)["passed"])

    def test_slowdown_beside_a_distant_ship_is_not_contact(self):
        rows = self.records()
        rows[0]["bodies"] = [1, 2]
        for r in rows[1:3]:
            r["globalStep"] = r["step"]
        peer = []
        for r in rows[1:3]:
            sample = copy.deepcopy(r)
            sample.update(ship=2, position=[100, 80, 25], bounds=[97, 79, 21.5, 103, 81, 28.5])
            peer.append(sample)
        blocks = [dict(r, ship=2) for r in rows if r["type"] == "blocks"]
        rows[-1:-1] = peer + blocks
        self.assertFalse(judge.judge(rows)["passed"])

    def test_backend_collision_margin_does_not_require_interpenetrating_bounds(self):
        rows = self.records()
        rows[0]["bodies"] = [1, 2]
        for r in rows[1:3]:
            r["globalStep"] = r["step"]
        peers = []
        for r in rows[1:3]:
            sample = copy.deepcopy(r)
            # Real 45-degree graze: the pre-response boxes are separated transversely by 0.012 m.
            sample.update(ship=2, position=[7.012, 80, 25], bounds=[3.512, 79, 21.5, 10.512, 81, 28.5])
            peers.append(sample)
        blocks = [dict(r, ship=2) for r in rows if r["type"] == "blocks"]
        rows[-1:-1] = peers + blocks
        self.assertTrue(judge.judge(rows)["passed"])

    def test_a_drop_frozen_above_the_pad_is_not_a_landing(self):
        rows = self.records()
        start = dict(rows[0], case="drop", ticks=100)
        physics = []
        for t in range(1, 101):
            sample = copy.deepcopy(rows[1])
            sample.update(tick=t, step=t, position=[0, 100 if t == 1 else 99, 0], velocity=[0, 0, 0],
                          bounds=[-1, 98.5, -1, 1, 99.5, 1])
            physics.append(sample)
        blocks = [dict(rows[3], tick=t) for t in range(1, 101)]
        self.assertFalse(judge.judge([start, *physics, *blocks, dict(rows[-1], ticks=100)])["passed"])

    def test_miss_cannot_hide_an_overlap_between_two_game_ticks(self):
        rows = self.records()
        start = dict(rows[0], case="miss", ticks=1, bodies=[1, 2])
        samples = []
        for ship, positions in ((1, [(0, -20), (0, 0), (0, 20)]), (2, [(10, 0), (0, 0), (10, 0)])):
            for step, (x, z) in enumerate(positions, 1):
                sample = copy.deepcopy(rows[1])
                sample.update(ship=ship, step=step, globalStep=step, tick=1, position=[x, 80, z],
                              bounds=[x - 1, 79, z - 1, x + 1, 81, z + 1])
                samples.append(sample)
        blocks = [dict(rows[3], ship=ship, tick=1) for ship in (1, 2)]
        self.assertFalse(judge.judge([start, *samples, *blocks, dict(rows[-1], ticks=1)])["passed"])

    def miss_records(self):
        rows = self.records()
        start = dict(rows[0], case="miss", ticks=3, bodies=[1, 2])
        samples = []
        for ship in (1, 2):
            for step in range(1, 4):
                x, z = (0, (step - 2) * 20) if ship == 1 else (10, 0)
                sample = copy.deepcopy(rows[1])
                sample.update(ship=ship, step=step, globalStep=step, tick=step, position=[x, 80, z],
                              bounds=[x - 1, 79, z - 1, x + 1, 81, z + 1])
                samples.append(sample)
        blocks = [dict(r, ship=ship) for ship in (1, 2) for r in rows if r["type"] == "blocks"]
        return [start, *samples, *blocks, rows[-1]]

    def test_partial_final_callback_uses_conservative_boundary_separation(self):
        rows = self.miss_records()
        self.assertTrue(judge.judge(rows)["passed"])
        rows = [r for r in rows if not (r["type"] == "physics" and r["ship"] == 2 and r["step"] == 3)]
        self.assertTrue(judge.judge(rows)["passed"])

    def test_unmatched_interior_callback_is_never_ignored(self):
        rows = self.miss_records()
        rows = [r for r in rows if not (r["type"] == "physics" and r["ship"] == 2 and r["step"] == 2)]
        next(r for r in rows if r["type"] == "physics" and r["ship"] == 2 and r["step"] == 3)["step"] = 2
        self.assertFalse(judge.judge(rows)["passed"])

    def test_rest_requires_ten_thousand_distinct_ticks_and_unchanged_digest(self):
        rows = self.records()
        rows[0].update(case="rest", ticks=10000)
        self.assertFalse(judge.judge(rows)["passed"])
        rows = [rows[0], rows[1], rows[2]]
        rows[1]["velocity"] = [0, 0, 0]
        rows.extend({"type": "blocks", "ship": 1, "tick": t, "count": 49, "digest": "abc"}
                    for t in range(1, 10001))
        rows.append({"type": "end", "ticks": 10000, "dropped": 0, "writerDropped": 0, "costNanos": 1})
        self.assertFalse(judge.judge(rows)["passed"], "physics cannot disappear after tick two")
        for t in range(3, 10001):
            sample = copy.deepcopy(rows[1])
            sample.update(tick=t, step=t)
            rows.insert(t, sample)
        self.assertTrue(judge.judge(rows)["passed"])
        next(r for r in rows if r["type"] == "blocks" and r["tick"] == 4000)["digest"] = "changed"
        self.assertFalse(judge.judge(rows)["passed"])


if __name__ == "__main__":
    unittest.main()
