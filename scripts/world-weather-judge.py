#!/usr/bin/env python3
"""Judges scripts/world-weather-smoke.sh from its two server logs and its client log: PASS/FAIL per assertion."""

import os
import re
import sys

report = sys.argv[1]
FAILED = []


def read(name):
    with open(os.path.join(report, name), encoding="utf-8", errors="replace") as file:
        return file.read()


servers = read("server-first.log") + read("server-second.log")
client = read("client.log")


def check(ok, what):
    print(f"{'PASS' if ok else 'FAIL'}: {what}")
    if not ok:
        FAILED.append(what)


def witness(kind, tag):
    """The witness's fields for one line, or none when the step did not happen."""
    found = re.search(rf"WX-WITNESS \d+ {kind} {re.escape(tag)} (.*)", client)
    return dict(re.findall(r"(\w+)=(\S+)", found.group(1))) if found else {}


def number(fields, name):
    return float(fields[name]) if name in fields else None


def snow(tag):
    """How many snow layers the server took off the box, or none when it did not answer."""
    at = servers.find(f"WX MARK snow-{tag}\n")
    if at < 0:
        return None
    found = re.search(r"Successfully filled (\d+) block|No blocks were filled|not loaded|WX MARK", servers[at + 20:])
    if not found:
        return None
    if found.group(1):
        return int(found.group(1))
    return 0 if found.group(0) == "No blocks were filled" else None


def raining(tag, world):
    if f"WX ASKED {tag} {world}" not in servers:
        return None
    return f"WX RAINING {tag} {world}" in servers


def height(tag):
    found = re.findall(rf"WX HEIGHT {tag} (-?\d+)", servers)
    return int(found[-1]) if found else None


def told(mark):
    """The numbers the server read off the player after a mark: ticks of fire left, and their height."""
    answers = servers.partition(f"WX MARK {mark}\n")[2].partition("WX MARK")[0]
    return [float(value) for value in re.findall(r"has the following entity data: (-?[0-9.]+)", answers)]


print("## Earth's weather stays on Earth")
earth = witness("RAIN", "leak-earth")
check(number(earth, "maxRain") == 1.0 and number(earth, "maxThunder") == 1.0 and number(earth, "rainNow") == 0.0,
      f"a client on Earth sees Earth's storm come and go ({earth})")
for tag, world in (("luna", "voidcraft:luna"), ("nether", "minecraft:the_nether"), ("space", "voidcraft:space")):
    seen = witness("RAIN", f"leak-{tag}")
    check(seen.get("dimension") == world and number(seen, "maxRain") == 0.0 and number(seen, "maxThunder") == 0.0,
          f"a client in {world} sees none of it: rain level at most {seen.get('maxRain')}, thunder at most "
          f"{seen.get('maxThunder')}")
check(raining("toggled", "minecraft:overworld") is True and raining("toggled", "voidcraft:luna") is False,
      f"with a storm over Earth the server says it rains on Earth ({raining('toggled', 'minecraft:overworld')}) and not "
      f"on Luna ({raining('toggled', 'voidcraft:luna')})")

print("## Luna's and Mars's skies")
for world in ("luna", "mars"):
    sky = witness("SKY", world)
    check(sky.get("clouds") == "NaN", f"no clouds over {world} (cloud height {sky.get('clouds')})")
    check(sky.get("sunrise") == "false", f"no sunrise colours on {world} ({sky.get('sunrise')})")
    moon = number(witness("LIT", f"{world}-midnight"), "centre")
    check(moon is not None and moon < 0.01, f"Earth's moon is not overhead at midnight on {world} (lit part {moon})")

suns = [number(witness("LIT", f"{world}-sun"), "pixels") for world in ("luna", "mars")]
size = (suns[1] / suns[0]) ** 0.5 if None not in suns and suns[0] > 0 else None
check(size is not None and abs(size - 1 / 1.524) < 0.03,
      f"the Sun over Mars is two thirds as wide as over Luna ({size and round(size, 3)}; lit pixels {suns})")

print("## Rain and snow by height over Earth")
for y in (250, 300):
    moved = number(witness("MOTION", f"climb-{y}"), "changed")
    check(moved is not None and moved > 0.001, f"it falls at y {y} (pixels that moved: {moved})")
for y in (400, 450, 500, 5000):
    fields = witness("MOTION", f"climb-{y}")
    moved = number(fields, "changed")
    check(moved is not None and number(fields, "rain") == 1.0 and moved <= 0.00001,
          f"nothing falls at y {y}, though it rains below (pixels that moved: {moved})")
low = number(witness("RAIN", "splash-250"), "maxParticles")
high = number(witness("RAIN", "splash-450"), "maxParticles")
check(low is not None and low > 0, f"rain splashes on a ship's deck at y 250 (most splashes at once: {low})")
check(high == 0, f"nothing splashes on her deck at y 450 (most splashes at once: {high})")
for y, wet in ((480, False), (280, True)):
    lit, after = told(f"lit-{y}"), told(f"burn-{y}")
    there = len(lit) == 1 and lit[0] > 200 and len(after) == 2 and (after[1] < 300 if wet else after[1] > 400)
    check(there and (after[0] <= 0 if wet else after[0] > 100),
          f"a burning player {'is put out by the rain' if wet else 'burns on, above the rain,'} from y {y} "
          f"(ticks of fire before: {lit}; after, and height: {after})")

print("## Snow blocks")
settled = snow("ship-low")
check(settled is not None and settled > 0, f"snow settles on a ship at y 200 over snowy land ({settled} layers)")
settled = snow("ship-high")
check(settled == 0 and snow("ship-high-before") is not None and (height("ship-high") or 0) > 600,
      f"none settles on her at y {height('ship-high')}, above the weather ({settled} layers)")
check(raining("before-restart", "minecraft:overworld") is True and raining("after-restart", "minecraft:overworld") is True,
      "it still rains on Earth after a restart in the rain")
for world in ("space", "luna", "mars"):
    check(raining("after-restart", f"voidcraft:{world}") is False,
          f"the restarted server says it does not rain in {world} ({raining('after-restart', f'voidcraft:{world}')})")
    seen = witness("RAIN", f"{world}-in-rain")
    check(number(seen, "maxRain") == 0.0, f"a client there sees none (rain level at most {seen.get('maxRain')})")
settled = snow("space-ship")
check(settled == 0 and (height("space-ship") or 0) > 400,
      f"no snow on a ship at y {height('space-ship')} in space ({settled} layers)")
for tag, where in (("space-roof", "world blocks at y 500 in space"), ("luna-roof", "Luna"), ("mars-roof", "Mars")):
    settled = snow(tag)
    check(settled == 0, f"no snow on {where} ({settled} layers)")

print("## Dust in rooms")
# Dust at rest is faint. This is what shows that the rooms' zeros below are no dust, and not dust too faint to count.
pixels = number(witness("SPECKS", "open-space"), "pixels")
check(pixels is not None and 20 <= pixels <= 2000,
      f"motes are drawn in open space, before a black wall (lit pixels {pixels})")
for tag, what in (("hull-room", "a ship's room"), ("block-room", "a room of world blocks")):
    pixels = [number(witness("SPECKS", f"{tag}-{yaw}"), "pixels") for yaw in (0, 90, 180, 270)]
    check(None not in pixels and sum(pixels) == 0, f"no mote is drawn in {what} in space (lit pixels {pixels})")

timeouts = re.findall(r"WX TIMEOUT .*", servers)
check(not timeouts and "WX MARK done" in servers, f"every step ran ({timeouts or 'no step timed out'})")
print(f"{len(FAILED)} failed")
sys.exit(1 if FAILED else 0)
