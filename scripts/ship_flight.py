#!/usr/bin/env python3
"""How a ship flies, measured from a server's own `inspect flight` output, and whether two recordings agree.

`ship-flight-baseline.py` flies the programme below on a real server and keeps every sample; this module turns those
samples into numbers and refuses any it cannot trust. `ship-flight-compare.py` compares two recordings. Time is the
ship's own physics steps, not the clock on the wall, so a slow machine does not make a ship look slow.
"""
import collections
import csv
import dataclasses
import functools
import gzip
import hashlib
import io
import json
import math
import re
import statistics
import subprocess

FORMAT = "voidcraft.ship-flight/1"
ENVIRONMENTS = {"ATMOSPHERE": "overworld", "SPACE": "space"}

Leg = collections.namedtuple("Leg", "name maneuver seconds")

# What every ship is told to do, in order. `maneuver` is the word `/voidcraftdev helm <ship>` takes. She starts still.
# Turns come first: a ship still braking from a push turns with whatever engines the braking leaves. A leg of no
# seconds lasts until no ship on the server gains or loses speed any more, or PATIENCE, so that each push starts from a
# standstill: the Endeavour sheds 0.2 m/s a second in space. `forward_rest` goes on with All Stop in space, where that
# brakes her. In the air All Stop lets her coast for good, so there she is told Emergency Stop.
PROGRAMME = (
    Leg("hover", "stop", 6),
    Leg("yaw_left", "yawleft", 6), Leg("yaw_left_stop", "stop", 5),
    Leg("yaw_right", "yawright", 6), Leg("yaw_right_stop", "stop", 5),
    Leg("pitch_up", "pitchup", 5), Leg("pitch_up_stop", "stop", 5),
    Leg("pitch_down", "pitchdown", 5), Leg("pitch_down_stop", "stop", 5),
    Leg("roll_left", "rollleft", 5), Leg("roll_left_stop", "stop", 5),
    Leg("roll_right", "rollright", 5), Leg("roll_right_stop", "stop", 5), Leg("turns_rest", "estop", 0),
    Leg("port", "port", 4), Leg("port_rest", "estop", 0),
    Leg("starboard", "starboard", 4), Leg("starboard_rest", "estop", 0),
    Leg("reverse", "back", 4), Leg("reverse_rest", "estop", 0),
    Leg("up", "up", 3), Leg("up_all_stop", "stop", 16), Leg("up_rest", "estop", 0),
    Leg("down", "down", 3), Leg("down_all_stop", "stop", 10), Leg("down_rest", "estop", 0),
    Leg("forward", "forward", 8), Leg("forward_all_stop", "stop", 20), Leg("forward_rest", "rest", 0),
    Leg("forward_again", "forward", 4), Leg("forward_emergency_stop", "estop", 20),
)
# What is flown again as a whole when the server spoilt some of it: a push or turn with how she is stopped from it.
GROUPS = []
for _leg in PROGRAMME:
    if _leg.name.endswith(("_stop", "_rest")):
        GROUPS[-1].append(_leg)
    else:
        GROUPS.append([_leg])
REST = {"SPACE": "stop", "ATMOSPHERE": "estop"}
FIRST_ORDERS = "31191e8aa8423c69"  # `orders_digest` of the flights from before their samples said it
PATIENCE = 200.0     # seconds
STEADY = (2.0, 0.02)  # she has settled when her velocity changed by less than this many m/s over this many seconds
# She is level when she leans and turns by less than this. Every ship that holds her attitude begins a push within half
# a degree and 0.2 deg/s, and a turn within 11 degrees and 2.5 deg/s; one that tumbles is far beyond both.
LEVEL = (15.0, 3.0)   # degrees, degrees a second
# A turn told to her while she swings back from the one before is not the turn she makes from rest: the Endeavour rolls
# at 7 deg/s then, not 13. How far she has swung depends on what the recorder did for the other ships meanwhile.
ALIKE = (1.5, 2.0)    # degrees, degrees a second: two turns that begin closer than this began alike
NEARLY = (2.5, 2.0)   # the same for two pushes, which the Helm brings back on their way
ROCKS = (3.0, 1.0)    # degrees, degrees a second: more than this, and a ship once set level is set level for a push
MOST_APART = 2        # turns and pushes of one ship that may be left out for it
TUMBLED = 30.0        # seconds of turning faster than that, after which nobody waits for her to settle
CLEAR = 60.0          # metres every ship is lifted off her pad before she flies

# Speeds are measured along the way she was told to go: (axis, sign) on her bow, port and the world's up.
PUSHES = {"up": ("up", 1), "down": ("up", -1), "port": ("port", 1), "starboard": ("port", -1),
          "reverse": ("bow", -1), "forward": ("bow", 1)}
# Where she is stopped from each: after All Stop, or after Emergency Stop where All Stop would let her coast.
STOPS = {"up.all_stop": "up", "down.all_stop": "down", "forward.all_stop": "forward",
         "forward.emergency_stop": "forward"}
# Turns are right handed about her own axes: +X is port, so pitching the bow up is a negative turn about it.
TURNS = {"yaw_left": (1, 1), "yaw_right": (1, -1), "pitch_up": (0, -1), "pitch_down": (0, 1),
         "roll_left": (2, -1), "roll_right": (2, 1)}
ORDERS = (*TURNS, *PUSHES, "forward_again")

KEPT = 0.8           # of the engines she holds still with; turning, a shuttle uses 16 of her 18
ONSET = 0.5          # seconds of a push left out of its fit: the order reaching the engines
FIT = 2.5            # seconds of a push that are fitted, before air has much to say about it
STEEP = 1.5          # seconds of a push over which she gains the most: what her engines give at their best
BITES = 0.25         # seconds' worth of that which she has gained when the push is said to have begun to act
WEAK = 0.05          # m/s^2, below which a push has no beginning to be found
SLOW = 5.0           # m/s: a push that gains less is taken to have gained this, when its course is worked out
SETTLED = 1.0        # seconds at the end of a turn that count as the rate or the angle she held
HELD = 3.0           # seconds at the end of the hover that say how she holds: she may begin it climbing from her pad
STOPPED = 0.5        # m/s, below which she counts as stopped: the Endeavour's brakes leave her creeping at 0.3 in space
LONGEST_GAP = 0.5    # seconds without a sample that a leg may hold
PACED = 2.0          # seconds, below which a leg is too short to tell how fast the server ticked
TICKS_A_SECOND = (18.0, 22.0)  # the Helm decides once a server tick, so a slow server is a different pilot

STEP = 1.0 / 60.0
MATTERS = 0.02       # of a value: the owner's default is that a smaller difference in how a ship flies does not matter
# Each kind of number: its unit; what a sample cannot show, from the digits `inspect flight` prints and one physics step
# of time; and the least amount that matters where 2 % of the value is less, or None where every bit of it does.
KINDS = {
    "acceleration": ("m/s^2", 0.001, 0.02), "last acceleration": ("m/s^2", 0.001, 0.2),
    "speed": ("m/s", 0.001, 0.2), "creep": ("m/s", 0.001, 0.02), "drag": ("1/km", 0.001, 0.05),
    "time": ("s", STEP, 0.1), "delay": ("s", 0.002, 0.05), "mean delay": ("s", 0.002, 0.02),
    "distance": ("m", 0.02, 1.0), "strayed": ("m", 0.02, 2.0), "drift": ("m", 0.02, 0.1),
    "rate": ("deg/s", math.degrees(1e-4), 0.2), "swing": ("deg/s", math.degrees(1e-4), 0.75),
    "angle": ("deg", 0.01, 0.5), "lean": ("deg", 0.01, 1.0), "course": ("deg", 0.01, 2.0),
    "mass": ("kg", 1.0, None), "blocks": ("blocks", 0.0, None), "engines": ("engines", 0.0, None),
    "answer": ("1 yes, 0 no", 0.0, None),
}
MEASURES = collections.OrderedDict(mass="mass", blocks="blocks", answers_helm="answer", lifts_off="answer",
                                   keeps_level="answer", engines="engines")
for _push in PUSHES:
    MEASURES[_push + ".acceleration"] = "acceleration"
    MEASURES[_push + ".speed"] = "speed"
    MEASURES[_push + ".delay"] = "delay"
    MEASURES[_push + ".aside"] = "course"
    MEASURES[_push + ".rise"] = "course"
MEASURES["helm.delay"] = "mean delay"
MEASURES["forward.acceleration_at_end"] = "last acceleration"
for _stop in STOPS:
    MEASURES[_stop + "_deceleration"] = "acceleration"
    MEASURES[_stop + "_time"] = "time"
    MEASURES[_stop + "_distance"] = "distance"
    MEASURES[_stop + "_speed_left"] = "speed"
MEASURES["forward.all_stop_drag"] = "drag"
for _stop in ("forward.all_stop", "forward.emergency_stop"):
    MEASURES[_stop + "_climb"] = "strayed"
    MEASURES[_stop + "_aside"] = "strayed"
MEASURES["hover.drift"] = "drift"
MEASURES["hover.speed"] = "creep"
MEASURES["hover.lean"] = "angle"
MEASURES["hover.turning"] = "rate"
for _turn in TURNS:
    MEASURES[_turn + ".rate"] = "rate"
    MEASURES[_turn + ".time_to_rate"] = "time"
    if _turn.startswith("yaw"):
        MEASURES[_turn + ".moved"] = "strayed"
    else:
        MEASURES[_turn + ".held_angle"] = "angle"
    MEASURES[_turn + ".all_stop_lean"] = "lean"
    MEASURES[_turn + ".all_stop_rate"] = "swing"
# Near nothing by design, so their scatter is an amount and not a share of the value.
ABSOLUTE = ({"hover.lean", "hover.turning"} | {_stop + "_speed_left" for _stop in STOPS} | {
    name for name, kind in MEASURES.items()
    if kind in ("creep", "drag", "delay", "mean delay", "strayed", "drift", "swing", "lean", "course")})

# How often one number of a ship that did not change may be called different, if servers were all there is to her
# scatter. Flights of another evening differ more; how often it happens is measured in the README beside the recordings.
CHANCE = 3e-5


# What decides how a ship flies: the mod, and which Valkyrien Skies it is built against.
FLOWN = ("modules", "gradle.lockfile", "gradle.properties")
# Code between which nothing changed that a ship flies by, so flights on any of it are repeats of each other: today's
# engine as this baseline was first flown (as a bare tree of modules/), after the merge of 26 December, and as the later
# flights were flown. The first three are trees of modules/, from before the other files counted. Read `git diff` before
# adding to it; a new engine never belongs here.
SAME_CODE = frozenset((
    "74a55050709068a0b6f704e2886d8df1c062e14d", "7bef9214830e52934f4abd252d8bce85fa858b82",
    "b6538647a1fa445a53b539084185ba3a333c32f9", "099331c4dfc4c1e9c121952250cc1769ff975b65"))


def same_code(one, other):
    return one == other or {one, other} <= SAME_CODE


def code_of(root):
    """A name for the code a checkout's commit builds, whatever else the commit changes."""
    listed = subprocess.run(["git", "ls-tree", "HEAD", "--", *FLOWN], cwd=root, check=True, capture_output=True).stdout
    return hashlib.sha1(listed).hexdigest()


UNSTEADY = 3.0       # times the scatter of all the others that one ship's must be to be her own doing
STEADY_SHIPS = 5     # that are left at least to say what is usual


class BadRecording(Exception):
    """The evidence cannot be used, and why."""


def unit_of(name):
    return KINDS[MEASURES[name]][0]


def told(leg, env):
    """The Helm's word for a leg in one environment."""
    return REST[env] if leg.maneuver == "rest" else leg.maneuver


def orders_digest():
    """A name for what a ship is told and when, which her samples keep."""
    text = ";".join(f"{leg.name},{told(leg, 'SPACE')},{told(leg, 'ATMOSPHERE')},{leg.seconds}" for leg in PROGRAMME)
    text += f"|{PATIENCE},{STEADY},{LEVEL},{TUMBLED},{CLEAR}"
    return hashlib.sha256(text.encode()).hexdigest()[:16]


def programme_digest():
    """A name for what she is told and for what is made of her samples, which her recording keeps."""
    text = f"{orders_digest()}|{ONSET},{FIT},{STEEP},{BITES},{WEAK},{SLOW},{SETTLED},{HELD},{STOPPED}"
    return hashlib.sha256(text.encode()).hexdigest()[:16]


Sample = collections.namedtuple("Sample", "step tick x y z heading pitch roll vx vy vz wx wy wz mass engines")


@dataclasses.dataclass
class Flight:
    """One ship flying the programme once: its samples, leg by leg."""

    ship: str
    env: str
    run: int
    blocks: int
    commit: str
    modules: str
    legs: dict
    helm: dict = None
    counted: bool = True  # her blocks were counted on the server, and are not only what her builder says it laid
    boot: str = ""  # the server she was flown on; whatever its timing did, it did to every ship there
    levelled: tuple = ()  # the pushes and turns she was set upright and still for, because she no longer was
    lifted: bool = True  # the Helm's Up took her clear of her pad before the programme began
    again: tuple = ()  # the groups flown again, by their first leg, because the server fell behind; the last one counts
    hit: str = ""  # what the log says she ran into, or lost blocks to before she was flown
    programme: str = ""  # `orders_digest` when she was flown

    def __post_init__(self):
        self.boot = self.boot or f"{self.commit[:8]}-{self.run}"  # flights from before it was written down
        self.programme = self.programme or FIRST_ORDERS

    @property
    def what(self):
        return f"{self.ship} in {ENVIRONMENTS.get(self.env, self.env)}, run {self.run}"

    def header(self):
        return (f"ship={self.ship} env={self.env} run={self.run} blocks={self.blocks} commit={self.commit}"
                f" modules={self.modules} boot={self.boot} programme={self.programme}"
                f"{'' if self.counted else ' counted=no'}{'' if self.lifted else ' lifted=no'}"
                f"{' levelled=' + ','.join(self.levelled) if self.levelled else ''}"
                f"{' again=' + ','.join(self.again) if self.again else ''}" + "".join(
                    f" helm.{name}={value.replace(' ', '_')}" for name, value in (self.helm or {}).items()))


def _from_header(text):
    said = dict(pair.split("=", 1) for pair in text.split())
    try:
        helm = {name[5:]: value.replace("_", " ") for name, value in said.items() if name.startswith("helm.")}
        return Flight(said["ship"], said["env"], int(said["run"]), int(said["blocks"]), said["commit"],
                      said["modules"], {}, helm or None, said.get("counted") != "no",
                      said.get("boot", ""), tuple(filter(None, said.get("levelled", "").split(","))),
                      said.get("lifted") != "no", tuple(filter(None, said.get("again", "").split(","))),
                      programme=said.get("programme", ""))
    except (KeyError, ValueError) as bad:
        raise BadRecording(f"not a flight's header, {bad}: {text}") from bad


# ---------------------------------------------------------------------------------------------- reading a server log

# What of the Helm decides how the same key flies her, as line 1a says it.
HELM = ("lever", "power", "vertical", "climbLimit")

NUMBER = r"([+-]?\d+(?:\.\d+)?)"
PREFIX = re.compile(r"^\[[^\]]*\] \[[^\]]*\]:? (?:\([^)]*\) )?(.*)$")
MARK = re.compile(r"FLIGHTBASE (SHIP|LEVELLED|CAUGHT|LEG|END) (\S+)(.*)$")
POSE = re.compile(
    r"^9 pose: at \(" + ", ".join([NUMBER] * 3) + r"\) heading " + NUMBER + " pitch " + NUMBER + " roll " + NUMBER
    + r" deg \(up\.y " + NUMBER + r"\) \| v \(" + ", ".join([NUMBER] * 3) + r"\) m/s \| omega ship \(pitch "
    + NUMBER + ", yaw " + NUMBER + ", roll " + NUMBER + r"\) rad/s \| mass " + NUMBER + r" kg$")
IMPACT = re.compile(r"^impact ship#(\d+) (.*) episode=.* cells=(\d+) ")
ENGINE = re.compile(r"^6 physics consumed: engineShip=(\d+) .*physTick=(\d+) delta=([\d.]+)s$")


def _sample(step, tick, pose, engines):
    values = [float(group) for group in pose.groups()]
    del values[6]  # up.y says nothing pitch and roll do not
    return Sample(step, tick, *values, engines)


def pose_of(line):
    """The pose a log line states, as a sample of no particular step, or None."""
    prefixed = "9 pose: " in line and PREFIX.match(line)
    pose = prefixed and POSE.match(prefixed.group(1))
    return _sample(None, None, pose, None) if pose else None


def read_log(lines, whole=True):
    """Every flight in a server log, in the order the ships were named. Of a leg flown again only the last try is kept.

    :param whole: whether each flight must have reached its end
    :raises BadRecording: when a flight is cut short, or a line does not say what this module was written to read
    """
    flights, by_engine, ended, order = {}, {}, set(), []
    by_number, broken = {}, {}  # by the server's number, which a hit is told by: the flights, and hulls no longer whole
    leg, flying, block = None, (), {}  # `flying`: the engine numbers of the ships the leg is for
    for line in lines:
        prefixed = PREFIX.match(line.rstrip("\n"))
        if not prefixed:
            continue
        text = prefixed.group(1)
        mark = "FLIGHTBASE" in text and MARK.search(text)
        if mark:
            kind, name, rest = mark.groups()
            if kind == "SHIP":
                engine, rest = rest.strip().split(" ", 1)
                flown = _from_header(f"ship={name} {rest}")
                key = (name, flown.env, flown.run)
                if key in flights:
                    raise BadRecording(f"{name} was flown twice under one name: {rest}")
                if flown.env not in ENVIRONMENTS:
                    raise BadRecording(f"{name}: no such env as {flown.env}")
                flights[key] = by_engine[int(engine.removeprefix("engine="))] = flown
                number = re.search(r"number=(\d+)", rest)
                if number:
                    by_number[int(number.group(1))] = flown
                    flown.hit = broken.get(int(number.group(1)), "")
                order.append(key)
                leg = None
            elif kind in ("LEVELLED", "CAUGHT"):  # being set still is no part of the leg before it
                engine, push = rest.split()
                engine = int(engine.removeprefix("engine="))
                if kind == "LEVELLED":
                    leg = None
                flying = [other for other in flying if other != engine]
                flown = by_engine[engine]
                if push not in flown.levelled:
                    flown.levelled += (push,)
            elif kind == "LEG":
                leg = name
                named = rest.strip().removeprefix("engines=")
                flying = [int(engine) for engine in named.split(",")] if named else list(by_engine)
                for engine in flying:
                    flown = by_engine[engine]
                    if (flown.ship, flown.env, flown.run) not in ended:
                        if leg in flown.legs and any(leg == group[0].name for group in GROUPS):
                            flown.again += (leg,)
                        flown.legs[leg] = []
            else:
                ended.update(key for key in order if key[0] == name)
            continue
        impact = text.startswith("impact ") and IMPACT.match(text)
        if impact:
            number, what, cells = int(impact.group(1)), impact.group(2), int(impact.group(3))
            flown = by_number.get(number)
            if not flown and cells:
                broken.setdefault(number, f"before she was flown: {what}, {cells} blocks lost")
            elif flown and (flown.ship, flown.env, flown.run) not in ended and (flown.lifted or flown.env == "SPACE"):
                flown.hit = flown.hit or f"during {list(flown.legs)[-1] if flown.legs else 'the start'}: {what}"
        elif text.startswith("1 helm: "):
            block = {}
        elif text.startswith("1a nav: "):
            env = re.search(r" env=(\w+)", text)
            block["env"] = env and env.group(1)
            block["helm"] = {name: said.group(1) for name, said in
                             ((name, re.search(f" {name}=([^=]*)(?: \\w+=|$)", text)) for name in HELM) if said}
        elif text.startswith("2 demand: "):
            tick = re.search(r"\(tick (\d+)\)$", text)
            block["tick"] = tick and int(tick.group(1))
        elif text.startswith("3 allocation: "):
            engines = re.search(r" feasible=(\d+) excluded=(\d+)", text)
            if engines:  # less than none when she has engines and can use none of them
                block["engines"] = int(engines.group(1)) or -int(engines.group(2))
        elif text.startswith("2-5 propulsion: no solve"):
            block["tick"] = block["engines"] = 0  # no engine for a solve to name a tick
        elif text.startswith("6 physics consumed: "):
            engine = ENGINE.match(text)
            if not engine:
                raise BadRecording(f"unreadable physics line: {text}")
            block["engine"], block["step"] = int(engine.group(1)), int(engine.group(2))
            if abs(float(engine.group(3)) - STEP) > 1e-5:
                raise BadRecording(f"a physics step of {engine.group(3)} s, not 1/60 s: {text}")
        elif text.startswith("7 body: "):
            block["static"] = "static=true" in text
        elif text.startswith("9 pose: "):
            pose = POSE.match(text)
            if not pose:
                raise BadRecording(f"unreadable pose, or not in m, m/s, rad/s and kg: {text}")
            flight = by_engine.get(block.get("engine"))
            if flight and leg and block["engine"] in flying and leg in flight.legs and "tick" in block:
                if block.get("env") != flight.env:
                    raise BadRecording(f"{flight.what}: she is in env={block.get('env')} during {leg}")
                if block.get("static"):
                    raise BadRecording(f"{flight.what}: the engine holds her static during {leg}")
                if flight.helm is None:
                    flight.helm = block["helm"]
                flight.legs[leg].append(_sample(block["step"], block["tick"], pose, block["engines"]))
            block = {}
    for key in order:
        if whole and key not in ended:
            last = list(flights[key].legs)[-1:] or ["nothing"]
            raise BadRecording(f"{flights[key].what}: the log is cut short, it ends after {last[0]}")
    return [flights[key] for key in order]


# ------------------------------------------------------------------------------------------------- measuring a flight

def answers(flight):
    """Whether she has an engine the Helm can use, at any time in the flight.

    :raises BadRecording: when she has engines and none of them ever worked, which says nothing of how she flies
    """
    engines = [sample.engines for samples in flight.legs.values() for sample in samples]
    if engines and max(engines) <= 0 and min(engines) < 0:
        raise BadRecording(f"{flight.what}: {-min(engines)} engines and never power for one")
    return any(engine > 0 for engine in engines)


def _pace(timed):
    """Server ticks for each second of the ship's physics; nothing for a leg too short to tell."""
    covered = timed[-1][0]
    return (timed[-1][1].tick - timed[0][1].tick) / covered if covered >= PACED else None


def _group(flight, group):
    """The legs of one group as (seconds since the order, sample), with the next leg's first sample closing each.

    :raises BadRecording: when the samples have a hole, or the server did not keep up
    """
    timed = {}
    for leg, after in zip(group, group[1:] + [None]):
        samples = flight.legs.get(leg.name, [])
        if leg.seconds:  # what comes later was flown between two groups, to get her ready for the next
            samples = [sample for sample in samples if (sample.step - samples[0].step) * STEP <= leg.seconds]
        samples = samples + (flight.legs.get(after.name, [])[:1] if after else [])
        if len(samples) < 2:
            raise BadRecording(f"{flight.what}: no sample for {leg.name}")
        kept = [samples[0]]
        for sample in samples[1:]:
            if sample.step < kept[-1].step or sample.tick < kept[-1].tick:
                raise BadRecording(f"{flight.what}: time runs backwards during {leg.name}")
            if sample.step > kept[-1].step:
                kept.append(sample)
        timed[leg.name] = [((sample.step - kept[0].step) * STEP, sample) for sample in kept]
        gap = max((b[0] - a[0] for a, b in zip(timed[leg.name], timed[leg.name][1:])), default=0.0)
        if gap > LONGEST_GAP:
            raise BadRecording(f"{flight.what}: {leg.name} has no sample for {gap:.2f} s")
        covered = timed[leg.name][-1][0]
        if covered < leg.seconds - LONGEST_GAP:
            raise BadRecording(f"{flight.what}: {leg.name} has no sample for its last {leg.seconds - covered:.2f} s")
        pace = _pace(timed[leg.name])
        if answers(flight) and pace is not None and not TICKS_A_SECOND[0] <= pace <= TICKS_A_SECOND[1]:
            raise BadRecording(f"{flight.what}: {pace:.1f} server ticks a second during {leg.name}, not 20")
    return timed


def spoilt(flight, group):
    """What the server spoilt of a group just flown, or None. It never looks at how the ship flew."""
    try:
        _group(flight, group)
    except BadRecording as bad:
        return str(bad)
    return None


def _legs(flight):
    missing = [leg.name for leg in PROGRAMME if leg.name not in flight.legs]
    if missing:
        raise BadRecording(f"{flight.what}: never flown: {', '.join(missing)}")
    whole = {}
    for group in GROUPS:
        whole.update(_group(flight, group))
    return whole


def _way(axis, heading):
    turned = math.radians(heading)
    return {"bow": (-math.sin(turned), 0.0, math.cos(turned)), "port": (math.cos(turned), 0.0, math.sin(turned)),
            "up": (0.0, 1.0, 0.0)}[axis]


def _along(axis, sign, heading):
    """How much of a sample's velocity points the way she was pushed."""
    x, y, z = _way(axis, heading)
    return lambda sample: sign * (sample.vx * x + sample.vy * y + sample.vz * z)


def _place(timed, when):
    return [_at([(t, getattr(sample, axis)) for t, sample in timed], when) for axis in "xyz"]


def density(y):
    """The overworld's air at a height against that at sea level, as Valkyrien Skies 2.4.11 works it out.

    It takes 2,000 m for the 71 km of the standard atmosphere, so half the air is gone 170 m above the sea.
    """
    height = max(0.0, y - 62.0) * 71_000.0 / (2_000.0 - 62.0)
    if height < 11_000.0:
        return (1 - 0.0065 * height / 288.15) ** (10 * 0.0289644 / (8.314 * 0.0065) - 1)
    return 0.36391 / 1.225 * math.exp(-10 * 0.0289644 * (height - 11_000.0) / (8.314 * 216.65))


def _drag(timed, seconds):
    """What the air takes from a ship that coasts, for each metre at sea level.

    It takes the square of her speed, so one over her speed grows evenly with the air she has flown through.
    """
    points, flown = [], 0.0
    for (t0, a), (t1, b) in zip(timed, timed[1:]):
        flown += (density(a.y) + density(b.y)) / 2 * (t1 - t0)
        speed = math.hypot(b.vx, b.vy, b.vz)
        if ONSET <= t1 <= seconds and speed > 1.0:
            points.append((flown, 1 / speed))
    return _slope(points) if len(points) > 2 else 0.0


def _at_sea_level(timed, along, drag, begun=None):
    """Her speed along the way she was told to go, had the same engines pushed her through the air at sea level.

    :param begun: the speed she would have had as it began, when that is not the one she had
    """
    speeds = [(timed[0][0], along(timed[0][1]) if begun is None else begun)]
    for (t0, a), (t1, b) in zip(timed, timed[1:]):
        here, there = along(a), along(b)
        pushed = there - here + drag * (t1 - t0) * sum(density(s.y) * along(s) * abs(along(s)) for s in (a, b)) / 2
        was = speeds[-1][1]
        now = was + there - here
        for _ in range(3):
            now = was + pushed - drag * (t1 - t0) * (was * abs(was) + now * abs(now)) / 2
        speeds.append((t1, now))
    return speeds


def _off_course(timed, seconds, axis, gained):
    """How many degrees off the way she was told to go a push threw her: across it level, and up from it.

    A push up or down has no up of its own, so there it is to port and ahead; to port and starboard it is ahead and up.
    """
    heading = timed[0][1].heading
    for what, other in ("aside", "bow" if axis == "port" else "port"), ("rise", "bow" if axis == "up" else "up"):
        speeds = [(t, _along(other, 1, heading)(sample)) for t, sample in timed]
        yield what, math.degrees(math.atan2(_at(speeds, seconds) - speeds[0][1], max(SLOW, abs(gained))))


def _slope(points):
    if len(points) < 3:
        raise BadRecording("too few samples to fit a line to")
    return statistics.linear_regression([t for t, _ in points], [v for _, v in points]).slope


def _steepest(points, seconds):
    """The most she gains a second over any STEEP seconds of a push."""
    ends = [(t, _at(points, t)) for t in (n * 0.05 for n in range(round(seconds / 0.05) + 1))]
    count = round(STEEP / 0.05) + 1
    return max((_slope(ends[n:n + count]) for n in range(len(ends) - count + 1)), key=abs)


def _delay(points, strength):
    """Seconds from the order until a push acts: when she has gained BITES seconds' worth of it, less those.

    That is a line through hundreds of steps, so it tells a hundredth of a second, which no single sample does.
    """
    if abs(strength) < WEAK:
        return None
    way = math.copysign(1.0, strength)
    when = _first([(t, way * (v - points[0][1])) for t, v in points], lambda gained: gained - BITES * abs(strength))
    return None if when is None else when - BITES


def _at(points, when):
    """The value at a time, on the straight line between the samples either side of it."""
    for (t0, v0), (t1, v1) in zip(points, points[1:]):
        if t0 <= when <= t1:
            return v0 + (v1 - v0) * (when - t0) / (t1 - t0)
    return points[-1][1] if when > points[-1][0] else points[0][1]


def _first(points, reached):
    """When `reached` first becomes zero or more, between samples."""
    for (t0, v0), (t1, v1) in zip(points, points[1:]):
        if reached(v0) >= 0:
            return t0
        if reached(v1) >= 0:
            return t0 + (t1 - t0) * -reached(v0) / (reached(v1) - reached(v0))
    return None


def _stop(timed, seconds, speeds, along):
    """How she sheds the speed a push gave her. A ship that never stops while watched has no time and no distance.

    :param seconds: when the speed she still has is read
    :param speeds: along the way she was pushed, at sea level where that differs from what `along` says of a sample
    """
    found = {"deceleration": -_slope([(t, v) for t, v in speeds if ONSET <= t <= ONSET + FIT]),
             "speed_left": abs(_at(speeds, seconds))}
    when = _first(speeds, lambda speed: STOPPED - abs(speed))
    if when is not None:
        further = sum((b[0] - a[0]) * (a[1] - along(one) + b[1] - along(two)) / 2 for a, b, (_, one), (_, two)
                      in zip(speeds, speeds[1:], timed, timed[1:]) if b[0] <= when)
        found["time"], found["distance"] = when, math.dist(timed[0][1][2:5], _place(timed, when)) + further
    return found


def turning(sample):
    """Degrees a second, about whatever axis."""
    return math.degrees(math.hypot(sample.wx, sample.wy, sample.wz))


def is_level(sample, slack=1.0, limits=LEVEL):
    """Whether she is upright enough and turns slowly enough to begin a push or a turn."""
    return max(abs(sample.pitch), abs(sample.roll)) < slack * limits[0] and turning(sample) < slack * limits[1]


def measure(flight):
    """What one flight shows, as {name: {"value": number, "unit": text}}. What she did not do is left out.

    :raises BadRecording: when the samples cannot carry the measurement
    """
    if flight.programme != orders_digest():
        raise BadRecording(f"{flight.what}: she flew another programme, {flight.programme}, and not {orders_digest()}")
    if flight.hit:
        raise BadRecording(f"{flight.what}: hit something {flight.hit}")
    if flight.env == "ATMOSPHERE" and flight.lifted:  # the server does not report every touch of the ground
        for leg, samples in flight.legs.items():
            fallen = flight.legs["hover"][0].y - min((sample.y for sample in samples), default=math.inf)
            if fallen > CLEAR:
                raise BadRecording(f"{flight.what}: in {leg} she was {fallen:.0f} m lower than she began, on the ground"
                                   " or nearly")
    legs, seconds = _legs(flight), {leg.name: leg.seconds for leg in PROGRAMME}
    found = {"mass": legs["hover"][-1][1].mass, "blocks": flight.blocks, "answers_helm": int(answers(flight))}
    if found["answers_helm"]:
        found["lifts_off"] = int(flight.lifted)
        if flight.lifted or flight.env == "SPACE":  # on the ground, scraping along it would be measured
            found.update(_flying(flight, legs, seconds))
    return {name: {"value": found[name], "unit": unit_of(name)} for name in MEASURES if name in found}


def _fewest_engines(flight):
    """The least number of engines the Helm could use at any time, which every flight of a ship has shared so far.

    :raises BadRecording: when she lost some that she had while she held still
    """
    fewest = {leg: min(sample.engines for sample in samples) for leg, samples in flight.legs.items() if samples}
    worst = min(fewest, key=fewest.get)
    if fewest[worst] < KEPT * fewest["hover"]:
        raise BadRecording(f"{flight.what}: {max(0, fewest[worst]):.0f} of the {fewest['hover']:.0f} engines she held"
                           f" still with were left to her during {worst}")
    return int(fewest[worst])


def _flying(flight, legs, seconds):
    """What a ship that is off the ground does, but for the pushes and turns she was not level for."""
    first = {leg.name: legs[leg.name][0][1] for leg in PROGRAMME}
    for before, turn in zip(TURNS, list(TURNS)[1:]):
        if turn not in flight.levelled:  # another ship may have been looked after since, and a swing is not a tumble
            first[turn] = legs[before + "_stop"][-1][1]
    # The recorder looked at her a moment before the order, so a ship it left alone can be a little past the limit.
    level = {leg: is_level(sample, slack=4 / 3) for leg, sample in first.items()}
    found = {"keeps_level": int(not flight.levelled
                                and all(level[name] for name in ("hover", *TURNS, *PUSHES, "forward_again")))}
    drag = 0.0
    if flight.env == "ATMOSPHERE" and level["forward"]:
        drag = _drag(legs["forward_all_stop"], seconds["forward_all_stop"])
        found["forward.all_stop_drag"] = 1000 * drag

    def speeds_of(leg, axis, sign, begun=None):
        """Only her bow's drag is known, so only what she does ahead and astern is given for the air at sea level."""
        along = _along(axis, sign, legs[leg][0][1].heading)
        if axis == "bow" and drag:
            return _at_sea_level(legs[leg], along, drag, begun)
        return [(t, along(sample)) for t, sample in legs[leg]]

    delays = []
    for name, (axis, sign) in {**PUSHES, "forward_again": PUSHES["forward"]}.items():
        if not level[name]:
            continue
        speeds = speeds_of(name, axis, sign)
        strongest = _steepest(speeds, seconds[name])
        delay = _delay(speeds, strongest)
        if delay is not None:
            delays.append(delay)
        if name == "forward_again":
            continue
        if delay is not None:
            found[name + ".delay"] = delay
        # Up and Down reach the speed they are held to before the 3 s are over.
        found[name + ".acceleration"] = strongest if axis == "up" else _slope(
            [(t, v) for t, v in speeds if ONSET <= t <= ONSET + FIT])
        found[name + ".speed"] = _at(speeds, seconds[name])
        for what, degrees in _off_course(legs[name], seconds[name], axis, found[name + ".speed"] - speeds[0][1]):
            found[f"{name}.{what}"] = degrees
        if name == "forward":
            found[name + ".acceleration_at_end"] = _slope([(t, v) for t, v in speeds if t >= seconds[name] - 1.5])
    if len(delays) == len(PUSHES) + 1:
        found["helm.delay"] = statistics.fmean(delays)
    for name, push in STOPS.items():
        leg = name.replace(".", "_")
        pushed = "forward_again" if name == "forward.emergency_stop" else push
        if not level[pushed]:
            continue
        timed, begun = legs[leg], speeds_of(pushed, *PUSHES[push])
        speeds = speeds_of(leg, *PUSHES[push], _at(begun, seconds[pushed]))
        if push == "forward":
            (x, y, z), port = _place(timed, seconds[leg]), _way("port", timed[0][1].heading)
            found[name + "_climb"] = y - timed[0][1].y
            found[name + "_aside"] = (x - timed[0][1].x) * port[0] + (z - timed[0][1].z) * port[2]
        if name == "forward.all_stop" and flight.env == "SPACE":
            after = timed[-1][0]
            timed = timed + [(after + t, sample) for t, sample in legs["forward_rest"][1:]]
            speeds = speeds + [(after + t, speed) for t, speed in speeds_of("forward_rest", *PUSHES[push])[1:]]
        for what, value in _stop(timed, seconds[leg], speeds, _along(*PUSHES[push], timed[0][1].heading)).items():
            found[f"{name}_{what}"] = value
        if name == "forward.emergency_stop":  # she is held still by then, whatever the air is like
            found[name + "_speed_left"] = abs(_at([(t, _along("bow", 1, timed[0][1].heading)(s)) for t, s in timed],
                                                  seconds[leg]))
    hover = legs["hover"]
    end = hover[-1][1]
    found["engines"] = _fewest_engines(flight)
    found["hover.drift"] = math.dist(_place(hover, hover[-1][0] - HELD), end[2:5])
    found["hover.speed"] = math.hypot(end.vx, end.vy, end.vz)
    found["hover.lean"] = max(abs(end.pitch), abs(end.roll))
    found["hover.turning"] = turning(end)
    for name, (axis, sign) in TURNS.items():
        if not level[name]:
            continue
        rates = [(t, math.degrees(sign * (s.wx, s.wy, s.wz)[axis])) for t, s in legs[name]]
        settled = [(t, s) for t, s in legs[name] if t >= seconds[name] - SETTLED]
        if name.startswith("yaw"):  # and how far that took her from where her speed at the start would have
            start = legs[name][0][1]
            coasting = [getattr(start, x) + getattr(start, "v" + x) * seconds[name] for x in "xyz"]
            found[name + ".moved"] = math.dist(_place(legs[name], seconds[name]), coasting)
            rate = statistics.fmean(v for t, v in rates if t >= seconds[name] - SETTLED)
        else:
            rate = max(v for _, v in rates)
            angle = statistics.fmean(s.pitch if axis == 0 else s.roll for _, s in settled)
            found[name + ".held_angle"] = angle * (-sign if axis == 0 else sign)
        found[name + ".rate"] = rate
        if rate > math.degrees(0.001):
            found[name + ".time_to_rate"] = _first(rates, lambda v: v - 0.9 * rate)
        stopped = legs[name + "_stop"][-1][1]
        found[name + ".all_stop_lean"] = max(abs(stopped.pitch), abs(stopped.roll))
        found[name + ".all_stop_rate"] = turning(stopped)
    return found


# --------------------------------------------------------------------------------------------- keeping the raw samples

def write_raw(path, flight):
    """Every sample as compressed CSV; the same flight always gives the same bytes."""
    text = io.StringIO()
    text.write(f"# {FORMAT} {flight.header()}\n")
    rows = csv.writer(text, lineterminator="\n")
    rows.writerow(("leg",) + Sample._fields)
    for leg, samples in flight.legs.items():
        rows.writerows((leg,) + sample for sample in samples)
    text.write("# end\n")
    with open(path, "wb") as out, gzip.GzipFile("", "wb", fileobj=out, mtime=0) as packed:
        packed.write(text.getvalue().encode())


def read_raw(path):
    """
    :raises BadRecording: when the file is cut short or is not one of these
    """
    try:
        with gzip.open(path, "rt", encoding="utf-8", newline="") as packed:
            lines = packed.read().splitlines()
    except (OSError, EOFError, UnicodeDecodeError) as bad:
        raise BadRecording(f"{path} cannot be read whole: {bad}") from bad
    if not lines or not lines[0].startswith(f"# {FORMAT} ") or lines[-1] != "# end":
        raise BadRecording(f"{path} is not a whole {FORMAT} file")
    flight = _from_header(lines[0].removeprefix(f"# {FORMAT} "))
    for row in csv.reader(lines[2:-1]):
        flight.legs.setdefault(row[0], []).append(Sample(int(row[1]), int(row[2]), *map(float, row[3:])))
    return flight


# ------------------------------------------------------------------------------------ recordings and comparing them

def _scatter(name, values):
    """The standard deviation of repeats: a share of the mean for most, an amount for what should be nothing.

    One value alone shows none, and the fleet's stands in for it.
    """
    deviation = statistics.stdev(values) if len(values) > 1 else 0.0
    if name in ABSOLUTE:
        return deviation
    mean = abs(statistics.fmean(values))
    return deviation / mean if mean else 0.0


@functools.lru_cache(maxsize=None)
def students_t(chance, freedom):
    """How many standard deviations, estimated with so many degrees of freedom, honest repeats exceed so seldom."""
    def beyond(t):
        angle = math.atan(t / math.sqrt(freedom))
        sine, cosine = math.sin(angle), math.cos(angle)
        odd = freedom % 2
        term, total = cosine if odd else 1.0, 0.0
        for k in range(1, freedom // 2 + 1):
            total += term
            term *= cosine * cosine * (2 * k / (2 * k + 1) if odd else (2 * k - 1) / (2 * k))
        return 1 - (2 / math.pi * (angle + sine * total) if odd else sine * total)

    low, high = 0.0, 1.0
    while beyond(high) > chance:
        high *= 2
    for _ in range(60):
        middle = (low + high) / 2
        low, high = (middle, high) if beyond(middle) > chance else (low, middle)
    return round(high, 6)


def _tolerance(name, values, fleet_scatter, freedom):
    """How far another recording's mean may be from this one's. See the README for the arithmetic."""
    if freedom < 1:
        return 0.0  # nothing to work it out from yet; `check` refuses it if nothing ever comes
    size = 1.0 if name in ABSOLUTE else abs(statistics.fmean(values))
    deviation = max(_scatter(name, values), fleet_scatter) * size
    return students_t(CHANCE, freedom) * deviation * math.sqrt(2.0 / len(values)) + KINDS[MEASURES[name]][1]


def _summary(name, values, fleet_scatter, freedom):
    return {"unit": unit_of(name), "values": values, "mean": round(statistics.fmean(values), 6),
            "spread": round(max(values) - min(values), 6), "fleet_scatter": fleet_scatter, "fleet_freedom": freedom,
            "tolerance": round(_tolerance(name, values, fleet_scatter, freedom), 6)}


def ticks_a_second(flight):
    """The slowest and the fastest leg, in server ticks for each second of the ship's physics; 20 is on time.

    Nothing for a hull without engines, for which no solve names a tick.
    """
    if not answers(flight):
        return None
    paces = [pace for pace in map(_pace, _legs(flight).values()) if pace is not None]
    return [round(min(paces), 2), round(max(paces), 2)]


def _begun(flights):
    """How she leant and turned as each order began, the mean of the flights: {leg: [pitch, roll, degrees a second]}.

    A turn or a push that they did not begin alike is left out.
    """
    starts = {leg: [(first.pitch, first.roll, turning(first)) for first in (f.legs[leg][0] for f in flights)]
              for leg in ORDERS}
    return {leg: [round(statistics.fmean(each), 2) for each in zip(*found)] for leg, found in starts.items()
            if all(_alike(leg, found[0], each) for each in found)}


def _alike(leg, one, other):
    lean, turns = ALIKE if leg in TURNS else NEARLY
    return all(abs(a - b) <= most for a, b, most in zip(one, other, (lean, lean, turns)))


def _began_with(name):
    """The order a measurement hangs on, whose beginning decides whether it can be compared, or None."""
    order = "forward_again" if name.startswith("forward.emergency_stop") else name.partition(".")[0]
    return order if order in ORDERS else None


def _flew(here):
    return "hover.drift" in here["measurements"]


def apart(base, other):
    """The turns and pushes that `other` did not begin as `base` did, and that cannot be compared: [(environment, leg)].

    What the baseline's own flights did not begin alike is not here, but in `unsaid`.
    """
    return [(env, leg) for env in ENVIRONMENTS.values()
            for ours, theirs in [[made["environments"].get(env) for made in (base, other)]]
            if ours and theirs and _flew(ours) and _flew(theirs)
            for leg, began in ours["begun"].items()
            if not (leg in theirs["begun"] and _alike(leg, began, theirs["begun"][leg]))]


def recording(ship, flights, sources=(), least=2):
    """One ship's recording from two or more flights in each environment.

    A measurement only some repeats could make, such as the time to stop of a ship that stopped once, is not a
    property of the ship, and neither is a yes that is sometimes a no, or a turn she did not begin alike each time:
    they are listed under `unrepeatable`, and nothing is compared with them.

    :param sources: what to say of where each flight's samples are kept
    :param least: how many flights in each environment are enough. With one there is no scatter, and nothing may be
        done with the recording before `pool_tolerances` gave her the others'
    """
    if not all(same_code(flights[0].modules, flight.modules) for flight in flights):
        raise BadRecording(f"{ship} was flown on different code: {sorted({f.modules for f in flights})}")
    made = {"format": FORMAT, "ship": ship, "commit": flights[-1].commit, "modules": flights[-1].modules,
            "programme": programme_digest(), "flights": list(sources), "environments": {}}
    for env in sorted({flight.env for flight in flights}):
        measured = [measure(f) for f in sorted((f for f in flights if f.env == env), key=lambda f: f.run)]
        if len(measured) < least:
            raise BadRecording(f"{ship} in {ENVIRONMENTS[env]}: {len(measured)} repeat, not at least {least}")
        boots = [f.boot for f in sorted((f for f in flights if f.env == env), key=lambda f: f.run)]
        if len(set(boots)) != len(boots):
            raise BadRecording(f"{ship} in {ENVIRONMENTS[env]}: two repeats on one server: {boots}")
        helms = [f.helm for f in flights if f.env == env]
        if any(helm != helms[0] for helm in helms):
            raise BadRecording(f"{ship} in {ENVIRONMENTS[env]}: her helm was set differently: {helms}")
        here = made["environments"][ENVIRONMENTS[env]] = {
            "helm": helms[0], "boots": boots,
            "blocks_counted": all(flight.counted for flight in flights if flight.env == env),
            "heights": [round(f.legs["forward"][0].y, 1) for f in sorted(
                (f for f in flights if f.env == env), key=lambda f: f.run)],
            "begun": {}, "measurements": {}, "unrepeatable": {}}
        if all("hover.drift" in m for m in measured):
            here["begun"] = _begun([flight for flight in flights if flight.env == env])
        engines = [m["engines"]["value"] for m in measured if "engines" in m]
        if len(set(engines)) > 1:
            raise BadRecording(f"{ship} in {ENVIRONMENTS[env]}: another number of engines worked each time: {engines}")
        for name in MEASURES:
            values = [round(m[name]["value"], 6) for m in measured if name in m]
            if len(values) == len(measured) and not (MEASURES[name] == "answer" and len(set(values)) > 1) and (
                    not _began_with(name) or _began_with(name) in here["begun"]):
                here["measurements"][name] = _summary(name, values, 0.0, len(boots) - 1)
            elif values:
                here["unrepeatable"][name] = values
    return check(made) if least > 1 else made


def _freedom(repeats):
    """How many independent estimates of the scatter there are in the boots each ship was flown on.

    Ships on one server are not repeats of their own: what its timing did, it did to all of them. So a set of ships
    that share servers counts as one ship, flown as often as it has servers.
    """
    batches = []
    for boots in map(set, repeats):
        shared = [batch for batch in batches if batch & boots]
        batches = [batch for batch in batches if not batch & boots] + [boots.union(*shared)]
    return sum(len(batch) - 1 for batch in batches)


def keeps_level(here):
    """Whether she does in one environment, every time; a hull without engines has nothing to lose it with."""
    return ("keeps_level" not in here["unrepeatable"]
            and here["measurements"].get("keeps_level", {"values": [1]})["values"][0] == 1)


def pool_tolerances(recordings, others=()):
    """Give every ship the scatter of the whole fleet, in place, where it is wider than her own.

    Two repeats that happen to agree say little about how far a third would land. Every ship is flown by the same
    recorder on the same machine, so the fleet's repeats together say how much a measurement of this kind scatters.
    A ship that does not keep level never flies the same way twice, which is hers and not the recorder's: she counts
    only for what no other ship does, and for a ship like her that was flown only once, where hers is wider. Few of
    them are flown twice, so how sure the spread is still rests on the ships that keep level.
    A ship that scatters far more than nearly all the others in one number does so by herself, and gives them no room.
    A ship whose own repeats lie as close as theirs is held to what those others need, and so is one that does not keep
    level and was flown once. One of the few that scatter, or one that keeps level and was flown once, is given
    everybody's.

    :param others: recordings whose repeats count as well, and which are left as they are
    :raises BadRecording: when a ship was flown once and nobody's repeats say how much one of her numbers scatters
    """
    def spread(own):
        return math.sqrt(sum(freedom * scatter ** 2 for scatter, freedom, _ in own) / sum(each[1] for each in own))

    @functools.lru_cache(maxsize=None)
    def pooled(env, name, level):
        """The scatter of everybody, that of the steady ones, and how many independent repeats each rests on."""
        own = sorted((_scatter(name, values), len(values) - 1, tuple(boots))
                     for boots, values in (groups if level else wild)[env, name])
        everybody = spread(own), _freedom(boots for _, _, boots in own)
        while len([each for each in own if each[1]]) > STEADY_SHIPS and own[-1][0] > UNSTEADY * spread(own[:-1]):
            own.pop()
        return everybody, (spread(own), _freedom(boots for _, _, boots in own))

    groups, wild = collections.defaultdict(list), collections.defaultdict(list)
    for made in (*recordings, *others):
        for env, here in made["environments"].items():
            for name, m in here["measurements"].items():
                (groups if keeps_level(here) else wild)[env, name].append((here["boots"], m["values"]))
    for made in recordings:
        for env, here in made["environments"].items():
            for name, m in here["measurements"].items():
                kinds = [level for level, kind in ((True, groups[env, name]), (False, wild[env, name]))
                         if any(len(values) > 1 for _, values in kind)]
                if not kinds:
                    raise BadRecording(f"{made['ship']} in {env}: 1 repeat, not at least 2, and no other ship says how"
                                       f" much {name} scatters")
                alone = len(m["values"]) == 1 and not keeps_level(here)
                (scatter, freedom), steady = pooled(env, name, kinds[0])
                if len(m["values"]) > 1 and _scatter(name, m["values"]) <= UNSTEADY * steady[0]:
                    scatter, freedom = steady
                elif alone:
                    scatter = max(pooled(env, name, kind)[1][0] for kind in kinds)
                here["measurements"][name] = _summary(name, m["values"], round(scatter, 9), freedom)


def check(made):
    """
    :raises BadRecording: when a recording does not say what it must, or its numbers do not follow from each other
    """
    if not isinstance(made, dict) or made.get("format") != FORMAT:
        raise BadRecording(f"not a {FORMAT} recording")
    for field in ("ship", "commit", "modules", "programme", "environments"):
        if not made.get(field):
            raise BadRecording(f"the recording has no {field}")
    for env, here in made["environments"].items():
        if env not in ENVIRONMENTS.values() or not here.get("measurements"):
            raise BadRecording(f"{made['ship']}: {env} is unknown or empty")
        for name, m in here["measurements"].items():
            what = f"{made['ship']} {env} {name}"
            if name not in MEASURES:
                raise BadRecording(f"{what}: no such measurement")
            if m.get("unit") != unit_of(name):
                raise BadRecording(f"{what} is in {m.get('unit')}, not {unit_of(name)}")
            order = _began_with(name)
            begun = here.get("begun", {}).get(order, ()) if order else (0, 0, 0)
            if len(begun) != 3 or not all(isinstance(each, (int, float)) and math.isfinite(each) for each in begun):
                raise BadRecording(f"{what}: it does not say how she began it")
            values = m.get("values") or []
            for value in values + [m.get("fleet_scatter"), m.get("fleet_freedom")]:
                if isinstance(value, bool) or not isinstance(value, (int, float)) or not math.isfinite(value):
                    raise BadRecording(f"{what}: {value!r} is not a number")
            if len(values) != len(here.get("boots") or []):
                raise BadRecording(f"{what}: {len(values)} values from {len(here.get('boots') or [])} flights")
            if not isinstance(m["fleet_freedom"], int) or m["fleet_freedom"] < 1:
                raise BadRecording(f"{what}: a spread cannot rest on {m['fleet_freedom']} repeats")
            for field, right in _summary(name, values, m["fleet_scatter"], m["fleet_freedom"]).items():
                if m.get(field) != right:
                    raise BadRecording(f"{what}: its {field} is {m.get(field)}, but its values give {right}")
    return made


def load(path):
    try:
        with open(path, encoding="utf-8") as text:
            return check(json.load(text))
    except (OSError, ValueError) as bad:
        raise BadRecording(f"{path} cannot be read: {bad}") from bad
    except BadRecording as bad:
        raise BadRecording(f"{path}: {bad}") from bad


@dataclasses.dataclass
class Difference:
    """One thing the second recording does not do as the first does."""

    environment: str
    name: str
    base: float = None
    other: float = None
    tolerance: float = None
    flight: str = ""  # which one alone differs, when the mean of them all does not

    def __str__(self):
        where = f"{self.environment:9} {self.name:34}"
        unit = unit_of(self.name)
        if self.other is None:
            return f"{where} {self.base:.3f} -> missing, {unit}"
        if self.base is None:
            return f"{where} not in the baseline -> {self.other:.3f} {unit}"
        return (f"{where} {self.base:.3f} -> {self.other:.3f} {unit}"
                f" ({self.other - self.base:+.3f}, allowed {self.tolerance:.3f}{self.flight})")


def flown_once(made):
    """Whether any of a recording's numbers is a single flight's, whose scatter only other ships can tell."""
    return any(len(here["boots"]) == 1 for here in made["environments"].values())


def too_scattered(made):
    """What of a recording cannot tell a ship apart from one that does not do it at all, or twice as much.

    What should be near nothing is too scattered when ten times what matters would pass as well.
    """
    return [(env, name) for env, here in made["environments"].items() for name, m in here["measurements"].items()
            if (m["mean"] or name in ABSOLUTE) and m["tolerance"] >= max(
                abs(m["mean"]), 10 * KINDS[MEASURES[name]][2] if name in ABSOLUTE else 0)]


def _allowed(name, ours, flights):
    """How far the mean of so many flights may be from the baseline's, whose tolerance is for as many as it has."""
    _, unseen, matters = KINDS[MEASURES[name]]
    honest = unseen + (ours["tolerance"] - unseen) * math.sqrt((1 + len(ours["values"]) / flights) / 2)
    return honest if matters is None else max(honest, matters, MATTERS * abs(ours["mean"]))


def judged(base, other):
    """Every measurement the baseline has something to say of, as (environment, name, hers, the other's or None)."""
    differently = apart(base, other)
    for env in ENVIRONMENTS.values():
        ours, theirs = (made["environments"].get(env, {"measurements": {}, "unrepeatable": {}})
                        for made in (base, other))
        for name in MEASURES:
            a, b = ours["measurements"].get(name), theirs["measurements"].get(name)
            order = _began_with(name)
            if not (a or b) or name in ours["unrepeatable"] or order and (
                    (env, order) in differently or _flew(ours) and order not in ours["begun"]):
                continue
            if name == "keeps_level" and a and b and a["mean"] != b["mean"] and any(env == at for at, _ in differently):
                continue  # to be set level for an order is one of the ways to begin it differently, and that is named
            yield env, name, a, b


def unsaid(made):
    """What a recording's own flights do not agree on: [(environment, a turn, a push begun two ways, or a number)]."""
    return list(dict.fromkeys(
        (env, order if order in TURNS or order and order not in here["begun"] else name)
        for env, here in made["environments"].items() for name in here["unrepeatable"]
        for order in [_began_with(name)]))


def compare(base, other):
    """What `other` does differently from `base`, beyond the tolerances `base` measured for herself.

    :raises BadRecording: when either cannot be trusted, or they are not two recordings of one ship and programme, or
        nothing differs but too many turns and pushes were begun differently to say that she flies as she did
    """
    check(base)
    check(other)
    for field in ("ship", "programme"):
        if base[field] != other[field]:
            raise BadRecording(f"not comparable: {field} {base[field]} against {other[field]}")
    scattered = [m for here in base["environments"].values() for m in here["measurements"].values()
                 if m["spread"] or m["fleet_scatter"]]
    if len(too_scattered(base)) > len(scattered) / 2:
        raise BadRecording(f"{base['ship']}: her spread rests on too few repeats, so nearly anything would match")
    for env in set(base["environments"]) & set(other["environments"]):
        ours, theirs = (made["environments"][env].get("helm") for made in (base, other))
        if ours != theirs:
            raise BadRecording(f"not comparable: in {env} her helm is {ours} against {theirs}")
    found, differently = [], apart(base, other)
    for env, name, a, b in judged(base, other):
        if a and not b:
            found.append(Difference(env, name, base=a["mean"]))
        elif b and not a:
            found.append(Difference(env, name, other=b["mean"]))
        else:
            count = len(b["values"])
            worst = max(b["values"], key=lambda one: abs(one - a["mean"]))
            for value, flights, which in ((b["mean"], count, ""), (
                    worst, 1, f" in flight {b['values'].index(worst) + 1} of {count}")):
                if abs(a["mean"] - value) > _allowed(name, a, flights):
                    found.append(Difference(env, name, a["mean"], value, _allowed(name, a, flights), which))
                    break
    if len(differently) > MOST_APART and not found:
        orders = len(ORDERS) * sum(_flew(here) for here in base["environments"].values())
        raise BadRecording(f"{base['ship']}: {len(differently)} of {orders} turns and pushes were begun differently, so"
                           f" nothing says that she flies as she did, and she has to be flown again:"
                           f" {', '.join(map(' '.join, differently))}")
    return found
