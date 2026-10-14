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
  - keys held or clicked through Minecraft's own `KeyMapping`s;
  - the respawn button.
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
| seat | right-click | `Pilot sat in the conn seat`; `inspect station` shows a CONN seat holding a lease; the client rides the seat |
| 12 axes | W S A D Space Ctrl, the four arrows, Z C, each held 4 s | `inspect flight` line 1, read twice while the key is held: full deflection on that axis alone, with a holder. Line 9: her velocity (in her own frame) or turn rate on that axis moved the way the key says between the two readings |
| throttle | G G R | line 1a's lever goes down, then up |
| pips | F6, F9 | line 1a `power=E8 …`, then `E4 S4 W4` |
| shields | keypad 8 | six Engineering allocation requests sent from the seat; none refused by the command pipeline |
| lock | Y, then U only if needed | `inspect lock` reads `state=LOCKED` |
| fire | left mouse | a bank fire result for Pilot with a phaser or beam fired |
| torpedo | right mouse | a bank fire result with a launcher fired |
| hit | `shield hit` off her nose | `inspect shield` FORWARD charge falls, and the pilot's own client's systems report shows the drop |
| release / take | Backspace held 26 ticks, then a 2-tick tap | `released control and stays seated`; the lease is gone and the client still rides; after the tap the lease is back |
| stand | `fill` her plant out, then Sneak held | the client's report shows zero generation; the pilot is up within 20 ticks (`stood up: stood up`); the station is free |
| resit | right-click with the plant still dead | a lease again |
| dimension | `execute in minecraft:overworld run tp` | `left the seat: left the level`; the station is free; he goes back aboard and sits |
| death | `kill` | `left the seat: died`; the station is free; he respawns, goes back aboard and sits |
| kick | `kick` | `stood up: disconnected`; the station is free |

## What it does not prove

- **The sneak failsafe.** The vanilla Sneak-held-2 s path, which lets a pilot out when the seat channel is gone, is
  not exercised: the client's channel works throughout.
- **A ship unloading under a seated pilot.** That end is not exercised.
- **The mouse.** Mouse flight and the wheel are not exercised. Flight is from the keys only.
- **Point defence (O) and Captain claims.** Neither is exercised (the Halcyon's seat is a Conn seat).
- **Shield focus in effect.** The judge reads that the six requests went out and none was refused. It does not read
  the allocation the shield system applied: no `inspect` line prints it.
- **Frame time and looks.** The client renders in software under Xvfb. `verification/command-cockpit/` is the visual
  tour.

## Last run

Not yet run.
