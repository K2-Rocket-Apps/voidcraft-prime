#!/usr/bin/env python3
"""Record how ships fly on a real headless dedicated server, for scripts/ship-flight-compare.py to compare later.

    python3 scripts/ship-flight-baseline.py fly --ships endeavour halcyon --runs 1 2
    python3 scripts/ship-flight-baseline.py write
    python3 scripts/ship-flight-baseline.py table

`fly` records every flight that is not kept yet. It boots one server for each batch and run, spawns each ship fresh in
the overworld and in voidcraft:space, flies the programme in ship_flight.py through `/voidcraftdev helm`, and keeps
every `inspect flight` sample. A flight the server was too slow for is refused, and the next `fly` repeats it. `write`
turns the kept samples into one JSON file a ship, with tolerances from the scatter of all of them, and `table` prints
them for the README. It only uses developer commands that exist; it changes nothing the ships do. Run nothing else on
the machine meanwhile.
"""
import argparse
import collections
import hashlib
import json
import math
import os
import pathlib
import re
import signal
import subprocess
import sys
import time

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import planet_live  # noqa: E402
import ship_flight as flight  # noqa: E402

ROOT = planet_live.ROOT
OUT = ROOT / "verification/ship-engine/flight-baseline"
WORLD = "ship-flight-baseline"
MEMORY = pathlib.Path("/proc/meminfo")  # only Linux has one

# (dimension prefix, base x, base y, base z); ships stand in a row along x and all fly south, so none meets another.
PLACES = {"ATMOSPHERE": ("", 4000, -60, 4000), "SPACE": ("execute in voidcraft:space run ", -6000, 100, -6000)}
APART = 1500
AGAIN = 900.0     # seconds a boot may spend on flying again what a busy server spoilt
CALM = 3.0        # seconds a server that fell behind has to keep up before anything is flown on it again
CLEAR = flight.CLEAR
HIGH = 320.0      # metres a ship is lifted to once she has sunk: a Strake loses 200 m to a turn and to being stopped
LARGE = 100_000   # blocks, from which a server makes new terrain for no more than one hull that flies off
LEAST = 1500      # MB the machine must have left: a server that falls behind large hulls goes on growing past its heap
STANDING = 6      # spawned ships a server holds: ShipSpawnService.MAX_SPAWNED, and a copy counts
HEAVY = 20.0      # seconds of Up after which a ship that has not risen a metre is taken not to lift off

# Hulls only a scenario builds: the scenario to stage, and what it calls her. Her blocks are copied with `ship copy`,
# which gives an ordinary ship nobody else is flying, and the scenario is stopped. The Cosco is far too large to copy
# and has nobody aboard, so she is flown where her scenario built her.
CASTS = {
    "tow-tug": ("tow cast at {at}", "Tug"),
    "tow-drone": ("tow cast at {at}", "Drone"),
    "tow-corvette": ("tow cast at {at}", "Corvette"),
    "tow-bastion": ("tow cast at {at}", "Bastion"),
    "tow-endeavour": ("tow cast tower=endeavour at {at}", "Endeavour"),
    "tow-runner-endeavour": ("tow cast runner=endeavour at {at}", "Endeavour"),  # plating where her shields were
    "capture-corvette": ("capture cast at {at}", "Corvette"),
    "capture-endeavour": ("capture cast at {at}", "Endeavour"),
    "capture-strake": ("capture cast capturer=strake at {at}", "USS Strake"),
    # Not from the dogfight: it has no raider until the Resolute has flown and stopped, which in space she never does.
    "damage-control-resolute": ("damage-control {at}", "Resolute"),
    "damage-control-raider": ("damage-control {at}", "Raider"),
    "fleet-corvette": ("fleet ship endeavour {at} 2", "Corvette 1"),
    "fleet-torpedo-boat": ("fleet ship endeavour {at} 2", "Corvette 2"),
    "shield-stress-gunboat": ("shield-stress {at}", "Hammer"),
    "hangar-tender": ("hangar {at}", "Tender"),
    "hangar-shuttle": ("hangar {at}", "Shuttle"),
    "hangar-escape-pod": ("hangar {at}", "Escape Pod"),
    "cosco": ("sandbox ship cosco {at}", "USS Cosco"),
}
ENGINEERS = ("Tug", "Endeavour", "USS Strake", "Resolute", "Raider", "Hammer")  # aboard, and cap her warp cores
CRAFT = {"Shuttle": "launch", "Escape Pod": "pod"}  # docked as blocks until the hangar builds them as ships
# Hulls that need a server to themselves: the dimensions one server can take, and its heap. Those of 140,000 blocks and
# more do for the terrain they need, and the Cosco stands in the scenario that built her, of which a server runs one.
# The Thessaly brakes at 0.12 m/s^2 and takes 25 minutes for each dimension. The Endeavours II, IV and V reach 150 m/s,
# and three of them in both dimensions filled 4 GB.
ALONE = {"cosco": (1, "6G"), "thessaly": (1, "5G"), "bastion": (2, "5G"), "concordance": (2, "5G"),
         "aeternum": (2, "5G"), "tempest": (2, "5G"), "endeavour2": (2, "4G"), "endeavour4": (2, "4G"),
         "endeavour5": (2, "4G")}
HEAP = "4G"  # for the others
# What could not be recorded: (ship, overworld or space) and why.
GAPS = {}
SHIPS = ("endeavour", "endeavour2", "endeavour3", "endeavour4", "endeavour5", "halcyon", "strake", "drone",
         *(name for name in CASTS if name != "cosco"),
         "horizon", "bastion", "thessaly", "concordance", "aeternum", "tempest", "cosco")


class Server(planet_live.Server):
    """The planet rig's server, which on a timeout stops only the processes this script started."""

    def write_properties(self, fresh):
        super().write_properties(fresh)
        with (planet_live.RUN / "server.properties").open("a") as properties:
            # Building a large hull can hold a tick longer than the watchdog allows; that is not a crash.
            properties.write("max-tick-time=-1\n")

    def trouble(self):
        """What makes it useless to wait for this server any longer, or None."""
        if self.process.poll() is not None:
            return "the server stopped by itself"
        if MEMORY.exists():
            free = int(re.search(r"MemAvailable:\s+(\d+)", MEMORY.read_text())[1]) // 1024
            if free < LEAST:
                return f"{free} MB of memory left"
        return None

    def kill(self):
        ours, waiting = [], [self.process.pid]
        while waiting:
            pid = waiting.pop()
            ours.append(pid)
            found = subprocess.run(["pgrep", "-P", str(pid)], capture_output=True, text=True).stdout.split()
            waiting += map(int, found)
        for pid in ours:
            try:
                os.kill(pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
        self.process.wait(30)


class Failed(Exception):
    """This boot cannot give a recording, and why."""


def expect(server, pattern, timeout, since, what):
    found = server.wait(pattern, timeout, since)
    if not found:
        raise Failed(f"{what} within {timeout} s")
    return found


class Subject:
    """One spawned ship: her server number, and what the log last said of her."""

    def __init__(self, name, env, number):
        self.name, self.env, self.number, self.engine = name, env, number, None
        self.blocks, self.counted = None, True
        self.lifted, self.tumbling = True, None  # `tumbling`: the step since which she has turned too fast to be level
        self.ground = None  # how to let go of the chunks she was built over
        self.step = self.seen = None  # `seen`: when the log said she had reached that step
        self.pose = self.floor = None  # the last one, as a sample; the height she had standing on her pad
        self.clear = CLEAR  # how high over her pad she is flown
        self.caught = -math.inf  # the step at which she was last set upright because she fell
        self.levelled = False  # whether she ever was set upright because she no longer was
        self.ticks = []  # (server tick, physics step), oldest first
        self.velocities = collections.deque()  # (physics step, velocity), newest last

    def settled(self):
        """Whether her velocity is no longer changing, whatever it is, or she tumbles and will not come to rest."""
        if self.tumbling is not None and (self.step - self.tumbling) * flight.STEP >= flight.TUMBLED:
            return True
        seconds, change = flight.STEADY
        before = [v for step, v in self.velocities if (self.step - step) * flight.STEP >= seconds]
        return bool(before) and math.dist(before[-1], self.velocities[-1][1]) < change

    @property
    def height(self):
        return self.pose.y

    def flies(self):
        """Whether an order moves her through the air or space, and does not only drag her over the ground."""
        return self.lifted or self.env == "SPACE"

    def falls(self):
        """Whether she rocks and has lost half her height over it: only being set upright ends that above the ground."""
        return (self.env == "ATMOSPHERE" and self.lifted and self.height < self.floor + 0.5 * self.clear
                and not flight.is_level(self.pose) and (self.step - self.caught) * flight.STEP > 1.0)

    def kept_up(self, since=0):
        """Whether the server ticked as it should for her since a physics step, or since her ticks were forgotten."""
        ticks = [(tick, step) for tick, step in self.ticks if step >= since]
        if len(ticks) < 2:
            return False
        (tick, step), (last_tick, last_step) = ticks[0], ticks[-1]
        slowest, fastest = (pace * (last_step - step) * flight.STEP for pace in flight.TICKS_A_SECOND)
        return slowest <= last_tick - tick <= fastest

    def flown(self, since):
        """Seconds of her physics since a step, counting on for the moment since the log last spoke of her."""
        return (self.step - since) * flight.STEP + min(time.monotonic() - self.seen, 0.2)


def spawn(server, name, env, index, timeout):
    prefix, x, y, z = PLACES[env]
    x += APART * index * (1 if x > 0 else -1)
    around = f"{x - 120} {z - 120} {x + 120} {z + 120}"
    server.send(f"{prefix}forceload add {around}")
    subject = build(server, name, env, prefix, f"{x} {y} {z}", timeout)
    subject.ground = f"{prefix}forceload remove {around}"
    return subject


def build(server, name, env, prefix, at, timeout):
    since = server.mark()
    staging = f"{prefix}voidcraftdev scenario "
    if name == "cosco":
        return laid(server, Subject(name, env, int(stage(server, name, staging, at, timeout))), "is yours", since)
    original, gone, capped = None, True, []
    try:
        if name in CASTS:
            original = stage(server, name, staging, at, timeout)
            cores, vertical = crew_settings(server, CASTS[name][1], original, since)
        server.send(f"voidcraftdev ship copy {original}" if original else
                    f"{prefix}voidcraftdev ship spawn {name} {at}")
        # A ship that took too long to build may stand only now, so her name counts: "Endeavour 2", "USS Strake".
        her = f"Copy of ship#{original}" if original else "(?i:(?:USS |Target )?" + re.sub(r"(\d)", r" \1", name) + ")"
        found = expect(server, rf"\] {her} spawned as ship#(\d+)|\[SPAWN[^]]*\].*(?:FAILED|refused|stopped)"
                       r"|cannot (?:spawn|copy)|the most this server holds|no ship is spawned beside it"
                       r"|is still being built", timeout, since, f"{name} was not built in {env}")
        if not found.group(1):
            raise Failed(f"{name} in {env}: {found.string}")
        number = int(found.group(1))
        if original:
            capped = set_alike(server, number, cores, vertical)
    finally:
        if name in CASTS:  # at once, because the original may be flying at her copy, and no other scenario could start
            since = server.mark()
            server.send("voidcraftdev scenario stop")
            gone = server.wait(r"Cleanup complete", 120, since)
    if not gone:
        raise Failed(f"{name}'s scenario was not cleaned up")
    if capped:
        restart(server, number, capped)
    return laid(server, Subject(name, env, number), f"{her} built", since)


def crew_settings(server, hull, number, since):
    """What a scenario's crew set on a hull, which is not in her blocks: how many warp cores have what cap, and how Up
    and Down fly."""
    cores = server.wait(rf"\] {hull}: engineer set (\d+) warp cores to their coolable line \((\d+) W", 2, since)
    if hull in ENGINEERS and not cores:
        raise Failed(f"nothing says how the {hull}'s engineer set her warp cores")
    since = server.mark()
    server.send(f"voidcraftdev inspect flight {number}")
    return cores and cores.groups(), expect(server, r"1a nav: .* vertical=(\w+)", 60, since,
                                            f"nothing says how the {hull} flies Up").group(1)


def set_alike(server, number, cores, vertical):
    """Set a copy as the crew had set the original, and return the warp cores that were capped (#241)."""
    standard = []
    if cores:
        since = server.mark()
        server.send(f"voidcraftdev inspect component {number} voidcraft:power/generator")
        server.send(f"voidcraftdev inspect flight {number}")
        expect(server, "1a nav: ", 60, since, f"no answer from ship#{number}")  # after the last component's line
        standard = [found.group(1) for found in (re.search(
            r"component#(\d+) voidcraft:power/generator (?!class=)", line) for line in server.lines[since:]) if found]
        if len(standard) != int(cores[0]):
            raise Failed(f"the copy has {len(standard)} standard warp cores, and the engineer capped {cores[0]}")
        for core in standard:
            since = server.mark()
            server.send(f"voidcraftdev reactor settarget {number} {core} {cores[1]}")
            expect(server, rf"setTarget component#{core} -> {cores[1]}W: ok, ", 60, since,
                   f"warp core {core} of ship#{number} was not capped")
    if vertical != "FINE":  # every Helm's default
        server.send(f"voidcraftdev helm {number} vertical {vertical.lower()}")
    return standard


def restart(server, number, cores):
    """Wait until every one of these warp cores runs, and restart those that overheated before they were capped."""
    limit = time.monotonic() + 180
    while True:
        since = server.mark()
        server.send(f"voidcraftdev inspect reactor {number}")
        server.send(f"voidcraftdev inspect flight {number}")
        expect(server, "1a nav: ", 60, since, f"no answer from ship#{number}")  # after the last core's line
        modes = dict(found.groups() for found in (re.search(r"power-node#(\d+) mode=(\w+)", line)
                                                  for line in server.lines[since:]) if found)
        if all(modes.get(core) == "RUNNING" for core in cores):
            return
        if time.monotonic() > limit:
            raise Failed(f"warp cores of ship#{number} that do not run again: {modes}")
        for core in cores:
            if modes.get(core) == "SCRAMMED":  # refused until it has cooled
                server.send(f"voidcraftdev reactor restart {number} {core}")
        time.sleep(2)


def laid(server, subject, done, since):
    """Keep what her builder says it laid, for a hull the Ship API will not count: it stops at 512 sections."""
    found = server.wait(rf" {done}: (\d+) blocks", 2, since)
    subject.blocks = found and int(found.group(1))
    return subject


def stage(server, name, start, at, timeout):
    """Have a scenario build its ships, and say which ship number the wanted hull has."""
    scenario, hull = CASTS[name]
    begun = server.mark()
    server.send(start + scenario.format(at=at))
    limit = time.monotonic() + timeout
    while True:
        time.sleep(1.0)
        since = server.mark()
        server.send("voidcraftdev scenario status")
        said = expect(server, r"^.*\): ([A-Z]+), \d+ ticks|no scenario is running", 60, since, "no scenario status")
        state = said.group(1)
        if state in ("STAGED", "READY", "RUNNING"):
            break
        if state != "SETUP" or time.monotonic() > limit:
            raise Failed(f"{name}'s scenario is not built: {said.string}")
    if hull in CRAFT:
        return launch(server, hull, begun)
    return expect(server, rf"Ships: (?:.*, )?{hull}=ship#(\d+)", 60, since, f"no {hull} in {name}'s scenario").group(1)


def launch(server, hull, begun):
    """Have the hangar build one of its craft as a ship, and say which number she has."""
    hatch = hull == "Escape Pod" and expect(
        server, r"/voidcraftdev door (\d+) <door> open for each of doors \[([\d, ]+)\]", 60, begun,
        f"nothing says which doors keep the {hull} in")
    for door in hatch.group(2).split(", ") if hatch else ():
        since = server.mark()
        server.send(f"voidcraftdev door {hatch.group(1)} {door} open")
        # One seat gives these orders, and the next one would throw out this one if it had not been carried out.
        expect(server, rf"request_door for component#{door} on ship#{hatch.group(1)} was APPLIED", 60, since,
               f"door {door} was not opened")
    since = server.mark()
    server.send("voidcraftdev hangar status")
    bay = expect(server, rf"bay (\d+) '.*DOCKED.*{hull} docked", 60, since, f"no bay holds the {hull}").group(1)
    limit = time.monotonic() + 60
    while True:
        since = server.mark()
        server.send(f"voidcraftdev hangar {CRAFT[hull]} {bay}")
        said = expect(server, rf"{hull} launched from .*: ship#(\d+)|\) refused, (.*)", 120, since,
                      f"the hangar did not say whether it launched the {hull}")
        if said.group(1):
            return said.group(1)
        if time.monotonic() > limit:  # a hatch takes its time to open
            raise Failed(f"the {hull} was not launched: {said.group(2)}")
        time.sleep(1.0)


class Watch:
    """Keeps each ship's latest step, height and velocity from the log, whose lines arrive a few at a time.

    :param after: words the log says before the first step that counts, or None to count from now
    """

    def __init__(self, server, subjects, after=None):
        self.server, self.since, self.said = server, server.mark(), None
        self.subjects = {subject.engine: subject for subject in subjects}
        self.started, self.after = {}, after  # engine: the first step that counts
        self.tick = None

    def update(self):
        end = self.server.mark()
        for line in self.server.lines[self.since:end]:
            if self.after and line.endswith(self.after):
                self.after = None
            found = re.search(r"\(tick (\d+)\)$", line)
            if found:
                self.tick = int(found.group(1))
            found = re.search(r"6 physics consumed: engineShip=(\d+) .*physTick=(\d+)", line)
            if found:
                self.said = self.subjects.get(int(found.group(1)))
                if self.said:
                    self.said.step, self.said.seen = int(found.group(2)), time.monotonic()
                    if self.tick is not None:  # a hull without engines states no tick
                        self.said.ticks.append((self.tick, self.said.step))
                    if not self.after:
                        self.started.setdefault(self.said.engine, self.said.step)
                self.tick = None
            pose = flight.pose_of(line)
            if pose and self.said:
                self.said.pose, velocity = pose, (pose.vx, pose.vy, pose.vz)
                if flight.turning(pose) < flight.LEVEL[1]:
                    self.said.tumbling = None
                elif self.said.tumbling is None:
                    self.said.tumbling = self.said.step
                self.said.velocities.append((self.said.step, velocity))
                while (self.said.step - self.said.velocities[0][0]) * flight.STEP > 2 * flight.STEADY[0]:
                    self.said.velocities.popleft()
        self.since = end


def identify(server, subject):
    since = server.mark()
    server.send(f"voidcraftdev inspect flight {subject.number}")
    subject.engine = int(expect(server, r"physics consumed: engineShip=(\d+)", 60, since,
                                f"{subject.name} has no flight probe").group(1))
    since = server.mark()
    server.send(f"voidcraftdev lint {subject.number} ship-patrol")
    found = expect(server, r"class\.blocks: (?:.* found ([\d,]+)$|.*not published)", 60, since,
                   f"{subject.name} was not counted")
    if found.group(1):
        subject.blocks = int(found.group(1).replace(",", ""))
    elif subject.blocks:
        subject.counted = False
    else:
        raise Failed(f"nothing says how many blocks {subject.name} has")
    return subject


def poll(server, subjects, seconds, watch=None, until=None):
    """Sample every ship until each has flown this many seconds of her own physics, or done what is waited for.

    :param watch: says when the seconds begin; now, without one
    """
    watch = watch or Watch(server, subjects)
    patience = 30 + 10 * seconds
    limit = time.monotonic() + patience
    while True:
        for subject in subjects:
            server.send(f"voidcraftdev inspect flight {subject.number}")
        for _ in range(5):
            time.sleep(0.02)
            watch.update()
            if all(s.engine in watch.started for s in subjects) and (
                    all(s.flown(watch.started[s.engine]) >= seconds for s in subjects)
                    or until and all([until(subject) for subject in subjects])):  # asks every one of them
                return
        if server.trouble():
            raise Failed(server.trouble())
        if time.monotonic() > limit:
            raise Failed(f"a leg of {seconds} s was not over after {patience} s")


def lift(server, subjects):
    """Take each ship well clear of her pad and wait until she is still, or find that she stays where she stands."""
    poll(server, subjects, 0.5)
    for subject in subjects:
        subject.floor = subject.height if subject.floor is None else subject.floor
    order(server, subjects, "up")
    rising = list(subjects)
    since = time.monotonic()
    while rising and time.monotonic() - since < 2 * max(subject.clear for subject in subjects):
        poll(server, rising, 0.2)
        for subject in list(rising):
            gained = subject.height - subject.floor
            subject.lifted = gained >= subject.clear
            if subject.lifted or gained < 1.0 and time.monotonic() - since > HEAVY:
                order(server, [subject], "estop")
                rising.remove(subject)
    order(server, subjects, "estop")
    settle(server, subjects, "lift")


def settle(server, subjects, leg):
    """Wait until what each ship was told last changes her velocity no more, or for as long as PATIENCE.

    A ship that falls meanwhile is caught: set upright and still where she is, and the log says so.
    """
    def settled(subject):
        if subject.falls():
            server.send(f"say FLIGHTBASE CAUGHT {subject.name} engine={subject.engine} {leg}")
            set_upright(server, subject)
            subject.caught = subject.step
        return subject.settled()

    poll(server, subjects, flight.STEADY[0])
    poll(server, subjects, flight.PATIENCE - flight.STEADY[0], until=settled)


def take_up(server, subjects):
    """Lift the ships that have sunk since they were lifted, so that no push is flown into the ground."""
    low = [subject for subject in subjects
           if subject.env == "ATMOSPHERE" and subject.lifted and subject.height < subject.floor + 0.85 * subject.clear]
    if low:
        for subject in low:
            subject.clear = HIGH
        lift(server, low)
        for subject in low:
            if not subject.lifted:
                raise Failed(f"{subject.name} sank to {subject.height:.0f} m and did not climb again")


def set_upright(server, subject):
    server.send(f"{PLACES[subject.env][0]}vs teleport @v[id={subject.engine}] {subject.pose.x:.2f}"
                f" {subject.pose.y:.2f} {subject.pose.z:.2f} (0 0 0) (0 0 0) (0 0 0)")


def set_level(server, subjects, push):
    """Set the ships that lean or turn upright and still where they are, and leave a push that begins with the others.

    Only a ship without the engines to stop a turn gets here. It is how she would begin the push had she just been
    spawned, and the log says that she was. Such a ship may also hang over or rock while she is told to stand still,
    another way each time, so once it has happened less is enough before a push.
    """
    def leans(subject):
        limits = flight.ROCKS if subject.levelled and push in (*flight.PUSHES, "forward_again") else flight.LEVEL
        return not flight.is_level(subject.pose, limits=limits)

    astray = [subject for subject in subjects if subject.flies() and leans(subject)]
    for subject in astray:
        subject.levelled = True
        server.send(f"say FLIGHTBASE LEVELLED {subject.name} engine={subject.engine} {push}")
        set_upright(server, subject)
    if astray:
        poll(server, subjects, 0.5)


def order(server, subjects, maneuver):
    for subject in subjects:
        server.send(f"voidcraftdev helm {subject.number} {maneuver}")


def fly_group(server, subjects, group):
    """Give the orders of one group of legs, or as many of them as it takes to see that the server cannot keep up."""
    engines = ",".join(str(subject.engine) for subject in subjects)
    for leg in group:
        begins = f"FLIGHTBASE LEG {leg.name} engines={engines}"
        watch = Watch(server, subjects, after=begins)
        server.send(f"say {begins}")
        for subject in subjects:
            server.send(f"voidcraftdev inspect flight {subject.number}")
        for subject in subjects:
            if subject.flies():
                order(server, [subject], flight.told(leg, subject.env))
        if leg.seconds:
            poll(server, subjects, leg.seconds, watch)
            if not all(subject.kept_up(watch.started[subject.engine]) for subject in subjects if subject.ticks):
                return  # what is missing now says that it was spoilt
        else:
            settle(server, subjects, leg.name)


def wait_for_calm(server, subjects, seconds):
    """Let a server that fell behind catch up, for at most this many seconds."""
    limit = time.monotonic() + seconds
    while time.monotonic() < limit:
        for subject in subjects:
            subject.ticks.clear()
        poll(server, subjects, CALM)
        if all(subject.kept_up() for subject in subjects if subject.ticks):
            return


def fly(server, subjects, run, commit, modules):
    lift(server, subjects)
    for subject in subjects:
        if subject.ground:  # nobody is near it any more, and ticking it is most of what the server does
            server.send(subject.ground)
    since, boot = server.mark(), time.strftime("%Y%m%d-%H%M%S", time.gmtime())
    for subject in subjects:
        server.send(f"say FLIGHTBASE SHIP {subject.name} engine={subject.engine} number={subject.number}"
                    f" env={subject.env} run={run}"
                    f" blocks={subject.blocks} commit={commit} modules={modules} boot={boot}"
                    f" programme={flight.orders_digest()}"
                    f"{'' if subject.counted else ' counted=no'}{'' if subject.lifted else ' lifted=no'}")
    expect(server, f"FLIGHTBASE SHIP {subjects[-1].name} ", 30, since, "the server did not name the ships")
    named = [line for line in server.lines[since:] if "FLIGHTBASE SHIP" in line]
    spare, most = AGAIN, len(subjects)  # `most`: how many ships fly at a time
    for group in flight.GROUPS:
        if group[0].name in flight.PUSHES and any(subject.blocks >= LARGE for subject in subjects):
            most = 1
        waiting, tries = list(subjects), 0
        while waiting:
            flying = waiting[:most]
            began = time.monotonic()
            take_up(server, flying)
            set_level(server, flying, group[0].name)
            since = server.mark()
            fly_group(server, flying, group)
            flown = zip(subjects, flight.read_log(named + server.lines[since:], whole=False))
            spoilt = [bad for bad in (flight.spoilt(found, group) for subject, found in flown if subject in flying)
                      if bad]
            if not spoilt:
                waiting, tries = waiting[len(flying):], 0
                continue
            spare -= time.monotonic() - began
            began = time.monotonic()
            order(server, flying, "estop")
            settle(server, flying, group[-1].name)
            wait_for_calm(server, flying, spare)
            spare -= time.monotonic() - began
            if spare <= 0:
                raise Failed(f"flown again for {AGAIN:.0f} s and never on a server that kept up: {spoilt[0]}")
            tries += 1
            if tries % 2 == 0:  # once is somebody else's work on this machine; twice, it is what they do together
                most = (len(flying) + 1) // 2
    for subject in subjects:
        server.send(f"say FLIGHTBASE END {subject.name}")
    if not server.wait(f"FLIGHTBASE END {subjects[-1].name}", 30):
        raise Failed("the server did not reach the end of the flight")


def code():
    """What is being flown: the commit, and the name of the code it builds."""
    def git(*arguments):
        return subprocess.run(["git", *arguments], cwd=ROOT, check=True, capture_output=True, text=True).stdout.strip()
    if git("status", "--porcelain", "--", *flight.FLOWN, "build.gradle", "settings.gradle", "gradle"):
        raise Failed("the mod has uncommitted changes, so no commit names what would be flown")
    return git("rev-parse", "HEAD"), flight.code_of(ROOT)


def beside(out, ships):
    """
    :raises Failed: when flights of other code are kept there, beside which nothing new belongs
    """
    kept = [path for ship in ships for path in sorted((out / "raw").glob(f"{ship}-*-*.csv.gz"))]
    now = code()[1] if kept else None
    for path in kept:
        flown = flight.read_raw(path)
        if flown.ship in ships and not flight.same_code(flown.modules, now):
            raise Failed(f"{path} was flown on code {flown.modules[:12]}, and this checkout is {now[:12]}: give the new"
                         " flights a folder of their own with --out")


def boot(wanted, run, heap, log):
    """Fly every ship wanted that can be built, and return why each of the others could not."""
    commit, modules = code()
    log.unlink(missing_ok=True)
    # The first flights are from before a star could heat a hull and shut her systems down (ADR-0180).
    server = Server(WORLD, log, planet_live.free_port(), [f"-Dvoidcraft.runHeap={heap}", "-Dvoidcraft.environment=off"])
    server.write_properties(fresh=True)
    server.start()
    try:
        expect(server, r"For help, type", 900, 0, "the server did not start")
        ships = list(dict.fromkeys(name for name, _ in wanted))
        subjects, refused = [], []
        for name, env in wanted:
            try:
                subjects.append(spawn(server, name, env, ships.index(name), 900))
            except Failed as bad:
                refused.append(str(bad))
        if not subjects:
            raise Failed("; ".join(refused))
        for subject in subjects:
            identify(server, subject)
        fly(server, subjects, run, commit, modules)
        if server.stop() != 0:
            raise Failed("the server did not exit cleanly")
        return refused
    finally:
        if server.alive():
            server.kill()


def raw_path(out, ship, env, run):
    return out / "raw" / f"{ship}-{flight.ENVIRONMENTS[env]}-{run}.csv.gz"


def missing(out, ships, envs, runs, together):
    """What is still to be flown, a server boot at a time: [(run, [(ship, environment), ...]), ...]."""
    boots = []
    for run in runs:
        wanted = {ship: [env for env in envs if not raw_path(out, ship, env, run).exists()] for ship in ships}
        left = [ship for ship in ships if wanted[ship] and ship not in ALONE]
        for n in range(0, len(left), together):
            flights = [[(ship, env) for ship in left[n:n + together] if env in wanted[ship]] for env in envs]
            if sum(map(len, flights)) <= STANDING:
                flights = [sum(flights, [])]
            boots += [(run, each) for each in flights if each]
        for ship in ships:
            each = ALONE[ship][0] if ship in ALONE else 1
            hers = [(ship, env) for env in wanted[ship] if ship in ALONE]
            boots += [(run, hers[n:n + each]) for n in range(0, len(hers), each)]
    return boots


def keep(out, flights):
    """Keep the samples of each flight that gives every measurement, and return what is wrong with the others."""
    (out / "raw").mkdir(parents=True, exist_ok=True)
    refused = []
    for found in flights:
        path = raw_path(out, found.ship, found.env, found.run)
        if path.exists():
            raise Failed(f"{path} is already there; name another run, or move it away")
        try:
            flight.measure(found)
        except flight.BadRecording as bad:
            refused.append(str(bad))
        else:
            flight.write_raw(path, found)
    return refused


def recordings(out, scatter=None):
    """One recording a ship from every flight kept there, each with the scatter of all of them.

    :param scatter: a folder of recordings whose repeats count as well
    """
    flown = {}
    for path in sorted((out / "raw").glob("*.csv.gz")):
        found = flight.read_raw(path)
        flown.setdefault(found.ship, []).append((path, found))
    made = [flight.recording(ship, [found for _, found in flights], [
        {"raw": path.relative_to(out).as_posix(), "sha256": hashlib.sha256(path.read_bytes()).hexdigest(),
         "modules": found.modules,
         "ticks_a_second": flight.ticks_a_second(found), "flown_again": list(found.again),
         "set_level_for": list(found.levelled)} for path, found in flights], least=1)
        for ship, flights in flown.items()]
    flight.pool_tolerances(made, [flight.load(path) for path in sorted(scatter.glob("*.json"))] if scatter else ())
    return [flight.check(each) for each in made]


def write(out, scatter=None):
    """Turn every kept flight into one recording a ship, and return the ships written."""
    made = recordings(out, scatter)
    for path in sorted(out.glob("*.json")):
        if path.stem not in {each["ship"] for each in made}:
            raise Failed(f"{path} has no samples in {out / 'raw'} that it follows from: delete it, or bring them back")
    for each in made:
        text = json.dumps(each, indent=1, allow_nan=False)
        (out / f"{each['ship']}.json").write_text(text + "\n", encoding="utf-8", newline="\n")
    return [each["ship"] for each in made]


COLUMNS = ("ship", "where", "flights", "mass t", "blocks", "forward m/s^2", "reverse m/s^2", "port / starboard m/s^2",
           "up / down m/s^2", "m/s after 8 s", "yaw deg/s (s to 90%)", "pitch deg/s (s to 90%)",
           "roll deg/s (s to 90%)", "hover drift m", "All Stop", "Emergency Stop")


def table(made):
    """The README's table: the mean of the repeats, in the order the ships are recorded."""
    rows = ["| " + " | ".join(COLUMNS) + " |", "|" + "---|" * len(COLUMNS)]
    seconds = {leg.name: leg.seconds for leg in flight.PROGRAMME}
    for each in sorted(made, key=lambda each: SHIPS.index(each["ship"])):
        for env, here in sorted(each["environments"].items()):
            mean = {name: m["mean"] for name, m in here["measurements"].items()}

            def said(*names, digits=2):
                return " / ".join(f"{mean[name]:.{digits}f}" if name in mean else "-" for name in names)

            def turn(way):
                late = f" ({said(way + '.time_to_rate', digits=1)})" if way + ".time_to_rate" in mean else ""
                return said(way + ".rate", digits=1) + late

            def stop(way):
                if f"{way}_time" in mean:
                    return f"{mean[way + '_time']:.1f} s, {mean[way + '_distance']:.0f} m"
                if f"{way}_speed_left" in mean:
                    return f"still {mean[way + '_speed_left']:.1f} m/s after {seconds[way.replace('.', '_')]} s"
                return "-"

            row = [each["ship"] + ("" if flight.keeps_level(here) else " (1)"), env, f"{len(here['boots'])}",
                   f"{mean['mass'] / 1000:,.0f}",
                   f"{mean['blocks']:,.0f}" + ("" if here["blocks_counted"] else " laid")]
            if "hover.drift" in mean:
                row += [said("forward.acceleration") if "forward.acceleration" in mean else "tumbles",
                        said("reverse.acceleration"), said("port.acceleration", "starboard.acceleration"),
                        said("up.acceleration", "down.acceleration"), said("forward.speed", digits=1),
                        turn("yaw_left"), turn("pitch_up"), turn("roll_left"), said("hover.drift"),
                        stop("forward.all_stop"), stop("forward.emergency_stop")]
            else:
                row += ["does not lift off" if mean["answers_helm"] else "no engines"] + ["-"] * (len(COLUMNS) - 6)
            rows.append("| " + " | ".join(row) + " |")
    return "\n".join(rows)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("what", choices=("fly", "write", "table"))
    parser.add_argument("--ships", nargs="+", default=SHIPS)
    parser.add_argument("--runs", nargs="+", type=int, default=[1, 2])
    parser.add_argument("--envs", nargs="+", default=list(PLACES), choices=PLACES)
    parser.add_argument("--together", type=int, default=3, choices=range(1, 7), help="ships on one server, a dimension"
                        " at a time where both would be more than it holds; some hulls always fly alone")
    parser.add_argument("--boots", type=int, default=0, help="stop after this many servers; 0 records everything")
    parser.add_argument("--heap", help=f"of each server; without it what its ships need, {HEAP} for most")
    parser.add_argument("--out", type=pathlib.Path, default=OUT)
    parser.add_argument("--scatter", type=pathlib.Path, help="with write: recordings, such as the baseline, whose"
                        " repeats say how much a ship scatters that was flown only once in --out")
    parser.add_argument("--logs", type=pathlib.Path, default=ROOT / "build/ship-flight")
    options = parser.parse_args()
    try:
        if options.what == "write":
            print("wrote " + ", ".join(write(options.out, options.scatter)))
            return 0
        if options.what == "table":
            print(table(recordings(options.out)))
            return 0
        beside(options.out, options.ships)
        boots = missing(options.out, options.ships, options.envs, options.runs, options.together)
        if not boots:
            print(f"nothing to fly: {options.out} holds every flight asked for")
        refused = []
        for run, wanted in boots[:options.boots or None]:
            names = "-".join(dict.fromkeys(ship for ship, _ in wanted))
            where = {flight.ENVIRONMENTS[env] for _, env in wanted}
            log = options.logs / "-".join([names, *(where if len(where) == 1 else ()), f"{run}.log"])
            started = time.time()
            heap = options.heap or ALONE.get(wanted[0][0], (0, HEAP))[1]
            refused += boot(wanted, run, heap, log)
            refused += keep(options.out, flight.read_log(log.read_text(encoding="utf-8").splitlines()))
            print(f"run {run} of {names}: {len(wanted)} flights, {time.time() - started:.0f} s", flush=True)
        for each in refused:
            print(f"REFUSED: {each}", file=sys.stderr)
        left = missing(options.out, options.ships, options.envs, options.runs, options.together)
        print(f"{sum(len(wanted) for _, wanted in left)} flights left")
        return 1 if refused else 0
    except (Failed, flight.BadRecording) as bad:
        print(f"FAIL: {bad}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
