# Tactical Banks page — real-client capture harness

Live evidence for the Tactical console's Banks page
([ADR-0071](../../docs/decisions/0071-phaser-arrays-weapon-banks-and-own-hull-interlock.md), Issue #272)
on the Endeavour, from a real development client. The page is described in
[`docs/tactical-console.md`](../../docs/tactical-console.md) ("Weapon banks").

```
verification/tactical-banks/capture.sh [output-dir]   # JDK 17, Xvfb, ffmpeg; default build/reports/tactical-banks
```

It copies `BanksTour.java.txt` into the client source tree and adds its `register()` call to the
client bootstrap, just before `ClientTickEvents.END_CLIENT_TICK.register(client -> {`. It runs a
single-player development client on its own Xvfb display (`BANKS_TOUR_DISPLAY`, default `:91`) and
films it with ffmpeg (`tactical-banks.mp4`). It puts both files back on exit, whatever happened.
Do not run Gradle in the main tree while it runs. The run passes `-Dvoidcraft.devCommands=true` and
`-Dvoidcraft.bridgeDiagnostics=true`; the second makes `voidcraft/fire-result` log every answer at
INFO, which is what the assertions read. `BANKS_TOUR_TIMEOUT` bounds the whole run (default 1500 s).
Every wait inside the harness is bounded too, and one that runs out logs `TIMEOUT` and fails the run.

## What the tour does

It starts `/voidcraftdev scenario sandbox ship endeavour` and waits for "Endeavour is yours". Every
press is a call a real mouse makes:
- the console is opened with `MultiPlayerGameMode.useItemOn`;
- the view selector, FIRE ALL BEARING, TORPEDO SALVO, PD AUTO, PD OFF and a mount-list FIRE key are
  pressed through the on-screen key's own `onPress`, and only while that key is showing and live;
- bank keys and Next target are sent as the pinned button id the key sends
  (`handleInventoryButtonClick`).

| Beat | What happens | Frame |
|---|---|---|
| `arrays-placed` | `/setblock` seven arrays outside her skin, each beside a conduit: standard, light and capital at `(±8, 2, 13 / -4 / -12)` on port (`facing=east`, +X) and starboard (`west`), and a standard one at `(5, 2, 20)` facing the bow | |
| `arrays-inspect` | `inspect component here voidcraft:weapon/phaser_array` | |
| `open-tactical` | seated at Tactical `(2, 2, 16)` | `01-tactical-sections` |
| `selector-plot`, `selector-banks` | the view selector pressed twice | `02-plot`, `03-banks` |
| `no-target` | the whole-ship keys' state read off the screen | `04-banks-no-target` |
| `forged-fire-all-bearing` | the FIRE ALL BEARING id sent although the key is greyed, as a modified client could | |
| `port-bank-boresight` | the PORT PHASERS bank key, with no target | `05-port-bank-fired` |
| `designate` | Next target until the drone is designated, then held until its lock is LOCKED | `06-target-locked` |
| `fire-all-bearing`, `torpedo-salvo` | the two keys pressed | `07-…`, `08-…` |
| `mount-key` | the first live FIRE key in the mount list | `09-mount-key` |
| `pd-off`, `pd-auto` | PD OFF, then PD AUTO, each followed by `inspect component here voidcraft:pointdefense/mount` | `10-pd-off`, `11-pd-auto` |
| `own-hull-array`, `own-hull-inspect`, `own-hull-fire` | a standard array set on the bridge floor at `(0, 2, 17)`, facing the bow with her front wall two cells ahead; then the BOW PHASERS bank key | `12-own-hull-in-line` |

## What it asserts

Every answer is the server's. A bank fire is answered by the `bank fire result … SalvoResult[…]`
line; the last line per command sequence is used, because a shot's HIT is counted when it resolves.
Component facts come from the `inspect` replies.

1. `inspect` lists seven phaser arrays, all `OPERATIONAL`: two `class=LIGHT`, two `class=CAPITAL` and
   three standard. Three face `(1.0,0.0,0.0)`, three `(-1.0,0.0,0.0)` and one `(0.0,0.0,1.0)`. Each
   was authored from the block the harness set.
2. The Tactical console opened. The selector's first press showed Plot, after which the key offered
   Banks. Its second press showed Banks, after which it offered Tractor (ADR-0073 D6).
3. With no designation, FIRE ALL BEARING and TORPEDO SALVO are showing and greyed, and PD AUTO is
   live. A forged FIRE ALL BEARING is answered with all eight energy mounts (seven arrays and the
   nose turret) `NO_TARGET` and nothing fired.
4. The PORT PHASERS key, with no target, fired all three port arrays along their facings (`FIRED 3`).
5. The drone was designated and its lock reached `LOCKED`.
6. FIRE ALL BEARING, now live:
   - the nose turret (`BEAM/BOW`) and the bow array (`PHASER/BOW`) each `FIRED 1`;
   - the port and starboard arrays are each `NOT_BEARING 3`;
   - at least one shot struck the drone.
7. TORPEDO SALVO, now live, launched from the bow tube (`LAUNCHER/BOW FIRED ≥ 1`).
8. A live mount-list key's command considered exactly one mount, and that mount fired.
9. After PD OFF, `inspect` reads every point-defense mount `mode=OFF`. After PD AUTO, it reads
   `mode=AUTO`.
10. The eighth array was authored. The BOW PHASERS key then answered `OWN_HULL 1` for the array
    behind her front wall, while the clear bow array still `FIRED 1`.
11. No bounded wait ran out, and every frame the harness took was written.

## Last run

Not run yet. The harness was written with Issue #272's Banks page and compile-checked by copying it
into the client source set and running `compileClientJava`. The assertions were exercised only
against a hand-written log in the record formats they parse. A first live run may still find a
position, a timing or a string to correct.

## What this does not prove

- The drone sits dead ahead, so no port or starboard array ever bears on it. Their designation-aimed
  fire (arc, lead, hit) is left to `WeaponBankFireHandlerAuthorityTest` and the planner's tests.
- One seat. A second seat's designation being unusable is proved in process
  (`WeaponBankFireHandlerAuthorityTest`), not here.
- The torpedo launches inside its arming distance, so its outcome (`DUD` or a hit) is not asserted.
- Rendering is llvmpipe under Xvfb: frame rate and shading are not a GPU's.
