# Solo shuttle: live acceptance

`scripts/solo-shuttle-smoke.sh` is master plan Phase 9's live check of the single-seat Halcyon
([ADR-0129](../../docs/decisions/0129-command-seats-seat-entity-and-seated-lifecycle.md),
[ADR-0130](../../docs/decisions/0130-conn-role-and-seat-command-channel.md),
[ADR-0131](../../docs/decisions/0131-seat-hologram-rig-and-display-classes.md)).

One real development client, `Pilot`, joins a real dedicated server over TCP. It flies, fights and leaves the
Halcyon's Conn seat using only the seat's own keys: no screen is ever opened. Each beat is then judged from the
server's own output by `scripts/solo-shuttle-judge.py`, with a PASS or FAIL line per assertion.
Since ADR-0140, it selects the preserved capital profile with a physical F10 key event after boarding;
the separate fighter smoke qualifies mouse steering and held translation. This legacy axis suite
continues to test W/S pitch and A/D yaw.

```
scripts/solo-shuttle-smoke.sh     # needs JDK 17, Xvfb, libX11 and libXtst; about ten minutes
```

The run writes to `build/reports/solo-shuttle/`:

- `server.log`
- `client.log`
- `state.txt`: what the pilot's client said it did, beat by beat
- `summary.txt`: the verdicts
- two frames

## Who does what

**The client harness** (`SoloPilot.java.txt`) is only the pilot's hands.

- It is copied into the client source tree for the run and taken out again.
- It reads one action a line from `run/solo-client/solo-control.txt`, does it the way a player would, and logs
  `SOLOPILOT <n> done ...`:
  - a right-click through `MultiPlayerGameMode.useItemOn`;
  - keys held or clicked through Minecraft's own `KeyMapping`s, and roll right and all stop held by mapping name
    (`holdmap`), because it cannot press a physical key;
  - the respawn button.
- **Boarding is not walking.** `board` and `boardsit` put the pilot on her deck in front of the seat with a client
  `/tp` (the pilot is an operator in Creative), from where the client draws her that tick: `boardsit` repeats it every
  tick for ten ticks so a drifting hull is tracked, then right-clicks the seat four ticks after the last one. No ship
  transform on the client is a failure, never a teleport to shipyard coordinates.
- The script waits for each action's `done` line before the next step.

**The server console** does what keys cannot:

- starts `scenario solo` as the player (`execute as Pilot`);
- lands one `voidcraftdev shield hit` off her nose;
- cuts out her cores and battery with `fill`;
- moves, kills and kicks the pilot;
- asks the `inspect` questions the judge reads.

`-Dvoidcraft.bridgeDiagnostics=true` makes the seat log every sit, release, stand and seat end on `voidcraft/seat`,
and every fire result on `voidcraft/fire-result`.

## What it asserts

| Beat | Key or action | Judged from |
|---|---|---|
| seat | right-click | `Pilot sat in the conn seat`; `inspect station`'s Conn `StationLine` names one holder, a lease and a holder actor, and an open Conn `SeatLine` of that actor holds that lease; the client rides the seat. Every later "leased" beat must name the same actor; every "free" beat names no holder, lease or actor |
| 14 axes | The seat's own keys (W/S pitch, A/D yaw, Q/E roll, Space/Ctrl lift and lower; ADR-0130 Amendment 1), then the Helm's four arrows and Z C, each held 120 ticks | `inspect flight` read once before the key goes down and twice while it is held. Line 1: full deflection on that axis alone with the Helm's own sign (`HelmManeuvers`: pitch up is `-1`), with a holder. Line 6: the physics thread applied her frame to the Valkyrien Skies ship the client rides. Line 9: a translation is judged on her velocity in her own frame between the two held readings; a turn on her attitude against the reading before the key, more than 0.5° the way the key says (pitch up raises the bow's elevation, yaw to port lowers the heading, roll to port lowers her port side) |
| throttle | F F R | line 1a's lever goes down, then up |
| pips | F6, F9 | line 1a `power=E8 …`, then `E4 S4 W4` |
| shields | keypad 8 | exactly one Engineering allocation key per face with an emitter: FORWARD's high key, every other armed face's low key; none refused by the command pipeline |
| lock | Y, then U only if needed | a lock transition `->LOCKED` for the pilot's seat (the station's holder actor) on the drone (the other ship in the ship list) |
| fire | left mouse | a fire result for Pilot on her ship with selector `AllBearing`, a phaser or beam fired |
| torpedo | right mouse | a fire result for Pilot on her ship with selector `Family[LAUNCHER]`, a launcher fired |
| hit | `shield hit` off her nose | `inspect shield`'s last hit is none before and her `FORWARD` hit with `causeRef=devcommand` after; FORWARD charge falls on the server and in the pilot's own client's systems report |
| release / take | Backspace held 26 ticks, then a 2-tick tap | `released control and stays seated`; the lease is gone and the client still rides; after the tap the lease is back |
| stand | `fill` her plant out, then Sneak held | the client's report shows zero generation; the pilot is up within 20 ticks (`stood up: stood up`); the station is free |
| resit | right-click with the plant still dead | a lease again |
| dimension | `execute in minecraft:overworld run tp` | `left the seat: left the level`; the station is free; he goes back aboard and sits |
| death | `kill` | `left the seat: died`; the station is free; he respawns, goes back aboard and sits |
| kick | `kick` | `stood up: disconnected`; the station is free |
| stop | `stop` | `All dimensions are saved`, and no crash report |

## What it does not prove

- **The sneak failsafe.** The vanilla Sneak-held-2 s path, which lets a pilot out when the seat channel is gone, is
  not exercised: the client's channel works throughout.
- **A ship unloading under a seated pilot.** That end is not exercised.
- **The mouse.** Mouse flight and the wheel are not exercised. Flight is from the keys only.
- **Point defence (O) and Captain claims.** Neither is exercised (the Halcyon's seat is a Conn seat).
- **The physical key.** `HelmFlightView` reads a flight key's bound keyboard key as well as its mapping, so a pilot's C
  rolls her even when vanilla's hotbar activator holds the key. The harness holds mappings, not keys, so that path is
  covered by `HelmFlightKeyHeldTest` only, not by this run.
- **Shield focus in effect.** The judge reads which requests went out and that none was refused. It does not read
  the allocation the shield system applied: no `inspect` line prints it.
- **Frame time and looks.** The client renders in software under Xvfb. `verification/command-cockpit/` is the visual
  tour.

## Last run

2026-10-16, on this container (Xvfb, software rendering): **80 of 80 assertions passed**, flying the seat's new keys
(W/S pitch, A/D yaw, Q/E roll, Space/Ctrl lift and lower; ADR-0130 Amendment 1) and the Helm's six attitude keys
beside them, fourteen axes in all, with F stepping the throttle down. The branch carries #480 at `567465fe` (the
second pair of down thrusters and the flank emitters standing where they serve port and starboard).

Before it: 2026-10-14, run 5, 74 of 74 on the old key layout (twelve axes).

The commands, from the repository root:

```
scripts/solo-shuttle-smoke.sh
python3 scripts/solo-shuttle-judge.py build/reports/solo-shuttle/server.log \
    build/reports/solo-shuttle/state.txt build/reports/solo-shuttle/summary.txt
```

The smoke runs the judge itself; the second line re-judges a kept run.

Every axis reads her attitude before the key and twice while it is held. The seat's own keys:

| Axis | Key | Before | While held (two readings) |
|---|---|---|---|
| pitch up | S | −0.02° | +18.62°, +24.60° |
| pitch down | W | −1.94° | −17.98°, −24.05° |
| yaw to port (heading) | A | −0.10° | −7.70°, −23.00° |
| yaw to starboard (heading) | D | −83.70° | −76.90°, −62.00° |
| roll to port | Q | −0.00° | −14.87°, −25.48° |
| roll to starboard | E | +6.11° | +10.88°, +23.07° |

The Helm's arrows and Z/C moved her the same ways (pitch +19.01° and −17.85°, heading −22.30° and −61.60°, roll
−25.34° and +23.00° at the second reading).

- Space raised her climb from +7.97 to +9.39 m/s, and Ctrl in zero g slowed it from +5.62 to +4.77 m/s.
- The lock was the pilot's own seat on the drone (ACQUIRING to LOCKED, quality 660, no jamming).
- Keypad 8 sent exactly buttons 51, 52, 54, 56, 58 and 60: FORWARD high, and every other face low. Since #480 stood
  her flank emitters where they serve port and starboard, all six faces have one.
- The hit was her FORWARD face, `causeRef=devcommand`.
- The server saved every dimension and wrote no crash report.

Run 5's readings (2026-10-14, the old key layout) are in this file's history.

### What runs 1 to 5 found

Runs 1 to 4 and the independent review of this smoke found four defects in the product. Each is fixed: three on
PR #480's branch, one on this branch.

- **The seat's pitch keys were inverted** (found by the review).
  - The seat sent pitch with the opposite sign to the Helm console's own preset. Pitch up turned her bow down.
  - Runs 1 to 4 did not catch it: the judge read a turn *rate*, and its expected sign had been written to match what
    the seat did. Turns are now judged on her attitude angle against a reading taken before the key goes down.
  - `StickComposer` is fixed, and `SeatAttitudeAgreesWithHelmTest` pins every seat attitude key to the Helm's
    preset.
- **Down in zero g tumbled her** (run 4, root-caused separately).
  - Her only downward thrusters sat 6 m aft of her centre of mass. In space, Down asks them for more than their
    200 kN, and from aft that is a pitch couple only an aft lift engine, pushing up, could cancel. She pitched 40°
    and kept climbing.
  - The pair now stands over her centre of mass. `HalcyonHullTest` and
    `SoloScenarioIntegrationTest.weightlessDownAfterAClimbSlowsHerLevelAndNeverPushesHerUp` both fail on the old
    hull.
  - Down remains weak in space: 0.29 m/s² from 200 kN on 686 t. Whether she needs more is a design call.
- **Roll right did nothing in the seat** (run 1).
  - The Helm's C and X share their default keys with vanilla's save- and load-hotbar activators, so the mapping could
    read up while the key was held.
  - `HelmFlightView` now also reads the bound key's physical state (`HelmFlightKeyHeldTest`).
- **Shield focus was refused on the flanks** (run 2).
  - Keypad 8 asked faces with no emitter for an allocation, and the server refused it.
  - Those faces are now skipped.
- **A disconnect stood the pilot up on the network thread** (found by the review).
  - It now runs on the server thread.
- **Harness and judge faults, fixed:**
  - ship ids;
  - the `OUT_OF_RANGE` count;
  - decimal shield charge;
  - the combat beats moved before flight;
  - boarding a drifting hull;
  - no identity transform when the client has none.

  The judge now ties station checks to the holder actor and its seat's lease, the lock to the pilot's seat and the
  drone, the hit to its face and cause, each salvo to its selector, and each axis to the Valkyrien Skies ship the
  client rides.
