# Rendering and Combat Presentation Plan

Status: **planning** — the companion to
[ADR-0060](decisions/0060-client-presentation-pipeline.md) (Proposed). This page records what the
client draws today, why it needs a shared layer, the approaches compared, the staged migration, and
how every step will be verified. The decisions live in the ADR; this page is the reasoning and the
roadmap. The work is tracked by [#248](https://github.com/CrazyMan28/voidcraft-prime/issues/248).

Base audited: `origin/main` at `ef2f8bc2be2263a9e6985c570fd5ea39b2e33dbc` (#247).

> **Engine note (2026-12-22).** Valkyrien Skies still moves and draws every ship today. The owner has approved
> replacing it with Voidcraft's own ship engine, phase by phase. That engine does not move or draw any ship yet, and
> Valkyrien Skies leaves the build only in Phase 8. This page describes today's engine.

## The rule this plan runs under

```text
authoritative server simulation          decides WHAT HAPPENED
        ↓ committed outcome → narrow channel
client store (lifetime, caps)            remembers it for as long as it should be seen
        ↓
presentation pipeline (passes)           decides HOW IT LOOKS
        ↓
Minecraft / Fabric / Valkyrien Skies     puts it on the screen
```

Voidcraft keeps Minecraft's block world, Valkyrien Skies' moving ships, and Minecraft's renderer.
What it adds is a Voidcraft-owned presentation layer on top of them. It never replaces them, and it
never becomes a second simulation.

## 1. What exists today

### 1.1 The per-effect chain

Every world effect already follows the same six-part chain, invented separately each time:

| Part | Module | Example (beam) |
|---|---|---|
| Channel and broadcast (a 192 m interest sphere for the six spatial combat channels; dimension-scoped) | `voidcraft-adapter-fabric`, hook in `voidcraft-bootstrap` | `WeaponFirePacket`, `WeaponFireBroadcastHook` |
| Receiver: defensive decode, hand-off to the client thread, reset on join and disconnect | `voidcraft-adapter-fabric-client` | `WeaponFireClientNetworking` |
| Store: lifetime, coalescing, hard caps; engine-agnostic and unit-tested | `voidcraft-client` | `WeaponTracerEffects` |
| Style and level of detail: per-kind table, LOD ladder, caps pinned by tests | `voidcraft-model` | `WeaponTracerStyle`, `WeaponBeamDetail` |
| Geometry: to camera-relative space in `double` — ship-anchored effects in `voidcraft-client`, world-space ones (`ProjectileBodyGeometry`, `TorpedoTrailGeometry`, `ImpactGeometry`) in `voidcraft-adapter-fabric-client` | as stated | `WeaponTracerGeometry` |
| Renderer: GL state, `Tesselator`, vanilla program | `voidcraft-adapter-fabric-client` | `WeaponBeamRenderer` |

A renderer asks `ClientShips.engine()` where a ship is drawn. The answer is a JOML value, the
frame-interpolated transform, and `ClientShipEngine` names no Valkyrien Skies type. `VsClientShipEngine` is the one
class of the client modules that names `voidcraft-adapter-vs-client`, where `VsClientShipTransforms` reads
`ClientShip.getRenderTransform()`; `ClientShipBoundaryTest` fails the build when anything else does.

`weapon_fire` is the one channel not derived after commit: `WeaponFireEvent` is emitted inside
`WeaponSystem.resolveFire` straight after the raycast, before the `DamageRequest` is submitted, so its
`hit` means *the ray found a solid cell*, and on a cross-ship hit its endpoint is in the **firing**
ship's model space.

### 1.2 Inventory of world effects

| Family | Channel | Store and caps | Ship transform? | Program / blend | LOD | Accessibility read |
|---|---|---|---|---|---|---|
| Beam discharge (#25, #149, #187) | `weapon_fire` (192 m) | `WeaponTracerEffects`: 12 tracers, 48 quads; turret 6-tick life, spinal 10 | yes | `position_color` ribbons + `position_tex_color` flashes; additive | `FULL` / `CORE_ONLY` past 48 m (turret) or 96 m (spinal) / culled at 192 m; screen-space floor | none |
| Shield ripple (#22, #150, #151) | `shield_impact` (192 m of the impact, or of the struck ship's field box, ADR-0101) | `ShieldImpactEffects`: 6 per ship, 24 total, 4-tick coalesce, 30-tick life; 32 quads per patch; collapse and overload held until the next transition | yes | `position_tex_color`, hex lattice atlas; alpha blend | none | via `ShieldImpactPresentation` (flash, motion, shake, colour) |
| Thruster exhaust (#157) | `thruster_plumes` (192 m) | `ThrusterPlumeEffects`: 12 per ship, 96 total, 288 quads | yes | `position_color`; additive | aggregate glows past 48/96 m; culled at 192 m | none |
| Projectile bodies (#152, #153) | `projectile_snapshot` / `_event` (192 m) | `ProjectileTracks`: 256 tracks, 768 quads; bounded interpolation and extrapolation | no (world-space) | `position_color`; additive | glow-only past a per-family range | none |
| Torpedo trails, launch flash (#154) | same | `TorpedoTrailEffects` 512 points, `LaunchFlashEffects` 16; 543 quads | no | `position_color`; additive | sparser emission and shorter point life past 96 m | none |
| Impacts and explosions (#155) | `projectile_event` | `ImpactEffects`: 24 sequences, 312 quads, 6-tick / 3 m coalesce | no | `position_color`; additive | sparks dropped past 96 m | none |
| Point defense (#156) | `point_defense_fire` (192 m) | `PointDefenseTracerEffects` 32 bursts, `InterceptFlashEffects` 16; 352 quads | yes | `position_color`; additive | one ribbon past 96 m | none |
| Torpedo punch-through (ADR-0108 Amendment 2) | `punch_through` (192 m of the strike or the hull point; not to a player the ship is hidden from) | `PunchThroughs`: 8 at once, 4 s each; the jet flies strike to hull at 900 m/s (0.05 to 0.22 s) | yes, every frame | `torpedo_punch`, `torpedo_soot`, `torpedo_ember`, `torpedo_plate`, `torpedo_chunk` (`PunchThroughRenderer`) | the nearest 4 within 1,600 m; the light it throws on her is dimmed where her own blocks hide the fire (`FireSight`, within 96 m) | reduced motion: no debris, sparks or wave, a still fire; reduced flashes: a dimmer flash and sparks |
| Hull impact sparks (#158) | `hull_impact` (192 m) | `HullImpactEffects` 8 per ship, 32 total; 12 particles per hit, 36 per tick | yes, at spawn | vanilla `ELECTRIC_SPARK`, `SMOKE` | — | none |
| Decompression venting (#160) | `decompression_state` (station-role scoped, no radius) | `DecompressionVentBudget` 6 per source, 48 per tick | yes, at spawn | vanilla `CLOUD`, `POOF` | — | none |
| Viewscreen (#215) | block state + power | two pooled 512×288 targets; full rate ≤ 16 m, every third frame to 48 m | yes | vanilla, restored in `finally` | by distance | static treatment under reduced motion |

Outside the world pipeline: four `HudRenderCallback` overlays (`ShieldImpactHud`, `ShipAlertHud`,
`ScienceHud`, `DecompressionHud`), the conformal tactical overlay drawn from the Tactical screen,
the console screens, and audio (`CombatAudioClient` with rate limits, `EngineSoundClient`). Camera
feedback exists only as a bounded HUD translate in `ShieldImpactHud`; there is no world-camera shake
and no client mixin of any kind.

### 1.3 What is not there

No custom core shader, no post-processing chain, no noise texture, no `RenderType` or
`MultiBufferSource` batching (the viewscreen block-entity renderer receives one and ignores it), no
batching across renderers, no frustum culling of effects, no resource-reload or render-invalidation
handling, and no Sodium or Iris anywhere in the build.

## 2. Problems and limits

1. **Seven hooks, seven GL setups, per-effect transform lookups** in the four ship-anchored
   renderers, with draw order fixed by registration order in `VoidcraftClientBootstrap`.
2. **The viewscreen re-runs all of them.** [ADR-0046](decisions/0046-main-viewscreen-exterior-camera-pass.md)'s
   nested `renderLevel` fires every `AFTER_TRANSLUCENT` hook again for each of up to two targets. No
   renderer knows; the beam's screen-space floor uses the main window's height in a 512×288 target;
   the viewscreen's 128 m far plane clips effects the main pass draws out to 192 m.
3. **No frame budget and no ranking.** The main-pass worst case the caps allow is about 3,080 quads
   (shields 768, projectile bodies 768, trails 543, point defense 352, impacts 312, plumes 288, beams
   48), up to three times per frame with two viewscreens, plus up to about 108 vanilla particles per
   tick. Stores evict by age or recency, never by importance, and nothing decides what a saturated
   client keeps.
4. **Copied lifecycle.** About eight receivers wire their own join and disconnect resets; among the
   stores only the beam store resets on a level change (the viewscreen target pool detects one too);
   roughly seven state holders keep their own client tick; only the projectile clock follows the
   developer timescale, and only the alert board follows pause.
5. **Per-frame allocation in every world renderer** (new lists, JOML vectors, `float[]` colours, a
   `List.copyOf` of the tracer store), and in `ViewscreenRenderer.submit`; the HUD overlay and the
   viewscreen's target scheduling are already allocation-free.
6. **The look ceiling is the vanilla program.** A flat-coloured additive quad and a soft billboard
   cannot express an animated core, noise, a Fresnel edge, a moving hex mask, or distortion.
7. **No sustained beam exists in the simulation**, and `weapon_fire`'s pre-commit, firer-frame
   endpoint cannot back a beam that stops at a shield or holds on a moving target (3.1).
8. **The 192 m ceiling.** The six spatial combat channels stop at 192 m, the reference client's
   render distance. The scenario ships stand 190 m apart; an observer flying around the fight is
   easily outside the sphere of one of them.
9. **Uneven accessibility across world effects.** Among world effects only the shield path honours
   `flashReduced` and `motionReduced`; the viewscreen, HUD, and consoles honour theirs. `AlertCueSink`
   and `LockCueSink` are still `NONE` in production, so the alert and lock cue triggers are wired to
   nothing (#168).
10. **Shield state is edge-only.** #151's transitions are broadcast once; nobody who arrives later
    learns that a region is collapsed or overloaded, and a held look can go stale.
11. **No declared compatibility baseline** for Fabulous graphics, Sodium, or shader packs.

## 3. The visual targets, and what the simulation can honestly back

### 3.1 Beams

The target: a near-white core, a coloured inner beam, a wide translucent halo, a soft outer glow,
animated energy along the length, subtle width variation, a bright muzzle discharge, an intense
impact point, and optional bloom — stable while both ships and the camera move, bounded in geometry,
and coherent whether it lasts a pulse or twenty seconds.

What can be built **now**, on today's authority: every one of those layers for a discrete shot,
which lives 6 ticks for a turret and 10 for a spinal mount (#254).

What needs **a committed fact first**: a beam that visibly stops at a shield. The terminus must come
from the committed damage outcome, and must be NONE-safe — a fully bypassed hit must not become
distinguishable, which is ADR-0023 D5's frequency oracle (#262).

What **cannot** be built until the server models it: any beam that stays on target. A turret fires
at most once a second and a spinal mount once every five; drawing continuous energy between them
would be drawing energy the server never spent. The owner has decided the model: a **true
server-authoritative held-beam session** — the server owns start, continuation, interaction and damage
cadence, resource consumption, and stop conditions; the client renders it continuously between
committed updates and infers nothing. #253 designs the session inside that model, #263 implements it,
and #264 presents it.

### 3.2 Shields

The target: invisible at idle; a local patch, contact point, ripple, and hex structure on impact,
fading fast; under a sustained beam, a patch that persists, grows, brightens, and becomes more
unstable where the beam actually is; heavy pressure showing strain; collapse shown **only** when the
server commits one; and invisible again afterwards.

What exists: ADR-0023 already makes a whole-ship bubble unrepresentable, keys one effect per ship per
region, coalesces within four ticks without restarting, and carries the server's own anchor. Issue
#151 put the region-level transitions on the wire — `ShieldPresentationTransition` `IMPACT` (a
collapse is an `IMPACT` with `collapsed` set), `OVERLOAD_ENGAGED`, `OVERLOAD_CLEARED`, and `RECOVERY` —
and `ShieldPresentationKind` already tells absorption, overload, collapse, and recovery apart on the
client.

What is missing: a surface that reads as protecting the hull rather than as a shallow dome on a
field-box face (#255); a look for strain, collapse, and recovery that is more than a recoloured
ripple, and a **state snapshot** so late observers see a collapsed or overloaded region correctly
(#256); and a sustained contact that follows a held beam (#264). A *graded* strain — a glow that
brightens with a region's real charge — would tell a stranger more than the binary overload state
does, and needs a disclosure decision before it is built.

### 3.3 Everything else

| Effect | Honest driver today | Gap |
|---|---|---|
| Thruster exhaust | committed per-actuator thrust, 4 Hz, change-driven (ADR-0042) | interpolation between publications; material upgrade (#157) |
| Projectiles and trails | server snapshots (position and velocity) with bounded interpolation | visibility at combat range; material upgrade (#257) |
| Impacts and explosions | committed `IMPACT` / `INTERCEPT` / `MISS`, id, munition family, position | shield-versus-hull needs #262's committed terminus; severity-scaled layering needs a committed severity class on the wire, or scales by munition family only (#257) |
| Debris | nothing: hull hits spawn sparks and smoke | a bounded channel naming destroyed cells and a coarse material class (#258) |
| Component failure | station routing only (#159, open) | an entitlement-scoped world channel for damaged components (#259) |
| Space | the space sky (#38) and ADR-0126's cube celestials, backdrop, sunlight pass and motes ([`space-visuals-plan.md`](space-visuals-plan.md)) | owned by #38 and #40, not this initiative; the sky follows D5's fallback and D9's shader-pack policy |
| Distant ships | nothing past 192 m | research first (#261) |

## 4. Approaches considered

| | A. Helpers only | **B. Pipeline over Fabric phases (chosen)** | C. Vanilla particles and entities | D. Own deferred / HDR renderer |
|---|---|---|---|---|
| Shape | keep seven hooks; share a transform cache, clocks, and a reset registry | one orchestrator per Fabric phase; ordered passes; frame context; materials with fallback; class-aware budgets | every effect is a particle or a client-only entity with an `EntityRenderer` | Voidcraft framebuffers, HDR, tone mapping, its own composite |
| Cross-family budget and order | no | **yes** | no; order is the engine's | yes |
| Secondary-render awareness | ad hoc | **frame context** | inherits the engine's | own |
| Custom shaders | per renderer | **registry, with fallback** | limited | full |
| Shader-pack compatibility | unchanged | **fallback path under a pack** | best | worst |
| Welded to a moving VS hull | yes | **yes** | poor: particles and entities are not ship-local | yes |
| Migration risk | low | **moderate; staged, no visual change first** | high; rewrites every effect | very high |
| Verdict | too little: #170 still has nowhere to put a cross-family decision | **fits the existing module split and the evidence harnesses** | loses the transform discipline ADR-0023 established | replaces what Minecraft, Sodium, and Iris each expect to own |

## 5. Target architecture

```text
                      VoidcraftClientBootstrap (composition)
                               │
   ├── session lifecycle: join, disconnect, level change   → every store and state holder
   ├── render lifecycle: invalidate, reload, resize        → GPU resources only, never a store
   ├── clocks: client tick (today's default) | scaled tick (ADR-0059), each holder keeps its own
   │
   │   receivers (unchanged) ──► stores (voidcraft-client; class-aware admission with #170)
   │                                   │
   │   VoidcraftRenderPipeline (adapter-fabric-client), registered once per phase
   │     ├── frame context: render kind MAIN | SECONDARY, target size, camera (double),
   │     │   partial tick, projection, viewport, frustum, Fabulous flag,
   │     │   accessibility snapshot, clocks, material path
   │     ├── ShipRenderTransforms (adapter-vs-client): one lookup per ship per frame
   │     ├── passes, in order: shield → exhaust → projectile → trail → point defense
   │     │                      → beam → impact → component damage   (+ debris, post)
   │     ├── EffectMaterials (#251): custom core shader | vanilla fallback | disabled;
   │     │                    batched by material within a pass, flushed in pass order
   │     ├── budgets (#170): classes from wire data only; grants by render kind and size
   │     └── diagnostics: -Dvoidcraft.renderDiagnostics=true
   │
   └── outside the pipeline: vanilla particles (budgeted at spawn), HUD / consoles / overlay,
       viewscreen targets (own pool), sky renderer (#38)
```

Module placement follows ADR-0023 D3's split, and no new module edge or `permit` line is needed:

| Module | Gains |
|---|---|
| `voidcraft-model` | a shared detail-tier and priority vocabulary once two families need it; styles stay per family |
| `voidcraft-client` | the pure budget logic (#170), the clock service's pure core, lifetime helpers, the palette service (#252) |
| `voidcraft-adapter-vs-client` | the per-frame ship transform cache, behind `ClientShipEngine` |
| `voidcraft-adapter-fabric-client` | the orchestrator, frame context, passes, material registry, lifecycle composition, diagnostics |
| `voidcraft-client` resources | `shaders/core/*`, effect textures |

## 6. Staged migration

| Stage | Outcome | Issues |
|---|---|---|
| A. Foundation | one orchestrator, frame context with render kind and target size, transform cache, two lifecycles, clock service keeping every holder on its clock, diagnostics; all seven renderers become passes with **no visual change** beyond the declared viewscreen floor fix | [#249](https://github.com/CrazyMan28/voidcraft-prime/issues/249) |
| A′. In parallel | the compatibility matrix on today's renderers; accessibility rules and the palette service; the committed NONE-safe terminus | [#250](https://github.com/CrazyMan28/voidcraft-prime/issues/250), [#252](https://github.com/CrazyMan28/voidcraft-prime/issues/252), [#262](https://github.com/CrazyMan28/voidcraft-prime/issues/262) |
| B. Materials | custom programs with vanilla fallback, batching, textures, time uniform; soft ribbons | [#251](https://github.com/CrazyMan28/voidcraft-prime/issues/251) |
| C. Beams and shields, discrete | layered beam material for discrete shots; local shield surface; strain, collapse, recovery, and the shield state snapshot | [#254](https://github.com/CrazyMan28/voidcraft-prime/issues/254), [#255](https://github.com/CrazyMan28/voidcraft-prime/issues/255), [#256](https://github.com/CrazyMan28/voidcraft-prime/issues/256) |
| D. Projectiles, impacts, exhaust | materials, visibility at range, shield-versus-hull, layered impacts; exhaust interpolation | [#257](https://github.com/CrazyMan28/voidcraft-prime/issues/257), #157 |
| E. Damage | bounded debris; component-failure effects | [#258](https://github.com/CrazyMan28/voidcraft-prime/issues/258), [#259](https://github.com/CrazyMan28/voidcraft-prime/issues/259) |
| F. Budgets proved | class-aware admission, per-frame grants, secondary-render share, combat-load measurement, saturation invariance, CI regression | #170 |
| G. Sustained beams | held-beam session design (model decided by the owner); implementation and channel; held-beam and shield-contact presentation at 1 s, 5 s, 20 s | [#253](https://github.com/CrazyMan28/voidcraft-prime/issues/253), [#263](https://github.com/CrazyMan28/voidcraft-prime/issues/263), [#264](https://github.com/CrazyMan28/voidcraft-prime/issues/264) |
| H. Enhanced and far | bloom, then distortion; beyond 192 m and distant ships | [#260](https://github.com/CrazyMan28/voidcraft-prime/issues/260), [#261](https://github.com/CrazyMan28/voidcraft-prime/issues/261) |

Camera feedback (#169) and the remaining audio cues (#168) keep their own issues and can land at any
point; both read committed events and the accessibility snapshot. The HUD, console, and viewscreen
work of #214, #165, #167, and #172 stays where it is: related, not coupled. #218 and #219's full-screen
sights will be `SECONDARY` renders sized by their target. #137's fixed-viewpoint harness overlaps the
capture comparisons these issues rely on and should be reused where it fits.

```text
#249 ─┬─► #251 ◄── #250
      │     ├─► #254 ◄── #252, #262
      │     ├─► #255 ◄── #252 ─► #256
      │     ├─► #257 ◄── #252, #262
      │     ├─► #157 (material upgrade, interpolation)
      │     └─► #260 ◄── #254, #250
      ├─► #252
      ├─► #258 ◄── #252
      ├─► #259 ◄── #252   (coordinates with #159)
      └─► #170   (class-aware admission, grants, measurement, CI)
#253 (held-beam design) ─► #263 ─► #264 ◄── #254, #255
#261 (research, independent; informs #38 and #48)
```

## 7. Compatibility strategy

| Environment | Status | Behaviour |
|---|---|---|
| Vanilla, Fast / Fancy | **target supported baseline** (owner decision) | all passes, custom materials |
| Vanilla, Fabulous | to be measured by #250 | `AFTER_TRANSLUCENT` runs before the Fabulous composite; which target each pass should reach is the open question |
| Sodium ≥ 0.5.8 (the Valkyrien Skies floor) | **target supported baseline** (owner decision) | as vanilla; verify that the world-render events and depth behave the same |
| Iris, no pack active | enhanced path if verified | as Sodium |
| Iris, shader pack active | graceful fallback; **no compatibility claimed** until #250 proves it for a named pack | vanilla fallback materials, no post, nothing drawn in a shadow pass if the events fire there |
| Resource packs | supported | may override every effect texture and program by namespaced path |

The owner decided that vanilla and Sodium are the **target supported baselines**, and that shader
packs get a graceful fallback, never a hard dependency, with no compatibility claimed until #250 proves
it. The baselines are **verified by a manual matrix per release** (#250 now, #50 at release), because no
CI gate can run Sodium without putting it on the dependency graph. Detection is `FabricLoader.isModLoaded` plus a guarded
reflective call to Iris's public API. There is no compile-time dependency and no mixin into either
mod. The chosen material path and its reason are logged once and shown by diagnostics.

## 8. Performance strategy

- **Bounded by construction, still.** Store caps remain the upper bound per family; nothing in the
  pipeline may raise one without the test that pins it moving too.
- **Ranked at admission and per frame** (ADR-0060 D6, delivered by #170). Classes come from wire data
  only. Stores evict ambient before major and never critical while a lower class is resident; per
  frame, distance LOD then deterministic degradation — most distant first, then oldest. In a `MAIN`
  render `CRITICAL` and `MAJOR` never go below `MINIMAL`, and that floor's cost is the stated sum over
  non-ambient families of cap × `MINIMAL` cost; a `SECONDARY` render may drop anything.
- **Secondary renders get a grant by target size**, set by #170.
- **Particles** are budgeted at spawn, per tick.
- **Batched by material within a pass**, flushed in pass order per render.
- **No per-frame allocation** on a migrated pass's steady-state path; no whole-ship work anywhere.
- **Measured the way this project measures.** A reference client does not exist, so CI proves bounded
  work and catches regressions against its own baseline and makes no frame-rate claim. Real-GPU
  numbers come from named hardware, reported with fixture, percentiles, and allocation, as `AGENTS.md`
  requires.

| Metric | How |
|---|---|
| Live / drawn / degraded / dropped effects | diagnostics counters, per pass and render kind |
| Quads and particles emitted | counters at the builder and at particle spawn |
| Prepare and draw time | `System.nanoTime` around each pass; rolling p50 / p95 |
| Allocation | per-thread allocated bytes around the pipeline on HotSpot, harness only |
| Draw calls | one per material flush, counted |
| Frame time | harness runs only, on named hardware; never a CI gate |

Fixtures: one ship, two ships (`dogfight`), three ships (`ambush`), and synthetic store saturation at
every cap, in-process; later a synthetic fleet at `tier-fleet` counts (#170, #48).

## 9. Accessibility strategy

- One snapshot per frame; every pass maps every flag (ADR-0060 D10).
- `flashReduced`: capped peak luminance and no flashing faster than three times a second, for every
  flash in every family — closing today's gaps in beam, impact, launch, and kill flashes.
- `motionReduced`: no scrolling noise, no expanding rings, no pulsing; effects appear at their final
  extent and fade.
- `shakeReduced`: stays upstream of any shake (#169).
- `colorSafePalette`: every effect colour from one palette service (#252).
- A new **effect intensity** setting scales cosmetic layers only, with a tested migration so an
  existing settings file does not read the new field as zero.
- Text alternatives: gameplay facts remain in the alerts and HUD (ADR-0056); world effects stay the
  redundant channel, never the only one.

## 10. Verification plan

**Pure unit tests** (every build): lifetime and fade curves; interpolation; detail selection; class
derivation from wire data and class-aware eviction (#170); accessibility mapping; configuration
migration; coordinate conversion under a transform translated by 10⁶ m and rotated on three axes (the
ADR-0023 D4 pattern), including two-frame beams; the pass table's order; that a render-lifecycle
event leaves every store intact.

**Client tests** (`scripts/client-smoke.sh` under Xvfb, llvmpipe): the pipeline initialises; every
custom program compiles and links, or its material reports `FALLBACK` with a reason; resource reload
and F3+A re-run material selection without touching stores; disconnect, reconnect, and dimension
change leave every store and GPU resource empty.

**Evidence harnesses** (the `verification/issue-149-beam-vfx` pattern, and #137 where it fits):
real-client captures at fixed poses before and after any change to how something looks.

**Live scenarios** (ADR-0058) as repeatable acceptance environments. Outcomes are never changed to
make a better video; a run that looks wrong is a presentation finding, not a reason to script the
fight differently.

| Scenario | What it must show |
|---|---|
| `dogfight` | spinal and turret beams hit and miss; a torpedo launch, flight, and impact; a shield impact, then that region's collapse; hull hits; thruster exhaust stopping when the aft run loses power and returning after repair |
| `ambush` | two attackers from two bearings; concurrent projectiles; overlapping beams and impacts; a target switch; once #170 lands, degradation visible in diagnostics and never touching a `CRITICAL` effect |
| `damage-control` | shield collapse; breach and venting; subsystem loss; repair; return fire |

`/voidcraftdev timescale 0.25` gives slow-motion inspection of the same committed events.

## 11. Distant ships and fleet scale

Near the player, ships stay real Valkyrien Skies block structures. Past render distance there is
nothing to draw today, and the 192 m interest radius is the same boundary. Possible directions for
#261 to evaluate: a far-field presentation channel gated by per-observer knowledge (ADR-0031);
impostors — billboards or coarse hull meshes built once per ship revision — drawn **in addition to**,
never instead of, VS rendering; aggregate combat glows at range; and what #38's interest and LOD
framework can share. Prerequisites: a disclosure decision, a bandwidth share under ADR-0003, and #37
settling the space coordinate model. Nothing is built before that research reports.

## 12. Issue map

| Issue | Role | New or reused |
|---|---|---|
| [#248](https://github.com/CrazyMan28/voidcraft-prime/issues/248) | master tracking issue | new |
| [#249](https://github.com/CrazyMan28/voidcraft-prime/issues/249) | pipeline foundation — **first implementation issue** | new |
| [#250](https://github.com/CrazyMan28/voidcraft-prime/issues/250) | compatibility study | new |
| [#251](https://github.com/CrazyMan28/voidcraft-prime/issues/251) | materials, shaders, batching | new |
| [#252](https://github.com/CrazyMan28/voidcraft-prime/issues/252) | accessibility and the effect palette service | new |
| [#253](https://github.com/CrazyMan28/voidcraft-prime/issues/253) | held-beam session design (model decided by the owner) | new |
| [#254](https://github.com/CrazyMan28/voidcraft-prime/issues/254) | beam presentation, discrete shots | new |
| [#255](https://github.com/CrazyMan28/voidcraft-prime/issues/255) | localized shield surface, discrete impacts | new |
| [#256](https://github.com/CrazyMan28/voidcraft-prime/issues/256) | shield strain, collapse, recovery, and state snapshot | new |
| [#257](https://github.com/CrazyMan28/voidcraft-prime/issues/257) | projectiles, trails, impacts, explosions | new |
| [#258](https://github.com/CrazyMan28/voidcraft-prime/issues/258) | bounded debris | new |
| [#259](https://github.com/CrazyMan28/voidcraft-prime/issues/259) | component failure effects in the world | new |
| [#260](https://github.com/CrazyMan28/voidcraft-prime/issues/260) | optional bloom and distortion | new |
| [#261](https://github.com/CrazyMan28/voidcraft-prime/issues/261) | beyond 192 m and distant-ship LOD | new |
| [#262](https://github.com/CrazyMan28/voidcraft-prime/issues/262) | committed NONE-safe impact terminus (shield or hull) | new |
| [#263](https://github.com/CrazyMan28/voidcraft-prime/issues/263) | sustained beam emission: simulation, commands, channel | new |
| [#264](https://github.com/CrazyMan28/voidcraft-prime/issues/264) | sustained beam and shield-contact presentation | new |
| [#170](https://github.com/CrazyMan28/voidcraft-prime/issues/170) | budgets, class-aware admission, measurement, CI | reused |
| [#157](https://github.com/CrazyMan28/voidcraft-prime/issues/157) | thruster exhaust | reused |
| [#169](https://github.com/CrazyMan28/voidcraft-prime/issues/169) | camera feedback | reused |
| [#168](https://github.com/CrazyMan28/voidcraft-prime/issues/168) | combat audio | reused |
| [#38](https://github.com/CrazyMan28/voidcraft-prime/issues/38), [#40](https://github.com/CrazyMan28/voidcraft-prime/issues/40) | space and planet visuals | related |
| [#159](https://github.com/CrazyMan28/voidcraft-prime/issues/159) | component failure at stations | related |
| [#137](https://github.com/CrazyMan28/voidcraft-prime/issues/137), [#218](https://github.com/CrazyMan28/voidcraft-prime/issues/218), [#219](https://github.com/CrazyMan28/voidcraft-prime/issues/219) | capture harness; full-screen sights as secondary renders | related |
| [#48](https://github.com/CrazyMan28/voidcraft-prime/issues/48), [#49](https://github.com/CrazyMan28/voidcraft-prime/issues/49), [#50](https://github.com/CrazyMan28/voidcraft-prime/issues/50), [#234](https://github.com/CrazyMan28/voidcraft-prime/issues/234) | profiling, networking, release compatibility and accessibility audit, reference hardware | related |

## 13. Risks and open questions

- **Owner decisions taken (2026-09-27):** sustained fire is a true server-authoritative held-beam
  session (#253 designs it, and reports back rather than falling back if a held-fire state proves
  architecturally impossible); vanilla and Sodium are the target supported baselines, with a graceful
  fallback and no claimed compatibility for shader packs until #250 proves it.
- **Owner decisions still open:** accepting ADR-0060 as a whole; and, only if anyone proposes one, a
  graded shield strain level beyond #151's binary overload state.
- **Shader compilation on the only GPU CI has** (llvmpipe) is unproven.
- **Fabulous and Iris behaviour** are inferred until #250 runs.
- **The foundation moves seven renderers at once.** It is scoped to no visual change beyond the
  declared viewscreen floor fix, and must bring before and after captures.
- **Secondary-render cost.** Two targets re-rendering every effect is a real multiplier until #170
  sets their grant.
- **`CRITICAL` is a heuristic** built from wire data; a round that will miss the viewer's ship can
  outrank one that will hit a neighbour. That is accepted rather than disclosing targets.
- **Bandwidth.** ADR-0043 measured point defense alone, at its saturated six-ship tier, at 109% of the
  `high-rate-presentation` class's 8.4 KiB/s share, and recorded it as an open risk; a
  sustained-emission channel adds to the same class, and #170 is where the combined cost is checked.
- **Disclosure.** The terminus bit (#262), a held emission's shield-to-hull flip (#253), debris cells
  (#258), component condition (#259), and far-field presence (#261) each disclose something; each
  issue owns its own review against ADR-0023 D5 and ADR-0031. Vanilla chunk sync already sends every
  loaded hull's blocks, so the question is always Voidcraft's semantic state, never whether a block
  exists.
