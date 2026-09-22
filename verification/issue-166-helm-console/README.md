# Issue #166 — Helm console: what a real client draws

Screenshots of the redesigned Helm console, drawn by the real `HelmConsolePanel` onto the real
`HelmConsoleSurface` in a real development client. This covers the issue's "Manual" verification
item: screenshots at rest, at speed, while saturated, while power-starved, and with degraded
actuators — plus two states that were cheap once the harness existed and make the
"`POWER_STARVED` versus `ALLOCATOR_FAILED` are distinguishable" acceptance criterion visually
provable rather than asserted. Read the limits before treating any of it as more than it is.

| File | What it is |
|---|---|
| [`at-rest.png`](at-rest.png) | idle, no control token, zero velocity |
| [`at-speed.png`](at-speed.png) | under control, 46.5 m/s forward, thrust fully achieved, a real attitude reading |
| [`saturated.png`](saturated.png) | `SATURATED`, achieved 56% of 12000 N asked, a visibly short red bar |
| [`power-starved.png`](power-starved.png) | `POWER_STARVED`, two actuators excluded for it by name, attitude unavailable |
| [`degraded-actuators.png`](degraded-actuators.png) | 3 degraded actuators, 1 `DESTROYED` + 2 `HEAT_LOCKED` excluded, all three assists armed |
| [`allocator-failed.png`](allocator-failed.png) | `ALLOCATOR_FAILED`, 0% achieved, `CRITICAL` red border — contrast this with `power-starved.png` |
| [`no-signal.png`](no-signal.png) | console not bound to a ship (`HelmConsoleView.absent()`) |
| [`states.txt`](states.txt) | machine-written: inputs, every line the view decided, and the layout audit |
| [`capture.sh`](capture.sh) | takes all seven states in one client launch |
| [`HelmConsolePreview.java.txt`](HelmConsolePreview.java.txt) | the temporary harness, as `.txt` |

## How the pictures were made

The harness builds, for each state, the exact argument list `HelmConsolePresentation.viewOf` takes
— status, token, velocity, an `Optional<ShipAttitude>`, an `Optional<PropulsionFaultCode>` allocator
fault (every state here passes `Optional.empty()`; `viewOf` gained this parameter after this fix
landed, unrelated to it), requested force, achieved permille, an `ActuatorExclusionSummary`, the
three counts, the three assist flags, an `Optional<ControlLeaseProjection>`, and the ship alert
ordinal — then calls the real `viewOf` and the real `HelmConsolePanel.render` onto
the real `HelmConsoleSurface`, wrapped in an `Audit implements HelmConsolePanel.Surface` that passes
every call through and records where each `text`/`rect` call landed. Helm's `Surface` has only three
methods (`panel`, `text`, `rect` — no `width`, `clip`, or `lockRow` the way Tactical's does), so the
audit is much smaller than Issue #162's: it measures each text's width itself with the client's own
font (`Font.width(Component)`, the same call `HelmConsoleSurface` would otherwise make internally),
and checks that every rectangle stays inside `[left, left+PANEL_WIDTH) x [top, top+PANEL_HEIGHT)`
and that no two text rows overlap. The maneuver buttons `HelmConsoleScreen.init` would add are drawn
by the harness itself as vanilla `Button`s at the panel's own offsets (`BUTTONS_TOP_OFFSET` plus
`HelmConsoleScreen.init`'s own grid), so the picture reads as the whole console — they are not
audited, since Helm's `Surface` carries no per-slot layout data the way Tactical's `Slot`s did.

The panel is centred in a 640×360 GUI (1280×720 window, GUI scale 2) — the same window and scale
Issue #162's `TacticalConsolePreview` used — which puts Helm's 216×222 panel at GUI `(212, 69)`
(216×212 pre-fix, at `(212, 74)`; the fix's extra content row moved the panel 5 px higher and made
it 10 px taller, GUI-space, while centred). Each PNG is cropped to a wide, short band around the
panel (`capture.sh`'s crop is `1200x530+40+90` in real pixels, up from the pre-fix `1200x480+40+108`
— the panel's real-pixel bottom edge, and the maneuver grid's own bottom edge below it, both moved
down since `BUTTONS_TOP_OFFSET` grew by more than the panel moved up, so the old crop's tight
bottom margin, 0 px against the emergency-stop button's own bottom edge, would have clipped it by
10 px against the fixed layout — the new crop widens that margin instead of leaving it tight again)
rather than a tight margin the way Tactical's crop is: Helm's panel is much narrower than Tactical's
(216 px against 476 px), but the caption line naming the state (`Issue #166 preview:
degraded-actuators (synthetic inputs, title screen)`) is wider than the panel itself, so a tight
crop would cut the caption off. The wider band costs nothing but a little empty background on both
sides of the panel in every shot.

## What each shot shows

Every shot uses `AccessibilityConfig.defaults()`. The exact arguments for every state are the
`inputs` line in `states.txt`; what follows is what the panel drew from them.

- **`at-rest.png`** — `present=true`, `status=IDLE`, `tokenHeld=false`, velocity `(0,0,0)`,
  attitude `(214°, 0°, 1°)` (a real reading — the ship is docked and level, not mid-flight), no
  thrust requested. Shows `Control: NONE`, `Status: IDLE`, `Speed 0.0 m/s  --`,
  `Attitude HDG 214°  PITCH 0°  ROLL 1°`, `Thrust 0 N  --`, `Achieved: 100%` with a full green bar
  (nothing was asked, so the gap is zero by convention — the same convention
  `HelmConsoleView.absent()` uses), `Assists: NONE`, `Excluded: NONE`, `Degraded actuators: 0`,
  `Ship condition: NOMINAL`. **0 defects.**
- **`at-speed.png`** — `present=true`, `status=UNDER_CONTROL`, `tokenHeld=true`, velocity
  `(1.2, 0.3, 46.5)` m/s (speed ≈46.5, dominantly `+Z`), attitude `(87°, 11°, -6°)`, requested
  `(0, 300, 9200)` N, `achievedPermille=1000`, damping and heading-hold armed, control held by
  `Kestrel` with 9000 ticks left. Shows `Control: HELD by Kestrel`, `Status: UNDER CONTROL` (two
  rows), `Speed 46.5 m/s  Forward`, the attitude line, `Thrust 9205 N  Forward`, `Achieved: 100%`
  with a full green bar, `Assists: DAMP HDG-HOLD`. **0 defects.**
- **`saturated.png`** — `status=SATURATED`, velocity `(0.5, -0.2, 22.0)`, attitude
  `(94°, 3°, 14°)`, requested `(0, 0, 12000)` N, `achievedPermille=560` (gap 440, well under 1000).
  Shows `Status: SATURATED` on its own row, `Thrust 12000 N  Forward`, `Achieved: 56%` with a bar
  about half filled and coloured red (`ConsoleBar.stateFor(gap=440, warn=150, crit=400)` →
  `CRITICAL`, since 440 ≥ 400) — a visibly short bar with a visibly large unfilled track, exactly
  what "a visible thrust gap" means. `Ship condition: CAUTION` (shipAlert 1). **0 defects.**
- **`power-starved.png`** — `status=POWER_STARVED`, velocity `(0.1, 0.0, 8.0)`,
  **attitude `Optional.empty()`** (this client has no render transform for the ship yet — a real
  condition, not only a possible one), requested `(0, 0, 6000)` N, `achievedPermille=430`,
  `exclusions=(0,0,0,0,2,0)` — **`powerStarved=2` and nothing else**. Shows
  `Status: POWER STARVED` in red, `Attitude N/A` (dim, the "stale" colour), `Achieved: 43%` red,
  and — the acceptance-criterion line — `Excluded: 2 POWER STARVED`. `Ship condition: WARNING`.
  **0 defects.**
- **`degraded-actuators.png`** — `status=SATURATED` (chosen deliberately: a saturated
  solve with actuators missing, not `POWER_STARVED` again, so this state reads as a different
  problem), velocity `(0, 0, 15.0)`, attitude `(310°, -4°, 22°)`, requested `(0, 0, 9500)` N,
  `achievedPermille=740`, `exclusions=(destroyed=1, 0, 0, heatLocked=2, 0, 0)` — two named reasons
  for variety — `degradedCount=3`, and all three assists armed. Shows
  `Excluded: 1 DESTROYED, 2 HEAT LOCKED`, `Degraded actuators: 3`,
  `Assists: DAMP HDG-HOLD VEL-MATCH`. **0 defects.**
- **`allocator-failed.png`** — `status=ALLOCATOR_FAILED`, velocity `(0, 0, 5.0)` (coasting),
  requested `(0, 0, 4000)` N (still asked), **`achievedPermille=0`** (the solve did not run at all,
  as against `power-starved`'s 430 — a partial solve that excluded two actuators by name),
  **no exclusion rows** (a solver failure names no per-actuator reason, which is the whole visual
  point of contrasting this with `power-starved.png`), `shipAlertOrdinal=3`. Shows
  `Status: ALLOCATOR FAILED` in red on its own row, `Achieved: 0%` with an empty bar, and — unlike
  every other shot here — a full `CRITICAL` red panel border (`ConsoleChrome.panel` only overrides
  the border at alert ordinal 3; `power-starved.png`'s ordinal 2 leaves Helm's own cyan border alone
  and only colours the affected lines). **0 defects.**
- **`no-signal.png`** — `present=false`. `HelmConsolePresentation.viewOf` returns
  `HelmConsoleView.absent()` before touching any of the other arguments. Shows only the heading and
  `NO SIGNAL`, styled `ConsoleState.DISABLED` — no maneuver readout, no bar, nothing else. This is
  the same "no signal" text every bridge console uses for an unbound station.
  **0 defects.**

## What the audit found

**Re-run against the fixed code (see "Reproducing it" below): zero defects across all seven
states.** The Control/Status overflow this section used to report is gone.

The original run of this harness (against the pre-fix code) found the `Control: HELD by <name>
Status: <STATUS>` line running past the panel's own right edge in five of the seven states —
`UNDER_CONTROL` by 36 px, `SATURATED` by 14 px, `POWER_STARVED` by 36 px, `ALLOCATOR_FAILED` by
52 px — because `HelmConsolePanel.drawControlAndStatus` concatenated the token/holder text and the
status text onto one line with no width budget between them. The fix
(`HelmConsolePanel.drawControl` and `drawStatus`, two separate calls in place of the old single
`drawControlAndStatus`) draws them as two rows instead, which is why the panel grew from
212 px to 222 px tall (`PANEL_HEIGHT`) and the maneuver grid moved down 10 px
(`BUTTONS_TOP_OFFSET` 134 → 144) — both reflected in `HelmConsolePanel.java`, this harness, and
`capture.sh`'s crop, all as they now stand.

Measured with the client's own font (`states.txt`'s `info:` lines), every row in every state now
sits well inside the panel:

- `Control:` rows (`x=6, y=30`) top out at `w=124` (`'Control: HELD by Kestrel'`, every state that
  shows a holder) — 130 px from the panel's own left edge, against 216 px of panel width.
- `Status:` rows (`x=6, y=40`) top out at `w=130` (`'Status: ALLOCATOR FAILED'`) — 136 px, also
  comfortably inside. `SATURATED`'s row, the one whose trailing `D` used to sit on the panel's own
  border in `saturated.png`, is now `w=92` on its own row (98 px) with over 100 px of clear track
  behind it — visible in the new `saturated.png` and `allocator-failed.png` themselves, not only in
  `states.txt`'s numbers.
- The widest row of any state is `degraded-actuators`' `'Excluded: 1 DESTROYED, 2 HEAT LOCKED'` at
  `w=195` (201 px) — still inside the 216 px panel, with room to spare.
- No two text rows overlap; the achieved-thrust bar's fill never exceeded its own track
  (`saturated`: 114 of 204 px filled at 56%; `power-starved`: 87 of 204 px at 43%;
  `allocator-failed`: 0 of 204 px at 0%, all unchanged from the original run — the bar itself was
  never part of the bug); the panel chrome (`panel()`) was called exactly once per state.

This re-run was captured against the current tip of this branch, which — since the fix landed —
also gained an unrelated change in the same area: the `Status` row now appends the allocator's own
fault reason in parentheses when one is present (`voidcraft.helm.status_with_reason`, via
`HelmConsoleView.allocatorFaultText()`). None of the seven scenes here exercise that (every scene
still passes the harness's original inputs, now with the new `allocatorFault` argument
`HelmConsolePresentation.viewOf` gained wired through as `Optional.empty()`), so every state's
*inputs and values* are exactly what "What each shot shows" above already described — only its
wording for the (now two-row) Control/Status lines and each state's defect count were updated to
match.

## What was not proved

- **The inputs are synthetic.** Every `Scene` is built directly in code from the arguments
  `HelmConsolePresentation.viewOf` declares. Nothing here shows a server publishing a `HelmStatus`,
  the physical console's `ContainerData` wire carrying it, or a pilot at a bound console in a world.
- **Drawn on the title screen, not by `HelmConsoleScreen`.** The harness paints over the title
  screen, exactly as Issue #162's `TacticalConsolePreview` does. No container menu, `renderBg`,
  bound station, `AccessibilityHolder`, or `HelmConsoleScreen`'s own `lastInputs`/`lastView`
  memoisation (which only re-derives the view when the raw `ContainerData` actually changes) is
  exercised — this harness rebuilds the view on every state switch by construction, so it proves
  nothing about that caching path.
- **The maneuver buttons are the harness's own** — same offsets and labels as
  `HelmConsoleScreen.init`, but not added by it. No click, hover, tooltip, or
  `handleInventoryButtonClick` was exercised, and they are not covered by the audit at all (Helm's
  `Surface` carries no `Slot`/label-width data the way Tactical's did).
- **Attitude is a hand-built `ShipAttitude`, not a decomposed render transform.** Every attitude
  here is `new ShipAttitude(heading, pitch, roll)` written directly in the scene. Nothing here calls
  `ShipAttitude.fromShipToWorld(Matrix4dc)`, touches Valkyrien Skies, or reads
  `VsClientShipTransforms.renderShipToWorld` — there is no ship, loaded or otherwise, in this
  client. `power-starved.png`'s `Optional.empty()` shows the "no reading yet" path, but even that
  is asserted directly in the scene, not observed by the harness failing to find a transform.
- **Control authority is a hand-built `ControlLeaseProjection`, not the `bridge_readout` channel.**
  Every `control` value here is constructed directly (`new ControlLeaseProjection(...)`), never
  received over `voidcraft:bridge_readout` or read through `BridgeReadoutClientState`.
- **One GUI scale (2) and one window (1280×720).** English only. The zero-defect result this
  README now reports (and the overflow it originally reported, before the fix) is measured at this
  one scale; nothing here shows whether a different scale changes either outcome.
- **A still frame.** The client tick is frozen at the fifth rendered frame of each state; nothing
  here shows the console across real per-frame updates, a change in flight mid-render, or how it
  feels at a real frame rate. Rendering is llvmpipe software OpenGL under Xvfb.

## Reproducing it

The harness is not part of the mod.

1. Copy `HelmConsolePreview.java.txt` to `HelmConsolePreview.java` in
   `modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/bridge/`.
2. In `VoidcraftClientBootstrap.onInitializeClient`, after `ScienceHud.registerAll();`, add
   `dev.voidcraft.adapter.fabric.client.bridge.HelmConsolePreview.register();`.
3. Under Java 17 (`JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64` here), run
   `verification/issue-166-helm-console/capture.sh all`, or name states: `capture.sh saturated
   power-starved`. Output goes to `build/reports/helm-console/` unless `--out <dir>` is given. It
   needs `Xvfb` and `ffmpeg`, and installs nothing. It runs Gradle `--offline`; on a machine that
   has never downloaded Minecraft's assets, `:downloadAssets` fails offline (confirmed in this
   environment: the first attempt failed exactly that way), so run the first capture with
   `CAPTURE_ONLINE=1`. With assets cached, all seven states take well under two minutes.
4. **Revert steps 1 and 2.** They must never be committed. The harness in the source tree also adds
   an unused import warning to nothing else, but keeping it out of the tree is the rule regardless.

The script writes each state's name to `/tmp/helmconsolepreview.state`, waits for the harness to log
`HELMCONSOLEPREVIEW drew <state>`, grabs the root window with ImageMagick's `import` (or ffmpeg's
`x11grab` when `import` is absent), and crops `1200x530+40+90`. That crop assumes a 216×222 panel
centred in a 640×360 GUI, widened past the panel's own margins so the caption line naming the state
— wider than this console's narrow panel — is never cut off, and deep enough to clear the maneuver
grid's own bottom edge below the panel (the pre-fix crop, `1200x480+40+108`, was sized for the
216×212 panel and would clip the bottom of the "EMERGENCY STOP" button by 10 px against the fixed
layout, since `BUTTONS_TOP_OFFSET` grew by more than the panel moved up when it was centred). The
harness flushes the title screen's pending draws and draws at z+500, the same reason Issue #162's
harness does, because the title screen's own text is otherwise flushed after it and shows through
the panel.

This was run end to end in this environment twice. An unrelated change (the `PropulsionFaultCode`
surfacing this section mentions) was landing on this same branch, uncommitted, at the same time as
this re-verification, so the first run used a separate `git worktree` checked out at this branch's
last commit before that change, with only the two temporary harness edits applied on top (never
committed there either) — isolating it from files that were being edited concurrently a few
directories over. That run also came back at zero defects, confirming the fix on its own before the
unrelated change was in the picture at all. Once that change landed as a real commit on this branch,
a second run repeated the same steps directly against that commit, in this checkout, and *that*
run's PNGs and `states.txt` are the ones in this directory — both runs agree, and `compileClientJava`
built the harness cleanly and `capture.sh all` produced all seven PNGs and `states.txt` from a real
`./gradlew runClient` under Xvfb both times, offline, with Minecraft's assets already cached from
the original (pre-fix) run — no `CAPTURE_ONLINE=1` was needed either time. The seven PNGs and
`states.txt` here are that second run's real, unedited output — not placeholders and not a
description of what a run would show.
