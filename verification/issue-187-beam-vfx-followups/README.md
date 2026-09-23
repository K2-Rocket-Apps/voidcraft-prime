# Issue #187 — beam presentation follow-ups

Three presentational follow-ups to Issue #149, filed from what `verification/issue-149-beam-vfx`
showed and deliberately did not fix. Read that directory first; this one assumes it.

Screenshots of the real `WeaponBeamRenderer`, drawn by a real development client against a real
Valkyrien Skies ship — the same harness `verification/issue-149-beam-vfx` used, run unmodified.

| File | What it is |
|---|---|
| [`01-turret-hit-near.png`](01-turret-hit-near.png) | turret, confirmed hit, 9m, night sky: the soft round flash at each end is Section 2's fix |
| [`02-turret-miss-near.png`](02-turret-miss-near.png) | the same mount, confirmed miss: 24m of beam past the hull, muzzle flash only |
| [`03-spinal-hit-near.png`](03-spinal-hit-near.png) | spinal, confirmed hit, same pose as 01 — the heavier flash makes the soft edge unmistakable |
| [`04-spinal-miss-near.png`](04-spinal-miss-near.png) | spinal miss, same pose as 02 |
| [`05-both-side-by-side.png`](05-both-side-by-side.png) | both kinds at 11m — the spinal's "unmistakably heavier" criterion, unchanged from #149 |
| [`06-turret-hit-lit-hull.png`](06-turret-hit-lit-hull.png) | turret at noon, crossing lit stone |
| [`07-both-lit-hull.png`](07-both-lit-hull.png) | both kinds at noon — Section 3's evidence: the spinal's core visibly sits inside its glow, the turret reads as one filament |
| [`08-both-at-60m.png`](08-both-at-60m.png) | 60m at midnight: turret past its 48m threshold on its cyan far-field ribbon, spinal still amber and fully layered |
| [`09-both-at-120m.png`](09-both-at-120m.png) | **120m, the issue's own reference pose** — both on the screen-space-floored far-field ribbon, clearly legible instead of "about one pixel" |
| [`10-both-at-210m-culled.png`](10-both-at-210m-culled.png) | 210m, past the 192m interest radius: nothing drawn |
| [`11-hull-under-thrust-1..3.png`](11-hull-under-thrust-1.png) | a discharge welded to a hull flying under `/voidcraftdev helm`, unchanged from #149 |
| [`12-hull-yawing-1..3.png`](12-hull-yawing-1.png) | the same, yawing instead |
| [`shots.txt`](shots.txt) | this run's own log: every shot, both ends' measured range, and the detail level that range selected |

## How these were captured

Same harness, same method, as `verification/issue-149-beam-vfx/README.md` describes in full:
`BeamPreview` creates a superflat creative world, assembles the developer fixture ship, finds the
real Valkyrien Skies ship, and for each scripted shot poses the camera, pushes a tracer into the
live `WeaponFireClientState` store, and asks Minecraft for a screenshot of the frame the real
renderer drew. The harness itself is **unchanged** — this run reused
`verification/issue-149-beam-vfx/BeamPreview.java.txt` and `capture.sh` verbatim, which is possible
because Issue #187 changed no API the harness calls.

What differs from #149's own capture is the machine, not the method:

- **No GPU.** This session ran in a headless container with no `/dev/dri`. `capture.sh`'s own
  `xvfb-run` fallback launched the client under Mesa's `llvmpipe` software rasteriser instead of a
  real GPU driver — confirmed separately with a standalone LWJGL/GLFW smoke test before committing
  to the full client launch (`GL_VERSION 4.5 (Compatibility Profile) Mesa 25.2.8`, well above what
  1.20.1 needs). Software rendering is slower and unaccelerated but draws the same vertices through
  the same `POSITION_COLOR`/`POSITION_TEX_COLOR` pipeline a real GPU would.
- **A JVM quirk this container's proxy setup causes.** `capture.sh`'s own Java-version guard reads
  the first line of `java -version`'s output; this container's `JAVA_TOOL_OPTIONS` (needed for
  outbound HTTPS through the sandbox's proxy) makes the JDK print a `Picked up JAVA_TOOL_OPTIONS`
  banner *before* the version line, which broke that guard. Worked around with a thin `java`
  wrapper on `JAVA_HOME` that strips that one banner from a bare `-version` invocation and executes
  the real binary unchanged for everything else — `capture.sh` itself needed no edit.

1280×720, Java 17, no shader mod, no resource pack — otherwise identical to #149's capture
conditions, including the 70° default field of view `WeaponTracerGeometryTest`'s reference numbers
below also use.

## 1. A far-field ribbon that still reads

### The mechanism

`WeaponTracerGeometry.ScreenSpaceFloor` (new) carries a camera's vertical projection scale (a
perspective matrix's own `m11`, read from the frame's real projection matrix rather than a settings
FOV, so a zoom effect costs nothing extra) and the real framebuffer height. `WeaponBeamRenderer`
builds one from `WorldRenderContext.projectionMatrix()` and `Minecraft.getInstance().getWindow()`
each frame and passes it into a new `WeaponTracerGeometry.buildLayered` overload; the existing
five-argument overload is unchanged and delegates to the new one with a `null` floor, so every
other caller — including every pre-existing test — draws the far-field ribbon exactly as before.

When a floor is given, the far-field ribbon's half width becomes
`max(style.distantHalfWidthMetres(), floor.minHalfWidthMetres(distance))`, where `distance` is the
*farther* of the two ends (not the nearer end the level-of-detail decision uses — a ribbon has one
width along its whole length, so the floor has to hold at the end hardest to see).
`WeaponTracerStyle.MIN_DISTANT_RIBBON_HALF_WIDTH_PIXELS = 1.0` is the shared floor: one value for
every kind, since the floor is a screen-space property and a mount's identity still reads from its
colour at the range this floor governs (`distantColorArgb()`, unchanged from Issue #149).

### Seen: `09-both-at-120m.png`

This is the issue's own reference pose — "at 120m a turret's 12cm fallback subtends about one
pixel" is what `verification/issue-149-beam-vfx/09-both-at-120m.png` showed. The equivalent frame
here draws both kinds as a comfortably legible band at the horizon rather than a hairline. It is
shot at noon, as #149's own 09 was, so both kinds read closer to white than their own colour —
that is the same additive-blend-against-a-bright-sky effect #149's README already documents as
expected ("Additive blending washes colour out against a bright background"), not a new defect;
`08-both-at-60m.png`, shot at midnight, is where the floored ribbon's own colour is unambiguous —
turret cyan, spinal amber, both clearly wider than a hairline.

### Measured: before and after, at the reference resolution and field of view

`verification/issue-149-beam-vfx` was captured at 1280×720 with the default 70° vertical field of
view; `WeaponTracerGeometryTest` uses the same two numbers (`REFERENCE_FOV_DEGREES`,
`REFERENCE_HEIGHT_PIXELS`) so these figures are directly comparable to that directory's own claims
and to the screenshots above. Full ribbon width in screen pixels, before this change and after:

| Range | Turret (BEAM) before | Turret after | Spinal before | Spinal after |
|---|---|---|---|---|
| 48m (turret's own LOD threshold) | 1.285px | 2.000px | — | — |
| 60m | 1.028px | 2.000px | — | — |
| 96m (spinal's own LOD threshold) | 0.643px | 2.000px | 1.928px | 2.000px |
| 120m | 0.514px | 2.000px | 1.542px | 2.000px |
| 150m | 0.411px | 2.000px | 1.234px | 2.000px |
| 192m (interest radius) | 0.321px | 2.000px | 0.964px | 2.000px |

The 120m row is the one the issue's own evidence names. `floorMeasurablyWidensTheHairlineAt120Metres`
pins the before figure to that claim (0.514px, matching "about one pixel") and the after figure to
exactly 2.000px — a turret nearly four times wider at the range the issue measured, and every kind
reading at a legible, constant width all the way to the interest radius instead of thinning to
under a third of a pixel.

### Measured: the fill budget is conserved, not spent

A ribbon's on-screen *area* — width in pixels times length in pixels — is what fill actually costs,
and it falls as range grows whether or not the floor is active: as the inverse square of distance
while the natural width still exceeds the floor, and as the plain inverse of distance once the
floor takes over (the floored pixel width is constant by construction, but the ribbon's length in
pixels keeps shrinking). `floorKeepsFillFallingWithRange` measures exactly this — a monotonically
non-increasing area across five ranges from each kind's own LOD threshold out to 192m — which means
the worst case for any given discharge is always at the *nearest* range the far-field ribbon is
ever drawn: the level-of-detail threshold where the near-field core and glow hand off to it.

`floorNeverExceedsTheNearFieldFillBudgetAtTheLodThreshold` measures that hand-off point directly for
both kinds, comparing the floored ribbon's width against `core + glow` — the near-field combined
width `WeaponTracerStyleTest.layeredWidthIsTheFillMultiplierOfThePreLayeringWidth` already pins to
exactly `LAYERED_FILL_MULTIPLIER × distantHalfWidthMetres()`, the width the existing
`MAX_ACTIVE_TRACERS` cap was derived from:

| Kind | LOD threshold | Floored half width there | Near-field combined width (core+glow) | Margin |
|---|---|---|---|---|
| Turret | 48m | 0.0934m | 0.1200m | 22% under |
| Spinal | 96m | 0.1867m | 0.3600m | 48% under |

Both are comfortably under the width the fill budget already accounts for, at the one range the
monotonic-area argument above says is the worst case — so the floor costs no more fill than the
near-field discharge already spends, at every legal range, not only at these two points.

## 2. Flash billboards that are not hard-edged squares

`scripts/render-weapon-flash-texture.py` (new, standard-library-only, the same deterministic
PNG-writing approach as `scripts/render-shield-field-texture.py`) generates a single 64×64 white
tile with a soft radial falloff — opaque at the centre, transparent at the rim — committed at
`modules/voidcraft-client/src/main/resources/assets/voidcraft/textures/effect/weapon_flash.png`,
with a `.mcmeta` asking for linear filtering and clamped addressing. `WeaponFlashAtlas` (new, in
`voidcraft-adapter-fabric-client`) is the plain-arithmetic layout class `WeaponFlashTextureTest`
pins against the committed PNG — the same split `ShieldFieldAtlas`/`ShieldFieldTextureTest` already
established for the shield-field texture Issue #150 added.

`WeaponBeamRenderer` now draws in two passes instead of one: the outer glow, hot core, and far-field
ribbon stay a `POSITION_COLOR` pass exactly as Issue #149 left them (a ribbon has no billboard
corners for a falloff to soften), and the muzzle and impact flashes move to a second
`POSITION_TEX_COLOR` pass sampling `WeaponFlashAtlas`, additive-blended the same as before so a
flash still reads as a bloom of light rather than a texture-mapped decal. The second pass is skipped
entirely when no discharge this frame has a flash quad to draw (a `CORE_ONLY` or `CULLED` frame),
so a frame with nothing but far-field ribbons costs nothing extra.

### Seen: `03-spinal-hit-near.png`

The spinal's flash is three times the turret's, which is what makes the round, soft-edged glow at
each end of the beam unmistakable in this frame — a visibly circular bloom fading to nothing at its
rim, not a square. `01-turret-hit-near.png` shows the same shape at the turret's smaller size.
`verification/issue-149-beam-vfx/01-turret-hit-near.png` is the pre-#187 frame at the same pose, for
direct comparison: a flat, hard-cornered square there, a soft disc here.

`WeaponFlashTextureTest.textureIsASoftRadialFalloff` measures the source falloff itself: opaque at
the centre (alpha > 240 of 255), fully transparent at both far corners and at the texels just
inside a near corner (so the *visible* disc is markedly smaller than the square tile it sits in),
and monotonically non-increasing moving outward from the centre — a smooth falloff, not a step.

## 3. Turret width: confirmed, not changed

Recorded where the decision it documents lives, in `WeaponTracerStyle.beamDefaults()`'s own
Javadoc, not only here. In short: `spinalDefaults()`'s own Javadoc already states the design
intent — a spinal is *deliberately* three times every one of a turret's dimensions "so the two are
unmistakable side by side" — so a turret reading as a thin filament next to a spinal's heavier
bloom is the point, not a defect. `07-both-lit-hull.png` shows exactly this, unchanged by this PR:
the spinal's core visibly sits inside its own glow against sunlit stone, and the turret still reads
as one bright filament rather than a separated core and glow, because at 0.03m and 0.09m half
widths the whole discharge is about a hand's breadth across. The complaint that pose actually
raised was range-shaped, not near-field-shaped: `09-both-at-120m.png` is what showed a turret
becoming illegible, and section 1 above fixes that directly, at the range it happens, without
touching what a turret looks like at 9m. And widening `coreHalfWidthMetres()` or
`glowHalfWidthMetres()` is not free: `WeaponTracerStyleTest.layeredWidthIsTheFillMultiplierOfThePreLayeringWidth`
and `theCapIsDerivedFromThePreLayeringCap` pin `MAX_ACTIVE_TRACERS` to these exact widths, so
raising them would have to lower the live-tracer cap in the same change — a real cost for a look
this issue's own evidence says *may* be correct rather than definitely is not.

## What this evidence does not prove

- **One GPU-less machine, one driver.** `llvmpipe` is a real, spec-conformant OpenGL implementation,
  not a stub, but it is not the GPU driver most players run: no hardware-specific quirk (a
  compressed-texture path, a driver-specific blend edge case) can be ruled out by this alone. The
  #149 evidence's own real-GPU capture (RTX 4070, Windows) remains the hardware data point for that.
- **The fire events are synthetic**, as `verification/issue-149-beam-vfx/README.md` already states
  of the same harness reused here: this build has no live-fire developer command, so `BeamPreview`
  supplies the origin, endpoint, `hit` flag and kind a `weapon_fire` packet would have carried.
- **Whether a 2px floor is the right number**, as opposed to a defensible one inside the fill
  budget. `MIN_DISTANT_RIBBON_HALF_WIDTH_PIXELS` is a tuning constant like every other value in
  `WeaponTracerStyle`; the margin section 1 measures (22% under budget for the tighter of the two
  kinds) leaves room to raise it later without a design change, should a screenshot suggest it.
- **A dimension change, a live-fire command, or anything else #149's own "What was not proved"
  section already names** — this run reused that harness unmodified and inherits its limits
  unchanged; nothing here narrows or widens them.

## Files

| File | What it is |
|---|---|
| `modules/voidcraft-adapter-vs-client/.../weapon/WeaponTracerGeometry.java` | `ScreenSpaceFloor` record and the floor-aware `buildLayered` overload |
| `modules/voidcraft-model/.../weapon/WeaponTracerStyle.java` | `MIN_DISTANT_RIBBON_HALF_WIDTH_PIXELS`; the turret-width decision recorded on `beamDefaults()` |
| `modules/voidcraft-adapter-fabric-client/.../weapon/WeaponBeamRenderer.java` | reads the frame's projection matrix and window height; two-pass ribbon/flash rendering |
| `modules/voidcraft-adapter-fabric-client/.../weapon/WeaponFlashAtlas.java` | the flash texture's layout, mirroring `ShieldFieldAtlas` |
| `scripts/render-weapon-flash-texture.py` | generates the committed flash texture deterministically |
| `modules/voidcraft-client/.../textures/effect/weapon_flash.png(.mcmeta)` | the committed texture |
| `modules/voidcraft-adapter-vs-client/src/test/.../WeaponTracerGeometryTest.java` | the Issue #187 section: every measurement in this README |
| `modules/voidcraft-adapter-fabric-client/src/test/.../WeaponFlashTextureTest.java` | pins the committed texture's layout and falloff |
| `01..12*.png`, `shots.txt` | this session's real-client captures, at the same poses `verification/issue-149-beam-vfx` used |
