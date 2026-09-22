# Issue #187 — beam presentation follow-ups

Three presentational follow-ups to Issue #149, filed from what `verification/issue-149-beam-vfx`
showed and deliberately did not fix. Read that directory first; this one assumes it.

## Why this evidence is numbers, not screenshots

Every prior beam-VFX issue in this repository (#149, #154, #155, #156) was verified with real
screenshots from a real Fabric development client on real GPU hardware — the #149 README records
Windows 11 and an RTX 4070 Laptop GPU. This change was made in a headless container with no GPU
(`/dev/dri` does not exist) and no display server running by default; a quick feasibility check
(`Xvfb` plus a software-GL smoke test) did not give confidence that a full `./gradlew runClient`
capture would come up cleanly, and chasing that further risked a great deal of time for a client
launch this environment was never set up to run.

So this evidence follows the other precedent this repository already has for exactly this
situation: `verification/issue-31-vertical-slice/README.md` — "every figure in it is printed by a
test that runs on every build rather than pasted from a run someone has to be trusted about." Every
number below is asserted by `WeaponTracerGeometryTest`'s Issue #187 section
(`modules/voidcraft-adapter-vs-client/src/test/java/dev/voidcraft/adapter/vs/client/weapon/WeaponTracerGeometryTest.java`)
or `WeaponFlashTextureTest`, both of which run in `./gradlew build`. Nothing here is a screenshot,
and criterion 5 (screenshots at the #149 poses) is the one piece of this issue this session could
not close — see "What was not captured" below, including exact reproduction steps for whoever next
has the hardware. Everything else — the width floor, its fill-budget proof, the flash texture, and
the turret-width decision — is complete and tested.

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

### Measured: before and after, at the reference resolution and field of view

`verification/issue-149-beam-vfx` was captured at 1280×720 with the default 70° vertical field of
view; `WeaponTracerGeometryTest` uses the same two numbers (`REFERENCE_FOV_DEGREES`,
`REFERENCE_HEIGHT_PIXELS`) so these figures are directly comparable to that directory's own claims.
Full ribbon width in screen pixels, before this change and after:

| Range | Turret (BEAM) before | Turret after | Spinal before | Spinal after |
|---|---|---|---|---|
| 48m (turret's own LOD threshold) | 1.285px | 2.000px | — | — |
| 60m | 1.028px | 2.000px | — | — |
| 96m (spinal's own LOD threshold) | 0.643px | 2.000px | 1.928px | 2.000px |
| 120m | 0.514px | 2.000px | 1.542px | 2.000px |
| 150m | 0.411px | 2.000px | 1.234px | 2.000px |
| 192m (interest radius) | 0.321px | 2.000px | 0.964px | 2.000px |

The 120m row is the one the issue's own evidence names: "at 120m a turret's 12cm fallback subtends
about one pixel" (`09-both-at-120m.png`). `floorMeasurablyWidensTheHairlineAt120Metres` pins the
before figure to that claim (0.514px, matching "about one pixel") and the after figure to exactly
2.000px — a turret nearly four times wider at the range the issue measured, and every kind reading
at a legible, constant width all the way to the interest radius instead of thinning to under a
third of a pixel.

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

`WeaponFlashTextureTest.textureIsASoftRadialFalloff` measures the falloff itself: opaque at the
centre (alpha > 240 of 255), fully transparent at both far corners and at the texels just inside a
near corner (so the *visible* disc is markedly smaller than the square tile it sits in, which is
what keeps a billboard's corners from reading as a hard edge), and monotonically non-increasing
moving outward from the centre — a smooth falloff, not a step.

## 3. Turret width: confirmed, not changed

Recorded where the decision it documents lives, in `WeaponTracerStyle.beamDefaults()`'s own
Javadoc, not only here. In short: `spinalDefaults()`'s own Javadoc already states the design
intent — a spinal is *deliberately* three times every one of a turret's dimensions "so the two are
unmistakable side by side" — so a turret reading as a thin filament next to a spinal's heavier
bloom is the point, not a defect. The complaint `07-both-lit-hull.png` actually raised was
range-shaped, not near-field-shaped: `09-both-at-120m.png` is what showed a turret becoming
illegible, and section 1 above fixes that directly, at the range it happens, without touching what
a turret looks like at 9m. And widening `coreHalfWidthMetres()` or `glowHalfWidthMetres()` is not
free: `WeaponTracerStyleTest.layeredWidthIsTheFillMultiplierOfThePreLayeringWidth` and
`theCapIsDerivedFromThePreLayeringCap` pin `MAX_ACTIVE_TRACERS` to these exact widths, so raising
them would have to lower the live-tracer cap in the same change — a real cost for a look this
issue's own evidence says *may* be correct rather than definitely is not.

## What was not captured

- **Real-client screenshots at the #149 poses.** This environment has no GPU and this session did
  not get a Loom `runClient` capture running with enough confidence to trust its pixels; see "Why
  this evidence is numbers, not screenshots" above. The existing harness needs no change to be
  reused: `verification/issue-149-beam-vfx/BeamPreview.java.txt` and `capture.sh` only call
  `WeaponTracerStyle.forKind` (unchanged) and the real `WeaponBeamRenderer`, so on real hardware the
  same four steps that directory's README already documents — copy `BeamPreview.java.txt` in,
  register it, run `capture.sh`, revert both — reproduce a comparable set against this change.
  `09-both-at-120m.png`'s pose is the one that matters most for section 1.
- **What llvmpipe or a real driver actually renders**, as opposed to what the formula above
  predicts. The formula is exactly what `WeaponBeamRenderer` evaluates at draw time — it is not a
  separate approximation — but a projection formula is not a rasteriser, and Mesa/driver quirks
  (anti-aliasing, gamma, MSAA) are outside what a JVM test can see.
- **Whether a 2px floor is the right number**, as opposed to a defensible one inside the fill
  budget. `MIN_DISTANT_RIBBON_HALF_WIDTH_PIXELS` is a tuning constant like every other value in
  `WeaponTracerStyle`; the margin section 1 measures (22% under budget for the tighter of the two
  kinds) leaves room to raise it later without a design change, should a real screenshot suggest it.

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
