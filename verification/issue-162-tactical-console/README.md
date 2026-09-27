# Issue #162 — Tactical console: what a real client draws

Screenshots of the redesigned Tactical console, drawn by the real `TacticalConsolePanel` onto the real
`TacticalConsoleSurface` in a real development client. This covers the issue's "Manual" verification
item: the six states below. Read the limits before treating any of it as more than it is.

| File | What it is |
|---|---|
| [`no-target.png`](no-target.png) | nothing designated: three contacts held, no locks, a nominal ship |
| [`partial-scan.png`](partial-scan.png) | BETTER-tier target, whole-hull solution, locked; SENSORS fields UNKNOWN |
| [`full-scan.png`](full-scan.png) | DEEP-tier target, subsystem solution, locked; the same fields UNKNOWN |
| [`jammed.png`](jammed.png) | severe interference: the target lock DEGRADED by INTERFERENCE, and one more |
| [`under-fire.png`](under-fire.png) | shields down, CRITICAL alerts, hot weapons, PD engaging, empty magazine |
| [`colour-safe.png`](colour-safe.png) | the `under-fire` inputs with the colour-safe palette on |
| [`states.txt`](states.txt) | machine-written: inputs, every line the view decided, and the layout audit |
| [`capture.sh`](capture.sh) | takes all of the above in one client launch |
| [`TacticalConsolePreview.java.txt`](TacticalConsolePreview.java.txt) | the temporary harness, as `.txt` |

## How the pictures were made

The harness builds, for each state, the three per-seat projections a Tactical seat receives — a
`ScienceProjection`, a `BridgeReadoutProjection` and a `TacticalReadinessProjection` — as the test
fixtures do (`TacticalFixtures`, `TacticalConsolePanelTest`). It feeds the report's locks to a real
client `LockTracker` exactly as `ScienceClientState.accept` does (`ScienceHudPresentation.lockRowsOf`
plus the report's own scan tiers) and advances it 200 ticks so every eased value has settled. It then
calls `TacticalConsolePresentation.viewOf` and `TacticalConsolePanel.render` with the real surface.
The command buttons are added by `TacticalConsoleScreen.init`, not by the panel, so the harness draws
them itself: vanilla `Button`s at the panel's own `fireSlot()`, `launchSlot()`, `pointDefenseSlot(i)`,
`overchargeSlot(region, boost)`, `designateSlot()` and `releaseSlot()`, with `init`'s labels, and —
since [ADR-0060 D13](../../docs/decisions/0060-shield-balance-impact-localization-and-combat-presentation.md)
— the shield colour control at `shieldColourSlot()`, labelled by `ShieldColourControl` from the
scene's own readout, as the screen labels it.

The panel is centred in a 640×360 GUI (1280×720 window, GUI scale 2), which is where a
`TacticalConsoleScreen` of the same size would put it (`leftPos` 82, `topPos` 47). Each PNG is cropped
to the panel, a one-line caption naming the state, and a margin.

Every draw also goes through an auditing surface that measures text with the client's own font. For
each state, `states.txt` reports text outside the panel or past its section's box, text overlapping
other text, a button or the lock row, text the panel had to cut short (`clip`), rows hidden behind a
"+N more" count, own-shield text off its region's row (the N/B buttons are on that grid), a lock row
taller than its box, and button labels too wide for their buttons (vanilla buttons scroll those).
The shield colour control's label is audited twice: as drawn, and at its widest
(`Shields: VIOLET ▸`), since a crew can choose violet.

The captures were regenerated for ADR-0060 D13. The view each state decides is unchanged, line for
line (`states.txt`'s `view` lines); what changed is the title row, which now ends in the shield
colour control, and the audit, which found no defect in any state.

## What each shot shows

Unless it says otherwise, a shot uses `AccessibilityConfig.defaults()`: default palette, text
alternatives on. So every value that is not normal carries its cue in front of it (`>` selected,
`-` disabled, `~` stale, `!` warning, `!!` critical, `#` locked). The ship is NOMINAL with six shield
regions at 100% (idle feed, 100% overcharge), and the armament is W1 and W2 beams READY, W3 spinal
charging, L1 torpedo 4/4 and L2 missile 12/12 ARMED, and two idle AUTO point-defense mounts —
except in `under-fire` and `colour-safe`. Exact inputs for every state are the `inputs` lines in
`states.txt`. Every scene's readout reports the default colour, so every shot shows
`Shields: BLUE ▸` at the right end of the title row, clear of the ship's condition.

- **`no-target.png`** — Science report with contacts C-3 and C-5 (BASIC) and C-7 (BETTER), no
  solution, no locks, band NONE, PD counts 0 off / 2 auto / 0 manual. Shows `Tgt - none`, `Held 3`,
  `Lock - no target`, `Shields - none`, `Intf none  Jammed 0 of 0`; the right column is the nominal
  armament and shields; the command bar and the designation buttons are all drawn.
- **`partial-scan.png`** — C-7 at BETTER with SHIELDS and WEAPONS grants (no SENSORS), scan 45% of
  the way to DEEP, solution 62% on the whole hull, lock LOCKED / SUSTAINED at 70%. Shows
  `Tgt > 7  Scan classified 45%`, `Sol 62% hull`, range, bearing 90°–113°, size, IFF, motion,
  confidence, `Plot close`; the shared lock indicator (closed ring, `Lock 7 — locked`, `70% strong`);
  `Shields ! raised`, `Str 10/16`, and `Faces ~ UNKNOWN (role)` / `Freq ~ UNKNOWN (role)`, since
  per-region charge and exact frequency need SENSORS.
- **`full-scan.png`** — as above at DEEP (scan at its maximum), solution 81% on subsystem #2,
  SHIELD_EMITTER, lock at 90%. Shows `Scan analysed max`, `Sol 81% shield emitter`, `Plot tight`, and
  the same two UNKNOWN (role) rows: scanning deeper does not give Tactical what its role is not
  entitled to.
- **`jammed.png`** — the `full-scan` target plus C-9 (BETTER, unshielded). Both locks were published
  LOCKED / SUSTAINED, then 60 ticks later DEGRADED / INTERFERENCE (C-7 at 30%, C-9 at 25%), band
  SEVERE; suite band SEVERE; solution down to 38%. Shows the lock indicator amber with a red meter
  (`30% weak`), `being jammed`, `interference severe`; `+1 other` on the LOCK heading row; EWAR
  `Intf !! severe  Jammed ! 2 of 2`.
- **`under-fire.png`** — ship CRITICAL (red border) with four shield alerts: Forward collapsed and
  Port overheating (CRITICAL), Starboard overcharge stress and Ventral tripped (WARNING), all four
  shown in the alert band. Own shields: `Fore !! DOWN / !! cut`, Aft 100% fed, `Port !! 18% / ! low 45%`,
  `Stbd ! 42% / ! low 70% / > 130%` overcharge, Dorsal 90% fed, `Ventral - OFF`. Weapons:
  `W1 beam ~ CYCLE 4s` (heat `! 75%`), `W2 beam !! OVERHEAT` (`! 100% low`, heat `!! 135%`),
  `W3 spin !! NO PWR` (`!! 15% cut`). Ordnance: `L1 torp ! MAG EMPTY` (`! 0/4`),
  `L2 msl ~ CYCLE 3s` (`5/12 +6s`, heat `! 65%`). Point defense: `Array ! mixed 3/1/0`,
  `Engaging ! 3 of 4`, `State ! 1 short of power`. Target as in `full-scan` at 76%, locked at 85% with
  `interference light`; EWAR `Intf ! light  Jammed 0 of 1`.
- **`colour-safe.png`** — the `under-fire` inputs with `colorSafePalette` on (and text alternatives on).
  Greens become teal, the lock meter blue, and warning and critical both move to the orange/vermilion
  end of the ramp.

## What the audit and a look at each picture found

In all six states, measured with the client's font (`states.txt`, `0 defect(s)` on every state):

- no text left the panel or its section's box;
- no text was cut short, and no row was hidden behind a "+N more" count;
- no text overlapped other text, a button or the lock row;
- every own-shield row sits on its region's row, level with that region's N/B buttons;
- the lock row fits its box (26 px locked, 36 px with an interference line, 46 px jammed; the box is
  50 px);
- every button label fits its button, so none scrolls and the stills are not a frame caught
  mid-scroll.

Looking at the six PNGs agrees: nothing clipped, overlapping or misaligned. Observations that are not
layout faults:

- **Colour-safe, warning versus critical.** In the colour-safe shot, critical (`!! DOWN`, `!! 18%`)
  and warning (`! MAG EMPTY`, `! low 45%`) are close in hue. They are told apart by the `!!` / `!`
  cues and the words, not by colour — the same limit Issue #163 recorded for `AlertPalette`'s ramp.
- **Border.** The CRITICAL border is a darker red with the colour-safe palette than without it.
- **Fixed boxes leave gaps by design.** The fourth Weapons row is empty with three mounts, and the
  LOCK box is mostly empty when no lock is held.

## What was not proved

- **The inputs are synthetic.** Every projection is built in code. Nothing here shows a server
  publishing them, the readiness channel carrying them, or a seat at a console in a world.
- **Drawn on the title screen, not by `TacticalConsoleScreen`.** The harness paints over the title
  screen. No container menu, `renderBg`, bound station, `AccessibilityHolder`, or the screen's
  cache that rebuilds the view only when its inputs change is involved.
- **The buttons are the harness's own** — same slots, labels and size, but not added by `init`. No
  click, hover, tooltip, or `handleInventoryButtonClick` was exercised.
- **One GUI scale (2) and one window (1280×720).** The panel is designed to fit the 480×270 GUI a
  1080p display auto-selects at scale 4, with 2 px to spare each side; that fit is asserted by
  `TacticalConsolePanelTest`, not shown here. English only.
- **A still frame.** The client tick is frozen, so the lock ring's pulse and easing are not shown.
  Rendering is llvmpipe software OpenGL under Xvfb.

## Reproducing it

The harness is not part of the mod.

1. Copy `TacticalConsolePreview.java.txt` to `TacticalConsolePreview.java` in
   `modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/bridge/`.
   That package, because the audit reads `TacticalConsolePanel`'s package-private layout (`BOXES`,
   `box()`, `COLUMN_WIDTH`, `ROW`, `COLUMNS_TOP`, `componentOf`, `valueOf`).
2. In `VoidcraftClientBootstrap.onInitializeClient`, after `ScienceHud.registerAll();`, add
   `dev.voidcraft.adapter.fabric.client.bridge.TacticalConsolePreview.register();`.
3. Under Java 17 (`JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64` here), run
   `verification/issue-162-tactical-console/capture.sh all`, or name states: `capture.sh jammed under-fire`.
   Output goes to `build/reports/tactical-console/` unless `--out <dir>` is given. It needs `Xvfb`
   and `ffmpeg` and installs nothing. It runs Gradle `--offline`; on a machine that has never
   downloaded Minecraft's assets, `:downloadAssets` fails offline, so run the first capture with
   `CAPTURE_ONLINE=1`. With assets cached, all six states take about a minute.
4. **Revert steps 1 and 2.** They must never be committed. The harness in the source tree also
   breaks `LockIndicatorConsumersTest`.

The script writes each state's name to `/tmp/tacticalconsolepreview.state`, waits for the harness to
log `TACTICALCONSOLEPREVIEW drew <state>`, grabs the root window with ffmpeg (`-draw_mouse 0`, and
Xvfb runs `-nocursor`), and crops `972x574+154+64`. That crop assumes a 476×266 panel centred in a
640×360 GUI. The harness flushes the title screen's pending draws and draws at z+500, because the
title screen's own text is otherwise flushed after it and shows through the panel.
