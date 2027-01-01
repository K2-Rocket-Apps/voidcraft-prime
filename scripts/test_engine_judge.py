"""Synthetic traces for the phase 3 replay checker. The fixtures are never a live game result."""

import copy
import json
import math
from pathlib import Path
import tempfile
import unittest

import engine_judge as judge

ONE = "1" * 32
TWO = "2" * 32
SHIP_IDS = [ONE, TWO]
COMMIT = "a" * 40
CLIENTS = ["helm", "observer"]


def hull(ship, step):
    return {
        "step": step,
        "pose": [step * 0.5, 0, 12 if ship == ONE else -12, 0, 0, 0, 1],
        "cells": ("3" if step == 8 else "4") * 64,
        "looks": "5" * 64,
        "blockEntities": "6" * 64,
        "depth": {str(i): 11.5 for i in range(256)} if ship == ONE and step == 8 else {},
    }


def solved(step):
    patch = {"step": step, "shipA": ONE, "shipB": TWO, "sectionA": 5, "cellA": 20,
             "crushed": 400, "torn": 50, "rubbed": 8, "cellsLost": 1}
    group = {"members": SHIP_IDS, "patches": [patch],
             "leftOut": {"count": 1, "crushed": 200, "torn": 0, "rubbed": 1, "cellsLost": 0},
             "ledger": {"crushed": 600, "torn": 50, "rubbed": 9}}
    scene = {"step": step, "ships": {ship: hull(ship, step) for ship in SHIP_IDS},
             "groups": {ONE: group} if step == 9 else {}}
    return {"run": "test", "commit": COMMIT, "step": step, "tick": step // 3,
            "scenes": {"port": scene, "starboard": copy.deepcopy(scene)}}


def drawn(solution, client, frame, repeat=False):
    result = copy.deepcopy(solution)
    result.update(client=client, frame=frame)
    for scene in result["scenes"].values():
        groups = scene.pop("groups")
        scene["effects"] = [] if repeat else [p for g in groups.values() for p in g["patches"]]
        if repeat:
            for ship in scene["ships"].values():
                ship["depth"] = {}
    return result


class ReplayJudgeTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.folder = Path(tmp.name)
        self.plan = {"commit": COMMIT, "run": "test", "clients": CLIENTS, "firstStep": 8, "lastStep": 10,
                     "scenes": {"port": SHIP_IDS, "starboard": SHIP_IDS}}
        self.solver = [solved(i) for i in range(8, 11)]
        self.clients = {}
        for client in CLIENTS:
            self.clients[client] = [
                drawn(self.solver[0], client, 23),
                drawn(self.solver[1], client, 24),
                drawn(self.solver[1], client, 25, repeat=True),
                drawn(self.solver[2], client, 26),
            ]
        self.frames = self.clients["observer"]
        self.crash = self.frames[1]["scenes"]["port"]
        self.hull = self.crash["ships"][ONE]

    def write(self):
        (self.folder / "run.json").write_text(json.dumps(self.plan), encoding="utf-8")
        files = {self.folder / "solver.jsonl": self.solver}
        for name, rows in self.clients.items():
            files[self.folder / name / "drawn.jsonl"] = rows
        for path, rows in files.items():
            path.parent.mkdir(exist_ok=True)
            path.write_text("".join(json.dumps(row) + "\n" for row in rows), encoding="utf-8")

    def check(self):
        self.write()
        return judge.check(self.folder)

    def rejects(self, message):
        with self.assertRaisesRegex(ValueError, message):
            self.check()

    def test_two_replays_and_both_views_include_each_step_and_real_frames(self):
        result = self.check()
        self.assertEqual(3, result["steps"])
        self.assertEqual(8, result["frames"])
        self.assertEqual(2, result["patches"])
        self.assertEqual(1024, result["probes"])

    def test_late_pose(self):
        self.hull["pose"] = self.frames[0]["scenes"]["port"]["ships"][ONE]["pose"]
        self.rejects("position")

    def test_missing_cell(self):
        self.hull["cells"] = "f" * 64
        self.rejects("cells")

    def test_early_effect(self):
        self.frames[0]["scenes"]["port"]["effects"] = self.crash["effects"]
        self.rejects("effect")

    def test_dropped_patch(self):
        self.crash["effects"].clear()
        self.rejects("effect")

    def test_wrong_ship(self):
        self.crash["ships"]["3" * 32] = self.crash["ships"].pop(ONE)
        self.rejects("ship")

    def test_wrong_step(self):
        self.hull["step"] += 1
        self.rejects("step")

    def test_repeated_frame_must_not_replay_the_effect(self):
        self.frames[2]["scenes"]["port"]["effects"] = self.crash["effects"]
        self.rejects("effect")

    def test_replays_cannot_drift_on_either_client(self):
        self.clients["helm"][1]["scenes"]["starboard"]["step"] += 1
        self.rejects("step")

    def test_partial_or_repeated_evidence_is_rejected(self):
        del self.frames[1]
        self.rejects("frame|effect")
        self.frames.pop()
        self.solver.pop()
        self.rejects("frame|effect|missing")

    def test_both_logs_cut_at_the_same_step_cannot_pass(self):
        self.solver.pop()
        for frames in self.clients.values():
            frames.pop()
        self.rejects("missing")

    def test_trailing_solver_or_client_rows_are_rejected(self):
        self.frames.append(drawn(self.solver[-1], "observer", 27, repeat=True))
        self.check()
        self.solver.append(solved(11))
        self.rejects("extra")
        self.solver.pop()
        self.frames.append(drawn(solved(11), "observer", 28))
        self.rejects("extra")

    def test_look_and_block_entity_digests_are_independent_of_the_cell_hash(self):
        for field in ("looks", "blockEntities"):
            old = self.hull[field]
            self.hull[field] = "e" * 64
            self.rejects(field)
            self.hull[field] = old

    def test_antipodal_quaternions_are_the_same_pose_and_a_small_excess_is_an_error(self):
        self.hull["pose"][3:] = [0, 0, 0, -1]
        self.check()
        self.hull["pose"][1] = 0.01
        self.check()
        self.hull["pose"][1] = 0.010001
        self.rejects("position")
        self.hull["pose"][1] = 0
        half = math.radians(0.05001) / 2
        self.hull["pose"][3:] = [0, 0, math.sin(half), math.cos(half)]
        self.rejects("rotation")

    def test_depth_is_scored_per_client_and_scene(self):
        depth = self.frames[0]["scenes"]["port"]["ships"][ONE]["depth"]
        for i in range(5):
            depth[str(i)] += 0.11
        self.check()
        depth["5"] += 0.11
        self.rejects("depth")

    def test_a_missing_depth_sample_is_not_a_good_match(self):
        del self.frames[0]["scenes"]["port"]["ships"][ONE]["depth"]["5"]
        self.rejects("depth")

    def test_no_duplicate_client_or_stale_run(self):
        self.frames[2]["client"] = "helm"
        self.rejects("client")
        self.frames[2]["client"] = "observer"
        self.frames[2]["commit"] = "c" * 40
        self.rejects("commit")

    def test_ledger_counts_work_outside_the_patch_budget(self):
        g = self.solver[1]["scenes"]["port"]["groups"][ONE]
        g["leftOut"]["crushed"] = 199
        self.rejects("ledger")

    def test_no_nan_or_duplicate_json_field(self):
        self.hull["pose"][3] = float("nan")
        self.rejects("finite")
        self.hull["pose"][3] = 0
        self.write()
        path = self.folder / "solver.jsonl"
        path.write_text(path.read_text(encoding="utf-8").replace('{"run":', '{"run":"bad","run":', 1),
                        encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "duplicate"):
            judge.check(self.folder)

    def test_wrong_tick_even_when_clients_agree(self):
        for frames in self.clients.values():
            frames[2]["tick"] += 1
        self.rejects("tick")

    def test_duplicate_clients_or_unsafe_trace_names_are_rejected(self):
        for names in (["helm", "helm"], ["helm", "HELM"], ["helm", ".."], ["observer"]):
            self.plan["clients"] = names
            self.rejects("client")

    def test_frame_ids_are_consecutive_even_when_all_data_matches(self):
        self.frames[2]["frame"] = 24
        self.rejects("frame")

    def test_bad_unit_quaternion_on_server_cannot_pass(self):
        self.solver[0]["scenes"]["port"]["ships"][ONE]["pose"][6] = 0.999
        self.rejects("rotation")

    def test_corrupt_patch_in_source(self):
        patch = self.solver[1]["scenes"]["port"]["groups"][ONE]["patches"][0]
        for key, value in (("cellA", True), ("cellA", 4096), ("sectionA", 1 << 21),
                           ("cellsLost", -1), ("rubbed", -1), ("shipB", ONE), ("step", 8)):
            old = patch[key]
            patch[key] = value
            self.rejects(key)
            patch[key] = old

    def test_duplicate_group_membership(self):
        groups = self.solver[1]["scenes"]["port"]["groups"]
        groups[TWO] = copy.deepcopy(groups[ONE])
        self.rejects("membership")

    def test_patch_budget_is_per_group(self):
        group = self.solver[1]["scenes"]["port"]["groups"][ONE]
        group["patches"] *= 25
        self.rejects("limit")

    def test_no_event_at_all_is_not_a_ram(self):
        self.solver[1]["scenes"]["port"]["groups"].clear()
        for frames in self.clients.values():
            frames[1]["scenes"]["port"]["effects"].clear()
        self.rejects("no crash")

    def test_blank_contacts_cannot_pad_out_a_missing_impact(self):
        group = self.solver[1]["scenes"]["port"]["groups"][ONE]
        for entry in (group["patches"][0], group["ledger"], group["leftOut"],
                      *(frames[1]["scenes"]["port"]["effects"][0] for frames in self.clients.values())):
            for key in entry.keys() & {"cellsLost", "crushed", "torn", "rubbed", "count"}:
                entry[key] = 0
        self.rejects("no crash")

    def test_no_clients_or_solver_can_reuse_a_depth_index(self):
        self.solver[1]["scenes"]["port"]["ships"][TWO]["depth"]["2"] = 0
        self.rejects("duplicate depth")

    def test_even_identical_traces_must_contain_all_the_probes(self):
        for row in (self.solver[0], *(frames[0] for frames in self.clients.values())):
            del row["scenes"]["port"]["ships"][ONE]["depth"]["7"]
        self.rejects("incomplete depth")

    def test_exact_depth_threshold_counts(self):
        for row in (self.solver[0], *(frames[0] for frames in self.clients.values())):
            for index in range(256):
                row["scenes"]["port"]["ships"][ONE]["depth"][str(index)] = 1.1
        for index in range(256):
            self.frames[0]["scenes"]["port"]["ships"][ONE]["depth"][str(index)] = 1.2
        self.check()
        for index in range(256):
            self.frames[0]["scenes"]["port"]["ships"][ONE]["depth"][str(index)] = 1.0
        self.check()

    def test_one_scene_is_enough_for_a_single_replay(self):
        del self.plan["scenes"]["starboard"]
        for stream in (self.solver, *self.clients.values()):
            for row in stream:
                del row["scenes"]["starboard"]
        self.assertEqual(512, self.check()["probes"])

    def test_a_swapped_patch_order_is_ok_but_a_duplicate_is_detected(self):
        group = self.solver[1]["scenes"]["port"]["groups"][ONE]
        second = dict(group["patches"][0], cellA=27, rubbed=0, torn=0)
        group["ledger"]["crushed"] += second["crushed"]
        group["patches"].append(second)
        for frames in self.clients.values():
            frames[1]["scenes"]["port"]["effects"].insert(0, second)
        self.check()
        self.crash["effects"][1] = second
        self.rejects("effect")

    def test_incomplete_frame_is_rejected_with_a_useful_location(self):
        del self.hull["pose"]
        self.rejects("observer frame 24 port.*pose")

    def test_ships_cannot_substitute_for_another_ship_in_all_traces(self):
        self.plan["scenes"]["port"] = [ONE, "a" * 32]
        self.rejects("ship")

    def test_partial_frame_at_eof_is_rejected_with_a_line_number(self):
        self.write()
        path = self.folder / "observer" / "drawn.jsonl"
        with path.open("a", encoding="utf-8") as stream:
            stream.write('{"tick":')
        with self.assertRaisesRegex(ValueError, "drawn.jsonl line 5"):
            judge.check(self.folder)
