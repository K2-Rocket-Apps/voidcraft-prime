# Issue #161 — ship alerts: what a real client shows

These are screenshots of the combat HUD and the console alert strip. The real `ShipAlertPresentation`,
`ShipAlertDrawing` and `ConsoleAlertStrip.place` drew them in a real development client. This is the
"Manual" item in the issue's Verification section. Read the limits below before treating any of it
as more than it is.

Every state was captured at two window sizes, both at GUI scale 2:

- 1280×720, a 640×360 GUI: `<state>.png` and `states.txt`
- 1920×1080, a 960×540 GUI: `<state>-1920x1080.png` and `states-1920x1080.txt`

| State | What it is |
|---|---|
| `hud-single` | combat HUD, **one alert**: a single shield hit |
| `hud-mixed` | combat HUD, **mixed burst**: a hull breach, 12 shield hits and 3 point-defense volleys, plus a torpedo, a reactor heat alarm and jamming that a passenger is *not* shown |
| `hud-saturating` | combat HUD, **saturating burst**: all sixteen kinds live at once (52 occurrences) |
| `tactical-strip` | the alert strip at the **Tactical** console, same burst, seat domains `{SHIELDS, WEAPONS}` |
| `engineering-strip` | the alert strip at the **Engineering** console, same burst, seat domain `{POWER}` |
| `captain-strip` | the alert strip at the **Captain's** console (`{COMMAND}`, OVERVIEW scope), same burst: the roll-up case |
| `colour-safe` | `hud-saturating` with `colorSafePalette` on |
| `no-text-alternatives` | `hud-saturating` with `textAlternatives` off |
| `motion-flash` | `hud-mixed` two client ticks after the rows first appear, at the trough of the critical pulse. Left: default settings. Right: `motionReduced` + `flashReduced` |

Other files:

- `states.txt` and `states-1920x1080.txt` record, for each state:
  - the inputs and the server book's live alerts;
  - what went on the wire for that observer;
  - the strip's `Placement` and whether it overlaps the panel;
  - the client font's width for every drawn string, and what was actually drawn wherever a row had to be fitted.

  Each file also contains an audit of every alert kind against every surface.
- [`capture.sh`](capture.sh) takes one window size per client launch.
- [`AlertPreview.java.txt`](AlertPreview.java.txt) is the temporary harness that `capture.sh` needs. It is kept as `.txt` so no build tool picks it up.

## What is real and what is not

Every stage after "an occurrence was raised" is production code:

1. A server-side `ShipAlertBook` receives `raise` and `replaceConditions` calls. It handles aggregation by kind, level clamping, lifetimes and the cap on held subjects.
2. Its `live(tick)` becomes a `ShipAlertView`. The real `ShipAlertProjector` routes and redacts that view for one observer:
   - unseated, for the HUD;
   - seated, with the domains from `StationPermissions.standard()`, for Tactical, Engineering and Captain.
3. The projection is version-stamped and sent through `ShipAlertPacket.roundTrip`. Every state logs `round trip equal: true` and a body size of 20–70 bytes.
4. A real client `ShipAlertBoard` accepts it and applies ordering, local expiry and the surface cap.
5. A real `ShipAlertPresentation` makes the frame, and `ShipAlertDrawing.draw` draws it with the arguments the HUD and the strip pass:
   - **HUD:** `ShipAlertHud.WIDTH`, top right, 6 px margin.
   - **Strips:** `ConsoleAlertStrip.place(...)`, then `placement.yFor(frame)` and `placement.width()`, drawn at `placement.x()`, with a board cap of `max(1, placement.rows())`. The strip is skipped when there are fewer than 2 lines of room, and shows only header and "+n more" when there is room for no rows. This is the same sequence as `ConsoleAlertStrip.draw`; the harness does not copy any of its arithmetic.

What is **not** real:

- **The harness raises the occurrences.** `ShipAlertFeed` and `ShipAlertConditions` are not reacting to a fight. No ship, shield or reactor exists; ship id 42 is only a number.
- **It is the title screen, not a world.**
  - `ShipAlertHud.render` and `ConsoleAlertStrip.draw` both begin by finding the ship the player is aboard. With no player, the harness calls the rest of their bodies itself.
  - The HUD's own two lines are the one copied piece: the width `min(WIDTH, guiWidth - 12)` and the x position `guiWidth - width - 6`.
- **The client tick is frozen in each state.** Rows arrive on tick 1800 and are drawn on tick 1818, so they have settled and the header pulse is at its peak. A still cannot show motion, so `motion-flash` freezes a mid-animation tick instead.
- **The console panels.**
  - Tactical is the real `TacticalConsolePanel`, but with no Science report and none of the screen's buttons.
  - **Engineering (216×350) and Captain (216×90) are placeholder rectangles** at their screens' real sizes; their contents are not drawn.
  - The world-dimming `renderBackground` is replaced by a flat fill.
- **Scope of the setup:** one GUI scale (2), English only, software rendering (Xvfb, Mesa llvmpipe) on 4 CPUs. No audio cue was exercised.
- **Code version.** The final captures ran against the side-strip fallback in `ConsoleAlertStrip.place`, committed as `774aca9` (see "Found in the second pass").

## Findings of this harness, and their fixes

The first capture pass ran against commit `ff16610`. It found three defects. All three were fixed in the
main code (`7ceae88`), and every state was re-captured at both sizes. The numbers below come from the client's own font. Text room is the box width minus 6.

1. **The strip covered the console at a 640×360 GUI.**
   - *Before:* neither Tactical (266 tall) nor Engineering (350 tall) left room below the panel, so the strip was placed above and clamped to `y = 0`. It covered **12 px of Tactical** (its title row) and **54 px of Engineering**.
   - *Fix:* `ConsoleAlertStrip.place` puts the strip on whichever side has more room and shows only as many rows as fit. It never overlaps the panel.
   - *Now:* **0 px of overlap in every state at both sizes**. The harness measures the intersection of the strip's rectangle with the panel's in both axes.
     - Tactical at 640×360 hangs below the panel with 1 row: `HULL BREACH` and "+8 more", 37 px tall.
     - At 960×540, all three strips show 3 rows below their panels.
2. **The HUD cut off point defense's count.**
   - *Before:* `[CAUTION] POINT DEFENSE ENGAGING ×3` measured 192 px in a 184-px row. A right-hand ellipsis removed exactly the `×n` that aggregation exists to show; every count of 2 or more was affected.
   - *Fix:* `ShipAlertDrawing` now drops the subject first, then shortens the alert name. It never cuts the level tag or the count. `ShipAlertHud.WIDTH` also went from 190 to 220.
   - *Now:* the same row is 192 px in 214 px of room and fits whole (`hud-mixed`, `hud-saturating`, `colour-safe`).
3. **The Engineering strip cut off the reactor's number.**
   - *Before:* `[CRITICAL] REACTOR WARNING — reactor #3` measured 215 px in 210 px of room.
   - *Fix:* strips are widened to 280 px where the screen allows.
   - *Now:* the row fits in 274 px of room (`engineering-strip-1920x1080`).

**Only one row drawn in the re-captured states needed fitting:** the Engineering side strip at 640×360, described below. The all-kinds audit uses the widest possible row, `[max level] KIND ×9999 — subject`, with a realistic subject. It still finds four rows that need fitting; each keeps its level tag and count, and loses only the tail of the subject:

```
DamageControl strip 280: "[CRITICAL] HULL BREACH ×9999 — deck cell -286699…"
DamageControl strip 280: "[CRITICAL] DECOMPRESSION ×9999 — pressure path …"
DamageControl strip 280: "[CRITICAL] FIRE ABOARD ×9999 — deck cell -2866995…"
Helm / Engineering 280:  "[CRITICAL] PROPULSION OFFLINE ×9999 — component …"
```

`SHIELDS COLLAPSED ×9999` (188 px) and `POINT DEFENSE ENGAGING ×9999` (210 px) now fit the 214-px HUD. The header never clips; the widest is 126 px.

### Found in the second pass

- **At a 640×360 GUI the Engineering console showed no strip at all.**
  - *Before:* the panel is 350 tall and centred at y=5, which leaves 3 px of room above and below. `place` returned `lines=0`, and the strip was skipped. A seated engineer got no alert strip at that size.
  - *Fix:* when there is no room above or below, `place` falls back to a strip **beside** the panel. It goes on the wider side, aligned with the panel's top, and its width is the smaller of 280 px and the room there. It needs at least 150 px. `Placement` gained an `x`, and `draw()` draws at `placement.x()`.
  - *Now:* `Placement[below=true, x=430, edge=5, width=208, lines=31, rows=3]`. The strip is drawn to the right of the panel at x=430 y=5, 208×59. It overlaps the panel by 0 px (the rectangles are 0 px apart in x) and runs 0 px off screen. It shows 3 rows and "+7 more" (`engineering-strip.png`).

### What remains, observed and not fixed

- **The side strip is too narrow for the reactor's number.** At 208 px wide it leaves 202 px of text room. `[CRITICAL] REACTOR WARNING — reactor #3` is 215 px, so the drawing sheds the subject first and draws `[CRITICAL] REACTOR WARNING — reacto…` (201 px). The level tag and alert name survive, as designed, but the reactor's number, the one thing Engineering needs, is the part that goes. This is finding 3 again, confined to the side placement at this GUI size. At 960×540 the strip sits below the panel, 280 px wide, and the row fits.
- **Below or above the panel, the strip is wider than a narrow panel, and only to the right.** A 216-wide panel gets a 280-wide strip that starts at the panel's left edge, so it sticks out 64 px to the right. The Captain captures at both sizes, and the 960×540 Engineering capture, show this. It covers nothing of the console. It does not apply to the side strip.
- **At 640×360, Tactical shows 1 row and "+8 more".** Nothing is hidden behind the panel any more; the cost is that fewer alerts are listed.

## What was proved

- A real development client boots with this change and renders every state above, at both sizes, without error.
- **Routing, as the pixels show it.**
  - The passenger HUD shows only the four announced kinds (breach, shields collapsed, shield hits, point defense), with no subject. The torpedo, reactor alarm and jamming in the mixed burst never reach the HUD's wire.
  - Tactical sees `SHIELDS COLLAPSED — Aft` with its subject, and the breach without one.
  - Engineering sees `REACTOR WARNING — reactor #3`.
  - The Captain sees every kind, with no subjects. Its roll-up reads **+13 more**: 8 entries projected, 8 rolled up on the server, 3 shown.
- **Aggregation.** 40 shield hits are drawn as one row, `SHIELDS HIT ×40`, and 3 torpedoes as `×3`.
- **Accessibility.**
  - Colour-safe switches to the Okabe–Ito ramp: critical `D55E00`, caution `F0E442`.
  - With text alternatives off, the `[LEVEL]` tag disappears from every row, and the header still spells out the level.
  - Reduced motion puts rows at rest immediately: the slide is 0 px instead of 11 px.
  - Reduced flash holds the critical header at full brightness: intensity 1.00 instead of 0.45.
  - All of these are visible in stills. The pulse and the slide as *motion* are not.

The client log on this host is not UTF-8, so `states*.txt` show `×`, `—` and `…` as `x`, `-` and `~`. Every width was measured on the real string.

## Reproducing it

The harness is not part of the mod.

1. Copy `AlertPreview.java.txt` to
   `modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/alert/AlertPreview.java`.
   It has to be in that package because it calls the package-private `ShipAlertDrawing.rowLine` to log what a fitted row actually drew.
2. In `VoidcraftClientBootstrap.onInitializeClient`, after `ScienceHud.registerAll();`, add
   `dev.voidcraft.adapter.fabric.client.alert.AlertPreview.register();`.
3. Under Java 17, **with no other Gradle build running in this checkout**, run:
   - `verification/issue-161-ship-alerts/capture.sh all`
   - `capture.sh all --size 1920x1080`

   Notes:
   - Output goes to `build/reports/ship-alerts/` unless `--out` is given.
   - The script needs `Xvfb` and `ffmpeg`, and installs nothing.
   - It runs Gradle with `--offline` unless `CAPTURE_ONLINE=1` is set. The first run on a fresh cache needs the network to download Minecraft's assets.
4. **Revert steps 1 and 2 before committing anything.** A commit made while the harness is installed picks it up: this happened once during Issue #161 and was reverted in `987b06e`.
