# Issue #158 — what a real client draws when a hull takes a committed hit

Screenshots of the real `HullImpactRenderer` and `ScienceHud`'s Damage Control readout, drawn by a
real development client against a real Valkyrien Skies ship. This is the "Manual: screenshots of a
penetrating hit and a clip of a ship taking sustained fire" item in the issue's Verification section.
Read the limits below before treating any of it as more than it is.

| File | What it is |
|---|---|
| [`01-baseline-unstruck.png`](01-baseline-unstruck.png) | the fixture hull before any hull impact: no spark, no debris, no readout, nothing drawn at all |
| [`02-single-hit-low-intensity.png`](02-single-hit-low-intensity.png) | one committed hit, low intensity (32/255), close to the camera |
| [`03-single-hit-high-intensity.png`](03-single-hit-high-intensity.png) | one committed hit, full intensity (255/255), same framing as 02 — the burst reads visibly larger |
| [`04-sustained-fire-1.png`](04-sustained-fire-1.png) | sustained-fire frame 1 of 3, camera fixed, a new struck cell each frame |
| [`05-sustained-fire-2.png`](05-sustained-fire-2.png) | sustained-fire frame 2 of 3 — the marks accumulate as earlier bursts are still live |
| [`06-sustained-fire-3.png`](06-sustained-fire-3.png) | sustained-fire frame 3 of 3, the closest this repo's screenshots get to "a clip of a ship taking sustained fire" |
| [`07-two-ships-simultaneous.png`](07-two-ships-simultaneous.png) | two independently-struck ships in one frame: each shows its own burst at its own hull, never a shared or fabricated effect |
| [`08-damage-control-readout.png`](08-damage-control-readout.png) | the Damage Control readout line drawn on `ScienceHud`: region and system, no aggregate health number or bar anywhere in the frame |
| [`shots.txt`](shots.txt) | the harness's own log: every fired cell, region and intensity, and whether the capped store kept it |
| [`capture.sh`](capture.sh) | takes all of the above |
| [`HullImpactPreview.java.txt`](HullImpactPreview.java.txt) | the temporary harness `capture.sh` needs, kept as `.txt` so no build tool picks it up |

## How these were taken

`HullImpactPreview` runs entirely from the client tick. It creates a superflat creative world,
assembles the developer fixture ship with `/voidcraftdev ship spawnfixture 8 -60 8`, finds that
Valkyrien Skies ship, and then for each shot poses the spectating camera, pushes a hull impact into
the live `HullImpactClientState` store exactly the way `HullImpactClientNetworking.apply` would after
decoding a real `hull_impact` packet — `effects.accept(...)`, then, only if the store actually kept
it, `HullImpactRenderer.spawnBurst(...)` — and asks Minecraft for a screenshot of the frame the real
renderer drew. There is no input automation and nothing is clicked.

Everything that decides what the pixels look like is the shipped code: the capped/coalescing
`HullImpactEffects` store, `HullImpactSparkBudget`'s per-impact and per-tick particle caps,
`VsClientShipTransforms`' render transform, the vanilla `ELECTRIC_SPARK`/`SMOKE` particle spawn, and
`ScienceHud`'s Damage Control readout line.

**The impact event is the one synthetic part.** This build has no live-fire or live-damage developer
command (confirmed in `docs/dev-commands.md`), so the harness supplies the struck cell, region and
intensity a `hull_impact` packet would have carried, already resolved — `HullImpactProjector`'s own
region-classification and system-resolution logic is proved separately, by `HullImpactProjectorTest`,
without a client at all. One shot also calls `HullImpactClientState.acceptStationReadout` directly,
the same synthetic-payload discipline.

Host: this container, Fabric Loom `runClient` under `xvfb-run` (no display available), Minecraft
1.20.1, Java 17, 1280×720, software (llvmpipe) rendering, GUI hidden except where a shot needs it, no
shader mod and no resource pack.

## What was proved

- A real client boots this change and draws a located spark/debris burst exactly at the struck cell,
  not a screen-space overlay or a whole-hull effect: 02 and 03 show the burst sitting on the deck at
  the fired `BlockCell`'s transformed world position.
- **Committed magnitude scales the burst.** 03 (255/255) reads as a visibly larger, denser burst than
  02 (32/255) from the identical camera pose — `HullImpactRenderer.requestedParticleCount` scaling
  against `HullImpactSparkBudget.maxPerImpact()` is not just unit-tested arithmetic, it is what a
  viewer actually sees.
- **Sustained fire accumulates and stays bounded.** 04-06 fire a new cell each frame from a fixed
  camera; 05 and 06 show the marks from still-live earlier bursts alongside the newest one, never a
  single effect replacing the last. `HullImpactEffectsTest#saturationNeverExceedsCaps` is what proves
  the cap is real across 500 ticks of sustained fire; these frames are what a bounded burst under real
  fire actually looks like at 6 shots.
- **One hull's impact never fabricates a second ship's spark.** 07 fires ship 3 and ship 4 in the same
  tick, at each ship's own struck cell; `shots.txt` shows both `fired ... kept=true` independently, and
  the frame shows a burst on each hull's own deck and nothing between or around them.
- **The Damage Control readout renders with no aggregate health value anywhere.** 08 shows "Damage
  Control — hull hit: Forward, reactor" drawn by `ScienceHud`, and nothing else in the frame is a
  health number, a bar, or a percentage — the issue's explicit prohibition, read directly off a real
  frame rather than inferred from a grep.
- **A hull draws nothing until a real commit exists.** 01 is the same pose 02 and 03 use, before any
  `fire()` call: no spark, no debris, no readout.

## Two real defects this process found and fixed

Both were found by actually running the harness and looking at the screenshots — not by inspection —
and both are fixed in the same PR this evidence belongs to.

- **`ScienceHud.render()` returned before it ever checked for a pending hull-impact readout.** The
  method bailed out whenever `ScienceClientState.current()` was empty, which has nothing to do with
  this issue's actual gating rule (`CommandDomain.DAMAGE_CONTROL` entitlement only, decided
  server-side). The first capture run's shot 08 showed no readout line at all despite
  `acceptStationReadout` having been called. Fixed by reading the hull-impact readout before the
  early-return check and folding an absent science report to "nothing to show" per row instead of
  short-circuiting the whole HUD.
- **The harness's own two-ship framing step fed a raw shipyard-space number straight to `/tp`.** A
  Valkyrien Skies ship's `getShipAABB()` lives in its own private shipyard coordinate space — the
  `shipyard-aabb=(-28669955,...)` line in `shots.txt` is tens of millions, and only that ship's own
  transform converts it to world space. The first capture run's camera-framing step for shot 07 skipped
  that transform and handed a shipyard-space number directly to a world-space `/tp` command; Java
  formats a `double` past `1e7` in scientific notation, which the command parser then rejected outright
  ("Incorrect argument for command"), leaving the camera wherever the previous step had left it — shot
  07 showed an empty horizon and shot 08's screenshot caught the lingering chat error. Fixed by
  resolving each hull's own point through its own transform (`frameBothHulls`), the same way every
  other pose in this script already worked.

## What was not proved

- **One software renderer, one resolution.** These say nothing about a real GPU driver, about any
  shader mod (out of scope per the issue), or about how the effect feels at a real frame rate on a
  loaded server — a screenshot has no frame rate.
- **The impact events are synthetic**, as above. Nobody has yet watched a server-resolved hit from a
  real weapon commit and broadcast draw on a real client, because no developer command can commit
  live hull damage — that gap is the same one `docs/dev-commands.md` already documents for
  `BeamPreview`.
- **A burst is deliberately small and close-range framing is deliberately close.** `HullImpactSparkBudget`
  caps a single impact at 12 particles by default — Issue #158's own bounded-cost requirement — so
  this harness's first pass, framed at 8-10m under a midnight sky, produced screenshots where a
  confirmed, correctly-positioned burst was indistinguishable from the unstruck baseline by eye. 02-06
  are framed at 3.5-5m under a noon sky specifically so a deliberately small effect still reads; a
  real bombardment on a real hull, at combat ranges, will not read this clearly to an unaided eye, and
  nothing here claims otherwise.
- **07's two ships are 18 blocks apart, not a combat-realistic separation.** At the shipped 40-block
  separation the fixture ships were originally spawned with, no single camera frame close enough to
  read a bounded burst could also fit both hulls — this is a framing limitation of proving two hulls
  and two small effects in one image, not a claim about how far apart two ships in a real engagement
  might be.
- **Fire/scorch presentation is out of this change entirely** (ADR-0044 D5), so no screenshot here
  shows it.
- The world is superflat and the ship is the 7×7 developer fixture plate, not a real hull with
  greebling to be seen against.

## Reproducing it

The harness is deliberately not part of the mod. To take the captures:

1. Copy `HullImpactPreview.java.txt` to
   `modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/damage/HullImpactPreview.java`.
2. In `VoidcraftClientBootstrap.onInitializeClient`, right after the
   `HullImpactClientNetworking.registerAll();` call, add
   `dev.voidcraft.adapter.fabric.client.damage.HullImpactPreview.register();`.
3. Under the Java 17 toolchain: `verification/issue-158-hull-impact-vfx/capture.sh`. Output goes to
   `build/reports/hull-impact-vfx/` unless a directory is given. On a headless host it falls back to
   `xvfb-run`, which means software rendering, exactly how the committed captures were taken.
4. **Revert steps 1 and 2.** They must never be committed.
