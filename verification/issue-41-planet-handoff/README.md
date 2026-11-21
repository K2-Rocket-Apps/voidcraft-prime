# Issue #41: live evidence for the production planet handoff

[ADR-0169](../../docs/decisions/0169-production-planet-handoff.md) is the decision; this directory is its live
evidence. It reuses #39's rig (`scripts/planet-transition-smoke.py`, judged by `scripts/planet-transition-judge.py`,
evidence in `build/reports/runtime/planet-transition/`); [#39's README](../issue-39-planets/runtime/README.md)
describes the fixture hull (two decks, 119 blocks, a powered network, two chests) and the round-trip, fault-matrix and
boot-guard modes, which were re-run on this code.

## Run

Java 17, Python 3, Xvfb. Run nothing else under Gradle meanwhile (the client witness is copied into the source tree).

```bash
python3 scripts/planet-transition-smoke.py --production
```

```bash
python3 scripts/planet-transition-judge.py production
```

## What `--production` does

A dedicated server (developer flag on, for the fixture commands only) and two real clients under Xvfb. PlanetA is the
crew; PlanetB never boards and is the observer. No `bind-earth` is typed: Earth binds itself. A `voidcraft:helm_console`
is set on deck 1, and every request is `/voidcraftdev planet request`, which opens a server seat at that Helm and
submits `voidcraft:nav.planet_transition`, the command `/helm orbit` submits for a seated pilot.

1. `/vcadmin planet status` and `/vcadmin planet compat <ship>`.
2. Parked 394 km above Earth's `+Y` face, PlanetA aboard: refused `OUT_OF_RANGE` (290 km is the range).
3. 65 armour stands in her shipyard cells: refused `CREW` (64 passengers at most).
4. Parked 150 km out, turning at 0.01 rad/s, with a stone item and an armour stand floating in the world aboard and an
   armour stand in her shipyard cells; PlanetA aboard, PlanetB 60 m off. The request is accepted, a second press is
   refused `BUSY`, and she is inserted into upper orbit (one native move).
5. The surface leg (fixture parks, ordinary physics to terrain contact); a leave-orbit request on the ground is refused
   `WRONG_REGION`.
6. At 30 km (upper orbit) a leave-orbit request releases her into space.
7. A request cancelled straight after it was made leaves her in space.
8. Inserted again, then put 48 m under the release height climbing at 50 m/s: the runtime asks for her release by
   itself (`release-height`) and she crosses back.

The judge decides every assertion from the server's log and replies and the clients' logs: each refusal by name and
pressed through the Helm station; four completed crossings by four native moves and nothing quarantined; the arrival
height inside upper orbit; the insertion's velocity carrying none of Earth's orbital speed; each passenger found
exactly once, in the hull's world, by a per-dimension UUID test; one ship identity; the cargo exactly once; PlanetA's
inventory unchanged; PlanetA's client shown each phase from the server's own records (`PLANET-CLIENT`); and PlanetB's
client sent no planet record at all.

## What the live runs found

| Found | Fix |
|---|---|
| Readiness checked every rostered passenger as a player, so an entity aboard cancelled the crossing ("a rostered crew member left") | readiness and the roster check consider players only; entities are found by UUID at placement |
| The developer seat that presses the request takes the Helm lease, and a lease handover disengages the autopilot, so the autopilot blocker could not be probed from a server seat | the live step uses the crew limit instead; the autopilot participant is unit-tested (`PlanetProductionTest`) |
| Rig: a player stepped off a falling hull kept her speed and fell out of the world; a player switched from spectator to creative stayed flying and was left behind | the rig uses spectator while off the hull and resets through survival before boarding |

## Recorded runs

Filled in from the final runs on this branch's final code (see below).

## Known limits (ADR-0169 D10 and D7)

- The engine's cross-dimension move and the scoped save are opaque blocking calls: hulls over 512 blocks or four
  occupied shipyard columns are refused `HULL_LIMIT` by name. Capital and mega hulls cannot cross.
- The crossing is staged: the client changes dimension behind Minecraft's loading screen, which now shows the stage.
- An entity in a chunk the server has not loaded at the time of the survey is not seen and is not carried.
