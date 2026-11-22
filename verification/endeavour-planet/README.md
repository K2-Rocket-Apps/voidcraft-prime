# The three Endeavours to space and back: live evidence

[ADR-0170 Amendment 1](../../docs/decisions/0170-production-planet-handoff.md) is the decision; this directory is its
live evidence. The owner asked for the Endeavour, Endeavour 2 (every graded block CAPITAL) and Endeavour 3 (every
graded block STANDARD) to fly from the Overworld into space and back through the production planet transition,
keeping ship, crew and systems. All three share one layout: 2,374 blueprint blocks (2,422 or 2,423 as `ship spawn`
builds them and the rig's chest adds), mass 2,502,800 kg.

## Run

Java 17, Python 3, Xvfb, a Minecraft asset cache (`./gradlew downloadAssets` once, online; the rig runs Gradle
offline). Run nothing else under Gradle meanwhile: the client witness is copied into the source tree for the run.

```bash
python3 scripts/endeavour-planet-smoke.py            # two real clients, all three ships
python3 scripts/endeavour-planet-judge.py
python3 scripts/endeavour-planet-smoke.py --faults   # headless: SIGKILL at six durable stages (Endeavour 2)
python3 scripts/endeavour-planet-judge.py faults
```

Evidence is written to `build/reports/runtime/endeavour-planet/` (`rig.txt`, `server.log`, `client-PlanetA.log`,
`client-PlanetB.log`, `faults-rig.txt`, `faults.log`); the judged transcripts of the recorded runs are in
[`judged/`](judged/).

## What the round trip does

A dedicated server (developer flag on, for `ship spawn` and the server-seat Helm only) and two real clients under
Xvfb, PlanetA and PlanetB, both crew. Earth binds itself. For each ship, spawned on the superflat Overworld's ground:

1. A chest of a known count of diamonds (13, 21, 34) is set in an empty bridge cell; both players are put aboard on
   her bridge.
2. **The ascent, flown.** `voidcraftdev helm <ship> vertical full`, `... throttle 100` and `... up`: the Helm's
   stick through a server seat, the same stick a console key holds, at full power (ADR-0064 Amendment 1, PR #757,
   which `ship spawn` sets on the Endeavours). Nothing moves her but her own engines, to the release height, where
   the production runtime asks for her release itself (`release-height`) and she crosses by one native move. (Run 10,
   before PR #757, flew the same ascent in Fine Hover on the clear-air corridor.)
3. In space, `planet request <ship> enter-orbit`: a server seat at her Helm submits
   `voidcraft:nav.planet_transition`, the command a seated pilot's `/helm orbit enter` submits. She is inserted at
   44 km by one native move. It is asked for within seconds: Earth moves 7.8 km/s through space.
4. **The descent, flown** in Fine Hover (`... vertical fine`, then `... down`): full power's Down is a free fall, and
   Fine Hover's clear-air corridor brings her down from 44 km and lands her at 10 m/s, by ordinary physics, then
   All Stop.

A spawned ship is a developer fixture its spawn run removes on a clean stop, so persistence is judged by `--faults`
(SIGKILL, no shutdown) rather than by a clean restart.

At every stage the rig records the server's replies verbatim: where she is (`planet where`), her climb rate and the
Helm's limit (`inspect flight` lines 1a and 9), both players' dimension and position and whether her artificial
gravity holds them (`voidcraftdev gravity`), the chest in each world, her power networks and both inventories. The
judge decides every assertion from those, the server's `PLANET-EVIDENCE`, `PLANET-CREW-HOLD`, native-move and
`PLANET-REQUEST` lines, and each client's witness and `PLANET-CLIENT` lines.

`--faults` spawns Endeavour 2 headless, sets her chest, and at each of `PREPARING`, `INTENT_DURABLE`, `INVOKING`,
`RECONCILING`, `DESTINATION_READY` and `SAVED` (ADR-0163's fault pause) starts a crossing (an automatic release from
the Overworld, or an insertion from space, alternately), kills the server with SIGKILL there, boots it and judges that
recovery settled one owner, with the hull and her chest in exactly one world and one ship identity.

## What the live runs found

| Found | Fix |
|---|---|
| Every Endeavour refused `HULL_LIMIT` (2,374 blocks against 512 in four columns) | limit 4,096 blocks in 16 columns, census 1,024 cells a tick (A1); the native move and save measured below |
| Hover's flat 10 m/s: 77 min to climb to the release height, as long down from an insertion; the autopilot no faster | the clear-air corridor (A2) |
| Released into space at 180 m/s, both players were 1.5 km from her when their clients came back from the dimension change | the hull is held at rest for her crew (A3) |
| Holding her static alone kept 180 m/s in the engine; her crew's clients drew her moving and her field never took them | she is stopped through the teleport route first, and given her velocity back on release |
| Released into space she wears Earth's orientation; a player placed upright at the feet point was judged `NO_DECK` | the carrier places the eye along her up, as the field reads feet, and tells the field where it put them |
| The hold let her go 2 s after the clients were back, before her field held them | it waits for the field (every online player held by her own field) |
| Given her 180 m/s back in one step on release, both clients stopped reporting within 10 s and her field let them go | a crewed crossing lets her go at rest (A3); the velocity still crosses the native move |
| A post-restart read found no ship | a spawned ship is given back with her spawn on a clean stop, by design; persistence is judged by `--faults` |
| After a crash recovery her combat status latched `DESTROYED` from a half-loaded count (549 of 2,423 blocks) | the block count is unknown until every column VS records her in is loaded |
| Waiting a minute in space before asking for re-entry was refused `OUT_OF_RANGE` (402 km) | the rig asks at once; ADR-0170 A4 records the window |

## Independent review

A same-family reviewer in a separate agent context (not cross-model: the owner has not asked for one, AGENTS.md)
read the branch read-only while the live run held the build. Its findings, all fixed and re-run:

| Found | Fix |
|---|---|
| A second crossing during a hold overwrote it, leaving the first hull static for good; a held hull crossing again would be let go with the old dimension's velocity | one hold a ship, persisted together; a held hull is refused a new crossing (`BUSY`); a stale release never ends a hold this run took |
| The corridor multiplied every autopilot vertical command by up to 20, breaking its braking plan | the floor is ignored while the autopilot holds the stick |
| The corridor assumed 1 m/s² of braking for every hull, so a weak or damaged one could reach the floor fast | the curve is planned on half her measured spare lift, at most 1 m/s², and none without it |
| Crew were recorded by `toModel(position)` and placed eye-along-her-up: off by up to 0.8 m on a tilted hull | `ShipCrewCarrier.feetOf` records them as the field reads them; tested against `standingAt` |
| The judge never asserted the velocity was given back; its client-phase check reduced to ARRIVED; it took the first release-height answer | each now asserted as stated |
| A3's text said the hold was written after it took effect and that a leaving player ended it at once | the hold is written first; the text says what the code does |

Not fixed, recorded: a hull in 16 columns can still want more than 64 tickets and is refused `CAPACITY` at
preparation rather than at admission (clean, before any mutation); the Endeavour wants at most 60.

## Recorded runs

2026-11-22, a 4 vCPU Xeon @ 2.10 GHz container, 15 GiB, OpenJDK 17.0.21, Xvfb software rendering, the server and
both clients on one host.

| Run | Result |
|---|---|
| Round trip, run 10 (code `55bbd8fd`, before the merge with PR #757) | **Endeavour 37/37, Endeavour 2 37/37** ([judged](judged/2026-11-22-run10-endeavour-endeavour2.txt)): each flew up under her own Helm from the ground, past 10 m/s below the floor to 200 m/s in clear air, released automatically at the release height in 403 to 412 s; both players held by her own artificial gravity on the ground, through the climb, in space, after the insertion, through the descent and landed; her chest exactly once in the hull's world at every stage; inventories unchanged; power networks unchanged; two native moves each, one owner proved each time with components, power and cargo digests; inserted into upper orbit through her Helm station; flown down to touchdown in 413 to 416 s, sinking at 10 m/s below the floor. **Endeavour 3 was not judged**: the server was killed by the container's memory limit (a concurrent build) during her ascent |
| Round trip, run 12 (merged code, `2cab5b8e`: PR #757's FULL ascent, Fine Hover descent) | **121/122** ([judged](judged/2026-11-22-run12-merged-all-three.txt)): all three Endeavours climbed at full power (to 500 m/s, ground to release in 123 to 145 s), were released automatically, inserted through the Helm, and flew down in Fine Hover on the corridor to touchdown (404 to 412 s); both players in her world, her chest exactly once, inventories and power unchanged, one owner and the digests proved at all six crossings. The one failure: in space after the Endeavour's release, her field's hold on PlanetA was flapping (`UNREADABLE`, waiting for his client's report) at the moment it was sampled; he stood beside PlanetB on her deck, and both were held through the insertion and descent |
| `--faults`, Endeavour 2 (with the fix below) | **27/27** ([judged](judged/2026-11-22-faults-endeavour2.txt)): killed with SIGKILL at PREPARING, INTENT_DURABLE and INVOKING (recovered SOURCE), RECONCILING, DESTINATION_READY and SAVED (recovered DESTINATION); the hull and her chest in exactly one world, one ship identity, nothing quarantined |

The first `--faults` runs found a persistence defect, fixed in the follow-up: after a crash recovery reactivated her while
her chunks were still being ticketed one a tick, her ADR-0121 combat status was derived from 549 of her 2,423 blocks and
latched `DESTROYED` ("hull broken"), and every later crossing was refused `SHIP_DESTROYED`. The adapter's block count is
now unknown until every column Valkyrien Skies records her in is loaded, not only those her current box spans. A plain
restart did not reproduce it; the recovery boot did, at two of two attempts before the fix and none of six after it.

Measured per crossing (run 10 and the earlier runs on this code): native move 42 to 392 ms, scoped save 0.55 to 0.89 s,
admission to move 30 to 38 ticks, move to receipt 30 to 35 ticks, worst server tick during a crossing 1.1 to 1.2 s.
