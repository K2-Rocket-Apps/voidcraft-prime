#!/usr/bin/env python3
"""The flight baseline must refuse evidence that is cut short or in the wrong units, and name what a ship does
differently. Every log here is written by a small simulated ship in the words `inspect flight` uses on a server."""
import collections
import contextlib
import copy
import functools
import hashlib
import importlib.util
import io
import json
import math
import pathlib
import random
import re
import statistics
import subprocess
import sys
import tempfile
import unittest
import unittest.mock

HERE = pathlib.Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import ship_flight as flight  # noqa: E402

STEP = 1.0 / 60.0
# kg/m^3 of air at each height, said by Valkyrien Skies 2.4.11's own AerodynamicUtils for the overworld.
AIR_AT = {-60: 1.225000, 62: 1.225000, 90: 1.106136, 120: 0.988859, 150: 0.881405, 180: 0.783182, 210: 0.693618, 240:
          0.612163, 270: 0.538286, 300: 0.471477, 330: 0.411249, 360: 0.357131, 364: 0.360185, 400: 0.291353, 600:
          0.089685}
COMMIT, MODULES = "c" * 40, "d" * 40


def air(y):
    """Against the air at sea level; between two heights that were asked for, on the straight line of the logarithm."""
    heights = sorted(AIR_AT)
    under = max((h for h in heights[:-1] if h <= y), default=heights[0])
    over = heights[heights.index(under) + 1]
    share = min(1.0, max(0.0, (y - under) / (over - under)))
    return AIR_AT[under] ** (1 - share) * AIR_AT[over] ** share / AIR_AT[62]


def load(name):
    spec = importlib.util.spec_from_file_location(name.replace("-", "_"), HERE / (name + ".py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class Ship:
    """One simulated ship: constant acceleration, a yaw rate she settles to, a tilt she holds, and a brake."""

    def __init__(self, label="endeavour", engine=7, env="SPACE", accel=4.0, brake=2.0, yaw=0.25, tilt=20.0,
                 mass=2_516_000, blocks=2436, lift=8.0, drift=0.0, coast=None, engines=42,
                 slip=0.0, creep=0.0, tumbles=(), sinks=None, falls=(), swing=(4.0, 4.0), yaw_stop=2.0,
                 hangs=0.0, spins=0.0, late=0.0, veers=0.0, lifts=0.0, turns_about=0.0,
                 air=0.0, height=200.0, climbing=0.0, most=math.inf, hung=None):
        self.label, self.engine, self.env, self.accel, self.brake = label, engine, env, accel, brake
        self.yaw, self.tilt, self.mass, self.blocks, self.lift, self.drift = yaw, tilt, mass, blocks, lift, drift
        # All Stop leaves a ship coasting level in the air and holds her in space, as the Helm does.
        self.coast = env == "ATMOSPHERE" if coast is None else coast
        self.at, self.air = [100.0, height, 300.0], air  # `air`: what it takes at sea level, for each metre
        self.v = [0.0, climbing, 0.0]
        self.most = most  # m/s up or down that her engines take her to
        self.hangs, self.spins = -math.radians(hangs), math.radians(spins)  # bow up, and round, while told nothing
        self.angle = [self.hangs, 0.0, 0.0]  # pitch, yaw, roll in radians
        self.w = [0.0, self.spins, 0.0]
        self.late, self.waiting = late, []  # seconds from an order to her engines; the orders on their way
        self.follows = self.told = "stop"
        self.sinks = dict(sinks or {})  # order: m/s of height she loses while she follows it
        self.tumbles, self.tumbling = tumbles, False  # the orders that set her turning for good
        self.falls, self.rocking = falls, None  # orders after which she rocks and falls until told Up; for how long now
        self.hung, self.hanging = dict(hung or {}), 0.0  # order: degrees of roll she hangs at from it until set upright
        self.engines, self.slip, self.creep = engines, slip, creep  # creep: what of a climb no brake takes off
        self.veers, self.lifts = veers, lifts  # what of each push throws her sideways, and what of it up or ahead
        self.turns_about = turns_about  # metres ahead of her middle
        self.yaw_stop = yaw_stop  # how fast she takes up a yaw rate and loses it
        self.swing = swing  # how hard she is turned to the angle she holds, and how much of the swing is taken off
        self.power, self.vertical = True, "FULL"

    @property
    def told(self):
        """What her engines follow now."""
        return self.follows

    @told.setter
    def told(self, maneuver):
        self.waiting.append([self.late, maneuver])

    def advance(self, dt):
        while self.waiting and self.waiting[0][0] <= 1e-9:
            self.follows = self.waiting.pop(0)[1]
        for order in self.waiting:
            order[0] -= dt
        if not self.engines or not self.power:
            return
        bow, port = ((math.sin(self.angle[1]), 0, math.cos(self.angle[1])),
                     (math.cos(self.angle[1]), 0, -math.sin(self.angle[1])))
        way, sign = {"forward": (bow, 1), "back": (bow, -1), "port": (port, 1), "starboard": (port, -1),
                     "up": ((0, 1, 0), 1), "down": ((0, 1, 0), -1)}.get(self.told, ((0, 0, 0), 0))
        thrust = self.lift if way[1] else self.accel
        side, over = (port if way == bow else bow), (bow if way[1] else (0, 1, 0))
        if any(way) and (self.veers or self.lifts):
            way = [w + self.veers * a + self.lifts * b for w, a, b in zip(way, port if way[1] else side, over)]
        turn = {"yawleft": (1, 1), "yawright": (1, -1), "pitchup": (0, -1), "pitchdown": (0, 1),
                "rollleft": (2, -1), "rollright": (2, 1)}
        thick = self.air * air(self.at[1]) * math.hypot(*self.v) if self.env == "ATMOSPHERE" else 0.0
        for axis in range(3):
            wanted = 0.0
            self.v[axis] -= thick * self.v[axis] * dt
            if way[axis] and axis == 1 and abs(self.v[1]) >= self.most:
                pass
            elif way[axis]:
                self.v[axis] += thrust * way[axis] * sign * dt
            elif not (self.coast and axis != 1 and self.told == "stop"):
                # Emergency Stop brakes on every axis with all she has; All Stop is gentler.
                change = self.brake * (3.0 if self.told == "estop" else 1.0) * dt
                least = self.creep if axis == 1 else 0.0
                self.v[axis] = math.copysign(max(least, abs(self.v[axis]) - change), self.v[axis])
            if axis == 1:
                if self.told in turn and turn[self.told][0] == 1:
                    wanted = self.yaw * turn[self.told][1]
                elif self.told == "stop":
                    wanted = self.spins
                self.w[1] += (wanted - self.w[1]) * self.yaw_stop * dt
            else:
                if self.told in turn and turn[self.told][0] == axis:
                    wanted = math.radians(self.tilt) * turn[self.told][1]
                elif axis == 0:
                    wanted = self.hangs
                pull, drag = self.swing
                self.w[axis] += (pull * (wanted - self.angle[axis]) - drag * self.w[axis]) * dt
                # A tilted ship is pushed sideways by her own lift, and in the air All Stop leaves her that way.
                self.v[2 - axis] += self.slip * self.angle[axis] * dt
            self.tumbling = self.tumbling or self.told in self.tumbles
            if self.tumbling and axis == 0:
                self.w[0] = 1.6
            self.angle[axis] += self.w[axis] * dt
            self.at[axis] += self.v[axis] * dt
        self.at[0] += self.drift * dt
        self.at[1] -= self.sinks.get(self.told, 0.0) * dt
        if self.told in self.falls or self.rocking and self.told != "up":
            self.rocking = (self.rocking or 0.0) + dt
            self.angle[2] = math.radians(20.0 + 15.0 * math.sin(self.rocking))
            self.v[1] = -15.0 - 5.0 * math.sin(self.rocking)
        self.hanging = self.hung.get(self.told, self.hanging)
        if self.hanging:
            self.angle[2], self.w[2] = math.radians(self.hanging), 0.0

    def block(self, step, tick):
        # Right-handed: pitch about +X drops the bow, a turn to port (+Y) lowers the compass heading.
        x, y, z = (self.at[0] + self.turns_about * math.sin(self.angle[1]), self.at[1],
                   self.at[2] + self.turns_about * math.cos(self.angle[1]))
        return [
            "1 helm: status=NOMINAL token=Optional[1] holder=Optional[server-console] stick:t=(0,0,1) eStop=false",
            f"1a nav: lever=100.0% autopilot=OFF lastRelease=none power=E4 S4 W4 vertical={self.vertical}"
            f" env={self.env} climbLimit=10.0m/s",
            *([f"2 demand: AccelerationDemand[linear=(0,0,19.6)] (tick {tick})",
               f"3 allocation: outcome=SATURATED feasible={self.engines} excluded=0 saturated=4" if self.power else
               f"3 allocation: outcome=INFEASIBLE feasible=0 excluded={self.engines} saturated=0",
               "4 achieved F=(0.0,0.0,1.0E7) T=(0.0,0.0,0.0)",
               "4b external: none",
               f"5 published:v{tick} F=(0.0,0.0,1.0E7)"] if self.engines else
              ["2-5 propulsion: no solve has committed for this ship"]),
            f"6 physics consumed: engineShip={self.engine} at=ModelPoint[x=0.5, y=4.4, z=3.4] frame=v{tick}"
            f" applied=true F=(0.0,0.0,1.0) T=(0.0,0.0,0.0) physTick={step} delta=0.01667s",
            "7 body: static=false sleeping=false speed 0.0000 -> 0.0000 m/s (+0.0000) across the step that held"
            " F=(0.0,0.0,0.0)",
            "8 kinematicsOf: 0.0000 m/s",
            f"9 pose: at ({x:.2f}, {y:.2f}, {z:.2f})"
            f" heading {math.degrees(-self.angle[1]):.1f} pitch {math.degrees(-self.angle[0]):+.2f}"
            f" roll {math.degrees(self.angle[2]):+.2f} deg (up.y 1.0000)"
            f" | v ({self.v[0]:+.3f}, {self.v[1]:+.3f}, {self.v[2]:+.3f}) m/s | omega ship"
            f" (pitch {self.w[0]:+.4f}, yaw {self.w[1]:+.4f}, roll {self.w[2]:+.4f}) rad/s | mass {self.mass:.0f} kg",
        ]


def fly(*ships, run=1, steps_per_tick=3, every=4, skip=(), stop_after=None, hole=None, waits=None):
    """Flies the whole programme and writes the server's log of it.

    :param skip: legs never flown; :param stop_after: the last leg written before the log is cut
    :param waits: {leg: seconds} the recorder looked after another ship first, while hers followed their last order
    :param hole: (leg, seconds) with that many seconds of samples lost from the middle of a leg
    """
    lines, step, tick = [], 1000, 5000

    def out(text):
        lines.append(f"[08:10:22] [Server thread/INFO] (Minecraft) {text}")

    for ship in ships:
        out(f"[Server] FLIGHTBASE SHIP {ship.label} engine={ship.engine} env={ship.env} run={run}"
            f" blocks={ship.blocks} commit={COMMIT} modules={MODULES} programme={flight.orders_digest()}"
            f"{'' if ship.lift else ' lifted=no'}")
    for leg in flight.PROGRAMME:
        if leg.name in skip:
            continue
        for _ in range(round((waits or {}).get(leg.name, 0) / STEP / steps_per_tick)):
            for ship in ships:
                for _ in range(steps_per_tick):
                    ship.advance(STEP)
            step, tick = step + steps_per_tick, tick + 1
        out(f"[Server] FLIGHTBASE LEG {leg.name}")
        count = round((leg.seconds or flight.PATIENCE) / STEP / steps_per_tick)
        before = []
        for n in range(count + 1):
            before.append([tuple(ship.v) for ship in ships])
            if not leg.seconds and n >= 40 and all(math.dist(ship.v, was) < 0.02
                                                   for ship, was in zip(ships, before[n - 40])):
                count = n
            if n % every == 0 and not (hole and hole[0] == leg.name
                                       and abs(n / count - 0.5) * leg.seconds < hole[1] / 2):
                for ship in ships:
                    for text in ship.block(step, tick):
                        out(text)
                    out("Can't sleep, someone else is talking")
            if n == 0:
                for ship in ships:
                    ship.told = flight.told(leg, ship.env)
            if n < count:
                for ship in ships:
                    for _ in range(steps_per_tick):
                        ship.advance(STEP)
                step, tick = step + steps_per_tick, tick + 1
        if leg.name == stop_after:
            return lines
    for ship in ships:
        out(f"[Server] FLIGHTBASE END {ship.label}")
    return lines


@functools.lru_cache(maxsize=None)
def _recorded(runs, jitter, ship):
    base, flights = dict(ship), []
    for run in range(runs):
        for env in ("ATMOSPHERE", "SPACE"):
            each = dict(base, accel=base.get("accel", 4.0) * (1 + jitter * (run - (runs - 1) / 2)))
            flights += flight.read_log(fly(Ship(env=env, **each), run=run + 1))
    return json.dumps(flight.recording("endeavour", flights))


def recording(runs=2, jitter=0.002, **ship):
    """A ship's recording from `runs` flights that differ by `jitter` of her acceleration, as real ones do."""
    return json.loads(_recorded(runs, jitter, tuple(sorted(ship.items()))))


@functools.lru_cache(maxsize=None)
def _swinging(late):
    flights = []
    for run, seconds in enumerate(late, 1):
        for env in ("ATMOSPHERE", "SPACE"):
            ship = Ship(env=env, tilt=30.0, swing=(0.45, 0.45), accel=4.0 + 0.004 * run)
            flights += flight.read_log(fly(ship, run=run, waits={"port": 60, "roll_right": seconds}))
    return json.dumps(flight.recording("endeavour", flights))


def swinging(*late):
    """A ship that swings 13 degrees past level after each turn, as the Endeavours do in space.

    :param late: for each flight, the seconds the recorder looked after another ship before it told her to roll right
    """
    return json.loads(_swinging(late or (0, 0)))


def flown_once(**ship):
    """A ship's recording from a single flight in each environment, before anybody has given it a scatter."""
    made = dict(recording(jitter=0.0, **ship), ship="tempest")
    for here in made["environments"].values():
        here["boots"] = ["once"]
        for m in here["measurements"].values():
            del m["values"][1:]
    return made


def fleet(made, ships=24):
    """`ships` recordings with the values of one, each flown on servers of her own, that share their scatter."""
    ships = [copy.deepcopy(made) for _ in range(ships)]
    for n, each in enumerate(ships):
        for here in each["environments"].values():
            here["boots"] = [f"{n}-{boot}" for boot in here["boots"]]
    flight.pool_tolerances(ships)
    return ships


def value(document, env, name):
    return document["environments"][env]["measurements"][name]["mean"]


class ReadingAServerLog(unittest.TestCase):
    def test_what_she_was_told_is_what_is_measured(self):
        found, = flight.read_log(fly(Ship(accel=4.0, brake=2.0, yaw=0.25, lift=8.0)))
        measured = {name: m["value"] for name, m in flight.measure(found).items()}
        self.assertAlmostEqual(4.0, measured["forward.acceleration"], delta=0.02)
        self.assertAlmostEqual(4.0, measured["reverse.acceleration"], delta=0.02)
        self.assertAlmostEqual(4.0, measured["port.acceleration"], delta=0.02)
        self.assertAlmostEqual(8.0, measured["up.acceleration"], delta=0.04)
        hold = next(leg.seconds for leg in flight.PROGRAMME if leg.name == "forward")
        self.assertAlmostEqual(4.0 * hold, measured["forward.speed"], delta=0.2)
        self.assertAlmostEqual((4.0 * hold - flight.STOPPED) / 2.0, measured["forward.all_stop_time"], delta=0.15)
        self.assertAlmostEqual((4.0 * hold) ** 2 / (2 * 2.0), measured["forward.all_stop_distance"], delta=1.0)
        self.assertAlmostEqual(2.0, measured["forward.all_stop_deceleration"], delta=0.02)
        climb = next(leg.seconds for leg in flight.PROGRAMME if leg.name == "up")
        self.assertAlmostEqual((8.0 * climb - flight.STOPPED) / 2.0, measured["up.all_stop_time"], delta=0.15)
        self.assertAlmostEqual((8.0 * climb) ** 2 / (2 * 2.0), measured["up.all_stop_distance"], delta=1.0)
        self.assertAlmostEqual(math.degrees(0.25), measured["yaw_left.rate"], delta=0.05)
        self.assertAlmostEqual(math.degrees(0.25), measured["yaw_right.rate"], delta=0.05)
        self.assertAlmostEqual(math.log(10) / 2.0, measured["yaw_left.time_to_rate"], delta=0.1)
        self.assertAlmostEqual(20.0, measured["pitch_up.held_angle"], delta=0.2)
        self.assertAlmostEqual(20.0, measured["roll_left.held_angle"], delta=0.2)
        self.assertGreater(measured["pitch_up.rate"], 5.0)
        self.assertAlmostEqual(0.0, measured["hover.drift"], delta=0.02)
        self.assertAlmostEqual(2_516_000, measured["mass"], delta=0.5)
        self.assertEqual(2436, measured["blocks"])
        self.assertIn("helm.delay", measured)
        self.assertAlmostEqual(0.0, measured["helm.delay"], delta=0.01)
        self.assertAlmostEqual(0.0, measured["reverse.delay"], delta=0.01)

    def test_a_ship_that_coasts_after_all_stop_is_measured_as_coasting(self):
        found, = flight.read_log(fly(Ship(env="ATMOSPHERE")))
        measured = flight.measure(found)
        self.assertNotIn("forward.all_stop_time", measured, "she never stopped, so there is no time to give")
        hold = next(leg.seconds for leg in flight.PROGRAMME if leg.name == "forward")
        self.assertAlmostEqual(4.0 * hold, measured["forward.all_stop_speed_left"]["value"], delta=0.2)
        self.assertIn("forward.emergency_stop_time", measured)
        found, = flight.read_log(fly(Ship(env="SPACE")))
        self.assertAlmostEqual(0.0, flight.measure(found)["forward.all_stop_speed_left"]["value"], delta=0.11)

    def test_a_ship_that_barely_brakes_is_waited_for(self):
        # Live: the Endeavour has almost no engines facing forward, and in space sheds 0.2 m/s each second.
        found, = flight.read_log(fly(Ship(brake=0.2)))
        measured = flight.measure(found)
        hold = next(leg.seconds for leg in flight.PROGRAMME if leg.name == "forward")
        self.assertAlmostEqual((4.0 * hold - flight.STOPPED) / 0.2, measured["forward.all_stop_time"]["value"], delta=1)
        self.assertAlmostEqual((4.0 * hold) ** 2 / (2 * 0.2), measured["forward.all_stop_distance"]["value"], delta=10)
        self.assertAlmostEqual(0.2, measured["forward.all_stop_deceleration"]["value"], delta=0.02)

    def test_every_push_starts_from_a_standstill(self):
        for env in flight.ENVIRONMENTS:
            found, = flight.read_log(fly(Ship(env=env, brake=0.2, lift=20.0, slip=3.0)))
            for push in flight.PUSHES:
                first = found.legs[push][0]
                self.assertLess(math.hypot(first.vx, first.vy, first.vz), flight.STOPPED, f"{push} in {env}")

    @unittest.mock.patch.object(flight, "PATIENCE", 30.0)
    def test_a_ship_that_never_stops_is_not_given_a_time(self):
        found, = flight.read_log(fly(Ship(brake=0.02)))
        measured = flight.measure(found)
        self.assertNotIn("forward.all_stop_time", measured)
        self.assertNotIn("forward.all_stop_distance", measured)
        self.assertAlmostEqual(0.02, measured["forward.all_stop_deceleration"]["value"], delta=0.005)

    def test_a_ship_that_coasts_in_the_air_is_not_said_to_stop_when_emergency_stop_took_her_way_off(self):
        found, = flight.read_log(fly(Ship(env="ATMOSPHERE")))
        measured = flight.measure(found)
        self.assertNotIn("forward.all_stop_time", measured)
        self.assertGreater(measured["forward.all_stop_speed_left"]["value"], 20.0)
        self.assertLess(math.hypot(found.legs["forward_again"][0].vx, found.legs["forward_again"][0].vz), 0.2)

    def test_a_hull_without_engines_is_weighed_and_said_not_to_fly(self):
        found, = flight.read_log(fly(Ship(engines=0)))
        self.assertEqual({"mass": 2_516_000.0, "blocks": 2436, "answers_helm": 0},
                         {name: m["value"] for name, m in flight.measure(found).items()})
        flying, = flight.read_log(fly(Ship()))
        self.assertEqual(1, flight.measure(flying)["answers_helm"]["value"])

    def test_a_ship_that_never_left_the_ground_is_not_measured_scraping_along_it(self):
        # Live: a tow's tug has no lift, and slid 340 m over the overworld at 56 m/s when she was told to go ahead.
        found, = flight.read_log(fly(Ship(env="ATMOSPHERE", lift=0.0)))
        self.assertEqual({"mass": 2_516_000.0, "blocks": 2436, "answers_helm": 1, "lifts_off": 0},
                         {name: m["value"] for name, m in flight.measure(found).items()})
        found, = flight.read_log(fly(Ship(env="SPACE", lift=0.0)))
        self.assertEqual(0, flight.measure(found)["lifts_off"]["value"])
        self.assertAlmostEqual(4.0, flight.measure(found)["forward.acceleration"]["value"], delta=0.02)
        found, = flight.read_log(fly(Ship(env="ATMOSPHERE")))
        self.assertEqual(1, flight.measure(found)["lifts_off"]["value"])

    def test_nothing_is_measured_of_a_push_she_began_tumbling(self):
        # Live: going astern set the same tug turning at 90 to 285 degrees a second in space, with nothing to stop it.
        found, = flight.read_log(fly(Ship(tumbles=("back",))))
        measured = flight.measure(found)
        self.assertEqual(0, measured["keeps_level"]["value"])
        for name in ("hover.drift", "yaw_left.rate", "roll_right.rate", "port.acceleration", "reverse.acceleration"):
            self.assertIn(name, measured)
        self.assertEqual([], [name for name in measured if name.startswith(("up.", "down.", "forward."))])
        level, = flight.read_log(fly(Ship()))
        self.assertEqual(1, flight.measure(level)["keeps_level"]["value"])

    def test_a_turn_she_began_a_moment_past_the_limit_is_measured(self):
        # Live: the Cosco was let begin a roll while she turned at just under 3 degrees a second, and the first sample
        # said 3.35. The recording had no roll to port, so any other flight of hers would have differed.
        found, = flight.read_log(fly(Ship()))
        for turning, measured in ((3.35, True), (4.5, False)):
            # She is judged where the turn before ended, and the recorder's order comes right after that sample.
            for leg, at in (("pitch_down_stop", -1), ("roll_left", 0)):
                found.legs[leg][at] = found.legs[leg][at]._replace(wx=math.radians(turning), wy=0.0, wz=0.0)
            self.assertEqual(measured, "roll_left.rate" in flight.measure(found), turning)

    def test_the_speed_along_her_way_decides_when_she_has_stopped_not_a_sideways_creep(self):
        found, = flight.read_log(fly(Ship()))
        for leg in ("forward", "forward_all_stop"):
            found.legs[leg] = [sample._replace(vx=0.8) for sample in found.legs[leg]]
        self.assertIn("forward.all_stop_time", flight.measure(found))

    def test_turns_are_flown_before_anything_that_leaves_her_moving(self):
        # Live: a ship still braking from a climb turned at half her rate, because one set of engines did both.
        maneuvers = [leg.maneuver for leg in flight.PROGRAMME]
        last_turn = max(n for n, word in enumerate(maneuvers) if word.startswith(("yaw", "pitch", "roll")))
        first_push = min(maneuvers.index(word) for word in ("forward", "back", "port", "starboard", "up", "down"))
        self.assertLess(last_turn, first_push)

    def test_the_air_is_as_thin_as_valkyrien_skies_makes_it(self):
        self.assertTrue(hasattr(flight, "density"), "nothing knows that the air gets thinner")
        for height, there in AIR_AT.items():
            self.assertAlmostEqual(there / AIR_AT[62], flight.density(height), delta=0.0005, msg=f"{height} m")

    def test_how_hard_she_is_lifted_does_not_hang_on_when_the_lift_came(self):
        # Checked: the Endeavour II's lift came a quarter of a second later the second time, and because she no longer
        # gains speed at the end of the 3 s, the line through them said 30.5 m/s^2 instead of 37.2.
        gained = [flight.measure(flight.read_log(fly(Ship(lift=20.0, most=40.0, late=late)))[0])
                  ["up.acceleration"]["value"] for late in (0.0, 0.25)]
        self.assertAlmostEqual(20.0, gained[0], delta=0.1)
        self.assertAlmostEqual(20.0, gained[1], delta=0.1)

    def test_two_ships_in_one_log_are_told_apart(self):
        found = flight.read_log(fly(Ship(accel=4.0), Ship("strake", engine=9, accel=2.0)))
        self.assertEqual(["endeavour", "strake"], [f.ship for f in found])
        self.assertAlmostEqual(2.0, flight.measure(found[1])["forward.acceleration"]["value"], delta=0.02)

    def test_every_measurement_says_its_unit(self):
        found, = flight.read_log(fly(Ship()))
        for name, measured in flight.measure(found).items():
            self.assertEqual(flight.unit_of(name), measured["unit"], name)

    def test_hover_drift_is_seen(self):
        found, = flight.read_log(fly(Ship(drift=0.05)))
        self.assertAlmostEqual(0.05 * 3, flight.measure(found)["hover.drift"]["value"], delta=0.03)

    def test_a_ship_still_climbing_from_her_pad_is_not_said_to_drift(self):
        # Live: the Endeavour II was still climbing at 0.96 m/s when she was told to hold still, and rose 1.2 m.
        found, = flight.read_log(fly(Ship(climbing=1.0, brake=0.5)))
        self.assertAlmostEqual(0.0, flight.measure(found)["hover.drift"]["value"], delta=0.02)


class RefusingBadLogs(unittest.TestCase):
    def refused(self, wording, lines):
        with self.assertRaisesRegex(flight.BadRecording, wording):
            for found in flight.read_log(lines):
                flight.measure(found)

    def test_a_log_cut_short(self):
        self.refused("cut short.*after yaw_left", fly(Ship(), stop_after="yaw_left"))
        whole = fly(Ship())
        self.refused("cut short", whole[:len(whole) // 2])
        self.refused("cut short", whole[:-1])

    def test_a_leg_that_was_never_flown(self):
        self.refused("roll_left", fly(Ship(), skip=("roll_left",)))

    def test_a_hole_in_the_samples(self):
        self.refused("forward.*no sample for", fly(Ship(), hole=("forward", 1.5)))

    def test_samples_missing_at_the_end_of_a_leg(self):
        found, = flight.read_log(fly(Ship()))
        for leg, seconds in (("yaw_left_stop", 1.5), ("forward_emergency_stop", 5.0)):
            cut = copy.deepcopy(found)
            cut.legs[leg] = [s for s in cut.legs[leg] if (cut.legs[leg][-1].step - s.step) * STEP > seconds]
            with self.assertRaisesRegex(flight.BadRecording, f"{leg} has no sample for its last"):
                flight.measure(cut)

    def test_what_comes_after_a_timed_leg_is_no_part_of_it(self):
        # Live: a Strake that had sunk was taken up again after a turn, and a hole in that climb refused her flight.
        found, = flight.read_log(fly(Ship()))
        measured = flight.measure(found)
        for leg in ("hover", "pitch_down_stop"):
            last = found.legs[leg][-1]
            found.legs[leg] += [last._replace(step=last.step + 39 * n, tick=last.tick + 13 * n, y=last.y + 3 * n,
                                              vy=5.0) for n in range(1, 50)]
        self.assertEqual(measured, flight.measure(found))

    def test_a_server_that_could_not_keep_up(self):
        self.refused("ticks a second", fly(Ship(), steps_per_tick=5))

    def test_a_ship_that_hit_something(self):
        # Live: a Strake came down on the ground after a turn, lost six blocks, and flew the rest of her pushes so.
        hit = ("[08:10:22] [Server thread/INFO] (voidcraft/collision) impact ship#{} IMPACT: VENTRAL HULL 1.4 m/s"
               " episode=ce-1-2 joules=28314000 cells={} tick=7155").format
        lines = fly(Ship(), Ship("halcyon", engine=9))
        lines = [re.sub(r"(SHIP \w+ engine=)(\d)", r"\g<1>\2 number=1\2", line) for line in lines]
        during = next(at for at, line in enumerate(lines) if "LEG turns_rest" in line) + 1

        def flown(at, *hits):
            return flight.read_log(lines[:at] + list(hits) + lines[at:])
        endeavour, halcyon = flown(during, hit(17, 0), hit(3, 5))
        with self.assertRaisesRegex(flight.BadRecording, "endeavour in space, run 1: hit something during turns_rest"):
            flight.measure(endeavour)
        flight.measure(halcyon)
        flight.measure(flown(0, hit(17, 0))[0])  # she was let down on her pad, and is whole
        with self.assertRaisesRegex(flight.BadRecording, "hit something before she was flown"):
            flight.measure(flown(0, hit(17, 1))[0])
        flight.measure(flown(len(lines), hit(17, 1))[0])
        lines = [line.replace("engine=7 ", "engine=7 number=17 ") for line in fly(Ship(env="ATMOSPHERE", lift=0.0))]
        still, = flown(9, hit(17, 0))
        self.assertEqual(0, flight.measure(still)["lifts_off"]["value"], "she stands on the ground")

    def test_the_wrong_units(self):
        lines = fly(Ship())
        self.refused("not in m, m/s", [line.replace(") m/s | omega", ") km/h | omega") for line in lines])
        self.refused("unreadable pose", [line.replace(" rad/s |", " deg/s |") for line in lines])
        self.refused("unreadable pose", [line.replace(" kg", " t") for line in lines])

    def test_a_ship_somewhere_else_than_the_harness_said(self):
        lines = fly(Ship(env="SPACE"))
        self.refused("env", [line.replace("env=SPACE run", "env=ATMOSPHERE run") for line in lines])

    def test_a_ship_the_engine_has_pinned(self):
        self.refused("static", [line.replace("static=false", "static=true") for line in fly(Ship())])

    def test_a_ship_that_loses_engines_on_the_way_is_refused(self):
        # Checked: half the Halcyon's engines without power from `forward` on were kept, and widened what every ship of
        # the fleet is allowed. In 146 flights each ship used the same least number of engines every time, and never
        # less than 16 of the 18 she held still with.
        def without(engines):
            found, = flight.read_log(fly(Ship(engines=18)))
            for leg in ("forward", "forward_all_stop"):
                found.legs[leg] = [sample._replace(engines=engines) for sample in found.legs[leg]]
            return flight.measure(found)
        self.assertEqual(16, without(16).get("engines", {}).get("value"))
        with self.assertRaisesRegex(flight.BadRecording, "endeavour in space, run 1: 9 of the 18 engines .* forward"):
            without(9)

    def test_a_ship_whose_engines_never_had_power(self):
        # Live: a copied Endeavour's reactors had overheated before she was told to do anything.
        dead = Ship(engines=50)
        dead.power = False
        self.refused("50 engines and never power for one", fly(dead))

    def test_a_block_with_a_line_missing_is_not_filled_in(self):
        lines = fly(Ship())
        without = [line for line in lines if "9 pose" not in line]
        self.refused("no sample", without)

    def test_two_flights_under_one_name(self):
        self.refused("twice", fly(Ship()) + fly(Ship()))


class MakingARecording(unittest.TestCase):
    def test_it_keeps_every_repeat_with_its_unit_and_spread(self):
        made = recording(runs=3)
        flight.check(made)
        accel = made["environments"]["space"]["measurements"]["forward.acceleration"]
        self.assertEqual("m/s^2", accel["unit"])
        self.assertEqual(3, len(accel["values"]))
        self.assertAlmostEqual(max(accel["values"]) - min(accel["values"]), accel["spread"], places=6)
        self.assertGreater(accel["spread"], 0)
        self.assertEqual({"overworld", "space"}, set(made["environments"]))
        self.assertEqual((COMMIT, MODULES), (made["commit"], made["modules"]))

    def test_it_says_how_her_helm_was_set(self):
        self.assertEqual({"lever": "100.0%", "power": "E4 S4 W4", "vertical": "FULL", "climbLimit": "10.0m/s"},
                         recording()["environments"]["space"]["helm"])

    def test_repeats_with_the_helm_set_differently_are_not_repeats(self):
        flights = [found for run in (1, 2) for found in flight.read_log(fly(Ship(), run=run))]
        flights[1].helm["vertical"] = "FINE"
        with self.assertRaisesRegex(flight.BadRecording, "helm"):
            flight.recording("endeavour", flights)

    def test_a_turn_begun_in_two_ways_is_not_one_number(self):
        # Live: an Endeavour told to roll right while she swings back from the left reaches 7 deg/s, and from rest 13.
        here = swinging(0, 30)["environments"]["space"]
        self.assertIn("roll_left.rate", here["measurements"])
        self.assertNotIn("roll_right.rate", here["measurements"])
        self.assertEqual(2, len(here["unrepeatable"]["roll_right.rate"]))

    def test_a_swing_is_not_a_tumble(self):
        # Live: a Strake beside her was set level first, so the Endeavour's turn began at the middle of her swing.
        here = swinging(0, 0.9)["environments"]["space"]
        self.assertEqual([1, 1], here["measurements"].get("keeps_level", {}).get("values"))

    def test_a_hull_that_should_not_fly_and_does_differs(self):
        still = recording(engines=0)
        flown = recording()
        self.assertIn(("space", "answers_helm"),
                      [(each.environment, each.name) for each in flight.compare(still, flown)])
        self.assertEqual([], flight.compare(still, recording(engines=0)))

    def test_a_ship_that_tumbled_only_once_has_no_answer(self):
        flights = [found for run, tumbles in ((1, ()), (2, ("back",)))
                   for found in flight.read_log(fly(Ship(tumbles=tumbles), run=run))]
        here = flight.recording("endeavour", flights)["environments"]["space"]
        self.assertEqual([1, 0], here["unrepeatable"]["keeps_level"])
        self.assertIn("up.acceleration", here["unrepeatable"])
        self.assertEqual({}, {name: m for name, m in here["measurements"].items() if name.startswith(("up", "keeps"))})

    def test_one_flight_has_no_spread_and_is_refused(self):
        with self.assertRaisesRegex(flight.BadRecording, "at least 2"):
            recording(runs=1)

    def test_a_file_with_one_value_has_no_spread_and_is_refused(self):
        made = recording()
        del made["environments"]["space"]["measurements"]["yaw_left.rate"]["values"][1:]
        with self.assertRaisesRegex(flight.BadRecording, "yaw_left.rate: 1 values"):
            flight.check(made)

    def test_repeats_on_code_that_flies_her_the_same_are_repeats(self):
        # The code of the first recordings, and two merges later that touch nothing a ship flies by. Without the later
        # flights the baseline knew only how much a ship scatters within one evening: her turns were 1 to 5 % slower
        # in every session since.
        same = sorted(getattr(flight, "SAME_CODE", ()))
        self.assertIn("74a55050709068a0b6f704e2886d8df1c062e14d", same)
        flights = [found for run in (1, 2) for found in flight.read_log(fly(Ship(), run=run))]
        for found, modules in zip(flights, same):
            found.modules = modules
        self.assertEqual(2, len(flight.recording("endeavour", flights)["environments"]["space"]["boots"]))
        self.assertTrue(flight.same_code(*same[:2]))
        self.assertFalse(flight.same_code(same[0], MODULES))

    def test_repeats_with_other_engines_are_not_repeats(self):
        flights = [found for run, engines in ((1, 42), (2, 41))
                   for found in flight.read_log(fly(Ship(engines=engines), run=run))]
        with self.assertRaisesRegex(flight.BadRecording, r"endeavour in space: .* engines .*\[42, 41\]"):
            flight.recording("endeavour", flights)

    def test_repeats_of_different_code_are_not_repeats(self):
        flights = [found for run in (1, 2) for found in flight.read_log(fly(Ship(), run=run))]
        flights[1].modules = "e" * 40
        with self.assertRaisesRegex(flight.BadRecording, "different code"):
            flight.recording("endeavour", flights)

    def test_a_file_with_fewer_numbers_than_flights_is_refused(self):
        made = fleet(recording(runs=3))[0]
        for each in made["environments"].values():
            for name, m in each["measurements"].items():
                each["measurements"][name] = flight._summary(name, m["values"][:2], m["fleet_scatter"], 48)
        with self.assertRaisesRegex(flight.BadRecording, "2 values from 3 flights"):
            flight.check(made)

    def test_a_file_cut_short_is_refused(self):
        with tempfile.TemporaryDirectory() as folder:
            path = pathlib.Path(folder) / "endeavour.json"
            text = json.dumps(recording())
            path.write_text(text)
            self.assertEqual("endeavour", flight.load(path)["ship"])
            path.write_text(text[:len(text) // 2])
            with self.assertRaisesRegex(flight.BadRecording, "endeavour.json"):
                flight.load(path)

    def test_a_measurement_with_no_number_is_refused(self):
        for broken in (None, float("nan"), "4.0", True):
            made = recording()
            made["environments"]["space"]["measurements"]["yaw_left.rate"]["values"][0] = broken
            with self.assertRaisesRegex(flight.BadRecording, "yaw_left.rate"):
                flight.check(made)

    def test_a_mean_that_is_not_its_values_is_refused(self):
        made = recording()
        made["environments"]["space"]["measurements"]["yaw_left.rate"]["mean"] *= 1.1
        with self.assertRaisesRegex(flight.BadRecording, "yaw_left.rate"):
            flight.check(made)

    def test_raw_samples_survive_being_written_and_read(self):
        found, = flight.read_log(fly(Ship()))
        with tempfile.TemporaryDirectory() as folder:
            path = pathlib.Path(folder) / "raw.csv.gz"
            flight.write_raw(path, found)
            again = flight.read_raw(path)
            self.assertEqual(flight.measure(found), flight.measure(again))
            before = path.read_bytes()
            flight.write_raw(path, found)
            self.assertEqual(before, path.read_bytes(), "the same flight is always the same bytes")
            path.write_bytes(before[:len(before) // 2])
            with self.assertRaises(flight.BadRecording):
                flight.read_raw(path)


class ComparingTwoRecordings(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.base = fleet(recording())[0]

    def differences(self, other, base=None):
        return {(d.environment, d.name): d for d in flight.compare(base or self.base, other)}

    def test_the_same_ship_flown_again_matches(self):
        self.assertEqual({}, self.differences(copy.deepcopy(self.base)))
        self.assertEqual({}, self.differences(recording(accel=4.004)))

    def test_what_does_not_matter_is_no_difference(self):
        # The owner's default: less than 2 % of how she flies does not matter. Checked: hover drift of 0.02 m/s and a
        # scatter of a thousandth made honest ships differ.
        base = fleet(recording(jitter=0.0))[0]
        other = recording(jitter=0.0, accel=4.03, yaw=0.2525, hangs=0.2, drift=0.01)
        self.assertEqual({}, self.differences(other, base))
        found = self.differences(recording(jitter=0.0, accel=4.12), base)
        self.assertIn(("space", "forward.acceleration"), found)
        self.assertIn("allowed 0.080", str(found["space", "forward.acceleration"]))

    def test_a_weak_push_that_is_weaker_still_is_a_difference(self):
        # An Endeavour gains 0.2 m/s each second astern. 0.05 either way was called nothing that matters.
        base = fleet(recording(jitter=0.001, accel=0.2))[0]
        self.assertIn(("space", "reverse.acceleration"), self.differences(recording(jitter=0.001, accel=0.17), base))

    def test_a_flight_that_differs_is_not_hidden_by_one_that_differs_the_other_way(self):
        # Checked: one flight 10 % weaker and one 10 % stronger passed for all ten ships it was tried on.
        found = self.differences(recording(jitter=0.2))
        self.assertIn(("space", "forward.acceleration"), found)
        self.assertRegex(str(found["space", "forward.acceleration"]), r"4\.\d+ -> (3\.6|4\.4)\d+ .*in flight [12] of 2")

    def test_a_ship_with_an_engine_less(self):
        self.assertIn(("space", "engines"), self.differences(recording(engines=41)))

    def test_a_ship_that_accelerates_differently(self):
        found = self.differences(recording(accel=3.8))
        self.assertIn(("space", "forward.acceleration"), found)
        self.assertIn(("overworld", "forward.acceleration"), found)
        self.assertNotIn(("space", "yaw_left.rate"), found)
        self.assertNotIn(("space", "mass"), found)

    def rocking(self, *pushes, levelled=(), begun=None):
        """Her recording, but in space she began these pushes rolled 10 degrees over, and was thrown off to that side.

        :param levelled: the pushes she was set level for
        :param begun: how far she was rolled as they began, when that is all that is different
        """
        flights = []
        for run in 1, 2:
            for env in "ATMOSPHERE", "SPACE":
                flown, = flight.read_log(fly(Ship(env=env, accel=4.0 + 0.008 * run), run=run))
                if env == "SPACE":
                    flown.levelled = tuple(levelled)
                for group in flight.GROUPS:
                    if env == "SPACE" and group[0].name in pushes:
                        for leg in group:
                            flown.legs[leg.name] = [sample._replace(
                                roll=10.0 if begun is None else begun,
                                vx=sample.vx + (0.2 * sample.vy if begun is None else 0.0),
                                vy=sample.vy * (0.8 if begun is None else 1.0)) for sample in flown.legs[leg.name]]
                flights.append(flown)
        return flight.recording("endeavour", flights)

    def test_a_push_begun_from_elsewhere_is_not_held_against_her(self):
        # Live: a Strake still rocked under her brakes after a roll. She went up from 10 degrees over and 12 numbers
        # differed, though nothing about her had changed.
        found = self.rocking("up", "down")
        self.assertEqual({}, self.differences(found))
        self.assertEqual([("space", "up"), ("space", "down")], flight.apart(self.base, found))
        with self.assertRaisesRegex(flight.BadRecording, "3 of 26 turns and pushes .*space up, space down, space forw"):
            self.differences(self.rocking("up", "down", "forward_again"))
        found["environments"]["space"]["measurements"].update(
            recording(accel=3.0)["environments"]["space"]["measurements"])
        self.assertIn(("space", "forward.acceleration"), self.differences(found), "a difference is one all the same")

    def test_being_set_level_for_a_push_she_began_differently_is_not_held_against_her(self):
        # Live: the Endeavour V turns at 3 degrees a second as she is told up in space. Just past that she is set level.
        base = fleet(self.rocking("up", begun=5.0))[0]
        found = self.rocking(levelled=["up"])
        self.assertEqual([0, 0], found["environments"]["space"]["measurements"]["keeps_level"]["values"])
        self.assertEqual({}, self.differences(found, base))
        self.assertIn(("space", "keeps_level"), self.differences(found), "she began it alike, and had to be set level")

    def test_a_turn_begun_from_elsewhere_is_not_held_against_her(self):
        base = fleet(swinging())[0]
        self.assertIn("roll_right.rate", base["environments"]["space"]["measurements"])
        for late in ((0, 30), (30, 30), (0.9, 0.9)):
            with self.subTest(late):
                self.assertEqual({}, self.differences(fleet(swinging(*late))[0], base))

    def test_a_ship_that_comes_level_later_after_a_turn(self):
        found = self.differences(fleet(swinging())[0])
        # The turns after it begin elsewhere and cannot be compared, so the first that leaves her leaning must say so.
        self.assertIn(("space", "pitch_up.all_stop_lean"), found)
        self.assertRegex(str(found[("space", "pitch_up.all_stop_lean")]), r"0\.\d+ -> 1[0-9]\.\d+ deg ")

    def test_a_ship_that_hangs_leaning_does_not_match(self):
        # Checked: with their bows 5 degrees up in every sample all 23 ships matched, and so did a Halcyon that turned
        # at a twentieth of her rate and hung 3 degrees bow up: no turn began as it had, so none was compared.
        for changed in ({"hangs": 5.0}, {"hangs": 2.0}, {"hangs": 3.0, "yaw": 0.0125, "tilt": 1.0}):
            with self.subTest(changed):
                found = self.differences(recording(**changed))
                self.assertIn(("space", "hover.lean"), found)
                self.assertIn(("overworld", "hover.lean"), found)

    def test_a_ship_that_turns_or_slides_while_she_should_hold_still(self):
        self.assertIn(("space", "hover.turning"), self.differences(recording(spins=1.0)))
        self.assertIn(("space", "hover.speed"), self.differences(recording(creep=0.05)))

    def test_no_match_rests_on_the_few_turns_that_were_begun_alike(self):
        # Of 888 turns of honest pairs 13 were begun differently, and never more than 2 of one ship.
        other = copy.deepcopy(self.base)
        for most, turn in enumerate(list(flight.TURNS)[:3], 1):
            other["environments"]["space"]["begun"][turn] = [3.0, 0.0, 0.0]
            if most <= 2:
                self.assertEqual({}, self.differences(other))
        with self.assertRaisesRegex(flight.BadRecording, "3 of 26 turns .*space yaw_left, space yaw_right, space pit"):
            self.differences(other)
        other["environments"]["space"]["measurements"].update(
            recording(accel=3.0)["environments"]["space"]["measurements"])
        self.assertIn(("space", "forward.acceleration"), self.differences(other), "a difference is one all the same")

    def test_a_ship_that_goes_on_turning_after_all_stop(self):
        found = self.differences(recording(yaw_stop=0.3))
        self.assertIn(("space", "yaw_left.all_stop_rate"), found)
        self.assertRegex(str(found[("space", "yaw_left.all_stop_rate")]), r"0\.\d+ -> [23]\.\d+ deg/s ")

    def test_a_ship_whose_engines_answer_later(self):
        # Checked: one server tick more between an order and her engines passed for half the ships, though the recorded
        # pushes repeat their beginning to a hundredth of a second.
        base = fleet(recording(late=0.05))[0]
        self.assertEqual({}, self.differences(recording(late=0.05), base))
        for late in (0.0, 0.1):
            found = self.differences(recording(late=late), base)
            for env in ("space", "overworld"):
                self.assertIn((env, "helm.delay"), found)
                self.assertAlmostEqual(late - 0.05, found[env, "helm.delay"].other - found[env, "helm.delay"].base,
                                       delta=0.01)
        self.assertIn(("space", "port.delay"), self.differences(recording(late=0.2), base))

    def test_a_push_that_throws_her_off_her_course(self):
        # Checked: pushes that threw her sideways by a tenth of their thrust passed for every ship, and by three tenths
        # for half of them, because speed was read only along the way she was told to go.
        for thrown, name in ({"veers": 0.1}, "aside"), ({"lifts": 0.1}, "rise"):
            found = self.differences(recording(**thrown))
            for push in flight.PUSHES:
                for env in ("space", "overworld"):
                    self.assertIn((env, f"{push}.{name}"), found)
            self.assertAlmostEqual(math.degrees(math.atan(0.1)), abs(found["space", f"port.{name}"].other), delta=0.2)

    def test_a_ship_that_climbs_or_slides_off_while_she_is_stopped(self):
        # Checked: Endeavours climb 77 to 131 m during Emergency Stop, and nothing said so.
        found = self.differences(recording(sinks=(("estop", -4.0),)))
        self.assertIn(("space", "forward.emergency_stop_climb"), found)
        self.assertAlmostEqual(80.0, found["space", "forward.emergency_stop_climb"].other, delta=1.0)
        self.assertIn(("overworld", "forward.all_stop_climb"), self.differences(recording(sinks=(("stop", -1.0),))))

    def test_a_ship_that_turns_about_another_point(self):
        # Checked: a ship that turned about a point 20 m ahead of her middle passed for 19 of 23, and 50 m for 12.
        found = self.differences(recording(turns_about=20.0))
        for turn in ("yaw_left", "yaw_right"):
            self.assertIn(("space", f"{turn}.moved"), found)
            self.assertIn(("overworld", f"{turn}.moved"), found)

    def test_the_height_she_is_flown_at_makes_no_difference(self):
        # Checked: the air is half as thick 170 m further up, so the same Endeavour coasting there kept more way.
        low, high = (recording(air=0.004, height=height, brake=1.0) for height in (100.0, 250.0))
        for one, other in (low, high), (high, low):
            found = self.differences(other, fleet(one)[0])
            self.assertEqual([], [name for env, name in found if name.startswith(("forward", "reverse"))], found)
        self.assertEqual([[110, 110], [260, 260]], [[round(each, -1) for each in made["environments"]["overworld"].get(
            "heights", [])] for made in (low, high)], "how high she was when she went ahead, 10 m up from there")

    def test_a_ship_the_air_takes_less_from(self):
        # Checked: no drag at all passed for 14 of 23 ships and half of it for 20, because the speed left after All
        # Stop was allowed the same metres a second for a shuttle as for a Cosco.
        base = fleet(recording(air=0.004))[0]
        for air in (0.0, 0.002):
            found = self.differences(recording(air=air), base)
            self.assertIn(("overworld", "forward.all_stop_drag"), found)
            self.assertAlmostEqual(1000 * air, found["overworld", "forward.all_stop_drag"].other, delta=0.05)

    def test_a_ship_that_turns_differently(self):
        found = self.differences(recording(yaw=0.22))
        self.assertIn(("space", "yaw_left.rate"), found)
        self.assertNotIn(("space", "forward.acceleration"), found)
        self.assertIn(("space", "pitch_up.held_angle"), self.differences(recording(tilt=15.0)))

    def test_a_ship_that_stops_differently(self):
        found = self.differences(recording(brake=1.6))
        self.assertIn(("space", "forward.all_stop_time"), found)
        self.assertIn(("space", "forward.all_stop_distance"), found)
        self.assertNotIn(("space", "forward.acceleration"), found)

    def test_a_ship_that_no_longer_stops_at_all(self):
        found = self.differences(recording(coast=True))
        self.assertIn(("space", "forward.all_stop_time"), found)
        self.assertRegex(str(found[("space", "forward.all_stop_time")]), "missing")

    def test_a_ship_that_does_only_sometimes_what_she_always_did(self):
        other = copy.deepcopy(self.base)
        here = other["environments"]["space"]
        here["unrepeatable"]["forward.all_stop_time"] = here["measurements"].pop("forward.all_stop_time")["values"][:1]
        found = self.differences(other)
        self.assertEqual([("space", "forward.all_stop_time")], list(found))
        self.assertRegex(str(found[("space", "forward.all_stop_time")]), "missing")
        self.assertEqual({}, self.differences(self.base, other), "nothing the baseline cannot say is held against her")

    def test_a_ship_that_weighs_or_holds_differently(self):
        self.assertIn(("space", "mass"), self.differences(recording(mass=2_600_000)))
        self.assertIn(("space", "blocks"), self.differences(recording(blocks=2435)))
        self.assertIn(("space", "hover.drift"), self.differences(recording(drift=0.2)))

    def test_what_is_allowed_counts_the_flights_on_both_sides(self):
        # One new flight against five kept ones lands further off than five would, and against one kept, no closer.
        for kept, new, share in ((5, 1, math.sqrt(3)), (2, 2, 1.0), (1, 4, math.sqrt(5 / 8))):
            base = fleet(recording(runs=5, jitter=0.02))[0]  # enough for what scatters to be more than what matters
            for made, runs in ((base, kept), (other := copy.deepcopy(base), new)):
                for here in made["environments"].values():
                    here["boots"] = here["boots"][:1] * runs
                    for name, m in here["measurements"].items():
                        here["measurements"][name] = flight._summary(name, [m["mean"]] * runs, m["fleet_scatter"], 24)
            here, there = (made["environments"]["space"]["measurements"] for made in (base, other))
            allowed = here["forward.speed"]["tolerance"] * share
            for much, differs in ((0.97, False), (1.03, True)):
                there["forward.speed"] = flight._summary(
                    "forward.speed", [here["forward.speed"]["mean"] + much * allowed] * new,
                    here["forward.speed"]["fleet_scatter"], 24)
                found = self.differences(other, base)
                self.assertEqual(differs, ("space", "forward.speed") in found, (kept, new, much))

    def test_a_missing_measurement(self):
        other = copy.deepcopy(self.base)
        del other["environments"]["space"]["measurements"]["roll_left.rate"]
        found = self.differences(other)
        self.assertEqual([("space", "roll_left.rate")], list(found))
        self.assertRegex(str(found[("space", "roll_left.rate")]), "missing")

    def test_a_missing_environment(self):
        other = copy.deepcopy(self.base)
        del other["environments"]["space"]
        self.assertTrue(all(env == "space" for env, _ in self.differences(other)))
        self.assertGreater(len(self.differences(other)), 10)

    def test_the_wrong_unit_never_passes_on_its_number(self):
        other = copy.deepcopy(self.base)
        other["environments"]["space"]["measurements"]["yaw_left.rate"]["unit"] = "rad/s"
        with self.assertRaisesRegex(flight.BadRecording, "yaw_left.rate.*rad/s"):
            flight.compare(self.base, other)

    def test_something_the_baseline_does_not_have(self):
        other = copy.deepcopy(self.base)
        self.assertRegex(str(self.differences(self.base, fleet(recording(coast=True))[0])
                             [("space", "forward.all_stop_time")]), "not in the baseline")
        other["ship"] = "strake"
        with self.assertRaisesRegex(flight.BadRecording, "strake"):
            flight.compare(self.base, other)

    def test_a_recording_that_does_not_say_how_a_turn_began_is_refused(self):
        # Without it the turn would quietly be left out of the comparison.
        for damage in (lambda here: here["begun"].pop("yaw_left"), lambda here: here.pop("begun"),
                       lambda here: here["begun"].update(yaw_left=[0.0, math.nan, 0.0]),
                       lambda here: here["begun"].update(yaw_left=[0.0, 0.0])):
            other = copy.deepcopy(self.base)
            damage(other["environments"]["space"])
            with self.assertRaisesRegex(flight.BadRecording, "space (yaw_left|up).*how she began it"):
                flight.check(other)
        for push, name in ("up", "up.acceleration"), ("forward_again", "forward.emergency_stop_deceleration"):
            other = copy.deepcopy(self.base)
            other["environments"]["space"]["begun"].pop(push, None)
            with self.assertRaisesRegex(flight.BadRecording, f"space {name}.*how she began it"):
                flight.check(other)

    def test_a_baseline_that_would_let_anything_pass_is_refused(self):
        # Two flights of one ship are a single estimate of the scatter, and leave room for twenty thousand of it.
        with self.assertRaisesRegex(flight.BadRecording, "too few"):
            flight.compare(recording(), recording(accel=3.0))

    def test_a_ship_flown_on_other_helm_settings_is_not_comparable(self):
        other = copy.deepcopy(self.base)
        other["environments"]["space"]["helm"]["vertical"] = "FINE"
        with self.assertRaisesRegex(flight.BadRecording, "helm.*FULL.*FINE"):
            flight.compare(self.base, other)

    def test_a_recording_that_does_not_say_how_her_helm_was_set_is_not_comparable(self):
        for damage in (lambda here: here.pop("helm"), lambda here: here.update(helm=None)):
            other = copy.deepcopy(self.base)
            damage(other["environments"]["space"])
            for pair in (self.base, other), (other, self.base):
                with self.assertRaisesRegex(flight.BadRecording, "in space her helm is .*None"):
                    flight.compare(*pair)

    def test_another_programme_is_not_comparable(self):
        other = copy.deepcopy(self.base)
        other["programme"] = "0" * len(other["programme"])
        with self.assertRaisesRegex(flight.BadRecording, "programme"):
            flight.compare(self.base, other)


class DerivingTolerances(unittest.TestCase):
    def tolerance(self, document, name="forward.acceleration"):
        return document["environments"]["space"]["measurements"][name]["tolerance"]

    def pool(self, once, *others):
        try:
            flight.pool_tolerances([once, *others])
            return flight.check(once)
        except (flight.BadRecording, statistics.StatisticsError) as bad:
            self.fail(f"a ship flown once is not taken: {bad}")

    def test_a_ship_that_scatters_far_more_than_the_others_does_not_widen_what_they_are_allowed(self):
        # Checked: lift 3 % weaker matched for every ship, because one Endeavour's lift scatters by a tenth.
        ships = fleet(recording())
        alone = self.tolerance(ships[0])
        one = fleet(recording(jitter=0.3), 1)[0]
        for here in one["environments"].values():
            here["boots"] = ["a", "b"]
        flight.pool_tolerances(ships + [one])
        self.assertAlmostEqual(alone, self.tolerance(ships[0]), delta=0.01 * alone)
        self.assertGreater(self.tolerance(one), 20 * alone, "and she is allowed her own")
        once = flown_once()
        self.pool(once, *ships, one)
        self.assertGreater(self.tolerance(once), 3 * alone, "nobody knows which kind a ship flown once is")

    def test_a_ship_that_scatters_more_is_allowed_more(self):
        self.assertGreater(self.tolerance(recording(jitter=0.02)), 5 * self.tolerance(recording(jitter=0.002)))

    def test_perfect_repeats_still_leave_what_the_recorder_cannot_see(self):
        made = recording(jitter=0.0)
        self.assertEqual(0.0, made["environments"]["space"]["measurements"]["forward.acceleration"]["spread"])
        self.assertGreater(self.tolerance(made), 0.0)
        self.assertLess(self.tolerance(made), 0.04, "one hundredth of what she does")

    def test_the_fleets_scatter_covers_a_ship_whose_two_repeats_happened_to_agree(self):
        lucky = recording(jitter=0.0)
        alone = self.tolerance(lucky)
        fleet = [recording(jitter=0.01, accel=a) for a in (2.0, 4.0, 8.0)] + [lucky]
        flight.pool_tolerances(fleet)
        self.assertGreater(self.tolerance(lucky), 2 * alone)

    def test_a_ship_flown_once_is_judged_by_how_much_the_others_scatter(self):
        once, many = flown_once(), fleet(recording())
        self.pool(once, *many)
        hers, theirs = (each["environments"]["space"]["measurements"]["forward.acceleration"]
                        for each in (once, many[0]))
        self.assertEqual((1, 24, theirs["fleet_scatter"]),
                         (len(hers["values"]), hers["fleet_freedom"], hers["fleet_scatter"]))
        unseen = flight.KINDS["acceleration"][1]
        self.assertAlmostEqual(math.sqrt(2), (hers["tolerance"] - unseen) / (theirs["tolerance"] - unseen), delta=0.01)
        for accel, differs in ((4.004, False), (3.5, True)):
            other = self.pool(flown_once(accel=accel), *many)
            found = {(each.environment, each.name) for each in flight.compare(once, other)}
            self.assertEqual(differs, ("space", "forward.acceleration") in found, found)

    @staticmethod
    def tumbling(made, *boots):
        for here in made["environments"].values():
            here["boots"] = list(boots)
            here["measurements"]["keeps_level"]["values"] = [0] * len(boots)
        return made

    def test_a_ship_flown_once_that_tumbles_is_allowed_what_ships_that_tumble_need(self):
        wild, once = self.tumbling(recording(jitter=0.3), "a", "b"), self.tumbling(flown_once(), "c")
        level = fleet(recording())
        self.pool(once, wild, *level)
        self.assertGreater(self.tolerance(once), 50 * self.tolerance(level[0]))

    def test_two_flights_of_one_ship_that_tumbles_do_not_let_the_others_do_anything(self):
        # Live: only the Tempest had tumbled twice in the overworld, and her two flights agreed to a hundredth. That
        # allowed the Thessaly and the Cosco one and a half times all the thrust they have.
        wild, once = self.tumbling(recording(jitter=0.004), "a", "b"), self.tumbling(flown_once(), "c")
        self.pool(once, wild, *fleet(recording()))
        self.assertLess(self.tolerance(once), 0.2 * value(once, "space", "forward.acceleration"))

    def test_a_few_that_hardly_repeat_themselves_do_not_let_a_ship_flown_once_do_anything(self):
        # Checked: three more flights of a corvette, which never tumbles twice alike, allowed the Thessaly 60 % of her
        # push ahead. The other ships that tumble repeat it to a hundredth.
        calm = [self.tumbling(recording(jitter=0.004, accel=accel), f"{accel}a", f"{accel}b")
                for accel in (2.0, 3.0, 4.0, 5.0, 6.0, 7.0)]
        level, once = fleet(recording()), self.tumbling(flown_once(), "c")
        self.pool(once, *calm, *level)
        alone = self.tolerance(once)
        self.pool(once, self.tumbling(recording(jitter=0.3), "a", "b"), *calm, *level)
        self.assertLess(self.tolerance(once), 1.1 * alone)

    def test_a_ship_flown_once_is_refused_when_nobody_was_flown_twice(self):
        with self.assertRaises(AssertionError) as refused:
            self.pool(flown_once())
        self.assertRegex(str(refused.exception), "tempest in overworld: 1 repeat, not at least 2")

    def test_the_factor_is_students(self):
        # From the printed tables: two sided, by the degrees of freedom the spread rests on.
        for chance, freedom, factor in ((0.05, 1, 12.706), (0.05, 10, 2.228), (0.01, 5, 4.032), (0.001, 30, 3.646)):
            self.assertAlmostEqual(factor, flight.students_t(chance, freedom), delta=0.0006)

    def test_ships_flown_on_one_server_are_not_repeats_of_their_own(self):
        # Live: whatever made one boot's turns peak 1 % lower did it to every ship on that server alike.
        def freedom(ships):
            flight.pool_tolerances(ships)
            return ships[0]["environments"]["space"]["measurements"]["yaw_left.rate"]["fleet_freedom"]
        together = [recording(), recording(accel=5.0), recording(accel=6.0)]
        self.assertEqual(1, freedom(together))
        for here in together[2]["environments"].values():
            here["boots"] = ["another", "server"]
        self.assertEqual(2, freedom(together))
        self.assertEqual(24, freedom(fleet(recording())))

    def test_honest_repeats_do_not_differ_however_few_servers_they_were_flown_on(self):
        chance, names = random.Random(1), ("forward.acceleration", "forward.speed", "pitch_up.rate", "roll_left.rate")

        def flown(ships, batch):
            """Two more boots of three ships whose every number is off by a hundredth, by the same for each ship."""
            off = [{name: chance.gauss(1.0, 0.01) for name in names} for _ in range(2)]
            for each in ships:
                here = each["environments"]["space"]
                here["boots"] = [f"{batch}-{run}" for run in range(2)]
                here["measurements"] = {name: dict(here["measurements"][name], values=[
                    value(self.plain, "space", name) * boot[name] for boot in off]) for name in names}
        self.plain, alarms = recording(), 0
        for _ in range(100):
            base, other = ([copy.deepcopy(self.plain) for _ in range(12)] for _ in range(2))
            for ships in (base, other):
                for each in ships:
                    del each["environments"]["overworld"]
                for batch in range(4):
                    flown(ships[3 * batch:3 * batch + 3], batch)
                flight.pool_tolerances(ships)
            alarms += sum(len(flight.compare(*pair)) for pair in zip(base, other))
        self.assertEqual(0, alarms, "of 4,800 comparisons of ships that did not change")

    def test_a_ship_that_tumbles_does_not_widen_what_the_others_are_allowed(self):
        wild = recording(accel=5.0, jitter=0.3)
        for here in wild["environments"].values():
            here["boots"] = ["a", "b"]
            here["measurements"]["keeps_level"]["values"] = [0, 0]
        flight.pool_tolerances([wild])
        ships = fleet(recording())
        alone = self.tolerance(ships[0])
        flight.pool_tolerances(ships + [wild])
        self.assertEqual(alone, self.tolerance(ships[0]))
        self.assertGreater(self.tolerance(wild), 50 * alone, "and she is allowed her own")

    def test_a_block_count_and_a_unit_have_no_tolerance(self):
        self.assertEqual(0, self.tolerance(recording(), "blocks"))

    def test_a_tolerance_someone_typed_in_is_refused(self):
        made = recording()
        made["environments"]["space"]["measurements"]["yaw_left.rate"]["tolerance"] *= 10
        with self.assertRaisesRegex(flight.BadRecording, "yaw_left.rate.*tolerance"):
            flight.check(made)


TOW = "voidcraftdev scenario tow cast at 7000 -60 4000"
TOW2 = "voidcraftdev scenario tow cast at 5500 -60 4000"


# What the server calls the ships it spawns, as the logs of the recordings have it.
CALLED = {"endeavour": "Endeavour", **{f"endeavour{n}": f"Endeavour {n}" for n in (2, 3, 4, 5)}, "halcyon": "Halcyon",
          "drone": "Target Drone", **{name: "USS " + name.capitalize() for name in (
              "strake", "horizon", "bastion", "thessaly", "concordance", "aeternum", "tempest")}}


class FakeServer:
    """A server console with simulated ships behind it: time passes only while the recorder sleeps.

    Its last lines are always still on their way, so a mark can fall in the middle of a ship's answer, as live.
    """

    def __init__(self, ships):
        self.ships, self.lines, self.coming, self.step, self.tick = ships, [], [], 1000, 5000
        self.sent, self.asked, self.scenario, self.laid = [], 0, None, 0
        self.space, self.unbuildable = False, None  # where the scenario was started, and one that always fails
        self.hot, self.blocked = {}, 0  # core: its mode, once a copy's crew no longer caps it; restarts still refused
        self.uncopied = False  # whether a copy comes out with a block less than she should
        self.doors, self.stuck = {}, False  # when each of the pod hatch's was told to open, and whether none ever does
        self.asking = None  # the door whose order has not been carried out yet
        self.standing, self.clock = 0, 0.0
        self.slow = {}  # leg: how many times she is flown on a server at a third of its speed
        self.busy, self.until = {}, 0.0  # leg: for how many seconds from it the server is that slow
        self.most = {}  # leg: how many ships can fly it at once before the server is that slow
        self.wrong = None  # what has gone wrong with it
        self.late, self.built = None, []  # a ship that takes too long to build; what the log says once she stands
        self.engineers = True  # whether a scenario's log says what its engineers set

    def out(self, text):
        self.coming.append(f"[08:10:22] [Server thread/INFO] (Minecraft) {text}")

    def capped(self, asked, scenario, *hulls):
        for hull in hulls if self.asked == asked and self.engineers else ():
            self.out(f"[{scenario}] {hull}: engineer set 2 warp cores to their coolable line (450 W a standard core,"
                     " a supercapital or strategic core its own line) so none overheats (#241, ADR-0174)")

    def arrive(self, late):
        self.lines += self.coming[:len(self.coming) - late]
        del self.coming[:max(0, len(self.coming) - late)]

    def mark(self):
        return len(self.lines)

    def door(self, outcome):
        self.out(f"voidcraftdev station command: voidcraft:atmosphere.request_door for component#{self.asking} on"
                 f" ship#11 was {outcome}")
        self.asking = None

    def wait(self, pattern, timeout, since=0):
        if self.asking:
            self.doors[self.asking] = self.clock
            self.door("APPLIED by the station command pipeline on tick 278")
        self.arrive(late=0)
        return next((m for m in (re.search(pattern, line) for line in self.lines[since:]) if m), None)

    def send(self, command):
        self.sent.append(command)
        space, command = command.startswith("execute in"), command.removeprefix("execute in voidcraft:space run ")
        said = command.split()
        if said[:2] == ["voidcraftdev", "ship"] and said[2] in ("spawn", "copy"):
            self.standing += 1
            if self.standing > 6:
                return self.out("6 spawned ships already stand, the most this server holds; /voidcraftdev ship despawn"
                                " <number|all> takes one away")
        if said[:2] == ["vs", "teleport"]:
            ship, = (ship for ship in self.ships if said[2] == f"@v[id={ship.engine}]")
            assert command.endswith(" (0 0 0) (0 0 0) (0 0 0)"), command  # upright, still and not turning
            ship.at, ship.v = [float(value) for value in said[3:6]], [0.0] * 3
            ship.angle, ship.w, ship.tumbling, ship.rocking, ship.hanging = [0.0] * 3, [0.0] * 3, False, None, 0.0
        elif said[0] == "forceload":
            pass
        elif said[:3] == ["voidcraftdev", "ship", "spawn"]:
            called = CALLED[said[3]]
            lines = [f"[SPAWN] {called} built: {self.laid} blocks, 64 components discovered",
                     f"[SPAWN] {called} spawned as ship#{2 if self.built else 1} at cell({said[4]}, {said[5]},"
                     f" {said[6]}): 64 components"]
            if self.late == said[3]:
                self.built = lines
            else:
                for line in self.built + lines:
                    self.out(line)
        elif said[:3] == ["voidcraftdev", "scenario", "status"]:
            # Built on the third time of asking, as a real one takes its time.
            self.asked += 1
            state = "RUNNING" if self.asked > 2 else "SETUP"
            if self.scenario == self.unbuildable or self.scenario == "dogfight" and self.space and self.asked > 5:
                return self.out(f"Scenario {self.scenario.upper()} ({self.scenario}, run 1): FAILED, 90 ticks (4.5 s)")
            if self.scenario == "dogfight":  # the Resolute flies before there is a raider
                self.out("Scenario DOGFIGHT (dogfight, run 1): RUNNING, 90 ticks (4.5 s)")
                if self.asked == 8:
                    self.out("[DOGFIGHT] Raider arrived 190 m off the Resolute's starboard beam")
                return self.out("Ships: Resolute=ship#11" + (", Raider=ship#12" if self.asked > 7 else ""))
            if self.scenario == "hangar":
                if self.asked == 3:
                    self.out("[HANGAR] Escape pod: its launch hatch is closed: LAUNCH POD is refused until you open it,"
                             " from the command line with /voidcraftdev door 11 <door> open for each of doors [163,"
                             " 165].")
                self.out(f"Scenario HANGAR (hangar, run 1): {state}, 90 ticks (4.5 s)")
                return self.out("Ships: Tender=ship#11")
            if self.scenario == "damage-control":
                self.capped(3, "DAMAGE CONTROL", "Resolute", "Raider")
                self.out(f"Scenario DAMAGE CONTROL (damage-control, run 1): {state}, 90 ticks (4.5 s)")
                return self.out("Ships: Resolute=ship#11" + (", Raider=ship#12" if self.asked > 1 else ""))
            if self.scenario in ("tow", "capture"):
                self.capped(3, self.scenario.upper(), self.tower)
            self.out(f"Scenario TOW (tow, run 1): {state}, 90 ticks (4.5 s)")
            self.out("Ships: USS Cosco=ship#1" if self.scenario == "sandbox"
                     else f"Ships: {self.tower}=ship#11, Drone=ship#12, Corvette=ship#13")
        elif said[:3] == ["voidcraftdev", "scenario", "stop"]:
            self.scenario = None
            self.out("Cleanup complete: ships, pads, force-loads and the observer were returned.")
        elif said[:2] == ["voidcraftdev", "scenario"]:
            if self.scenario:
                return self.out(f"refused: scenario {self.scenario} is RUNNING and holds the battlefield;"
                                " /voidcraftdev scenario stop first")
            self.scenario, self.space, self.asked = said[2], space, 0
            self.tower = "Endeavour" if "tower=endeavour" in said else (
                "USS Strake" if "capturer=strake" in said else "Tug")
            self.out(f"The USS Cosco is yours: {self.laid} blocks, 14 decks" if self.laid else "Starting scenario TOW")
        elif said[:2] == ["voidcraftdev", "door"]:
            assert said[2] == "11" and said[3] in ("163", "165") and said[4] == "open", command
            if self.asking:  # one seat gives every such order, and is opened again for each
                self.door("REJECTED, LIFECYCLE_INVALIDATED by the station command pipeline on tick 278 (the developer"
                          " seat was reopened)")
            self.asking = said[3]
        elif said[:3] == ["voidcraftdev", "hangar", "status"]:
            self.out("  bay 3 'Shuttle Bay' on ship#11: DOCKED - Exterior door: none, the bay is open; Shuttle docked -"
                     " actions [launch, board, recover]")
            self.out("  bay 4 'Pod Bay' on ship#11: DOCKED - Exterior door: CLOSED (2 of 2 leaves); Escape Pod docked -"
                     " actions [pod]")
        elif said[:2] == ["voidcraftdev", "hangar"]:
            closed = 2 - sum(self.clock - told > 3 and not self.stuck for told in self.doors.values())
            if said[2] == "pod" and closed:
                self.out(f"HANGAR bay 4 LAUNCH_POD refused DOOR_CLOSED: {closed} of 2 leaves closed")
                return self.out(f"refused, DOOR_CLOSED: {closed} of 2 leaves closed")
            self.out(f"[HANGAR] {'Escape Pod' if said[2] == 'pod' else 'Shuttle'} launched from {said[2]} bay: ship#11,"
                     " bow north, 70 components discovered and powered.")
        elif said[:3] == ["voidcraftdev", "inspect", "component"]:
            self.out("components of voidcraft:power/generator: live=3 shown=3 truncated=false")
            for core, grade in ((21, ""), (22, "class=CAPITAL "), (23, "")):
                self.out(f"component#{core} voidcraft:power/generator {grade}health=ComponentHealth[current=100,"
                         f" maximum=100] state=OPERATIONAL rev=rev#1 at=({core},130,8) forward=(0.0,1.0,0.0)")
        elif said[:2] == ["voidcraftdev", "reactor"]:
            core = int(said[4])
            if said[2] == "settarget":
                self.hot[core] = "SCRAMMED" if self.hot[core] == "SCRAMMED" else "RUNNING"
                self.out(f"setTarget component#{core} -> {said[5]}W: ok, value={self.hot[core]}")
            elif self.hot[core] == "RUNNING" or self.blocked:
                self.blocked -= 1
                self.out(f"restart component#{core}: refused, RESTART_BLOCKED")
            else:
                self.hot[core] = "RESTARTING"
                self.out(f"restart component#{core}: ok, value=RESTARTING")
        elif said[:3] == ["voidcraftdev", "inspect", "reactor"]:
            self.out(f"reactors={len(self.hot) + 1} worstAlarm=NOMINAL queuedTrips=0")
            for core, mode in [(22, "RUNNING"), *self.hot.items()]:
                self.out(f"power-node#{core} mode={mode} ceiling=450W requested=450W utilized=450W heat=0(+341/-341/-0)"
                         " coolant=8000 coolingDamage=0‰ alarm=NOMINAL cause=NONE")
                if mode == "RESTARTING":
                    self.hot[core] = "RUNNING"
            self.ships[0].power = "SCRAMMED" not in self.hot.values()
        elif said[:3] == ["voidcraftdev", "inspect", "flight"] and int(said[3]) > len(self.ships):
            self.out("1a nav: lever=100.0% autopilot=OFF lastRelease=none power=E4 S4 W4 vertical="
                     f"{'FULL' if self.tower == 'Endeavour' and said[3] == '11' else 'FINE'} env=ATMOSPHERE")
        elif said[:3] == ["voidcraftdev", "ship", "copy"]:
            if self.uncopied:
                return self.out("[SPAWN] FAILED at step copy-settle: Copy of ship#11 holds 2435 blocks but ship#11 held"
                                " 2436 when she was scanned")
            if said[3] == "11" and self.scenario == "tow" or self.scenario in ("capture", "damage-control"):
                # Nothing her crew had set: one core is too hot by now.
                self.hot, self.blocked, self.ships[0].power = {21: "HOT", 23: "SCRAMMED"}, 2, False
            self.ships[0].vertical = "FINE"
            self.out(f"[SPAWN COPY] Copy of ship#{said[3]} spawned as ship#1 at cell(7000, -58, 4000): 40 components"
                     if self.scenario == "dogfight" or self.scenario and self.asked > 2 else "nothing to copy")
        elif said[0] == "say":
            self.out("[Server] " + command[4:])
            if said[2] == "LEG":
                flying = len(said[4].split(",")) if len(said) > 4 else len(self.ships)
                if self.slow.get(said[3], 0) > 0 or flying > self.most.get(said[3], flying):
                    seconds = next(leg.seconds for leg in flight.PROGRAMME if leg.name == said[3]) or 10
                    self.until = max(self.until, self.clock + seconds / 3)  # it flies three times as far a second
                self.slow[said[3]] = self.slow.get(said[3], 0) - 1
                self.until = max(self.until, self.clock + self.busy.pop(said[3], 0.0))
        elif said[1] == "helm" and said[3] == "vertical":
            self.ships[int(said[2]) - 1].vertical = said[4].upper()
        elif said[1] == "helm":
            self.ships[int(said[2]) - 1].told = said[3]
        elif said[1] == "lint":
            blocks = self.ships[int(said[2]) - 1].blocks
            self.out("[FAIL] class.blocks: authored blocks expected 25,000 for ADR-0003 class; found"
                     f" {blocks:,}" if blocks < 100_000 else "[WARN] class.blocks: authored blocks not published;"
                     " ADR-0003 target 25,000 cannot be checked")
        else:
            for text in self.ships[int(said[3]) - 1].block(self.step, self.tick):
                self.out(text)

    def sleep(self, seconds):
        ticks = int(self.clock * 20 + 1e-6)
        self.clock += seconds
        steps = 9 if self.clock < self.until else 3
        for _ in range(int(self.clock * 20 + 1e-6) - ticks):
            self.step, self.tick = self.step + steps, self.tick + 1
            for ship in self.ships:
                for _ in range(steps):
                    ship.advance(STEP)
        self.arrive(late=1)


    def write_properties(self, fresh):
        assert fresh

    def start(self):
        self.out('Done (3.0s)! For help, type "help"')

    def stop(self):
        self.arrive(late=0)
        return 0

    def alive(self):
        return False

    def trouble(self):
        return self.wrong


def began(sent):
    """Where the programme's first leg stands among what was sent to a server."""
    return next(at for at, command in enumerate(sent) if command.startswith("say FLIGHTBASE LEG hover"))


class TheRecorder(unittest.TestCase):
    def test_it_flies_every_ship_through_the_programme_and_the_log_can_be_read(self):
        record = load("ship-flight-baseline")
        server = FakeServer([Ship(accel=4.0), Ship("halcyon", engine=9, env="ATMOSPHERE", accel=6.0, blocks=691)])
        subjects = [record.Subject("endeavour", "SPACE", 1), record.Subject("halcyon", "ATMOSPHERE", 2)]
        with unittest.mock.patch.object(record.time, "sleep", server.sleep):
            for subject in subjects:
                record.identify(server, subject)
            record.fly(server, subjects, 1, COMMIT, MODULES)
        endeavour, halcyon = flight.read_log(server.lines)
        for flown in (endeavour, halcyon):
            first = flown.legs[flight.PROGRAMME[0].name][0]
            self.assertGreater(first.y, 200 + record.CLEAR, "well off her pad before anything is measured")
            self.assertLess(abs(first.vy), 0.2, "and still")
        self.assertAlmostEqual(4.0, flight.measure(endeavour)["forward.acceleration"]["value"], delta=0.02)
        self.assertAlmostEqual(6.0, flight.measure(halcyon)["forward.acceleration"]["value"], delta=0.02)
        self.assertEqual((2436, 691), (endeavour.blocks, halcyon.blocks))
        self.assertEqual(("SPACE", "ATMOSPHERE"), (endeavour.env, halcyon.env))
        self.assertEqual((COMMIT, MODULES), (endeavour.commit, endeavour.modules))
        self.assertRegex(endeavour.boot, r"^\d{8}-\d{6}$")
        self.assertEqual(endeavour.boot, halcyon.boot)

    def test_every_push_lasts_as_long_as_it_says(self):
        # Live, a push of 4 s took 3.7 s one time and 4.3 s another, and the distance to stop from it a sixth more.
        record = load("ship-flight-baseline")
        server = FakeServer([Ship(), Ship("halcyon", engine=9, env="ATMOSPHERE", accel=7.0)])
        with unittest.mock.patch.object(record.time, "sleep", server.sleep), \
                unittest.mock.patch.object(record.time, "monotonic", lambda: server.clock):
            subjects = [record.identify(server, record.Subject("endeavour", "SPACE", 1)),
                        record.identify(server, record.Subject("halcyon", "ATMOSPHERE", 2))]
            record.fly(server, subjects, 1, COMMIT, MODULES)
        for flown in flight.read_log(server.lines):
            for leg, after in zip(flight.PROGRAMME, flight.PROGRAMME[1:]):
                if leg.seconds:
                    lasted = (flown.legs[after.name][0].step - flown.legs[leg.name][0].step) * STEP
                    self.assertAlmostEqual(leg.seconds, lasted, delta=0.051, msg=f"{flown.ship} {leg.name}")

    def test_a_ship_that_settles_to_a_creep_is_at_rest_and_has_stopped(self):
        # Live: in space the Endeavour's brakes leave her creeping at up to 0.32 m/s, for as long as anybody watches.
        record = load("ship-flight-baseline")
        server = FakeServer([Ship(creep=0.32)])
        subject = record.Subject("endeavour", "SPACE", 1)
        with unittest.mock.patch.object(record.time, "sleep", server.sleep):
            record.fly(server, [record.identify(server, subject)], 1, COMMIT, MODULES)
        flown, = flight.read_log(server.lines)
        for leg in ("up_rest", "down_rest", "forward_rest"):
            samples = flown.legs[leg]
            self.assertLess((samples[-1].step - samples[0].step) * STEP, 30.0, leg)
        self.assertIn("up.all_stop_time", flight.measure(flown))

    @unittest.mock.patch.object(flight, "PATIENCE", 30.0)
    def test_a_ship_that_never_stops_does_not_hold_the_others_for_ever(self):
        record = load("ship-flight-baseline")
        server = FakeServer([Ship(accel=1.0, brake=0.001)])
        subject = record.Subject("endeavour", "SPACE", 1)
        with unittest.mock.patch.object(record.time, "sleep", server.sleep):
            record.fly(server, [record.identify(server, subject)], 1, COMMIT, MODULES)
        self.assertNotIn("forward.all_stop_time", flight.measure(*flight.read_log(server.lines)))

    def test_a_ship_that_has_sunk_is_taken_up_again_before_her_next_push(self):
        # Live: an Endeavour lost height each time she was flown again, until she was nine metres over the ground.
        record = load("ship-flight-baseline")
        ship = Ship(env="ATMOSPHERE", sinks={"forward": 3.5})
        server = FakeServer([ship])
        server.slow = {"forward": 6}
        with unittest.mock.patch.object(record.time, "sleep", server.sleep), \
                unittest.mock.patch.object(record.time, "monotonic", lambda: server.clock):
            ground = ship.at[1]
            record.fly(server, [record.identify(server, record.Subject("endeavour", "ATMOSPHERE", 1))], 1, COMMIT,
                       MODULES)
        flown, = flight.read_log(server.lines)
        self.assertEqual(("forward",) * 6, flown.again)
        for group in flight.GROUPS:
            self.assertGreater(flown.legs[group[0].name][0].y - ground, 29.0, group[0].name)
        self.assertGreater(min(sample.y for samples in flown.legs.values() for sample in samples), ground)

    def test_a_ship_that_sinks_flies_high_enough_not_to_reach_the_ground(self):
        # Live: a Strake lost 41 m to one turn and 85 m to another, and came down on the ground after it.
        record = load("ship-flight-baseline")
        ship = Ship(env="ATMOSPHERE", lift=2.0, sinks={"pitchup": 8.0, "rollright": 17.0})
        server, ground = FakeServer([ship]), ship.at[1]
        with unittest.mock.patch.object(record.time, "sleep", server.sleep), \
                unittest.mock.patch.object(record.time, "monotonic", lambda: server.clock):
            record.fly(server, [record.identify(server, record.Subject("strake", "ATMOSPHERE", 1))], 1, COMMIT, MODULES)
        flown, = flight.read_log(server.lines)
        self.assertGreater(min(sample.y for samples in flown.legs.values() for sample in samples), ground + 10)

    def test_a_ship_that_sinks_is_nowhere_near_the_ground_at_any_time(self):
        # Live: a Strake that began her last turn 200 m up lost all of it while she was brought to rest from that turn,
        # and hit the ground. She had begun another 43 m up, because she was not yet known to sink, and lost 35 m.
        record = load("ship-flight-baseline")
        ship = Ship(env="ATMOSPHERE", lift=2.0, sinks={"pitchup": 7.0, "rollright": 40.0})
        server, ground = FakeServer([ship]), ship.at[1]
        with unittest.mock.patch.object(record.time, "sleep", server.sleep), \
                unittest.mock.patch.object(record.time, "monotonic", lambda: server.clock):
            record.fly(server, [record.identify(server, record.Subject("strake", "ATMOSPHERE", 1))], 1, COMMIT, MODULES)
        flown, = flight.read_log(server.lines)
        begun = {leg: round(flown.legs[leg][0].y - ground) for leg in ("pitch_down", "roll_right")}
        lowest = round(min(sample.y for sample in flown.legs["roll_right_stop"]) - ground)
        self.assertEqual((True, True), (begun["pitch_down"] > 100, lowest > 30), (begun, lowest))

    def test_a_ship_that_never_stops_falling_is_caught(self):
        # Live: whatever height a Strake had, Emergency Stop never levelled her after her last turn. She rocked, and
        # fell 295 m in 28 s.
        record = load("ship-flight-baseline")
        ship = Ship("strake", env="ATMOSPHERE", lift=2.0, sinks={"pitchup": 7.0}, falls=("rollright",))
        server, ground = FakeServer([ship, Ship("halcyon", engine=9, creep=0.3)]), ship.at[1]
        with unittest.mock.patch.object(record.time, "sleep", server.sleep), \
                unittest.mock.patch.object(record.time, "monotonic", lambda: server.clock):
            subjects = [record.identify(server, record.Subject(name, env, number))
                        for number, (name, env) in enumerate((("strake", "ATMOSPHERE"), ("halcyon", "SPACE")), 1)]
            record.fly(server, subjects, 1, COMMIT, MODULES)
        strake, halcyon = flight.read_log(server.lines)
        lowest = min(sample.y for samples in strake.legs.values() for sample in samples) - ground
        self.assertGreater(lowest, 20.0)
        self.assertIn("turns_rest", strake.levelled)
        self.assertEqual((0, 1), tuple(flight.measure(each)["keeps_level"]["value"] for each in (strake, halcyon)))

    def test_a_ship_that_was_caught_is_out_of_the_leg_and_the_others_are_not(self):
        ships = Ship(env="ATMOSPHERE"), Ship("strake", engine=9, env="ATMOSPHERE")
        said = ["[Server] FLIGHTBASE LEG turns_rest engines=7,9"]
        for n in range(4):
            said += [text for ship in ships for text in ship.block(1000 + n, 5000 + n)]
            if n == 1:
                said.append("[Server] FLIGHTBASE CAUGHT strake engine=9 turns_rest")
        named = [line for ship in ships for line in fly(ship) if "FLIGHTBASE SHIP" in line]
        one, other = flight.read_log(
            named + [f"[08:10:22] [Server thread/INFO] (Minecraft) {text}" for text in said], whole=False)
        self.assertEqual((4, 2), (len(one.legs["turns_rest"]), len(other.legs["turns_rest"])))
        self.assertEqual(((), ("turns_rest",)), (one.levelled, other.levelled))

    def test_a_ship_that_came_down_as_low_as_her_pad_is_not_measured(self):
        # Live: a Strake struck the ground at 13 m/s, and the server said nothing of it.
        flown, = flight.read_log(fly(Ship(env="ATMOSPHERE")))
        flight.measure(flown)
        low = flown.legs["turns_rest"][-1]
        flown.legs["turns_rest"][-1] = low._replace(y=flown.legs["hover"][0].y - 61.0)
        with self.assertRaisesRegex(flight.BadRecording, "turns_rest.*61 m"):
            flight.measure(flown)

    def test_a_ship_waiting_for_her_turn_is_in_nobody_elses_leg(self):
        first, second = Ship(engine=7), Ship("strake", engine=9)
        lines = [line for ship in (first, second) for line in fly(ship) if "FLIGHTBASE SHIP" in line]

        def said(engine, *answers):
            lines.append(f"[08:10:22] [Server thread/INFO] (Minecraft) [Server] FLIGHTBASE LEG hover engines={engine}")
            lines.extend(f"[08:10:22] [Server thread/INFO] (Minecraft) {text}"
                         for ship, count in answers for n in range(count) for text in ship.block(1000 + n, 5000 + n))

        said(7, (first, 5), (second, 3))
        said(9, (second, 2), (first, 4))
        one, other = flight.read_log(lines, whole=False)
        self.assertEqual((5, 2), (len(one.legs["hover"]), len(other.legs["hover"])))
        self.assertEqual(((), ()), (one.again, other.again), "neither flew it twice")

    def test_a_tumbling_ship_does_not_hold_the_others_up(self):
        record = load("ship-flight-baseline")
        server = FakeServer([Ship(tumbles=("back", "up", "down", "forward"), brake=0.05)])
        with unittest.mock.patch.object(record.time, "sleep", server.sleep), \
                unittest.mock.patch.object(record.time, "monotonic", lambda: server.clock):
            record.fly(server, [record.identify(server, record.Subject("endeavour", "SPACE", 1))], 1, COMMIT, MODULES)
        flown, = flight.read_log(server.lines)
        for leg in ("reverse_rest", "up_rest", "down_rest", "forward_rest"):
            samples = flown.legs[leg]
            self.assertLess((samples[-1].step - samples[0].step) * STEP, 45.0, leg)

    def test_a_ship_that_leans_or_turns_is_set_level_before_each_push(self):
        # Live: a corvette has nothing to stop a turn with. After the first she was never level again, so nothing said
        # how she goes ahead or astern.
        record = load("ship-flight-baseline")
        server = FakeServer([Ship("tow-corvette", tumbles=("back",), brake=0.05), Ship("halcyon", engine=9)])
        with unittest.mock.patch.object(record.time, "sleep", server.sleep), \
                unittest.mock.patch.object(record.time, "monotonic", lambda: server.clock):
            subjects = [record.identify(server, record.Subject(name, "SPACE", number))
                        for number, name in enumerate(("tow-corvette", "halcyon"), 1)]
            record.fly(server, subjects, 1, COMMIT, MODULES)
        corvette, halcyon = flight.read_log(server.lines)
        self.assertEqual((("up",), ()), (corvette.levelled, halcyon.levelled))
        moved = [command for command in server.sent if "teleport" in command]
        self.assertEqual(1, len(moved), moved)
        self.assertRegex(moved[0], r"^execute in voidcraft:space run vs teleport @v\[id=7\] \S+ \S+ \S+ \(0 0 0\)")
        for push in ("up", "down", "forward", "forward_again"):
            start = corvette.legs[push][0]
            self.assertLess(max(abs(start.pitch), abs(start.roll), flight.turning(start)), 1.0, push)
        measured = flight.measure(corvette)
        self.assertAlmostEqual(4.0, measured["forward.acceleration"]["value"], delta=0.02)
        self.assertEqual((0, 1), tuple(flight.measure(each)["keeps_level"]["value"] for each in (corvette, halcyon)))
        still = [sample for sample in corvette.legs["reverse_rest"] if math.hypot(sample.vx, sample.vz) < 0.5]
        self.assertEqual([], still, "being set still is not stopping")
        with tempfile.TemporaryDirectory() as folder:
            flight.write_raw(pathlib.Path(folder) / "raw", corvette)
            self.assertEqual(("up",), flight.read_raw(pathlib.Path(folder) / "raw").levelled)

    def test_a_ship_that_was_set_level_once_is_not_told_to_go_while_she_still_rocks(self):
        # Live: a Strake is set level for her turns and hangs 10 degrees over under her brakes. Three flights of four
        # began their pushes upright by chance. A ship that never needed it is left as she is.
        record = load("ship-flight-baseline")
        server = FakeServer([Ship("strake", tumbles=("yawright",), hung={"back": 10.0}),
                             Ship("halcyon", engine=9, hung={"back": 10.0})])
        with unittest.mock.patch.object(record.time, "sleep", server.sleep), \
                unittest.mock.patch.object(record.time, "monotonic", lambda: server.clock):
            subjects = [record.identify(server, record.Subject(name, "SPACE", number))
                        for number, name in enumerate(("strake", "halcyon"), 1)]
            record.fly(server, subjects, 1, COMMIT, MODULES)
        strake, halcyon = flight.read_log(server.lines)
        self.assertEqual((10.0, 0.0), tuple(round(each.legs["up"][0].roll, 1) for each in (halcyon, strake)))
        self.assertEqual((("pitch_up", "up"), ()), (strake.levelled, halcyon.levelled))

    def test_a_ship_that_cannot_leave_the_ground_is_left_standing_and_said_to(self):
        record = load("ship-flight-baseline")
        server = FakeServer([Ship("tow-tug", env="ATMOSPHERE", lift=0.0), Ship("tow-tug", engine=9, lift=0.0),
                             Ship("halcyon", engine=11, env="ATMOSPHERE")])
        with unittest.mock.patch.object(record.time, "sleep", server.sleep), \
                unittest.mock.patch.object(record.time, "monotonic", lambda: server.clock):
            subjects = [record.identify(server, record.Subject(name, env, number)) for number, (name, env) in enumerate(
                (("tow-tug", "ATMOSPHERE"), ("tow-tug", "SPACE"), ("halcyon", "ATMOSPHERE")), 1)]
            record.fly(server, subjects, 1, COMMIT, MODULES)
        self.assertEqual([False, False, True], [flown.lifted for flown in flight.read_log(server.lines)])
        flown = server.sent[began(server.sent):]
        self.assertEqual((False, True, True), tuple(f"voidcraftdev helm {n} forward" in flown for n in (1, 2, 3)))

    def flown_on(self, slow, busy=()):
        record = load("ship-flight-baseline")
        server = FakeServer([Ship(accel=4.0)])
        server.slow, server.busy = dict(slow), dict(busy)
        with unittest.mock.patch.object(record.time, "sleep", server.sleep), \
                unittest.mock.patch.object(record.time, "monotonic", lambda: server.clock):
            subject = record.identify(server, record.Subject("endeavour", "SPACE", 1))
            record.fly(server, [subject], 1, COMMIT, MODULES)
        return server, *flight.read_log(server.lines)

    def test_what_a_slow_server_spoilt_is_flown_again_from_a_standstill(self):
        # Live: a build beside the server took it to a third of its speed in the middle of a ten-minute boot.
        server, flown = self.flown_on({"forward_all_stop": 1, "yaw_left": 2})
        self.assertEqual(("yaw_left", "yaw_left", "forward"), flown.again)
        self.assertEqual(4.0, round(flight.measure(flown)["forward.acceleration"]["value"], 2))
        self.assertLess(math.hypot(flown.legs["forward"][0].vx, flown.legs["forward"][0].vz), flight.STOPPED)
        told = [sent.split()[3] for sent in server.sent if sent.startswith("voidcraftdev helm")]
        self.assertEqual((3, 3), (told.count("yawleft"), told.count("forward")), "forward, again, and forward_again")
        self.assertEqual((), self.flown_on({})[1].again)

    def test_a_push_the_server_spoilt_is_broken_off(self):
        # Live, each spoilt push ahead went on through All Stop and coming to rest: three minutes for nothing.
        server, flown = self.flown_on({"forward": 2})
        begun = collections.Counter(sent.split()[3] for sent in server.sent if sent.startswith("say FLIGHTBASE LEG"))
        self.assertEqual((3, 1, 1), tuple(begun[leg] for leg in ("forward", "forward_all_stop", "forward_rest")))
        self.assertEqual(("forward",) * 2, flown.again)
        self.assertEqual(1, begun["forward_again"])

    def test_a_push_is_flown_again_for_as_long_as_the_boot_has_time_for_it(self):
        # Live, four tries at a push of 4 s were not enough beside a build, and the whole boot was thrown away.
        self.assertEqual(("port",) * 7, self.flown_on({"port": 7})[1].again)

    def test_a_push_too_much_for_the_server_is_flown_by_fewer_ships_at_a_time(self):
        # Live: six fast hulls going sideways at once need more new terrain than one server makes. Nine tries in a row
        # gave 5 to 11 server ticks a second, and the boot was thrown away.
        record = load("ship-flight-baseline")
        server = FakeServer([Ship("endeavour2", engine=7), Ship("endeavour3", engine=9), Ship("strake", engine=11)])
        server.most = {"port": 1}
        with unittest.mock.patch.object(record.time, "sleep", server.sleep), \
                unittest.mock.patch.object(record.time, "monotonic", lambda: server.clock):
            subjects = [record.identify(server, record.Subject(name, "SPACE", number))
                        for number, name in enumerate(("endeavour2", "endeavour3", "strake"), 1)]
            record.fly(server, subjects, 1, COMMIT, MODULES)
        flown = flight.read_log(server.lines)
        self.assertEqual([("port",) * 4, ("port",) * 4, ("port",) * 2], [found.again for found in flown])
        for found in flown:
            self.assertAlmostEqual(4.0, flight.measure(found)["port.acceleration"]["value"], delta=0.02)
        self.assertEqual([5, 5, 3], [server.sent.count(f"voidcraftdev helm {number} port") for number in (1, 2, 3)])
        self.assertEqual([1] * 3, [server.sent.count(f"voidcraftdev helm {number} starboard") for number in (1, 2, 3)])
        alone = [line for line in server.sent if line.startswith("say FLIGHTBASE LEG starboard ")]
        self.assertEqual([f"say FLIGHTBASE LEG starboard engines={engine}" for engine in (7, 9, 11)], alone)
        together = [line for line in server.sent if line.startswith("say FLIGHTBASE LEG roll_right ")]
        self.assertEqual(["say FLIGHTBASE LEG roll_right engines=7,9,11"], together)

    def test_the_largest_hulls_are_pushed_one_at_a_time(self):
        # Live: four hulls of about 150,000 blocks went ahead together, and one tick took the server over two minutes.
        # Two of them were still too many: the server fell behind, never caught up, and ran out of memory.
        record = load("ship-flight-baseline")
        server = FakeServer([Ship(engine=engine) for engine in (6, 7, 8, 9)])
        with unittest.mock.patch.object(record.time, "sleep", server.sleep), \
                unittest.mock.patch.object(record.time, "monotonic", lambda: server.clock):
            subjects = [record.identify(server, record.Subject(name, "SPACE", number)) for number, name in
                        enumerate(("bastion", "thessaly", "concordance", "aeternum"), 1)]
            for subject in subjects:
                subject.blocks = 150_000
            record.fly(server, subjects, 1, COMMIT, MODULES)
        legs = [sent.removeprefix("say FLIGHTBASE LEG ") for sent in server.sent if "FLIGHTBASE LEG" in sent]
        for leg, together in (("roll_right", ["6,7,8,9"]), ("port", list("6789")), ("forward", list("6789"))):
            self.assertEqual([f"{leg} engines={engines}" for engines in together],
                             [said for said in legs if said.split()[0] == leg])

    def test_nothing_waits_for_a_server_that_is_gone(self):
        # Live, the kernel killed the server for its memory, and the recorder went on asking it for two minutes.
        record = load("ship-flight-baseline")
        server = FakeServer([Ship(accel=4.0)])
        with unittest.mock.patch.object(record.time, "sleep", server.sleep), \
                unittest.mock.patch.object(record.time, "monotonic", lambda: server.clock):
            subject = record.identify(server, record.Subject("endeavour", "SPACE", 1))
            server.wrong = "the server stopped by itself"
            began = server.clock
            with self.assertRaisesRegex(record.Failed, "the server stopped by itself"):
                record.poll(server, [subject], 60)
        self.assertLess(server.clock - began, 1.0)

    def test_a_server_that_is_gone_or_leaves_the_machine_no_memory_is_in_trouble(self):
        # Live, a server with a heap of 6 GB grew to 13 GB on a machine that others were working on.
        record = load("ship-flight-baseline")
        server = record.Server("world", pathlib.Path("log"), 1, [])
        server.process = unittest.mock.Mock()
        with tempfile.TemporaryDirectory() as folder:
            table = pathlib.Path(folder) / "meminfo"
            with unittest.mock.patch.object(record, "MEMORY", table, create=True):
                for free, ended, wrong in ((9_000, None, None), (1_200, None, "1200 MB of memory left"),
                                           (9_000, 137, "the server stopped by itself")):
                    table.write_text(f"MemTotal: 16473000 kB\nMemAvailable: {free * 1024} kB\n")
                    server.process.poll.return_value = ended
                    self.assertEqual(wrong, getattr(server, "trouble", lambda: "nobody looks")())
                table.unlink()  # not every system has one
                server.process.poll.return_value = None
                self.assertIsNone(getattr(server, "trouble", lambda: "nobody looks")())

    def test_the_server_is_let_catch_up_before_anything_is_flown_again(self):
        # Live, a server that had fallen behind then ran its ticks too fast, and spoilt the next try as well.
        self.assertEqual(("port",), self.flown_on({}, {"port": 60.0})[1].again)

    def test_a_server_that_stays_slow_is_given_up(self):
        with self.assertRaisesRegex(Exception, "never on a server that kept up.*ticks a second during port"):
            self.flown_on({"port": 99})

    def test_what_was_flown_again_is_kept_with_the_samples(self):
        _, flown = self.flown_on({"up": 1})
        with tempfile.TemporaryDirectory() as folder:
            path = pathlib.Path(folder) / "endeavour.csv.gz"
            flight.write_raw(path, flown)
            self.assertEqual(("up",), flight.read_raw(path).again)

    def test_the_ground_is_let_go_once_every_ship_is_clear_of_it(self):
        # Live, ticking 256 empty chunks a ship was two thirds of the server's work, and made it fall behind.
        record = load("ship-flight-baseline")
        server = FakeServer([Ship("endeavour"), Ship("halcyon", engine=9, env="ATMOSPHERE", accel=7.0)])
        with unittest.mock.patch.object(record.time, "sleep", server.sleep), \
                unittest.mock.patch.object(record.time, "monotonic", lambda: server.clock):
            subjects = [record.spawn(server, name, env, index, 900)
                        for index, (name, env) in enumerate((("endeavour", "SPACE"), ("halcyon", "ATMOSPHERE")))]
            for number, subject in enumerate(subjects, 1):
                subject.number = number
                record.identify(server, subject)
            record.fly(server, subjects, 1, COMMIT, MODULES)
        loads = [sent for sent in server.sent if "forceload" in sent]
        self.assertEqual([sent.replace(" add ", " remove ") for sent in loads[:2]], loads[2:])
        self.assertEqual((True, False), ("in voidcraft:space" in loads[2], "in voidcraft:space" in loads[3]))
        let_go = [server.sent.index(sent) for sent in loads[2:]]
        self.assertGreater(min(let_go), server.sent.index("voidcraftdev helm 2 estop"))
        self.assertLess(max(let_go), began(server.sent))

    def test_a_scenarios_hull_is_copied_once_she_is_built_and_flown_after_the_scenario_is_gone(self):
        record = load("ship-flight-baseline")
        server = FakeServer([Ship("tow-corvette", blocks=98)])
        with unittest.mock.patch.object(record.time, "sleep", server.sleep):
            subject = record.spawn(server, "tow-corvette", "ATMOSPHERE", 2, 900)
        self.assertEqual(("tow-corvette", 1), (subject.name, subject.number))
        orders = [sent for sent in server.sent if not re.search("forceload|status|inspect", sent)]
        self.assertEqual([TOW, "voidcraftdev ship copy 13", "voidcraftdev scenario stop"], orders)

    def test_the_resolute_and_her_raider_are_copied_in_both_dimensions(self):
        # Live, a dogfight has no raider until the Resolute has flown and come to rest. In space she never does.
        record = load("ship-flight-baseline")
        hulls = {"resolute": 11, "raider": 12}
        fought = [name for name in record.SHIPS if name.split("-")[-1] in hulls]
        self.assertEqual(2, len(fought))
        for name in fought:
            for env in record.PLACES:
                server = FakeServer([Ship(name)])
                with unittest.mock.patch.object(record.time, "sleep", server.sleep), \
                        unittest.mock.patch.object(record.time, "monotonic", lambda: server.clock):
                    record.spawn(server, name, env, 0, 900)
                self.assertIn(f"voidcraftdev ship copy {hulls[name.split('-')[-1]]}", server.sent, env)

    def test_the_strake_that_captures_is_found_by_the_name_her_scenario_gives_her(self):
        # Live, every flight of hers was refused: the scenario calls her the USS Strake, and the recorder did not.
        record = load("ship-flight-baseline")
        server = FakeServer([Ship("capture-strake", blocks=10_729)])
        with unittest.mock.patch.object(record.time, "sleep", server.sleep), contextlib.suppress(record.Failed):
            record.spawn(server, "capture-strake", "SPACE", 0, 900)
        self.assertIn("voidcraftdev ship copy 11", server.sent)

    def test_a_copy_is_given_what_the_scenarios_crew_had_set(self):
        # Live, the copy of an Endeavour a tow casts flew up at a quarter of the original's rate, and another had no
        # power at all: the engineer had capped the originals' cores, and the pilot had set the vertical to full.
        record = load("ship-flight-baseline")
        server = FakeServer([Ship("tow-endeavour", accel=4.0)])
        with unittest.mock.patch.object(record.time, "sleep", server.sleep):
            subject = record.identify(server, record.spawn(server, "tow-endeavour", "SPACE", 0, 900))
            record.fly(server, [subject], 1, COMMIT, MODULES)
        done = [sent.removeprefix("voidcraftdev ") for sent in server.sent
                if re.search(" reactor [rs]|scenario stop", sent)]
        # Nobody waits for a core to cool while the scenario goes on: live, the original flew into her copy meanwhile.
        self.assertEqual(["reactor settarget 1 21 450", "reactor settarget 1 23 450", "scenario stop",
                          *["reactor restart 1 23"] * 3], done)
        flown, = flight.read_log(server.lines)
        self.assertEqual("FULL", flown.helm["vertical"])
        self.assertEqual(4.0, round(flight.measure(flown)["forward.acceleration"]["value"], 2))

    def test_a_copy_whose_engineers_settings_are_not_known_is_not_flown(self):
        # Checked: with the engineer's line worded differently the copy flew without a cap on her cores, silently.
        record = load("ship-flight-baseline")
        for name in ("tow-tug", "tow-endeavour", "capture-strake", "damage-control-raider"):
            server = FakeServer([Ship(name)])
            server.engineers = False
            with unittest.mock.patch.object(record.time, "sleep", server.sleep), \
                    unittest.mock.patch.object(record.time, "monotonic", lambda: server.clock):
                with self.assertRaisesRegex(record.Failed, "nothing says .* warp cores", msg=name):
                    record.spawn(server, name, "SPACE", 0, 900)
            self.assertEqual("voidcraftdev scenario stop", server.sent[-1])

    def test_a_ship_built_too_late_is_not_taken_for_the_next_one(self):
        # Checked: the Endeavour, not built within her 900 s, was recorded as the Halcyon that was asked for after her.
        record = load("ship-flight-baseline")
        for late, then in (("endeavour", "halcyon"), ("endeavour", "endeavour2"), ("endeavour2", "endeavour")):
            server = FakeServer([Ship(late), Ship(then, engine=9)])
            server.late = late
            with unittest.mock.patch.object(record.time, "sleep", server.sleep):
                with self.assertRaisesRegex(record.Failed, f"{late} was not built"):
                    record.spawn(server, late, "SPACE", 0, 900)
                self.assertEqual(2, record.spawn(server, then, "SPACE", 1, 900).number, (late, then))

    def test_a_ship_is_known_by_what_the_server_calls_her(self):
        record = load("ship-flight-baseline")
        self.assertEqual(set(CALLED), set(record.SHIPS) - set(record.CASTS))
        for name in CALLED:
            server = FakeServer([Ship(name)])
            with unittest.mock.patch.object(record.time, "sleep", server.sleep):
                self.assertEqual(1, record.spawn(server, name, "SPACE", 0, 900).number)

    def test_the_escape_pods_hatch_is_opened_before_she_is_launched(self):
        # Live, the launch was refused, and the recorder waited a quarter of an hour for a pod that never came.
        record = load("ship-flight-baseline")
        server = FakeServer([Ship("hangar-escape-pod")])
        with unittest.mock.patch.object(record.time, "sleep", server.sleep), \
                unittest.mock.patch.object(record.time, "monotonic", lambda: server.clock):
            record.spawn(server, "hangar-escape-pod", "SPACE", 0, 900)
            self.assertLess(server.clock, 30)
            self.assertEqual({"163", "165"}, set(server.doors))
            server.stuck = True
            with self.assertRaisesRegex(record.Failed, "Escape Pod was not launched: DOOR_CLOSED: 2 of 2 leaves"):
                record.spawn(server, "hangar-escape-pod", "SPACE", 1, 900)
        self.assertEqual(["hangar", "stop"] * 2, re.findall("scenario (hangar|stop)", " ".join(server.sent)))

    def test_a_scenario_is_stopped_whatever_goes_wrong_with_the_copy(self):
        # Live, a scenario left running refused every one after it.
        record = load("ship-flight-baseline")
        server = FakeServer([Ship("tow-corvette")])
        with unittest.mock.patch.object(record.time, "sleep", server.sleep):
            server.uncopied = True
            with self.assertRaisesRegex(record.Failed, "holds 2435 blocks"):
                record.spawn(server, "tow-corvette", "SPACE", 0, 900)
            server.uncopied = False
            record.spawn(server, "tow-corvette", "SPACE", 0, 900)
        self.assertEqual(["cast", "stop"] * 2, re.findall("scenario (?:tow )?(cast|stop)", " ".join(server.sent)))

    def test_a_ship_that_cannot_be_built_does_not_cost_the_others_their_flight(self):
        # Live, one scenario that failed threw away the turn of five ships that already stood.
        record = load("ship-flight-baseline")
        server = FakeServer([Ship("tow-corvette", env="ATMOSPHERE")])
        server.unbuildable = "capture"
        with tempfile.TemporaryDirectory() as folder, \
                unittest.mock.patch.object(record, "Server", lambda *said, **more: server), \
                unittest.mock.patch.object(record, "code", lambda: (COMMIT, MODULES)), \
                unittest.mock.patch.object(record.time, "sleep", server.sleep), \
                unittest.mock.patch.object(record.time, "monotonic", lambda: server.clock):
            refused = record.boot([("capture-corvette", "ATMOSPHERE"), ("tow-corvette", "ATMOSPHERE")], 1, "3G",
                                  pathlib.Path(folder) / "log")
        flown, = flight.read_log(server.lines)
        self.assertEqual("tow-corvette", flown.ship)
        self.assertEqual(1, len(refused))
        self.assertIn("capture-corvette's scenario is not built", refused[0])
        self.assertLess(server.sent.index("voidcraftdev scenario stop"), server.sent.index(TOW2))

    def test_no_star_heats_or_burns_a_ship_while_she_is_recorded(self):
        # The first flights are from before stars did (ADR-0180), and a hot ship is not the one they show.
        record = load("ship-flight-baseline")
        server, given = FakeServer([Ship()]), []

        def started(world, log, port, properties):
            given.extend(properties)
            return server
        with tempfile.TemporaryDirectory() as folder, \
                unittest.mock.patch.object(record, "Server", started), \
                unittest.mock.patch.object(record, "code", lambda: (COMMIT, MODULES)), \
                unittest.mock.patch.object(record.time, "sleep", server.sleep), \
                unittest.mock.patch.object(record.time, "monotonic", lambda: server.clock):
            record.boot([("endeavour", "SPACE")], 1, "3G", pathlib.Path(folder) / "log")
        self.assertIn("-Dvoidcraft.environment=off", given)

    def test_a_hull_too_large_to_count_is_recorded_with_the_blocks_her_builder_laid(self):
        record = load("ship-flight-baseline")
        server = FakeServer([Ship("bastion", blocks=203_411)])
        server.laid = 203_410
        with unittest.mock.patch.object(record.time, "sleep", server.sleep):
            subject = record.identify(server, record.spawn(server, "bastion", "SPACE", 0, 900))
            record.fly(server, [subject], 1, COMMIT, MODULES)
        flown, = flight.read_log(server.lines)
        self.assertEqual((203_410, False), (flown.blocks, flown.counted))
        with tempfile.TemporaryDirectory() as folder:
            flight.write_raw(pathlib.Path(folder) / "raw", flown)
            self.assertFalse(flight.read_raw(pathlib.Path(folder) / "raw").counted)
        flown.run, flown.boot = 2, "another"
        made = flight.recording("bastion", [*flight.read_log(server.lines), flown])
        self.assertFalse(made["environments"]["space"]["blocks_counted"])
        self.assertTrue(recording()["environments"]["space"]["blocks_counted"])

    def test_a_scenarios_flagship_is_flown_where_she_stands(self):
        record = load("ship-flight-baseline")
        server = FakeServer([Ship("cosco", blocks=1_180_264)])
        server.laid = 1_180_000
        with unittest.mock.patch.object(record.time, "sleep", server.sleep):
            subject = record.identify(server, record.spawn(server, "cosco", "ATMOSPHERE", 0, 900))
        self.assertEqual((1, 1_180_000, False), (subject.number, subject.blocks, subject.counted))
        self.assertEqual([], [sent for sent in server.sent if "copy" in sent or "scenario stop" in sent])

    def test_every_ship_is_either_spawned_or_copied_out_of_a_scenario(self):
        record = load("ship-flight-baseline")
        self.assertEqual(len(record.SHIPS), len(set(record.SHIPS)))
        for name, (scenario, hull) in record.CASTS.items():
            self.assertIn(name, record.SHIPS)
            self.assertIn("{at}", scenario)
            self.assertTrue(hull)

    def test_it_writes_one_recording_a_ship_from_the_samples_it_kept(self):
        record = load("ship-flight-baseline")
        with tempfile.TemporaryDirectory() as folder:
            out = pathlib.Path(folder)
            for run, scatter in ((1, 0.99), (2, 1.01)):
                record.keep(out, flight.read_log(fly(Ship(accel=4.0 * scatter), run=run)))
                record.keep(out, flight.read_log(fly(Ship("strake", accel=2.0), run=run)))
            self.assertEqual(["endeavour", "strake"], record.write(out))
            endeavour, strake = (flight.load(out / f"{name}.json") for name in ("endeavour", "strake"))
            source = endeavour["flights"][0]
            raw = out / source["raw"]
            self.assertEqual(hashlib.sha256(raw.read_bytes()).hexdigest(), source["sha256"])
            self.assertEqual(3.96, round(flight.measure(flight.read_raw(raw))["forward.acceleration"]["value"], 2))
            self.assertAlmostEqual(20.0, source["ticks_a_second"][0], delta=0.1)
            own = flight.recording("strake", [f for f in map(flight.read_raw, sorted(out.glob("raw/strake*")))])
            self.assertGreater(strake["environments"]["space"]["measurements"]["forward.acceleration"]["tolerance"],
                               own["environments"]["space"]["measurements"]["forward.acceleration"]["tolerance"],
                               "the fleet's scatter reaches a ship whose own repeats agreed")

    def test_it_will_not_write_a_ship_flown_once(self):
        record = load("ship-flight-baseline")
        with tempfile.TemporaryDirectory() as folder:
            record.keep(pathlib.Path(folder), flight.read_log(fly(Ship())))
            with self.assertRaisesRegex(flight.BadRecording, "endeavour in space: 1 repeat, not at least 2"):
                record.write(pathlib.Path(folder))
            self.assertEqual([], list(pathlib.Path(folder).glob("*.json")))

    def test_it_writes_a_ship_flown_once_beside_ships_flown_twice(self):
        record = load("ship-flight-baseline")
        with tempfile.TemporaryDirectory() as folder:
            out = pathlib.Path(folder)
            for run, scatter in ((1, 0.99), (2, 1.01)):
                record.keep(out, flight.read_log(fly(Ship(accel=4.0 * scatter), run=run)))
            record.keep(out, flight.read_log(fly(Ship("tempest", accel=2.0))))
            try:
                self.assertEqual(["endeavour", "tempest"], record.write(out))
            except flight.BadRecording as bad:
                self.fail(f"a ship flown once is not written: {bad}")
            hers = flight.load(out / "tempest.json")["environments"]["space"]["measurements"]["forward.acceleration"]
        self.assertEqual(1, len(hers["values"]))
        self.assertGreater(hers["tolerance"], 0.01)

    def test_a_single_new_flight_is_written_with_the_baselines_scatter_to_be_compared_with_it(self):
        record = load("ship-flight-baseline")
        with tempfile.TemporaryDirectory() as folder, contextlib.redirect_stderr(io.StringIO()) as said:
            old, new = pathlib.Path(folder, "old"), pathlib.Path(folder, "new")
            for run, scatter in enumerate((0.99, 1.0, 1.01, 1.0, 0.99, 1.01), 1):
                record.keep(old, flight.read_log(fly(Ship(accel=4.0 * scatter), run=run)))
            record.keep(new, flight.read_log(fly(Ship(accel=4.02), run=7)))
            record.write(old)
            before = (old / "endeavour.json").read_bytes()
            with unittest.mock.patch.object(sys, "argv", ["", "write", "--out", str(new), "--scatter", str(old)]), \
                    contextlib.redirect_stdout(io.StringIO()):
                try:
                    code = record.main()
                except SystemExit as bad:
                    code = bad.code
            self.assertEqual(0, code, said.getvalue())
            self.assertEqual(before, (old / "endeavour.json").read_bytes())
            self.assertEqual([], flight.compare(*(flight.load(each / "endeavour.json") for each in (old, new))))

    def test_samples_say_which_programme_was_flown_and_are_not_taken_for_another(self):
        # Checked: with All Stop after `forward` changed to Emergency Stop, `write` put the new programme's name on
        # samples of the old one, and they matched.
        first, = flight.read_log(fly(Ship()))
        legs = [leg._replace(maneuver="estop") if leg.name == "forward_all_stop" else leg for leg in flight.PROGRAMME]
        with tempfile.TemporaryDirectory() as folder:
            path = pathlib.Path(folder, "raw")
            flight.write_raw(path, first)
            flight.measure(flight.read_raw(path))
            with unittest.mock.patch.object(flight, "PROGRAMME", tuple(legs)):
                with self.assertRaisesRegex(flight.BadRecording, "endeavour in space, run 1: .* another programme"):
                    flight.measure(flight.read_raw(path))
                # and what the recorder flies now it calls by its new name
                record, server = load("ship-flight-baseline"), FakeServer([Ship()])
                with unittest.mock.patch.object(record.time, "sleep", server.sleep):
                    record.fly(server, [record.identify(server, record.Subject("endeavour", "SPACE", 1))], 1, COMMIT,
                               MODULES)
                now, = flight.read_log(server.lines)
                flight.write_raw(path, now)
                flight.measure(flight.read_raw(path))
            with self.assertRaisesRegex(flight.BadRecording, "another programme"):
                flight.measure(flight.read_raw(path))

    def test_the_name_of_a_programme_covers_how_it_is_measured(self):
        named = flight.programme_digest()
        for constant in ("ONSET", "FIT", "STEEP", "BITES", "WEAK", "SLOW", "SETTLED", "HELD", "STOPPED"):
            with unittest.mock.patch.object(flight, constant, 2 * getattr(flight, constant)):
                self.assertNotEqual(named, flight.programme_digest(), constant)

    def test_a_recording_whose_samples_are_gone_does_not_stay(self):
        # Checked: her file stayed, still matched, and nothing it says followed from anything any more.
        record = load("ship-flight-baseline")
        with tempfile.TemporaryDirectory() as folder:
            out = pathlib.Path(folder)
            for run in (1, 2):
                for ship in ("endeavour", "strake"):
                    record.keep(out, flight.read_log(fly(Ship(ship), run=run)))
            record.write(out)
            for path in out.glob("raw/strake-*"):
                path.unlink()
            (out / "endeavour.json").write_text("not touched")
            with self.assertRaisesRegex(record.Failed, r"strake\.json .* no samples"):
                record.write(out)
            self.assertEqual("not touched", (out / "endeavour.json").read_text())

    def test_a_flight_that_cannot_be_used_does_not_cost_the_others(self):
        record = load("ship-flight-baseline")
        flown = [*flight.read_log(fly(Ship("halcyon"))), *flight.read_log(fly(Ship(), steps_per_tick=2, every=3))]
        with tempfile.TemporaryDirectory() as folder:
            self.assertRegex("\n".join(record.keep(pathlib.Path(folder), flown)),
                             "^endeavour in space, run 1: 30.0 server ticks a second during hover, not 20$")
            self.assertEqual(["halcyon-space-1.csv.gz"], [p.name for p in pathlib.Path(folder).glob("raw/*")])

    def test_what_is_flown_is_named_by_everything_that_decides_how_a_ship_flies(self):
        # Checked: another Valkyrien Skies version in gradle.properties went unnoticed.
        record = load("ship-flight-baseline")
        with tempfile.TemporaryDirectory() as folder:
            root = pathlib.Path(folder)
            files = {"modules/a.java": "a", "gradle.properties": "vs_version=2.4.11", "gradle.lockfile": "b",
                     "build.gradle": "c", "settings.gradle": "d", "docs/e.md": "e"}

            def git(*arguments):
                subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@localhost", "-c",
                                "commit.gpgsign=false", *arguments], cwd=root, check=True, capture_output=True)

            def put(name, text):
                (root / name).parent.mkdir(exist_ok=True)
                (root / name).write_text(text)
                git("add", "-A")
                git("commit", "-m", name, "--allow-empty")
                return record.code()

            git("init")
            with unittest.mock.patch.object(record, "ROOT", root):
                for name, text in files.items():
                    put(name, text)
                before = record.code()
                self.assertEqual(before[1], put("docs/e.md", "another")[1])
                for name in ("gradle.properties", "gradle.lockfile", "modules/a.java"):
                    after = put(name, "another")
                    self.assertNotEqual(before[1], after[1], name)
                    before = after
                for name in ("gradle.properties", "gradle.lockfile", "settings.gradle", "build.gradle"):
                    (root / name).write_text("not committed")
                    with self.assertRaisesRegex(record.Failed, "uncommitted", msg=name):
                        record.code()
                    git("checkout", "--", name)

    def test_nothing_is_flown_beside_flights_of_other_code(self):
        # Checked: `fly` said "0 flights left" for a folder of an older build's flights, and `write` refused what a
        # plain `fly` had added to the committed ones.
        record = load("ship-flight-baseline")
        with tempfile.TemporaryDirectory() as folder, contextlib.redirect_stderr(io.StringIO()) as said:
            out = pathlib.Path(folder)
            record.keep(out, flight.read_log(fly(Ship("halcyon", env="SPACE"))))
            for code, fails in ("e" * 40, True), (MODULES, False):
                with unittest.mock.patch.object(record, "code", lambda: (COMMIT, code)), \
                        unittest.mock.patch.object(record, "boot", lambda *_: self.fail("a server was started")), \
                        contextlib.redirect_stdout(io.StringIO()), unittest.mock.patch.object(sys, "argv", [
                            "", "fly", "--ships", "halcyon", "--runs", "1", "--envs", "SPACE", "--out", folder]):
                    self.assertEqual(int(fails), record.main())
        self.assertRegex(said.getvalue(), f"halcyon-space-1.csv.gz.* was flown on code {MODULES[:12]}.*--out")

    def test_only_what_is_missing_is_flown_and_the_first_run_of_all_comes_first(self):
        record = load("ship-flight-baseline")
        ships, envs = ("endeavour", "halcyon", "strake"), ("ATMOSPHERE", "SPACE")
        with tempfile.TemporaryDirectory() as folder:
            out = pathlib.Path(folder)
            self.assertEqual([
                (1, [("endeavour", "ATMOSPHERE"), ("halcyon", "ATMOSPHERE"), ("endeavour", "SPACE"),
                     ("halcyon", "SPACE")]),
                (1, [("strake", "ATMOSPHERE"), ("strake", "SPACE")]),
                (2, [("endeavour", "ATMOSPHERE"), ("halcyon", "ATMOSPHERE"), ("endeavour", "SPACE"),
                     ("halcyon", "SPACE")]),
                (2, [("strake", "ATMOSPHERE"), ("strake", "SPACE")])], record.missing(out, ships, envs, (1, 2), 2))
            record.keep(out, flight.read_log(fly(Ship("halcyon", env="SPACE"))))
            record.keep(out, flight.read_log(fly(Ship("endeavour", env="SPACE"))))
            record.keep(out, flight.read_log(fly(Ship("endeavour", env="ATMOSPHERE"))))
            self.assertEqual([(1, [("halcyon", "ATMOSPHERE"), ("strake", "ATMOSPHERE"), ("strake", "SPACE")])],
                             record.missing(out, ships, envs, (1,), 2))

    def test_a_hull_that_needs_a_server_to_herself_gets_one_and_the_memory_for_it(self):
        # Checked: the README's own command for a new recording put the fast Endeavours, which filled 4 GB together,
        # on one server of 3 GB, and the Bastion beside the Thessaly.
        record = load("ship-flight-baseline")
        booted = []

        def boot(wanted, run, heap, log):
            booted.append((sorted({ship for ship, _ in wanted}), len(wanted), heap))
            log.write_text("")
            return []

        with tempfile.TemporaryDirectory() as folder, unittest.mock.patch.object(record, "boot", boot), \
                contextlib.redirect_stdout(io.StringIO()), unittest.mock.patch.object(sys, "argv", [
                    "", "fly", "--runs", "1", "--out", folder, "--logs", folder]):
            self.assertEqual(0, record.main())
        alone = {"cosco": (1, "6G"), "thessaly": (1, "5G"), "bastion": (2, "5G"), "concordance": (2, "5G"),
                 "aeternum": (2, "5G"), "tempest": (2, "5G"), "endeavour2": (2, "4G"), "endeavour4": (2, "4G"),
                 "endeavour5": (2, "4G")}
        for ship, (flights, heap) in alone.items():
            hers = [each for each in booted if ship in each[0]]
            self.assertEqual([([ship], flights, heap)] * (2 // flights), hers)
        self.assertEqual(sorted(record.SHIPS), sorted({ship for ships, _, _ in booted for ship in ships}))
        self.assertLessEqual({heap for ships, _, heap in booted if ships[0] not in alone}, {"4G"})

    def test_it_says_when_there_is_nothing_to_fly(self):
        record = load("ship-flight-baseline")
        with tempfile.TemporaryDirectory() as folder, unittest.mock.patch.object(record, "code", lambda: (
                COMMIT, MODULES)), contextlib.redirect_stdout(io.StringIO()) as said, unittest.mock.patch.object(
                    sys, "argv", ["", "fly", "--ships", "halcyon", "--runs", "1", "--envs", "SPACE", "--out", folder]):
            record.keep(pathlib.Path(folder), flight.read_log(fly(Ship("halcyon", env="SPACE"))))
            self.assertEqual(0, record.main())
        self.assertIn(f"nothing to fly: {folder} holds every flight asked for", said.getvalue())

    def test_the_cosco_has_a_server_to_herself_in_each_dimension(self):
        # She stands in the scenario that built her, and a server runs one scenario at a time.
        record = load("ship-flight-baseline")
        with tempfile.TemporaryDirectory() as folder:
            self.assertEqual([(1, [("drone", "ATMOSPHERE"), ("drone", "SPACE")]),
                              (1, [("cosco", "ATMOSPHERE")]), (1, [("cosco", "SPACE")])],
                             record.missing(pathlib.Path(folder), ("cosco", "drone"), ("ATMOSPHERE", "SPACE"), (1,), 2))

    def test_no_server_is_asked_for_more_ships_than_it_holds(self):
        # Live: a seventh spawn is refused, and the recorder waited fifteen minutes for the ship.
        record = load("ship-flight-baseline")
        ships = ("drone", "tow-tug", "tow-corvette", "halcyon")
        with tempfile.TemporaryDirectory() as folder:
            self.assertEqual([(1, [(ship, env) for ship in ships]) for env in ("ATMOSPHERE", "SPACE")],
                             record.missing(pathlib.Path(folder), ships, ("ATMOSPHERE", "SPACE"), (1,), 4))
        server = FakeServer([Ship()])
        with unittest.mock.patch.object(record.time, "sleep", server.sleep):
            for n in range(6):
                record.spawn(server, "endeavour", "SPACE", n, 900)
            with self.assertRaisesRegex(record.Failed, "the most this server holds"):
                record.spawn(server, "endeavour", "SPACE", 6, 900)

    def test_six_small_hulls_fly_on_one_server(self):
        record = load("ship-flight-baseline")
        ships = ("drone", "tow-tug", "tow-corvette", "fleet-corvette", "hangar-shuttle", "hangar-escape-pod")
        booted = []

        def boot(wanted, run, heap, log):
            booted.append((run, len(wanted), heap, log.name.split("pod-")[1]))
            log.write_text("\n".join(line for name, env in wanted for line in fly(Ship(name, env=env), run=run)))
            return []

        with tempfile.TemporaryDirectory() as folder, unittest.mock.patch.object(record, "boot", boot), \
                contextlib.redirect_stdout(io.StringIO()) as said, unittest.mock.patch.object(sys, "argv", [
                    "", "fly", "--ships", *ships, "--together", "6", "--boots", "1", "--heap", "4G", "--envs", "SPACE",
                    "--out", folder, "--logs", folder]):
            self.assertEqual(0, record.main())
            self.assertEqual(6, len(list(pathlib.Path(folder, "raw").iterdir())))
        self.assertEqual([(1, 6, "4G", "space-1.log")], booted)
        self.assertIn("6 flights left", said.getvalue())

    def test_the_kept_samples_do_not_overwrite_another_run(self):
        record = load("ship-flight-baseline")
        with tempfile.TemporaryDirectory() as folder:
            record.keep(pathlib.Path(folder), flight.read_log(fly(Ship())))
            with self.assertRaisesRegex(record.Failed, "already"):
                record.keep(pathlib.Path(folder), flight.read_log(fly(Ship())))


class TheReadmesTable(unittest.TestCase):
    def row(self, made, env):
        rows = load("ship-flight-baseline").table([made]).splitlines()
        cells = [[cell.strip() for cell in row.strip("|").split("|")] for row in rows if row.startswith("|")]
        return next(dict(zip(cells[0], row)) for row in cells[2:] if row[1] == env)

    def test_it_says_what_the_recording_says(self):
        row = self.row(recording(), "space")
        self.assertEqual(("endeavour", "2,516", "2,436"), (row["ship"], row["mass t"], row["blocks"]))
        self.assertEqual("2", row.get("flights"))
        self.assertEqual("4.00", row["forward m/s^2"])
        self.assertEqual("8.00 / 8.00", row["up / down m/s^2"])
        self.assertRegex(row["yaw deg/s (s to 90%)"], r"^14\.3 \(1\.\d\)$")
        self.assertRegex(row["All Stop"], r"^1[56]\.\d s, 2\d\d m$")

    def test_a_ship_that_does_not_stop_is_said_to_be_still_moving(self):
        self.assertRegex(self.row(recording(), "overworld")["All Stop"], r"^still \d+\.\d m/s after 20 s$")

    def test_a_hull_without_engines_and_one_nobody_could_count(self):
        row = self.row(recording(engines=0), "space")
        self.assertEqual("no engines", row["forward m/s^2"])
        level = recording()
        level["environments"]["space"]["measurements"]["keeps_level"]["values"] = [0, 0]
        self.assertEqual("endeavour (1)", self.row(level, "space")["ship"])
        row = self.row(recording(lift=0.0), "overworld")
        self.assertEqual("does not lift off", row["forward m/s^2"])
        row = self.row(recording(tumbles=("back",)), "space")
        self.assertEqual(("tumbles", "-"), (row["forward m/s^2"], row["Emergency Stop"]))
        self.assertRegex(row["port / starboard m/s^2"], r"^4\.0\d / 4\.0\d$")
        made = recording()
        made["environments"]["space"]["blocks_counted"] = False
        self.assertEqual("2,436 laid", self.row(made, "space")["blocks"])


class TheCommittedBaseline(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.record = load("ship-flight-baseline")
        cls.made = {path.stem: flight.load(path) for path in cls.record.OUT.glob("*.json")}

    def test_every_ship_is_recorded_in_both_dimensions_or_says_why_not(self):
        flown = {(ship, env) for ship, made in self.made.items() for env in made["environments"]}
        wanted = {(ship, env) for ship in self.record.SHIPS for env in flight.ENVIRONMENTS.values()}
        self.assertEqual(wanted - flown, set(self.record.GAPS))
        self.assertEqual(set(), flown - wanted)

    def test_every_number_follows_from_the_samples_kept_beside_it(self):
        again = {made["ship"]: made for made in self.record.recordings(self.record.OUT)}
        self.assertEqual(sorted(self.made), sorted(again))
        for ship, made in again.items():
            self.assertEqual(self.made[ship], json.loads(json.dumps(made)), ship)

    def test_the_readme_shows_these_recordings(self):
        readme = (self.record.OUT / "README.md").read_text(encoding="utf-8")
        for line in self.record.table(self.record.recordings(self.record.OUT)).splitlines():
            self.assertIn(line + "\n", readme)


class NumbersNearNothing(unittest.TestCase):
    def test_they_can_be_too_scattered_to_tell_as_well(self):
        # How fast she still was after a stop was never called too scattered, and a ship without brakes matched.
        base = fleet(recording())[0]
        self.assertEqual([], flight.too_scattered(base))
        measured = base["environments"]["space"]["measurements"]
        for name in "up.all_stop_speed_left", "forward.all_stop_aside":
            m = measured[name]
            measured[name] = flight._summary(name, m["values"], 40.0, m["fleet_freedom"])
        measured["hover.drift"]["tolerance"] = 0.5  # wide, but it would still tell a ship that does not hold still
        self.assertEqual([("space", "up.all_stop_speed_left"), ("space", "forward.all_stop_aside")],
                         flight.too_scattered(base))


class TheCompareCommand(unittest.TestCase):
    def run_it(self, *documents, arguments=(), code=MODULES):
        with tempfile.TemporaryDirectory() as folder:
            paths = []
            for n, document in enumerate(documents):
                path = pathlib.Path(folder) / f"{n}.json"
                path.write_text(document if isinstance(document, str) else json.dumps(document))
                paths.append(str(path))
            out = io.StringIO()
            with contextlib.redirect_stdout(out), contextlib.redirect_stderr(out), \
                    unittest.mock.patch.object(flight, "code_of", lambda root: code, create=True):
                try:
                    code = load("ship-flight-compare").main([*arguments, *paths])
                except SystemExit as bad:
                    code = bad.code
            return code, out.getvalue()

    def test_a_recording_of_other_code_than_this_checkouts_is_not_judged(self):
        # Checked: with last week's flights still in the folder `fly` had nothing to fly, and the code that was to be
        # tested matched without ever having been flown.
        base = fleet(recording())[0]
        code, said = self.run_it(base, base, code="e" * 40)
        self.assertEqual(2, code, said)
        self.assertRegex(said, f"(?m)^UNUSABLE endeavour was flown on code {MODULES[:12]}, and this checkout is"
                               f" {'e' * 12}")
        code, said = self.run_it(base, base, code="e" * 40, arguments=["--any-code"])
        self.assertEqual(0, code, said)
        self.assertRegex(said, r"(?m)^MATCH endeavour")
        code, said = self.run_it(dict(base, modules="f" * 40, commit="1" * 40), base)
        self.assertEqual(0, code, "the baseline is of older code, which is what it is for: " + said)
        self.assertRegex(said, f"(?m)^  flown on commit {COMMIT[:9]}, code {MODULES[:12]}; the baseline on commit"
                               f" {'1' * 9}, code {'f' * 12}$")

    def test_it_says_match_or_lists_what_differs(self):
        base = fleet(recording())[0]
        code, said = self.run_it(base, recording(accel=4.002))
        self.assertEqual(0, code, said)
        self.assertRegex(said, r"(?m)^MATCH endeavour")
        code, said = self.run_it(base, recording(accel=3.0))
        self.assertEqual(1, code)
        self.assertRegex(said, r"(?m)^DIFFERS endeavour")
        self.assertRegex(said, r"space +forward\.acceleration .*4\.0.*3\.0.* m/s\^2")
        self.assertNotIn("MATCH", said)

    def test_it_says_what_it_could_not_tell(self):
        made = recording()
        made["environments"]["space"]["measurements"]["up.speed"]["values"] = [2.0, 60.0]
        code, said = self.run_it(fleet(made)[0], recording())
        self.assertEqual(0, code, said)
        self.assertRegex(said, r"(?m)^MATCH endeavour: \d+ measurements, 1 too scattered to tell: space up\.speed$")

    def test_it_names_what_it_did_not_compare(self):
        code, said = self.run_it(fleet(swinging())[0], fleet(swinging(30, 30))[0])
        self.assertEqual(0, code, said)
        self.assertRegex(said, r"(?m)^MATCH endeavour: .*not compared: overworld roll_right, space roll_right$")

    def test_it_says_of_a_ship_flown_once_that_she_was(self):
        once = DerivingTolerances().pool(flown_once(), *fleet(recording()))
        without = copy.deepcopy(once)
        del without["environments"]["space"]["measurements"]["up.speed"]
        for other, verdict in ((once, "MATCH"), (without, "DIFFERS")):
            _, said = self.run_it(once, other)
            self.assertRegex(said, f"(?m)^{verdict} tempest: .*, and the baseline flew her once$")

    def test_a_ship_flown_once_is_judged_though_one_of_her_numbers_scatters_too_much(self):
        # Live: how hard the Endeavour II brakes on All Stop scatters by more than itself, the other 43 numbers do not.
        made = recording()
        made["environments"]["space"]["measurements"]["up.speed"]["values"] = [2.0, 60.0]
        once = DerivingTolerances().pool(flown_once(), *fleet(made))
        slow = DerivingTolerances().pool(flown_once(accel=3.0), *fleet(made))
        code, said = self.run_it(once, once)
        self.assertEqual(0, code, said)
        self.assertRegex(said, r"(?m)^MATCH tempest: \d+ measurements, 1 too scattered to tell: space up\.speed, and")
        code, said = self.run_it(once, slow)
        self.assertEqual(1, code, said)
        self.assertRegex(said, r"space +forward\.acceleration .*4\.0.*3\.0.* m/s\^2")

    def test_it_counts_only_what_it_compared_and_names_what_the_baseline_could_not_say(self):
        # Checked: `MATCH endeavour: 118 measurements` when 56 of them were not compared, and nothing of the ten numbers
        # of the Cosco's turns that her own two flights did not begin alike.
        base = fleet(swinging())[0]
        everything = sum(len(here["measurements"]) for here in base["environments"].values())
        left_out = sum(name.startswith("roll_right.") for here in base["environments"].values()
                       for name in here["measurements"])
        for other, compared in ((base, everything), (fleet(swinging(30, 30))[0], everything - left_out)):
            code, said = self.run_it(base, other)
            self.assertEqual(0, code, said)
            self.assertRegex(said, rf"(?m)^MATCH endeavour: {compared} measurements\b")
        code, said = self.run_it(fleet(swinging(0, 30))[0], base)
        self.assertEqual(0, code, said)
        self.assertRegex(said, r"(?m)^MATCH endeavour: .*the baseline's own flights do not agree on: .*space roll_ri")

    def test_only_the_ships_named_are_judged(self):
        # Checked: two ships flown on new code and compared with the whole folder gave 30 times UNUSABLE and exit 2.
        base = fleet(recording())[0]
        ships = [base, dict(base, ship="halcyon")]
        with tempfile.TemporaryDirectory() as folder:
            old, new = pathlib.Path(folder, "old"), pathlib.Path(folder, "new")
            for out, documents in (old, ships), (new, ships[:1]):
                out.mkdir()
                for each in documents:
                    (out / f"{each['ship']}.json").write_text(json.dumps(each))
            for arguments, wanted in (((), 2), (("--ships", ships[0]["ship"]), 0), (("--ships", "nobody"), 2)):
                out = io.StringIO()
                with contextlib.redirect_stdout(out), contextlib.redirect_stderr(out), \
                        unittest.mock.patch.object(flight, "code_of", lambda root: MODULES):
                    try:
                        code = load("ship-flight-compare").main([str(old), str(new), *arguments])
                    except SystemExit as bad:
                        code = bad.code
                self.assertEqual(wanted, code, out.getvalue())
                self.assertEqual("nobody" not in arguments, f"MATCH {ships[0]['ship']}" in out.getvalue())

    def test_a_ship_the_baseline_has_only_half_of_is_not_judged(self):
        base = fleet(recording())[0]
        half = copy.deepcopy(base)
        del half["environments"]["overworld"]
        for other in (base, half):
            code, said = self.run_it(half, other)
            self.assertEqual(2, code, said)
            self.assertRegex(said, r"(?m)^UNUSABLE endeavour was not recorded in overworld")

    def test_what_it_cannot_read_is_not_a_match(self):
        text = json.dumps(recording())
        code, said = self.run_it(text, text[:-200])
        self.assertEqual(2, code)
        self.assertNotIn("MATCH", said)


if __name__ == "__main__":
    unittest.main()
