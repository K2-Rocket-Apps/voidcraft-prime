# Solo shuttle: live acceptance

`scripts/solo-shuttle-smoke.sh` is master plan Phase 9's live check of the single-seat Halcyon
([ADR-0125](../../docs/decisions/0125-command-seats-seat-entity-and-seated-lifecycle.md),
[ADR-0126](../../docs/decisions/0126-conn-role-and-seat-command-channel.md),
[ADR-0127](../../docs/decisions/0127-seat-hologram-rig-and-display-classes.md)).

One real development client, `Pilot`, joins a real dedicated server over TCP. It flies, fights and leaves the
Halcyon's Conn seat using only the seat's own keys: no screen is ever opened. Each beat is then judged from the
server's own output by `scripts/solo-shuttle-judge.py`, with a PASS or FAIL line per assertion.

```
scripts/solo-shuttle-smoke.sh     # needs JDK 17 and Xvfb; about ten minutes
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
| 12 axes | W S A D Space Ctrl, the four arrows, Z C, each held 120 ticks | `inspect flight` read once before the key goes down and twice while it is held. Line 1: full deflection on that axis alone with the Helm's own sign (`HelmManeuvers`: pitch up is `-1`), with a holder. Line 6: the physics thread applied her frame to the Valkyrien Skies ship the client rides. Line 9: a translation is judged on her velocity in her own frame between the two held readings; a turn on her attitude against the reading before the key, more than 0.5° the way the key says (pitch up raises the bow's elevation, yaw to port lowers the heading, roll to port lowers her port side) |
| throttle | G G R | line 1a's lever goes down, then up |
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

2026-10-14, on this container (Xvfb, software rendering), run 4: **60 of 61 assertions passed**.

Runs 1 to 3 found three defects in the product, now fixed on this branch, and several faults in the harness:

- **Roll right did nothing in the seat.** Holding C left the Helm's stick centred. The Helm's roll right (C) and all
  stop (X) share their default keys with vanilla's save- and load-hotbar activators. Minecraft gives one key to one
  mapping, so a pilot's C could reach the other mapping instead. `HelmFlightView.attitudeKeysDown` now also reads the
  bound key's physical state. The harness holds those two mappings by name, because it cannot press a physical key.
- **Shield focus refused on the flanks.** Keypad 8 asked every face for an allocation, and the Halcyon's flanks, which
  have no emitter, were refused `COMPONENT_UNAVAILABLE`. A face whose systems report shows no emitter is now skipped.
- **Out of range.** A bank fired after twelve flight beats answered `OUT_OF_RANGE`: she had flown far from the drone.
  The combat beats now run first.
- **Harness faults:**
  - console commands named her by Valkyrien Skies' id, not Voidcraft's;
  - the salvo counts lacked `OUT_OF_RANGE`;
  - the shield charge is a decimal;
  - pitch and roll are levelled by her hover assist while the key is held, so a turn is judged as started, not as
    growing;
  - boarding a hull drifting at about 12 m/s needed a placement that tracks her.

**The one failure is real, and it is not fixed here: Down in zero gravity tumbles her.**

- At the end of the Up beat she was level, climbing at +7 m/s in `voidcraft:space`.
- Two seconds after Down was held she was 40° nose down and rolled 22°, and was still climbing.
- `inspect flight` read:
  - requested force zero (`F=(0.0,0.0,0.0)`);
  - very large levelling torques;
  - the allocator `SATURATED`;
  - the achieved force 1.8 MN *up*.
- Run 2 passed this beat, so it depends on her state.
- It is being root-caused separately. The Helm's weightless branch (`FlightController`, Issue #37) should push down
  there.

Other numbers from run 4:

- the drone locked;
- the bow bank and a torpedo salvo fired;
- the hit drained FORWARD on the server and on the pilot's own client;
- Sneak stood the pilot up 12 to 13 ticks into the hold, with her plant dead;
- death, a dimension change and a kick each freed the station and left no seat session.
