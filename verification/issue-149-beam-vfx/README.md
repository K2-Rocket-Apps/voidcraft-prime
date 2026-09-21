# Issue #149 — what a real client draws when a beam fires

Screenshots of the real `WeaponBeamRenderer`, drawn by a real development client against a real
Valkyrien Skies ship. This is the "Manual" item in the issue's Verification section, and the thing
[PR #173](https://github.com/CrazyMan28/voidcraft-prime/pull/173) deliberately left the issue open
for. Read the limits below before treating any of it as more than it is.

| File | What it is |
|---|---|
| [`01-turret-hit-near.png`](01-turret-hit-near.png) | a turret beam, confirmed hit on the deck, 9m, night sky behind |
| [`02-turret-miss-near.png`](02-turret-miss-near.png) | the same mount, confirmed miss: 24m of beam past the hull and no impact flash |
| [`03-spinal-hit-near.png`](03-spinal-hit-near.png) | a spinal discharge, confirmed hit, same pose as 01 |
| [`04-spinal-miss-near.png`](04-spinal-miss-near.png) | a spinal miss, same pose as 02 |
| [`05-both-side-by-side.png`](05-both-side-by-side.png) | both kinds in one frame at 11m — the "unmistakably heavier" criterion |
| [`06-turret-hit-lit-hull.png`](06-turret-hit-lit-hull.png) | a turret beam at noon, camera above the deck, crossing lit stone |
| [`07-both-lit-hull.png`](07-both-lit-hull.png) | both kinds at noon: the turret crosses the sunlit deck, the spinal sits above it against grass and sky |
| [`08-both-at-60m.png`](08-both-at-60m.png) | 60m at midnight: the turret is past its 48m threshold and on its cyan far-field ribbon, the spinal is still amber and fully layered |
| [`09-both-at-120m.png`](09-both-at-120m.png) | 120m at noon: both on the far-field ribbon, still inside the 192m interest radius |
| [`10-both-at-210m-culled.png`](10-both-at-210m-culled.png) | 210m at noon, past the interest radius: the hull is still rendered and no beam is drawn |
| [`11-hull-under-thrust-1..3.png`](11-hull-under-thrust-1.png) | three frames of a spinal on the fixture hull flying under `/voidcraftdev helm`, from a camera that does not move |
| [`12-hull-yawing-1..3.png`](12-hull-yawing-1.png) | three more with the same hull yawing instead |
| [`shots.txt`](shots.txt) | the harness's own log: every shot, both ends' measured range, and the detail level that range selected |
| [`capture.sh`](capture.sh) | takes all of the above |
| [`BeamPreview.java.txt`](BeamPreview.java.txt) | the temporary harness `capture.sh` needs, kept as `.txt` so no build tool picks it up |

## How these were taken

`BeamPreview` runs entirely from the client tick. It creates a superflat creative world, assembles
the developer fixture ship with `/voidcraftdev ship spawnfixture 8 -60 8`, finds that Valkyrien
Skies ship, and then for each shot sets the clock, teleports the spectating camera, pushes a tracer
into the live `WeaponFireClientState` store and asks Minecraft for a screenshot of the frame the
renderer drew. There is no input automation and nothing is clicked.

Everything that decides what the pixels look like is the shipped code: the store and its lifetimes,
`WeaponTracerStyle`'s per-kind table, `VsClientShipTransforms`' render transform,
`WeaponTracerGeometry.buildLayered`, `WeaponBeamDetail`'s range decision, `WeaponBeamRenderer`'s
additive pass, and the vanilla particle burst.

**The fire event is the one synthetic part.** This build has no live-fire developer command, so the
harness supplies the origin, endpoint, `hit` flag and kind that a `weapon_fire` packet would have
carried. The wire path itself is covered by `WeaponFirePacketTest` and
`WeaponFireClientNetworking`'s own tests; what these screenshots show is what the client does with a
committed outcome once it has one.

Host: Windows 11, NVIDIA GeForce RTX 4070 Laptop GPU, Fabric Loom `runClient`, Minecraft 1.20.1,
Java 17, 1280×720, GUI hidden, no shader mod and no resource pack.

## What was proved

- A real client boots this change and draws a discharge that reads as a weapon firing: a near-white
  core inside a coloured glow, a flash at the mount, a flash where it lands.
- **A spinal is unmistakably the heavier mount.** 05 has both in one frame: the spinal's glow is
  three times the turret's, its core is visibly hotter, and its flashes are several times the area.
- **`hit` decides the far end.** 02 and 04 are confirmed misses: the beam runs out past the hull
  and fades with a muzzle flash at the mount and nothing at all at its far end. 01 and 03 are
  confirmed hits from the same poses and draw the impact flash. The *spark* half of that gate is
  not legible at this resolution and is not claimed here — `WeaponImpactSparkBudgetTest` is what
  covers it. This is the judgement call PR #173 raised and the repository owner confirmed.
- **A mount's identity survives its own threshold.** In 08 the turret has degraded to the single
  far-field ribbon and it is still visibly *cyan* against the night sky, sitting under a spinal that
  is still amber and fully layered. Before this PR that quad was emitted as `Layer.CORE` and drawn
  near-white, so at range a turret and a spinal were the same white line.
- **The level-of-detail decision is measured, not assumed.** `shots.txt` records each end's range
  and the selected level: at 60m the turret is already `CORE_ONLY` while the spinal is still
  `FULL`, at 120m both are `CORE_ONLY`, and at 210m — past
  `WeaponFireBroadcast.INTEREST_RADIUS_METRES` — both are `CULLED`. Note what carries that last
  one: 10 shows no beam, but at 210m the fixture plate is not identifiable in the frame either, so
  the picture alone cannot tell "culled correctly" from "nothing in view". The evidence is the
  log's measured ranges and `detail=CULLED` beside an empty frame, not the frame by itself.
- **A discharge stays welded to a hull that is moving under its own thrust.** The 11 and 12 series
  install the developer flight rig and fly the fixture on `/voidcraftdev helm 1 forward` and then
  `yawleft`, four ticks apart, from a camera that is left where it is: the hull changes position and
  size in the frame, the world behind it does not move, and the beam holds the same deck cells with
  a flash still at each end.
- **A dimension change leaves no residue.** The harness fired, counted the store, ran
  `/execute in minecraft:the_nether run tp @s 8 64 8`, and counted again: `activeTracers=1` before,
  `sameLevelInstance=false` and `activeTracers=0` after. This is the acceptance criterion that
  nothing could reach before.

## One criterion read in spirit rather than letter

Criterion 6 says "Beyond the tuned LOD threshold the effect degrades to the core only". What it
degrades to is one ribbon at the mean of the core and glow half widths, in the firing kind's colour
— one quad, which is the cost the criterion is really buying, but neither the core's width nor its
colour. A literal 6cm core is about a pixel at 48m, so the letter of that criterion would defeat
criterion 1 at range. This is stated here, in the PR body, and in `WeaponBeamDetail.CORE_ONLY`'s
javadoc rather than left for a reader to notice.

## What these screenshots changed

The first capture run found a defect no test had. `WeaponTracerGeometry` widened every ribbon along
`beam × world-up`, which put the whole quad in a horizontal plane. Face-on from above it looked
right — which is why it survived review — but a viewer *level* with a horizontal beam saw it
edge-on, where 18cm of turret glow projects to well under a pixel, and the discharge thinned to a
stipple of disconnected slivers. At the level-of-detail ranges, where the single far-field ribbon is
all there is, it disappeared entirely.

The perpendicular is now taken across both the beam and the line of sight, so the ribbon presents
its face wherever the viewer stands. 01 is the same camera pose that produced the stipple.

## What was not proved

- **One GPU, one driver, one resolution.** These say nothing about an Intel iGPU, about Iris or any
  shader mod (the issue puts those out of scope), or about how the effect feels at a real frame rate
  on a loaded server — a screenshot has no frame rate.
- **The fire events are synthetic**, as above. Nobody has yet watched a server-resolved shot from a
  real mount draw on a real client, because no developer command can fire one — that absence is
  [#107](https://github.com/CrazyMan28/voidcraft-prime/issues/107), which is exactly the live-fire
  command and the rig worth firing at that this harness had to work around.
- **The flashes are hard-edged squares up close.** They are untextured `POSITION_COLOR` billboards,
  which is what the issue asked for and all a no-shader, no-resource-pack build allows; at 9m the
  edge is visible. Softening it needs a texture, which is a follow-up, not this issue.
- **A turret's core and glow do not visibly separate on a lit hull.** At 0.03m and 0.09m half
  widths the whole discharge is about a hand's breadth across, and 07 shows it crossing sunlit stone
  as a single bright line rather than as a core inside a glow. The separation is obvious on a
  spinal, which is three times the size, and on a turret against the night sky in 01 where the glow
  has something dark to bloom into. Widening a turret is a `WeaponTracerStyle` change that the fill
  budget test pins to the pre-#149 widths, so it is a tuning decision for the repository owner, not
  something to slip into this PR.
- **The far-field ribbon is thin by arithmetic, not by colour.** At 120m a turret's 12cm fallback
  subtends about one pixel: 09 shows both kinds as hairlines at the horizon. Keeping the kind's
  colour is what stops the fallback being *wrong*; it does not make it *prominent*, and no colour
  could. A minimum screen-space width would, and is a follow-up rather than this issue.
- **Additive blending washes colour out against a bright background.** That is the honest answer to
  the "core and glow against a lit hull" question PR #173 left open: in 07 the spinal's core and
  glow still separate cleanly against sunlit stone, but in 09 — thin lines against a noon sky — both
  kinds read closer to white than to their own colour, because an additive layer can only add to
  what is already bright. Against the night sky of 01-05 the colours are unambiguous. Nothing here
  is broken; it is what additive blending does, and the alternative costs a blend mode that would
  darken the hull behind a fading beam.
- **The motion in 11 and 12 is modest** — a 49-block plate on the developer rig accelerates slowly,
  so the hull shifts by metres across three frames rather than tearing past. It is enough to show
  the discharge moving with the hull and not with the world; it is not a high-speed pass. Welding
  under a large rotation, and under rotation and translation together, is pinned by
  `WeaponTracerGeometryTest` against real transforms rather than by a screenshot.
- **The harness has to guess Voidcraft's own ship id.** `/voidcraftdev fixture install` and `helm`
  take it, and a client can only see the Valkyrien Skies id, so the harness asks for each of the
  first five in turn and lets the others answer `SHIP_UNKNOWN`. That is fine for evidence tooling
  and would not be fine for anything shipped.
- The world is superflat and the ship is the 7×7 developer fixture plate, not a real hull with
  greebling to be seen against.

## Reproducing it

The harness is deliberately not part of the mod. To take the captures:

1. Copy `BeamPreview.java.txt` to
   `modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/weapon/BeamPreview.java`.
2. In `VoidcraftClientBootstrap.onInitializeClient`, before the `ClientTickEvents.END_CLIENT_TICK`
   registration, add
   `dev.voidcraft.adapter.fabric.client.weapon.BeamPreview.register();`.
3. Under the Java 17 toolchain: `verification/issue-149-beam-vfx/capture.sh`. Output goes to
   `build/reports/beam-vfx/` unless a directory is given. It needs a display and nothing else — no
   Xvfb, ImageMagick or ffmpeg, because the harness asks Minecraft for its own screenshots. On a
   headless host it falls back to `xvfb-run`, which means software rendering.
4. **Revert steps 1 and 2.** They must never be committed.

On Windows, where `capture.sh`'s `setsid` is unavailable, the same run is
`./gradlew runClient --no-daemon --console=plain -Dvoidcraft.devCommands=true` after writing
`run/options.txt` as `capture.sh` does; the screenshots land in `run/screenshots/`. That is how the
committed captures were taken.
