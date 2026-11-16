# Issue #39: live acceptance of the planet transition prototype

[ADR-0163](../../../docs/decisions/0163-planet-orbit-and-surface-transitions.md) is the decision; this directory is its
live evidence. `scripts/planet-transition-smoke.py` drives a dedicated server (and, for the round trip, two real
clients under Xvfb), and `scripts/planet-transition-judge.py` decides every assertion from the raw server log, the
server's own command replies and each client's witness lines. Nothing is decided from a summary the rig wrote.

## Run

Java 17, Python 3, Xvfb. Run nothing else under Gradle meanwhile: the client witness
(`PlanetClientWitness.java.txt`) is copied into `voidcraft-adapter-vs-client` for the run and removed on exit.

```bash
python3 scripts/planet-transition-smoke.py --round-trip
```

```bash
python3 scripts/planet-transition-judge.py round-trip
```

```bash
python3 scripts/planet-transition-smoke.py --fault-matrix
```

```bash
python3 scripts/planet-transition-judge.py fault-matrix
```

```bash
python3 scripts/planet-transition-smoke.py --boot-guard
```

```bash
python3 scripts/planet-transition-judge.py boot-guard
```

Evidence lands in `build/reports/runtime/planet-transition/` (`rig.txt`, `server.log`, `client-PlanetA.log`,
`client-PlanetB.log`, `faults.log`, `guard.log`).

## The fixture

A 7×7 plate assembled in `voidcraft:space` becomes a two-deck hull of 119 blocks in four shipyard columns: deck 1
carries a reactor core, a conduit run with a breaker, power storage and a consumer (one power network: 1,024 W
generation, 8 W demand) and a chest of 13 diamonds; four pillars carry deck 2, which has a chest of 5 iron ingots.
PlanetA holds 7 emeralds and PlanetB 5 gold ingots. The space leg is entered with `planet park` (Earth moves 7.8 km/s
through the space dimension, so no hull flies there under thrust; that is #41) and the crew boards with `planet board`;
a crewed hull is never moved by the fixture (a client standing aboard drags its own player by a teleport).

## Round trip with two clients (`--round-trip`)

Round 1: both players aboard, parked above Earth's `+Y` face with a pilot velocity of (0, −30, 0) m/s and 0.02 rad/s;
captured in upper orbit (one native move into the Overworld), stepped down through the atmosphere band, landed by
ordinary physics on terrain, boarded, climbed past 46,528 m and released (one native move back into space at Earth's
pose at that tick). Round 2: B is left behind in space for the descent, then stands on the surface beside the landed
hull for the ascent; A logs out aboard on the surface, the hull ascends without her, and when A logs back in she is
placed aboard in space from the durable crew record.

The judge asserts, among 57 checks: four crossings ended `DESTINATION`, by exactly four native moves; for each, the
engine's dimension and an independent census of both worlds' shipyard cells agree (119 blocks at the destination, none
at the source), and the component, power and cargo digests match the fenced checkpoint; the linear and angular
velocity survive each move; one ship and one identity throughout; 13 diamonds and 5 iron ingots in exactly one world at
every census; both players' inventories unchanged; the four region-feedback lines; two touchdowns; neither client ever
held the hull twice or logged a duplicate ship create; each client's own dimension sequence; and A placed aboard on
rejoin.

**Result: see "Recorded runs" below.**

## Fault matrix (`--fault-matrix`)

Headless. At each point the transfer is held there by `-Dvoidcraft.planet.faultPause=<point>` (developer flag only),
the server is killed with `SIGKILL`, booted again, and the judge requires: recovery proved one owner (or, for a
half-saved world, quarantined it and the next boot was refused), exactly one hull, and the cargo exactly once. Points:
`ADMITTED`, `PREPARING`, `FENCED`, `CHECKPOINTING`, `INTENT_DURABLE`, `INVOKING` (before the native move),
`RECONCILING` (after it, before any save), `DESTINATION_READY`, `SAVED` (after the scoped save, before the receipt),
`TERMINAL`, and `SAVE_PARTIAL` (between the scoped save's two levels).

## Boot guard (`--boot-guard`)

A corrupt journal and a well-formed journal of a newer schema each keep the world from opening
(`VOIDCRAFT_PLANET_STARTUP_REFUSED`) and are left byte for byte.

## What the live runs found and fixed

Every one of these passed the unit tests and was found only by running the real stack:

| Found | Fix |
|---|---|
| The ordinary promotion gate also refused the transfer's own resume | the transfer resumes through its own rebuilt-index gate |
| The space clearance check was inverted; refused crossings re-admitted every tick | fixed; a refused or completed crossing ends the approach |
| VS's entity dragger (server and client) applied a hull's teleport to whoever last stood on her: crew flung a million metres, a 60 s tick, the watchdog | placement clears the drag state; the fixture refuses to move a crewed hull |
| The first observation read moved chests before their block entities arrived, and quarantined intact cargo (the world was quarantined, halted and kept; on disk the cargo was intact) | a digest may disagree for 40 observations before it counts; pending block entities are read |
| The momentum repair was disarmed before VS built the body, so every hull arrived motionless | it is spent by that creation or disarmed on release (`PLANET-RELOAD` logs it) |
| Fabric reports a disconnect on a network thread; the Ship API's pose is readable only in phase | joins and departures are queued to P8 |
| VS maps a shipyard entity query onto the hull's world box, so the crew refused their own transfer | the shipyard check excludes the rostered players |
| After a restart VS loads a ship only near a player or while her chunks hold tickets, and the directory resolves only active ships: recovery waited for good | recovery reads her saved pose from VS's save and tickets her chunks, and fences the DISCOVERED hull through `ShipTransferPort.handleOf` |
| A transfer killed before checkpointing quarantined for want of a cargo checkpoint | nothing can have moved before the move is armed |

An independent same-family review (a separate agent context, not cross-model) found eight more, all fixed and
re-run: a fail-open promotion gate when the runtime or its journal is unavailable, a save order that could leave the
hull on disk in neither world, offline crew stranded by a second crossing, a recovery fence deadline that would
quarantine a recoverable world, chunk tickets that loaded nine chunks each, an unbounded survey, the momentum hook
outliving a missing record, and a roster check that proved less than its name.

## Recorded runs

Filled in from the final runs; hardware: 4 vCPU Intel Xeon @ 2.10 GHz, 15 GiB, OpenJDK 17.0.21, Linux container,
Xvfb software rendering, both clients and the server on one host. No frame times are claimed (software rendering), and
no absolute budget claim is made: ADR-0003's reference server is the R710, not this container.
