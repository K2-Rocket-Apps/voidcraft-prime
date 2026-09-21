# Issue #150 — localized shield impact visuals: what a real client draws

Screenshots of the real `ShieldFieldRenderer`, drawn by a real development client against a real
Valkyrien Skies ship, triggered by the real `/voidcraftdev shield hit` developer command. This is
the "Manual" item in the issue's Verification section, and the thing
[PR #177](https://github.com/CrazyMan28/voidcraft-prime/pull/177) deliberately left the issue open
for. Read the limits below before treating any of it as more than it is.

| File | What it is |
|---|---|
| [`01-baseline-unstruck.png`](01-baseline-unstruck.png) | the fixture ship, fully rigged with six shield emitters, before any hit — no ripple, no core, no glow |
| [`02-single-hit-mid-expansion.png`](02-single-hit-mid-expansion.png) | one real HEAVY hit on AFT, ~15 of 30 ticks into its band: core and expanding band together |
| [`03-sustained-burst-1.png`](03-sustained-burst-1.png) | burst on PORT, frame 1: a WEAK hit just starting to grow |
| [`04-sustained-burst-2.png`](04-sustained-burst-2.png) | burst on PORT, frame 2: a second real hit inside the 4-tick coalesce window pushes it to HEAVY without the band restarting |
| [`05-sustained-burst-3.png`](05-sustained-burst-3.png) | burst on PORT, frame 3: a third real hit, still inside the coalesce window, overflows the region's remaining charge — COLLAPSE, same continuously-aging effect |
| [`06-two-regions-simultaneous.png`](06-two-regions-simultaneous.png) | STARBOARD (WEAK) and DORSAL (COLLAPSE, bare-default hit) struck in the same tick — two independent patches on two independent faces |
| [`07-hit-under-thrust-1..3.png`](07-hit-under-thrust-1.png) | three frames of a HEAVY hit on the fixture hull's DORSAL face, flying forward under `/voidcraftdev helm`, from a camera that does not move |
| [`08-hit-yawing-1..3.png`](08-hit-yawing-1.png) | three more, hull yawing instead |
| [`shots.txt`](shots.txt) | the harness's own log: every region, every energy/frequency, and the server's own committed severity for each hit |
| [`capture.sh`](capture.sh) | takes all of the above |
| [`ShieldPreview.java.txt`](ShieldPreview.java.txt) | the temporary harness `capture.sh` needs, kept as `.txt` so no build tool picks it up |

## How these were taken

`ShieldPreview` runs entirely from the client tick. It creates a superflat creative world, assembles
the developer fixture ship with `/voidcraftdev ship spawnfixture 8 -60 8`, finds that Valkyrien
Skies ship, installs the developer fixture rig (`/voidcraftdev fixture install`, which registers six
shield emitters, one per region), and then, for each scripted shot, poses the spectating camera and
triggers one real impact with `/voidcraftdev shield hit <ship> <x> <y> <z> [energy] [frequency]` —
the exact command `docs/dev-commands.md` section 14 walks a human reviewer through by hand. There is
no input automation and nothing is clicked.

**Unlike Issue #149's `BeamPreview`, this harness does not inject anything into a client-side
store.** Weapons have no live-fire developer command yet (that is
[#107](https://github.com/CrazyMan28/voidcraft-prime/issues/107), still open), so `BeamPreview` had
to push a synthetic tracer straight into `WeaponFireClientState`. Shields already have a real
fault-injection surface: `shield hit` runs the entire production pipeline —
`ShieldCommands.resolveImpact`'s classification against the ship's real, Issue #109-fitted
`ShieldFieldGeometry`, `ShieldFrequencyMath.resolveImpact`'s energy/frequency resolution against the
struck region's own live charge, the committed `ShieldImpactEvent`, `ShieldImpactBroadcastHook`'s
packet, a real network send, and `ShieldImpactClientNetworking` decoding it back into the live
`ShieldImpactEffects` store — before `ShieldFieldRenderer` ever draws a pixel. Everything that
decides what the pixels look like is the shipped code: the store and its coalescing/lifetime rules,
`ShieldImpactPresentation`'s and `ShieldImpactPalette`'s severity tables, `VsClientShipTransforms`'
render transform, `ShieldRippleGeometry`'s curved per-face patch, and `ShieldFieldRenderer`'s layered
additive-blend pass.

**The stimulus is the one synthetic part.** Every hit here is an operator-triggered
`ShieldHitCause.FIXTURE` impact from the documented developer command, not a resolved weapon shot
reaching the shield through combat — there is no live-fire weapon command yet (#107). What these
screenshots show is the entire real consequence chain of a committed hit, from the moment the server
resolves it onward; only the *decision to trigger one* is synthetic, and it is triggered through the
same surface a human reviewer is told to use by hand, not a shortcut this harness invented.

The harness also computes a `ShieldFieldGeometry` of its own, client-side, with the same
`ShieldFieldGeometry.fittedTo` arithmetic Issue #109 gave `ShieldSystem` — used only to choose where
to aim each `shield hit` and where to put the camera; it never substitutes for or modifies any
classification or geometry-fitting code. Every hit's real, server-committed region and severity is
logged (see `shots.txt`) and matches what the harness aimed for in every one of the twelve shots — a
cross-check the command's own reply text makes possible.

Host: this container, no GPU (`/dev/dri` absent), Xvfb 1280×720×24 with software (llvmpipe) OpenGL,
Fabric Loom `runClient`, Minecraft 1.20.1, Java 17, GUI hidden, no shader mod and no resource pack.

## What was proved

- **`scripts/client-smoke.sh`'s claim extends to this harness.** A real development client boots
  under `xvfb-run` with software rendering, with `ShieldPreview` registered, with no crash, no
  render-thread exception, and no class-loading failure — proven twice, once with
  `-Dvoidcraft.devCommands=true` unset (the harness's own `voidcraftdev` commands fail harmlessly
  with "Unknown or incomplete command" and the client stays up) and once with it set (the full
  script runs to completion). Minecraft's own screenshot mechanism, triggered programmatically from
  the client tick, works fine under Xvfb + llvmpipe with no external capture tool: all twelve PNGs
  came from `Screenshot.grab` against the game's own framebuffer.
- **An unstruck shield draws nothing.** 01 is the fixture hull, fully rigged with all six emitters,
  before any hit — no ripple, no core, no glow, nothing drawn at all. That absence is itself the
  evidence for the "invisible until struck" half of the issue.
- **A single hit shows a bright core inside an expanding band.** 02 is a real HEAVY hit
  (`shield hit ... 100 500`, server-reported `absorbed=50 severity=HEAVY`), screenshotted ~15 of 30
  ticks into its band: a whitened core sits inside the coloured, expanding band, exactly as
  `ShieldImpactPresentation`'s core/band split describes.
- **Sustained fire on one region intensifies instead of strobing.** 03→04→05 are three *real* hits
  on PORT, each landing inside the shipped 4-tick coalesce window of the one before it
  (`ShieldFeedbackTuning.defaults().coalesceWindowTicks() == 4`). The server's own reported severity
  climbs WEAK → HEAVY → COLLAPSE across the three (`shots.txt` has the exact absorbed/overflow
  numbers from each `shield hit` reply), and the client-side effect is the same continuously-aging
  band throughout — not three overlapping flashes restarting from zero. This is
  `ShieldImpactEffects.Effect.absorbs`/`absorbing` doing exactly what its Javadoc promises, proven
  against real, server-computed severities rather than ones the harness told the client to show.
- **Two regions hit at once draw two independent patches, never a ship-enclosing bubble.** 06 fires
  STARBOARD (WEAK) and DORSAL (a bare `shield hit` with no energy/frequency — the documented default,
  which lands on a fresh region hard enough to collapse it) in the same tick. Both faces show their
  own patch at their own severity; there is no shared shell, no whole-ship glow, nothing but two
  local disturbances on two local faces — the geometric guarantee `ShieldRippleGeometry`'s own
  Javadoc states ("a whole-ship bubble is not a mis-tuned parameter away, it is unrepresentable").
- **A patch stays welded to a hull that is genuinely moving and genuinely rotating.** 07 fires one
  real hit on DORSAL and then takes three frames, four ticks apart, from a camera left exactly where
  it is while the hull flies forward under `/voidcraftdev helm ... forward` — the *same* hit's patch,
  not a re-fired one, visibly rides the deck as the hull crosses the frame. 08 repeats this with
  `yawleft` instead. Both series never re-pose the camera and never re-fire mid-series, so what
  moves in frame is the hull and the patch together, not the harness re-triggering anything.
- **Severity really does drive the visuals, from real server arithmetic.** WEAK hits (03, and the
  STARBOARD half of 06) are small and faint; HEAVY hits (02, 04, 07, 08) show a clear core-and-band;
  COLLAPSE hits (05, and the DORSAL half of 06) are large, bright, and vermilion/red — the default
  palette's ramp end. None of these severities were told to the client directly; every one is what
  the real `ShieldFrequencyMath.resolveImpact` returned for that region's actual, live charge at the
  moment the hit landed, cross-checked against the command's own chat reply.

## What was not proved

- **llvmpipe software rendering, not a real GPU.** This container has no `/dev/dri`. Nothing here
  says how the additive blending, the curved dome, or the lattice texture look on real hardware, or
  at a real frame rate — a screenshot has no frame rate, exactly as Issue #149's README already says.
- **No shader-mod comparison.** Issue #150's own scope note is "No Iris, no shader mod, no mandatory
  resource pack" — that is a constraint of the feature itself, not a gap in this harness, and there is
  no shader mod available in this environment regardless. Every screenshot here is "without a shader
  mod"; "with one" is not reachable and is not attempted.
- **The stimulus is a developer fault-injection command, not a resolved weapon shot.** As explained
  above, everything from the moment the server resolves the hit onward is the real production chain;
  the trigger itself is `/voidcraftdev shield hit`, the same surface a human reviewer already uses by
  hand per `docs/dev-commands.md`, not a live weapon discharge (no such command exists yet — #107).
- **The fixture plate is thin, and its field box is not.** The 7×7 fixture is a single block layer
  tall. `ShieldFieldGeometry.fittedTo`'s `MIN_FIELD_HALF_EXTENT_METRES` floor (2.0 m) still gives the
  side faces (FORWARD/AFT/PORT/STARBOARD) a real vertical half-extent of 2.0 m either side of the
  hull's actual ~1 m thickness. The face-centre anchor these side-face hits draw at therefore sits
  higher above the visible stone than it would on a hull with real vertical greebling, so 02's core
  reads as sitting low against the plate's edge rather than centered on a tall wall — an honest
  consequence of demonstrating this against a flat 1-block fixture, not a rendering defect. The
  DORSAL/VENTRAL (top/bottom) faces don't have this problem, which is part of why the motion shots
  use DORSAL.
- **VENTRAL is not shown at all.** The fixture sits directly on the superflat ground, so its
  underside is at or below grass level; a camera placed to view it from below runs into the same
  "don't render underground" floor `BeamPreview`'s `MIN_CAMERA_WORLD_Y` guards against, and ends up
  level with or inside the hull rather than looking up at it cleanly. This is a limitation of framing
  a small, ground-hugging fixture ship, not of the renderer — `ShieldFieldAtlas`'s per-region layout
  and `ShieldImpactSurface`'s per-region basis treat all six regions identically, and the earlier
  build of this harness did fire and receive a real, server-confirmed VENTRAL hit before the camera
  problem was found and the motion shots were moved to DORSAL instead.
- **A WEAK hit is genuinely subtle.** `ShieldImpactPresentation.baseIntensity(WEAK) == 0.3`, so the
  STARBOARD half of 06 and frame 1 of the burst (03) are small and easy to miss at this resolution.
  That is the shipped intensity curve doing its job, not a rendering failure — a viewer is not meant
  to mistake a light tap for a heavy one — but it means those two frames need a closer look than the
  COLLAPSE-severity ones to see at all.
- **The client's own geometry estimate is not bit-for-bit identical to the server's.** The harness
  independently fits a `ShieldFieldGeometry` client-side to choose where to aim each hit and the
  camera, from the ship's Valkyrien Skies shipyard AABB. That AABB's upper bound turned out to be
  exclusive where the harness first treated it as inclusive, giving a field box 0.5 m larger on every
  half-extent than the server's real one (logged: client `[5.5, 2.5, 5.5]` vs. the server's own
  install-summary `[5.0, 2.0, 5.0]`). Every one of the twelve hits still classified to exactly the
  intended region regardless (confirmed against each `shield hit` command's own reply, quoted in
  `shots.txt`), because the error is well inside the ~1.5 m standoff every anchor already carries. It
  is a harness-side imprecision that did not change which region any hit landed on or its committed
  severity, left uncorrected here since fixing it would not change any of the twelve shots' outcomes,
  and is recorded rather than silently ignored.
- **The world is superflat and the ship is the 7×7 developer fixture plate**, not a real hull with
  greebling to be seen against, and not one carrying real weapon mounts.
- **The harness has to guess Voidcraft's own ship id**, exactly as `BeamPreview` does and for the
  same reason: `fixture install`, `shield hit`, and `helm` all take Voidcraft's own `ShipKey`, and a
  client can only see the Valkyrien Skies engine id. The harness asks for each of the first five in
  turn and lets the others answer `SHIP_UNKNOWN`. Fine for evidence tooling, not for anything shipped.
- **The motion in 07 and 08 is modest**, the same honest limitation `BeamPreview`'s own README
  records for its 11/12 series: a 49-block fixture plate accelerates slowly under the developer rig,
  so the hull shifts by metres across three frames rather than tearing past. It is enough to show the
  patch moving with the hull and not with the world; it is not a high-speed pass.

## Reproducing it

The harness is deliberately not part of the mod. To take the captures:

1. Copy `ShieldPreview.java.txt` to
   `modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/shield/ShieldPreview.java`.
2. In `VoidcraftClientBootstrap.onInitializeClient`, before the `ClientTickEvents.END_CLIENT_TICK`
   registration, add
   `dev.voidcraft.adapter.fabric.client.shield.ShieldPreview.register();`.
3. Under the Java 17 toolchain: `verification/issue-150-shield-impact-vfx/capture.sh`. Output goes to
   `build/reports/shield-vfx/` unless a directory is given. It needs a display and nothing else — no
   Xvfb, ImageMagick or ffmpeg, because the harness asks Minecraft for its own screenshots. On a
   headless host it falls back to `xvfb-run`, which means software rendering.
4. **Revert steps 1 and 2.** They must never be committed.

`capture.sh` sets `-Dvoidcraft.devCommands=true` itself; every command the harness issues
(`ship spawnfixture`, `fixture install`, `shield hit`, `helm`) is one of the developer-only commands
`docs/dev-commands.md` documents, and none of it exists without that flag.
