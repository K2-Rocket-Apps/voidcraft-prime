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
| The roster's entity query box was smaller than the aboard envelope, so a player standing high on the top deck was never counted (since ADR-0163's roster) | the query covers the whole envelope plus a block |
| The plain `Level.getEntities` overload missed a living entity floating beside a turning hull (3 of 7 runs) | the roster queries the type-tested overload too and keeps each entity once by UUID |
| `teleportTo` answered false for a cross-dimension move that happened, and a destination lookup cannot see an entity added to a chunk not yet loaded | a move is proved by the old entity's `CHANGED_DIMENSION` removal |
| The new payload changed the crew file's pinned shape (`CrewCodecTest`) | an additive, name-encoded sealed variant: only the pin moved, as its rule says |
| Rig: a player stepped off a falling hull kept her speed and fell out of the world; a player switched from spectator to creative stayed flying and was left behind | the rig uses spectator while off the hull and resets through survival before boarding |

## Independent review

A same-family reviewer in a separate agent context (not cross-model: the owner has not asked for one, AGENTS.md)
read the branch and found, among others, these, all fixed and re-run:

| Found | Fix |
|---|---|
| The arrival recomputed at the native move called the range-checked insertion; a hull carried past 290 km while the transfer was prepared would throw after durable intent, and the coordinator would quarantine the world | `PlanetInsertion.insertAtMove` places without the checks, and `invocation()` falls back to the request's recorded arrival rather than throw |
| An automatic release refused during the survey (a hull over 512 blocks above 46,528 m) was asked again every sweep, a journal allocation each time | every survey refusal backs the ship off 200 ticks; a production refusal no longer cancels another ship's developer watch |
| A queued request was re-validated with the ship's current handle, so STALE_EPOCH could never fire | judged as it was asked; a refusal at its turn is remembered for replays |
| Queued crews were told their place only while nothing was in flight | `queueBeat` runs every P8 |
| A refusal after admission (no clear arrival, a crew member gone) reached the crew as CANCELLED | told as REFUSED with its name unless the crew cancelled |
| Region and crossing lines on the action bar went to every player within 96 m | to the players aboard only |
| Players waited behind a vanished entity passenger; a failed entity teleport was logged as placed; a crew member online at the crossing was later placed again from a stale logout record | players are placed first; the teleport's result is checked; only offline crew are owed a placement |

## Recorded runs

2026-11-21, a 4 vCPU Xeon @ 2.10 GHz container, 15 GiB, OpenJDK 17.0.21, Xvfb software rendering, the server and both
clients on one host. Judged by `scripts/planet-transition-judge.py`:

| Run | Result |
|---|---|
| `--production` (two real clients) | **56/56**: Earth bound itself; OUT_OF_RANGE (394 km), CREW (65 entities) and WRONG_REGION refused by name through the Helm station; a second press BUSY; four crossings by four native moves, arriving at 43.3 km chart height with none of Earth's orbital speed; the stone item, the world armour stand and the shipyard armour stand each in exactly one world, the hull's; one ship identity, the cargo exactly once, PlanetA's inventory unchanged; a cancel before the move; an automatic release by climbing; PlanetA's client shown REFUSED, SURVEYING, PREPARING, ARRIVED and RETURNED; PlanetB's client sent no planet record |
| `--round-trip` (#39's, two real clients) | **57/57** on this code |
| `--fault-matrix` (SIGKILL at 11 points, now with a shipyard passenger aboard) | **75/75**: one owner proved at every point (SOURCE before the move, DESTINATION after), the passenger in exactly one world after every recovery (placed during recovery after the move), the half-saved world quarantined and the next boot refused |
| `--boot-guard` | **4/4** |

The table is the final run of each on the final code (`e82d67ce`), after the independent review's fixes; the earlier
runs on the pre-review code gave the same scores. Their judged transcripts are in [`judged/`](judged/).

### Measurements (production run)

Per crossing, from `PLANET-COST` and `PLANET-TICKS` over the two complete production runs (pre- and post-review):
the native move took 38 to 495 ms, the scoped save 61 to 4,067 ms (the first save of a fresh world the slowest, as in
#39), the extra save after moving entity passengers 144 to 2,376 ms, admission to move 16 to 24 ticks and move to
receipt 11 to 21 ticks; whole-server tick p50 6 to 42 ms and max 0.4 to 4.5 s during a crossing. The journal grew from
198 to 602 bytes over five receipts. As in #39, the native move and the saves are opaque blocking calls: they are
measured, not called bounded, and they are why hulls over 512 blocks are refused.

## Known limits (ADR-0169 D10 and D7)

- The engine's cross-dimension move and the scoped save are opaque blocking calls: hulls over 512 blocks or four
  occupied shipyard columns are refused `HULL_LIMIT` by name. Capital and mega hulls cannot cross.
- The crossing is staged: the client changes dimension behind Minecraft's loading screen, which now shows the stage.
- An entity in a chunk the server has not loaded at the time of the survey is not seen and is not carried.
