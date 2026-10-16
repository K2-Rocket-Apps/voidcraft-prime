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
- the pages are chosen with their number keys (2 Plot, 3 Banks, 4 Target), which is how ADR-0119's tabs answer
  the keyboard; the screen's own page is logged after each press;
- FIRE ALL BEARING, TORPEDO SALVO, PD AUTO, PD OFF and a mount-list FIRE key are
  pressed through the on-screen key's own `onPress`, and only while that key is showing and live;
- bank keys and Next target are sent as the pinned button id the key sends
  (`handleInventoryButtonClick`).

| Beat | What happens | Frame |
|---|---|---|
| `arrays-placed` | `/setblock` seven arrays outside her skin, each beside a conduit: standard, light and capital at `(±8, 2, 13 / -4 / -12)` on port (`facing=east`, +X) and starboard (`west`), and a standard one at `(5, 2, 20)` facing the bow | |
| `arrays-inspect` | `inspect component here voidcraft:weapon/phaser_array` | |
| `open-tactical` | seated at Tactical `(2, 2, 16)` | `01-tactical-sections` |
| `selector-plot`, `selector-banks` | number keys 2 and 3 | `02-plot`, `03-banks` |
| `no-target` | the whole-ship keys' state read off the screen | `04-banks-no-target` |
| `forged-fire-all-bearing` | the FIRE ALL BEARING id sent although the key is greyed, as a modified client could | |
| `port-bank-boresight` | the PORT PHASERS bank key, with no target | `05-port-bank-fired` |
| `designate` | Next target until the drone is designated, then held until its lock is LOCKED | `06-target-locked` |
| `target-page`, `target-shape` | number key 4 (ADR-0134's Target page), photographed at once (mid boot-in) and again 7 s later, with what the client's silhouette store holds for the designated contact and what the page's model folded (`TARGETMODEL`); then a frame while the scan sweep is over the model, by the page's own clock; then key 3 back to Banks | `06b-target-page`, `06c-target-shape`, `06d-target-sweep` |
| `plot-radar`, `plot-radar-drawn`, `plot-flat`, `plot-flat-drawn` | number key 2 and the Plot page's Radar key (ADR-0134 Amendment 2); six ticks later, the screen's own record of its last frame and the picture its cache last made (where it drew the designated drone), beside where the Helm's `NavPlot` puts the same drone; two frames a second apart; then the 2D plot key, and again six ticks later | `06e-plot-radar`, `06f-plot-radar-sweep` |
| `fire-all-bearing`, `torpedo-salvo` | the two keys pressed | `07-…`, `08-…` |
| `mount-key` | the first live FIRE key in the mount list | `09-mount-key` |
| `pd-off`, `pd-auto` | PD OFF, then PD AUTO, each followed by `inspect component here voidcraft:pointdefense/mount` | `10-pd-off`, `11-pd-auto` |
| `own-hull-array`, `own-hull-inspect`, `own-hull-fire` | a standard array set on the bridge floor at `(0, 2, 17)`, facing the bow with her front wall two cells ahead; then the BOW PHASERS bank key | `12-own-hull-in-line` |
| `yaw`, `yaw-stop`, `plot-radar-yawed`, `plot-radar-yawed-drawn` | `/voidcraftdev helm here yawleft` for 80 ticks, then `stop`, then number key 2 and the Radar key, read as above | `06g-plot-radar-yawed` |

## What it asserts

Every answer is the server's. A bank fire is answered by the `bank fire result … SalvoResult[…]`
line; the last line per command sequence is used, because a shot's HIT is counted when it resolves.
Component facts come from the `inspect` replies.

1. `inspect` lists seven phaser arrays, all `OPERATIONAL`: two `class=LIGHT`, two `class=CAPITAL` and
   three standard. Three face `(1.0,0.0,0.0)`, three `(-1.0,0.0,0.0)` and one `(0.0,0.0,1.0)`. Each
   was authored from the block the harness set.
2. The Tactical console opened. Number key 2 showed Plot and key 3 Banks. (Before ADR-0119's tabs, a view
   selector stepped the pages; it is gone.)
3. With no designation, FIRE ALL BEARING and TORPEDO SALVO are showing and greyed, and PD AUTO is
   live. A forged FIRE ALL BEARING is answered with all eight energy mounts (seven arrays and the
   nose turret) `NO_TARGET` and nothing fired.
4. The PORT PHASERS key, with no target, fired all three port arrays along their facings (`FIRED 3`).
5. The drone was designated and its lock reached `LOCKED`.
5b. Number key 4 showed the Target page with the drone designated, and 7 s later the client's silhouette store
   held the drone's own disclosed shell (ADR-0133), so the page draws its shape, not its class glyph. The
   `TARGETMODEL` line (ADR-0134 Amendment 1: shields, hull, damage, lock, range, closing) is printed as `info`, not
   asserted.
5d. Number key 2 and the Radar key: six ticks later the screen's last frame had drawn the radar heading up with at
   least one contact, and the designated drone's lock was `LOCKED`. The screen drew the drone inside the range
   (`at=PLACED`, read from the picture the screen's own cache last made) within 0.02 radii of where the Helm's
   `NavPlot.place` puts it (`helm=`, computed by the harness from the same eye and the screen's heading). After the
   2D plot key, six ticks later no radar was drawn.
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
11. Yawed to port, the radar was drawn heading up at her own attitude's heading (within 2 degrees), at least 10
   degrees from where she started. The drone, dead ahead before, stood to starboard (`x > 0.1`), at its place or as a
   strobe at its bearing, within 0.02 radii of where `NavPlot` puts it.
12. No bounded wait ran out, and every frame the harness took was written.

## Last run — 2026-10-16, Plot radar heading up (ADR-0134 Amendment 2, after its review) PASS; the same 14 Banks checks out of date

Run four times on this container (Xvfb, software rendering, 1280x720, GUI scale 2) after the independent review's
fixes. The radar is heading up on the world's level, and the tour yaws her at its end. The last run gave 42 checks ok
and the same 14 failures as below; all six radar checks were ok:

- Before the yaw: `RADAR shown=true drawn=1 up=HEADING heading=3.976372232284091E-5 ship=CONSOLE range=250
  selected=LOCKED at=PLACED(0.006,-0.423,h0.01) helm=(0.006,-0.423) attitude=0.0`. The screen drew the drone, 106 m off her bow, where
  the Helm's `NavPlot` puts it, and its ship is the console's own (`shipOwningPlacedBlock`).
- After `helm here yawleft` for 80 ticks and `stop`: `up=HEADING heading=304.1359788275829 ... selected=BROKEN
  at=STROBE(0.921,-0.389,h0.00) helm=(0.921,-0.389) attitude=304.1`. She turned 56 degrees to port. The drone left
  her arrays' view, so the report kept only its bearing and the lock broke. The radar drew it as a strobe on the
  starboard rim, where `NavPlot` puts that bearing.
- The runs before the last, and what each taught:
  - the first sent `helm 4`, the client's own ship id, which the server does not know (`SHIP_UNKNOWN`); `here` works;
  - the second's yaw check needed the drone's place, and after the turn there was only a bearing, so the harness now
    compares a strobe's direction with `NavPlot`'s direction to that bearing;
  - the third showed the strobe too faint beside its selection ring, so the strobe was given two lines and a stronger
    sector arc.
- The frames in [`target-page/`](target-page/) are the last run's:
  - `06e-plot-radar.png`: heading up, the drone ringed and locked dead ahead;
  - `06f-plot-radar-sweep.png`: a second later, the sweep a quarter turn on and the lock ring turned;
  - `06g-plot-radar-yawed.png`: after the yaw, north on the lower left rim and the drone a strobe to starboard.
- Not run live: NO FEED (the harness cannot take the report away), reduced motion and reduced flashing.
  `PlotRadarTest` covers the still sweep.

## Run of 2026-10-16, Plot radar bow up (before its review) PASS; the same 14 Banks checks out of date

Run twice with the first build of the radar, which turned contacts by her whole rotation (`up=BOW`). Both runs gave
40 checks ok and the same 14 failures; the four radar checks then were ok, with the drone at `PLACED(0.01,-0.42)`.
The independent review then replaced that frame (ADR-0134 Amendment 2), and these runs' frames were replaced.

## Run of 2026-10-16, Target page v2 (ADR-0134 Amendment 1) PASS; the same 14 Banks checks out of date

Run three times on this container (Xvfb, software rendering, 1280x720, GUI scale 2): twice while the page was tuned,
and once more after the independent review's fixes. The third run is the one kept. Every run gave 36 checks ok and the
same 14 failures as below.

- Number key 4 showed `PAGE TARGET` with the drone designated, and its shell was already held:
  `shape=SHAPE 230 edges`.
- `TARGETMODEL` is folded from the camera's eye, as the page is (`eye=true`):
  - shields `RAISED`, band 16/16;
  - faces `NOT_ENTITLED` (a Tactical seat has no `SENSORS`);
  - hull integrity `NO_DATA`;
  - weak points `NO_DATA`, mounts located 1, subsystems `NOT_ENTITLED`;
  - range 110 m; range rate steady.

  The first two runs folded it with no eye, so their logged range was the band, not metres.
- The frames in [`target-page/`](target-page/) are the third run's:
  - `06b-target-page.png`: the model assembling;
  - `06c-target-shape.png`: the page at rest;
  - `06d-target-sweep.png`: the sweep over the bubble.
- What a still cannot show: the turn, the boot-in's timing and the reduced-motion paths. Those are
  `TargetHoloMotionTest`'s; reduced motion and flashing were not run live.

## Run of 2026-10-14, Plot globe PASS; the same 14 Banks checks out of date

The globe this records was replaced by the radar (ADR-0134 Amendment 2); its frames are kept as what was judged.
Run twice for the first draft of ADR-0134 Amendment 2 (the Plot page's globe), on this container under Xvfb with
software rendering.

- **First run, at `a73e254`.** The globe was drawn, with the drone designated and `LOCK` on its row. But the two
  globe checks failed: the harness read the screen's record in the same tick as the key press, before a frame had
  drawn (`drawn=-1`, and `drawn=1` after turning back). At 106 m the drone also sat on the 1 km globe's own-ship mark
  (`target-page/06d-plot-globe-run1-1km.png`). The fix was the 250 m and 500 m steps, and a read six ticks after the
  press.
- **Second run, at `bb5d864`.** All three globe checks ok: `GLOBE shown=true drawn=1 range=250 selected=LOCKED`, then
  `shown=false drawn=-1`. The frame is [`target-page/06d-plot-globe.png`](target-page/06d-plot-globe.png), named
  before the Target page's sweep frame took `06d`. The Target page passed again. The failures were the same 14
  out-of-date Banks checks as below, and no others.

## Run of 2026-10-14, Target page PASS; 14 Banks checks out of date

Run twice on this container (Xvfb, software rendering) for ADR-0134, at `04837da` and again at `e74f1dc` after the
review fixes. Both runs gave the same result: 36 checks ok, 14 failed.

**The Target page passed, both runs:**
- Number key 4 showed `PAGE TARGET` with the drone designated.
- 152 ticks later the client held the drone's own disclosed shell, and the report entitled it to be drawn:
  `shape=SHAPE 230 edges`.
- Its frames were replaced by the 2026-10-16 run's.

**The 14 failures are this harness being older than #469, not the Target page.** #469 (2026-10-12) gave the
Endeavour her own LIGHT phaser arrays, so:
- `inspect` lists 9 arrays, not 7;
- two more face each side;
- the port and starboard bank counts are one higher;
- the forged FIRE ALL BEARING now finds the Endeavour's own arrays able to fire along their facings.

The torpedo-salvo key was not live with a target in either run; that was not investigated here.

None of the 14 touches the Target page. Bringing the Banks assertions up to the Endeavour's current fit is a separate
change, left for a follow-up rather than widening ADR-0134's.

## Run before — 2026-09-29, PASS (48 of 48)

Host: the cloud build container (Linux, 16 GB, no GPU), with Xvfb and Mesa llvmpipe software rendering.

| Beat | The server's answer |
|---|---|
| Arrays | 7 phaser arrays, all operational: 2 LIGHT, 2 CAPITAL and 3 STANDARD. 3 face port, 3 face starboard, 1 faces the bow. |
| Forged FIRE ALL BEARING, no target | all 8 energy mounts `NO_TARGET`, nothing fired |
| PORT PHASERS, no target | `FIRED 3` along their facings |
| FIRE ALL BEARING, drone locked | Bow turret `FIRED 1`, `HIT 1`. Bow array `FIRED 1`, `HIT 1`. Port and starboard `NOT_BEARING 3` each. |
| TORPEDO SALVO | the bow tube `FIRED 1` |
| A mount key | exactly one mount fired: W1, the bow beam |
| PD OFF, then PD AUTO | `inspect` read `mode=OFF`, then `mode=AUTO` |
| BOW PHASERS, with an array behind her front wall | `OWN_HULL 1` for that array, while the clear bow array fired and hit |

The film is `tactical-banks.mp4`, and the run saved 12 frames.

It took three runs, and the first two found three things:
- **Extraction.** `capture.sh` stripped each log prefix with one greedy `sed` alternation. That cut
  "bank fire result" to "fire result", so no answer matched and every fire check failed although
  the server had answered each press correctly. Each prefix now has its own anchor, and `grep -a`
  reads past a stray control byte.
- **The selector.** After Banks, the selector now offers Tractor (ADR-0073 D6), not Sections.
- **Stray lock text.** The designated lock's row from the Sections page ("Lock 1 — locked",
  "80% strong") was drawn over the PORT and STBD bank rows. Flushing before the Banks page's cover
  did not stop it. The panel now skips its section boxes whenever a page covers them, and the third
  run's frames are clean. `TacticalConsolePanelTest` pins it.

## What this does not prove

- The drone sits dead ahead, so no port or starboard array ever bears on it. Their designation-aimed
  fire (arc, lead, hit) is left to `WeaponBankFireHandlerAuthorityTest` and the planner's tests.
- One seat. A second seat's designation being unusable is proved in process
  (`WeaponBankFireHandlerAuthorityTest`), not here.
- The torpedo launches inside its arming distance, so its outcome (`DUD` or a hit) is not asserted.
- Rendering is llvmpipe under Xvfb: frame rate and shading are not a GPU's.
