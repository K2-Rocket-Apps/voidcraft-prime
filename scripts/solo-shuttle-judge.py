#!/usr/bin/env python3
"""Judges scripts/solo-shuttle-smoke.sh from the server's own output, PASS or FAIL per assertion.

Usage: solo-shuttle-judge.py <server.log> <state.txt> <summary.txt>

The server log is split into beats on the smoke's `say SOLO-<beat>` markers; each assertion reads the lines of the
beats it names. The pilot's own client is read only where the claim is about what that client saw or did (that it
rides the seat, how many ticks standing up took, the forward shield face its systems report shows): every outcome is
read from the server.
"""
import math
import re
import sys

server_log, state_file, summary_file = sys.argv[1:4]
lines = open(server_log, encoding="utf-8", errors="replace").read().splitlines()
state = open(state_file, encoding="utf-8", errors="replace").read().splitlines()
results = []


def check(ok, what):
    results.append(("PASS " if ok else "FAIL ") + what)


MARK = re.compile(r"\[Server\] SOLO-(\S+)$")
beats = {}
order = []
current = "setup"
for line in lines:
    m = MARK.search(line)
    if m:
        current = m.group(1)
        if current not in beats:
            order.append(current)
        beats.setdefault(current, [])
        continue
    beats.setdefault(current, []).append(line)


def beat(name):
    return beats.get(name, [])


def span(first, last):
    """Every line from beat `first` up to, not including, beat `last`."""
    out = []
    inside = False
    for name in order:
        if name == first:
            inside = True
        if name == last:
            break
        if inside:
            out.extend(beats[name])
    return out


def has(chunk, pattern):
    return any(re.search(pattern, line) for line in chunk)


def pilot_in(name, pattern):
    """The pilot's "done" lines the smoke kept while beat `name` ran, that match a pattern."""
    out = []
    inside = False
    for line in state:
        if line.startswith("BEAT "):
            inside = line[5:] == name
            continue
        if inside and re.search(pattern, line):
            out.append(line)
    return out


ship = next((line.split("=", 1)[1] for line in state if line.startswith("SHIP=")), None)
client_ship = next((line.split("=", 1)[1] for line in state if line.startswith("CLIENT_SHIP=")), None)
found = next((line for line in state if "done found ship=" in line), "")
check(bool(ship) and "level=voidcraft:space" in found,
      f"scenario solo built the Halcyon in voidcraft:space and the pilot's client found her Conn seat ({found[-80:]})")
check(any(re.search(rf"ship#{ship}\b", line) for line in beat("SHIPS")) if ship else False,
      f"the server's own ship list names the client's Halcyon, ship {ship}")
for problem in ("PILOT-TIMEOUT", "NO-CLIENT", "NO-HALCYON"):
    stuck = [name for name in order if problem in name]
    check(not stuck, f"no {problem.lower().replace('-', ' ')} ({', '.join(stuck) or 'none'})")

CONN_STATION = re.compile(r"StationLine\[stationId=(\d+), role=voidcraft:conn, .*holders=(\d+), "
                          r"leaseId=Optional(?:\[(\d+)\]|\.empty), holderActor=Optional(?:\[(-?\d+)\]|\.empty)")
CONN_SEAT = re.compile(r"SeatLine\[sessionId=(-?\d+), .*actor=(-?\d+), stationId=(\d+), role=voidcraft:conn, "
                       r"state=OPEN, .*leaseId=Optional(?:\[(\d+)\]|\.empty)")
pilot_actor = None


def station(name, *, leased, seated=None):
    """Her Conn station as `inspect station` printed it in one beat.

    Leased means the station line names one holder, a lease and a holder actor, and an open Conn seat session of
    that same actor holds that same lease on that station; once the pilot's actor is known (from the first leased
    beat) it must be his. Free means the station line names no holder, no lease and no actor.
    """
    global pilot_actor
    chunk = beat(name)
    stations = [m for m in (CONN_STATION.search(line) for line in chunk) if m]
    seats = [m for m in (CONN_SEAT.search(line) for line in chunk) if m]
    if not has(chunk, r"stations: bound=") or len(stations) != 1:
        return False
    st = stations[0]
    if leased:
        if st.group(2) != "1" or st.group(3) is None or st.group(4) is None:
            return False
        holder = st.group(4)
        if pilot_actor is not None and holder != pilot_actor:
            return False
        ok = any(m.group(2) == holder and m.group(3) == st.group(1) and m.group(4) == st.group(3) for m in seats)
        if ok and pilot_actor is None:
            pilot_actor = holder
    else:
        ok = st.group(2) == "0" and st.group(3) is None and st.group(4) is None
    if seated is not None:
        ok = ok and bool(seats) == seated
    return ok


# --- seat --------------------------------------------------------------------------------------------------------
check(station("SEAT-BEFORE", leased=False, seated=False), "before sitting, nobody holds her Conn station")
check(has(span("SEAT-BEFORE", "SEATED"), r"Pilot sat in the conn seat"),
      "right-clicking the seat sat the pilot (the server's seat log)")
check(station("SEATED", leased=True),
      f"seated, the pilot's session holds the Conn station's lease (station holder = seat actor {pilot_actor})")
sat = pilot_in("SEAT-BEFORE", r"done use")
check(bool(sat) and "riding=true" in sat[0], f"the pilot's client rides the seat ({sat[0][-40:] if sat else 'none'})")

# --- the fourteen axes ---------------------------------------------------------------------------------------------
STICK = re.compile(r"1 helm: status=\S+ token=(\S+) holder=(\S+) stick:t=\(([-0-9.]+),([-0-9.]+),([-0-9.]+)\)"
                   r":r=\(([-0-9.]+),([-0-9.]+),([-0-9.]+)\)")
POSE = re.compile(r"9 pose: at \(.*?\) heading ([-0-9.]+) pitch .*?\| v \(([-+0-9.]+), ([-+0-9.]+), ([-+0-9.]+)\) m/s"
                  r" \| omega ship \(pitch ([-+0-9.]+), yaw ([-+0-9.]+), roll ([-+0-9.]+)\)")
ATTITUDE = re.compile(r"9 pose: .*? heading ([-0-9.]+) pitch ([-+0-9.]+) roll ([-+0-9.]+) deg")
# name: (stick slot 0-5 = tx ty tz pitch yaw roll, the Helm's own sign for that key (HelmManeuvers: bow up is a
# negative turn about +X, yaw to port positive, roll to port negative), and for a turn the attitude angle that must
# move and which way: pitch is the bow's elevation (up raises it), heading is the compass bearing of the bow (0 south,
# 90 west; a turn to port, toward +X, lowers it), roll is how far her port side has risen (a roll to port lowers it).
# The seat's own keys (ADR-0130 Amendment 1: the keys fly, the mouse looks; no key strafes or thrusts, which is the
# throttle's), then the Helm's attitude keys, which fly her from the seat too.
AXES = {
    "up": (1, 1, None), "down": (1, -1, None),
    "pitch-up": (3, -1, ("pitch", 1)), "pitch-down": (3, 1, ("pitch", -1)),
    "yaw-port": (4, 1, ("heading", -1)), "yaw-starboard": (4, -1, ("heading", 1)),
    "roll-port": (5, -1, ("roll", -1)), "roll-starboard": (5, 1, ("roll", 1)),
    "pitch-up-arrow": (3, -1, ("pitch", 1)), "pitch-down-arrow": (3, 1, ("pitch", -1)),
    "yaw-port-arrow": (4, 1, ("heading", -1)), "yaw-starboard-arrow": (4, -1, ("heading", 1)),
    "roll-port-z": (5, -1, ("roll", -1)), "roll-starboard-c": (5, 1, ("roll", 1)),
}


def attitude(name):
    m = next((ATTITUDE.search(line) for line in beat(name) if ATTITUDE.search(line)), None)
    return None if m is None else {"heading": float(m.group(1)), "pitch": float(m.group(2)),
                                   "roll": float(m.group(3))}


def angle_change(before, after, angle):
    change = after[angle] - before[angle]
    if angle == "heading":
        change = (change + 180.0) % 360.0 - 180.0
    return change


def flight(name):
    chunk = beat(name)
    stick = next((STICK.search(line) for line in chunk if STICK.search(line)), None)
    pose = next((POSE.search(line) for line in chunk if POSE.search(line)), None)
    return stick, pose


def ship_velocity(pose):
    """World velocity into her own frame by her heading (she is held level by her hover assist)."""
    heading = math.radians(float(pose.group(1)))
    vx, vy, vz = (float(pose.group(i)) for i in (2, 3, 4))
    bow = (-math.sin(heading), math.cos(heading))
    port = (math.cos(heading), math.sin(heading))
    return (vx * port[0] + vz * port[1], vy, vx * bow[0] + vz * bow[1])


for name, (slot, sign, turn) in AXES.items():
    a_stick, a_pose = flight(f"AXIS-{name}-A")
    b_stick, b_pose = flight(f"AXIS-{name}-B")
    held = []
    for stick in (a_stick, b_stick):
        if stick is None:
            held.append(False)
            continue
        axes = [float(stick.group(i)) for i in range(3, 9)]
        others = [abs(v) for i, v in enumerate(axes) if i != slot]
        held.append(stick.group(2) not in ("none", "Optional.empty") and abs(axes[slot] - sign) < 0.002
                    and max(others) < 0.002)
    engine = [line for line in beat(f"AXIS-{name}-A") + beat(f"AXIS-{name}-B") if "6 physics consumed:" in line]
    check(bool(engine) and all("applied=true" in line for line in engine)
          and all(re.search(rf"engineShip={client_ship}\b", line) for line in engine),
          f"{name}: the physics thread applied her frame to Valkyrien Skies' ship {client_ship}, the one the client "
          f"rides")
    check(all(held), f"{name}: while the key is held, the Helm's stick is full {'+' if sign > 0 else '-'} on that "
                     f"axis alone, under the pilot's lease ({a_stick.group(0)[-60:] if a_stick else 'no line'})")
    if a_pose is None or b_pose is None:
        check(False, f"{name}: her pose was read twice while the key was held")
        continue
    if slot < 3:
        before, after = ship_velocity(a_pose)[slot], ship_velocity(b_pose)[slot]
        change = (after - before) * sign
        check(change > 0.02, f"{name}: her velocity on that axis grew the way the key says "
                             f"({before:+.3f} -> {after:+.3f} m/s)")
    else:
        # A turn is judged on her attitude, read before the key went down and twice while it is held, not on a rate
        # sign (a rate's sign convention is exactly what the review found inverted): the angle must have moved the way
        # the key says by more than half a degree at either reading. Her hover assist levels pitch and roll back while
        # the key is still held, so the larger of the two moves is the one judged.
        angle, way = turn
        zero = attitude(f"AXIS-{name}")
        a_att, b_att = attitude(f"AXIS-{name}-A"), attitude(f"AXIS-{name}-B")
        if zero is None or a_att is None or b_att is None:
            check(False, f"{name}: her attitude was read before and while the key was held")
            continue
        moved = [angle_change(zero, reading, angle) for reading in (a_att, b_att)]
        check(max(m * way for m in moved) > 0.5,
              f"{name}: her {angle} moved the way the key says ({zero[angle]:+.2f} -> {a_att[angle]:+.2f}, "
              f"{b_att[angle]:+.2f} deg)")

# --- throttle, pips, shields -------------------------------------------------------------------------------------
LEVER = re.compile(r"1a nav: lever=([0-9.]+)% .* power=(E\d+ S\d+ W\d+)")


def nav(name):
    return next((LEVER.search(line) for line in beat(name) if LEVER.search(line)), None)


t0, t1, t2 = nav("THROTTLE-0"), nav("THROTTLE-1"), nav("THROTTLE-2")
if t0 and t1 and t2:
    l0, l1, l2 = (float(t.group(1)) for t in (t0, t1, t2))
    check((l1 < l0 or l0 == 0.0) and l2 > l1, f"F twice then R moved her throttle lever down and up "
                                              f"({l0}% -> {l1}% -> {l2}%)")
else:
    check(False, "the throttle lever was read three times")
engines, balance = nav("PIPS-ENGINES"), nav("PIPS-BALANCE")
check(bool(engines) and engines.group(2).startswith("E8 "),
      f"F6 put eight pips on her engines ({engines.group(2) if engines else 'no line'})")
check(bool(balance) and balance.group(2) == "E4 S4 W4",
      f"F9 balanced her pips ({balance.group(2) if balance else 'no line'})")
shield_buttons = [line for line in beat("SHIELDS") if re.search(r"Pilot at the conn seat sent Button\[page=ENGINEERING", line)]
# ShieldRegion order; Engineering's allocation keys are 50 + 2 x region (low), +1 for high.
REGIONS = ["FORWARD", "AFT", "PORT", "STARBOARD", "DORSAL", "VENTRAL"]
armed = {m.group(1) for m in (re.search(r"\b([A-Z]+):charge=.*:emitters=[1-9]", line) for line in beat("HIT-BEFORE"))
         if m and m.group(1) in REGIONS}
expected = sorted(50 + 2 * REGIONS.index(face) + (1 if face == "FORWARD" else 0) for face in armed)
sent = sorted(int(re.search(r"button=(\d+)", line).group(1)) for line in shield_buttons)
check(bool(armed) and sent == expected,
      f"keypad 8 raised her forward face and lowered every other face with an emitter, one request each "
      f"(buttons {sent}, expected {expected})")
check(not has(span("SHIELDS", "END"), r"shield\.set_allocation/(REFUSED|REJECTED)|shield\.set_allocation .* was "
                                      r"(REFUSED|REJECTED)"),
      "the command pipeline refused none of them")

# --- lock, fire, torpedo -----------------------------------------------------------------------------------------
ships = [m for line in beat("SHIPS") for m in re.findall(r"ship#(\d+)@", line)]
drone = next((other for other in ships if other != ship), None)
locked = [line for line in span("LOCK", "FIRE")
          if re.search(rf"lock seat={pilot_actor} target={drone} .*->LOCKED cause=", line)] if drone else []
check(bool(locked), f"the seat's designation key locked the drone: the pilot's seat {pilot_actor} on ship {drone} "
                    f"({locked[0][-70:] if locked else 'no LOCKED transition for that seat and target'})")
# SalvoCount, in declaration order.
COUNTS = ["FIRED", "HIT", "NOT_BEARING", "COOLING", "RELOADING", "NO_POWER", "OWN_HULL", "OFFLINE", "HELD",
          "NO_TARGET", "OUT_OF_RANGE"]
ROW = re.compile(r"Bank\[bank=WeaponBank\[family=(\w+), sector=(\w+)\], counts=\[([0-9, ]+)\]\]")


def fired(chunk, families, selector):
    """The most of one family's mounts a salvo of the pilot's with that selector fired."""
    total = 0
    for line in chunk:
        if f"bank fire result for Pilot on ship {ship}:" not in line or f"selector=Optional[{selector}]" not in line:
            continue
        for family, _sector, counts in ROW.findall(line):
            if family in families:
                total = max(total, dict(zip(COUNTS, [int(v) for v in counts.split(",")]))["FIRED"])
    return total


bank = fired(span("FIRE", "TORPEDO"), {"PHASER", "BEAM"}, "AllBearing[]")
check(bank >= 1, f"the left mouse button fired everything bearing, phasers answered on the fire-result log "
                 f"({bank} fired)")
torpedo = fired(span("TORPEDO", "HIT-BEFORE"), {"LAUNCHER"}, "Family[family=LAUNCHER]")
check(torpedo >= 1, f"the right mouse button launched a torpedo salvo ({torpedo} launched)")

# --- the hit -----------------------------------------------------------------------------------------------------
FACE = re.compile(r"FORWARD:charge=([0-9.]+)/([0-9.]+)")


def forward(name):
    return next((float(FACE.search(line).group(1)) for line in beat(name) if FACE.search(line)), None)


before, after = forward("HIT-BEFORE"), forward("HIT-AFTER")
check(before is not None and after is not None and after < before,
      f"one impact off her nose drained her forward face on the server ({before} -> {after})")
check(has(beat("HIT-BEFORE"), r"shield: revision=\d+ lastHit=none")
      and has(beat("HIT-AFTER"), rf"lastHit=ShieldHitResult\[ship=ship#{ship}@\d+, region=FORWARD,.*causeRef=devcommand"),
      "her shield's last hit is the console's one, struck on her forward face")


def client_forward(name):
    seen = [re.search(r" FORWARD=(\d+)", line) for line in pilot_in(name, r"done status")]
    return next((int(m.group(1)) for m in seen if m), None)


seen_before, seen_after = client_forward("HIT-BEFORE"), client_forward("HIT-AFTER")
check(seen_before is not None and seen_after is not None and seen_after < seen_before,
      f"the pilot's own client saw the forward face drop ({seen_before} -> {seen_after} permille)")

# --- release and take --------------------------------------------------------------------------------------------
check(has(span("RELEASE", "RELEASED"), r"Pilot released control and stays seated"), "Backspace held released control")
check(station("RELEASED", leased=False), "released, nobody holds her Conn station's lease")
released = pilot_in("RELEASED", r"done status")
check(bool(released) and "riding=true" in released[0],
      f"released, the pilot still rides the seat ({released[0][-60:] if released else 'no status'})")
check(station("TAKEN", leased=True), "a tap of Backspace took the Conn station back")

# --- blackout, stand ---------------------------------------------------------------------------------------------
dark = pilot_in("BLACKOUT", r"done status.* generation=0")
check(bool(dark), "with her cores and battery cut out, her systems report says she generates nothing")
stood = pilot_in("STAND", r"done stood=")
ticks = int(re.search(r"after (\d+) ticks", stood[0]).group(1)) if stood else 99
check(bool(stood) and "stood=true" in stood[0] and ticks <= 20,
      f"holding Sneak stood the pilot up within 20 ticks of a dead ship ({stood[0][-40:] if stood else 'none'})")
check(has(span("STAND", "STOOD"), r"Pilot stood up: stood up"), "the server stood him up on the seat channel's request")
check(station("STOOD", leased=False, seated=False), "stood up, the station is free and no seat session is left")

# --- the other ways a seat ends ----------------------------------------------------------------------------------
check(station("RESIT", leased=True), "he sat again with her plant still dead, and holds the station")
check(has(span("DIMENSION", "DIMENSION-AFTER"), r"Pilot left the seat: left the level"),
      "a teleport to the overworld ended the seat")
check(station("DIMENSION-AFTER", leased=False, seated=False), "after the dimension change the station is free")
check(station("RESIT-2", leased=True), "back aboard, he sat again")
check(has(span("DEATH", "DEATH-AFTER"), r"Pilot left the seat: died"), "death ended the seat")
check(station("DEATH-AFTER", leased=False, seated=False), "after his death the station is free")
check(station("RESIT-3", leased=True), "respawned and back aboard, he sat again")
check(has(span("KICK", "KICK-AFTER"), r"Pilot stood up: disconnected"), "a disconnect stood him up")
check(station("KICK-AFTER", leased=False, seated=False), "after the disconnect the station is free")
check(has(lines, r"All dimensions are saved") and not has(lines, r"This crash report has been saved|Crash report saved"),
      "the server saved every dimension and stopped, with no crash report")

failed = [line for line in results if line.startswith("FAIL")]
summary = "\n".join(results) + f"\n\n{len(results) - len(failed)} of {len(results)} assertions passed\n"
open(summary_file, "w").write(summary)
print(summary)
sys.exit(1 if failed else 0)
