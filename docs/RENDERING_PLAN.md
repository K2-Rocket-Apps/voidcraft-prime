# Rendering and Combat Presentation Plan

Status: **planning** — the companion to
[ADR-0060](decisions/0060-client-presentation-pipeline.md) (Proposed). This page records what the
client draws today, why it needs a shared layer, the approaches compared, the staged migration, and
how every step will be verified. The decisions live in the ADR; this page is the reasoning and the
roadmap. The work is tracked by [#248](https://github.com/CrazyMan28/voidcraft-prime/issues/248).

Base audited: `origin/main` at `ef2f8bc2be2263a9e6985c570fd5ea39b2e33dbc` (#247).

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

Every world effect already follows the same five-part chain, invented separately each time:

| Part | Module | Example (beam) |
|---|---|---|
| Channel and broadcast (interest sphere 192 m, dimension-scoped) | `voidcraft-adapter-fabric`, hook in `voidcraft-bootstrap` | `WeaponFirePacket`, `WeaponFireBroadcastHook` |
| Receiver: defensive decode, hand-off to the client thread, reset on join and disconnect | `voidcraft-adapter-fabric-client` | `WeaponFireClientNetworking` |
| Store: lifetime, coalescing, hard caps; engine-agnostic and unit-tested | `voidcraft-client` | `WeaponTracerEffects` |
| Style and level of detail: per-kind table, LOD ladder, caps pinned by tests | `voidcraft-model` | `WeaponTracerStyle`, `WeaponBeamDetail` |
| Geometry: ship-local → world → camera-relative, in `double` | `voidcraft-adapter-vs-client` | `WeaponTracerGeometry` |
| Renderer: GL state, `Tesselator`, vanilla program | `voidcraft-adapter-fabric-client` | `WeaponBeamRenderer` |

`VsClientShipTransforms` (in the `shield` package, for historical reasons) is the only place a
Valkyrien Skies type is named on the client. It returns JOML values from
`ClientShip.getRenderTransform()`, the frame-interpolated transform.

### 1.2 Inventory of world effects

| Family | Channel | Store and caps | Hook | Program / blend | LOD | Accessibility read |
|---|---|---|---|---|---|---|
| Beam discharge (#25, #149, #187) | `weapon_fire` | `WeaponTracerEffects`: 12 tracers, 48 quads; turret 6-tick life, spinal 10 | `AFTER_TRANSLUCENT` | `position_color` ribbons + `position_tex_color` flashes; additive | `FULL` / `CORE_ONLY` at 48 m (turret), 96 m (spinal) / culled at 192 m; screen-space floor | none |
| Shield ripple (#22, #150, #151) | `shield_impact` | `ShieldImpactEffects`: 6 per ship, 24 total, 4-tick coalesce, 30-tick life; 32 quads per patch | `AFTER_TRANSLUCENT` | `position_tex_color`, hex lattice atlas; alpha blend | none | via `ShieldImpactPresentation` (flash, motion, shake, colour) |
| Thruster exhaust (#157) | `thruster_plumes` | `ThrusterPlumeEffects`: 12 per ship, 96 total, 288 quads | `AFTER_TRANSLUCENT` | `position_color`; additive | aggregate glows past 48/96 m; culled at 192 m | none |
| Projectile bodies (#152, #153) | `projectile_snapshot` / `_event` | `ProjectileTracks`: 256 tracks, 768 quads; bounded interpolation and extrapolation | `AFTER_TRANSLUCENT` | `position_color`; additive | glow-only past a per-family range | none |
| Torpedo trails, launch flash (#154) | same | `TorpedoTrailEffects` 512 points, `LaunchFlashEffects` 16; 543 quads | `AFTER_TRANSLUCENT` | `position_color`; additive | sparser emission past 96 m | trail lifetime only |
| Impacts and explosions (#155) | `projectile_event` | `ImpactEffects`: 24 sequences, 312 quads, 6-tick / 3 m coalesce | `AFTER_TRANSLUCENT` | `position_color`; additive | sparks dropped past 96 m | none |
| Point defense (#156) | `point_defense_fire` | `PointDefenseTracerEffects` 32 bursts, `InterceptFlashEffects` 16; 352 quads | `AFTER_TRANSLUCENT` | `position_color`; additive | one ribbon past 96 m | none |
| Hull impact sparks (#158) | `hull_impact` | `HullImpactEffects` 8 per ship, 32 total; 12 particles per hit, 36 per tick | none (vanilla particles) | vanilla `ELECTRIC_SPARK`, `SMOKE` | — | none |
| Decompression venting (#160) | `decompression_state` | `DecompressionVentBudget` 6 per source, 48 per tick | none (vanilla particles) | vanilla `CLOUD`, `POOF` | — | none |
| Viewscreen (#215) | block state + power | two pooled 512×288 targets; full rate ≤ 16 m, every third frame to 48 m | `START` / `END` + nested `renderLevel` | vanilla, restored in `finally` | by distance | static treatment under reduced motion |

Outside the world pipeline: four `HudRenderCallback` overlays (`ShieldImpactHud`, `ShipAlertHud`,
`ScienceHud`, `DecompressionHud`), the conformal tactical overlay drawn from the Tactical screen,
the console screens, and audio (`CombatAudioClient` with rate limits, `ThrusterLoopClient`). Camera
feedback exists only as a bounded HUD translate in `ShieldImpactHud`; there is no world-camera shake
and no client mixin of any kind.

### 1.3 What is not there

No custom core shader, no post-processing chain, no noise texture, no `RenderType` or
`MultiBufferSource` usage, no batching across renderers, no frustum culling of effects, no
resource-reload or render-invalidation handling, and no Sodium or Iris anywhere in the build.

## 2. Problems and limits

1. **Seven hooks, seven GL setups, seven transform lookups per frame**, with draw order fixed by
   registration order in `VoidcraftClientBootstrap`.
2. **The viewscreen re-runs all of them.** ADR-0046's nested `renderLevel` fires every
   `AFTER_TRANSLUCENT` hook again for each of up to two targets. No renderer knows; the beam's
   screen-space floor uses the main window's height in a 512×288 target; the viewscreen's 128 m far
   plane clips effects the main pass draws out to 192 m.
3. **No frame budget and no ranking.** The main-pass worst case the caps allow is about 3,080 quads
   (shields 768, projectile bodies 768, trails 543, point defense 352, impacts 312, plumes 288,
   beams 48), up to three times per frame with two viewscreens, plus up to about 108 vanilla
   particles per tick. Nothing decides what a saturated client keeps.
4. **Copied lifecycle.** About eight stores wire their own join and disconnect resets; only the beam
   store resets on a dimension change; each store keeps its own tick counter; only the projectile
   clock honours the developer timescale.
5. **Per-frame allocation in every world renderer** (new lists, JOML vectors, `float[]` colours, a
   `List.copyOf` of the tracer store), where the HUD and the viewscreen are already allocation-free.
6. **The look ceiling is the vanilla program.** A flat-coloured additive quad and a soft billboard
   cannot express an animated core, noise, a Fresnel edge, a moving hex mask, or distortion.
7. **No sustained beam exists in the simulation**, so the long-beam visual target has nothing
   authoritative to draw (see 3.1).
8. **The 192 m ceiling.** Every channel stops at 192 m, the reference client's render distance.
   The scenario ships stand 190 m apart; an observer flying around the fight is easily outside the
   sphere of one of them.
9. **Uneven accessibility.** Only the shield path honours `flashReduced` and `motionReduced`. The
   beam, impact, launch, and kill flashes read nothing. `AlertCueSink` and `LockCueSink` are still
   `NONE` in production, so the alert and lock cue triggers are wired to nothing.
10. **No declared compatibility baseline** for Fabulous graphics, Sodium, or shader packs.

## 3. The visual targets, and what the simulation can honestly back

### 3.1 Beams

The target: a near-white core, a coloured inner beam, a wide translucent halo, a soft outer glow,
animated energy along the length, subtle width variation, a bright muzzle discharge, an intense
impact point, and optional bloom — stable while both ships and the camera move, bounded in geometry,
and coherent whether it lasts a pulse or twenty seconds.

What can be built **now** on today's authority: every one of those layers for a discrete shot, which
lives 6 ticks for a turret and 10 for a spinal mount.

What **cannot** be built until the server models it: any beam that stays on target. A turret fires
at most once a second and a spinal mount once every five; drawing continuous energy between them
would be drawing energy the server never spent. The beam presentation issue therefore depends on an
**authoritative sustained emission** issue, which needs the owner's decision on the gameplay model:
continuous fire, its per-tick power and heat, and how damage and shield load accrue over time.

### 3.2 Shields

The target: invisible at idle; a local patch, contact point, ripple, and hex structure on impact,
fading fast; under a sustained beam, a patch that persists, grows, brightens, and becomes more
unstable where the beam actually is; heavy pressure showing strain; collapse shown **only** when the
server commits one; and invisible again afterwards.

What exists: ADR-0023 already makes a whole-ship bubble unrepresentable, keys one effect per ship per
region, coalesces within four ticks without restarting, and carries the server's own anchor. Issue
#151 already put the region-level transitions on the wire — `OVERLOAD_ENGAGED`, `OVERLOAD_CLEARED`,
`COLLAPSE`, and `RECOVERY` (`ShieldPresentationTransition`) — so strain, collapse, and recovery
already have authoritative drivers, and `ShieldPresentationKind` already tells them apart on the
client. What is missing: a surface that reads as protecting the hull rather than as a flat plate on a
field-box face; a sustained contact that follows the emission of 3.1; and a look for strain,
collapse, and recovery that is more than a recoloured ripple. A *graded* strain — a glow that
brightens with a region's real charge — would tell a stranger more than the binary overload state
does, and needs a **disclosure decision** before it is built.

### 3.3 Everything else

| Effect | Honest driver today | Gap |
|---|---|---|
| Thruster exhaust | committed per-actuator thrust, 4 Hz, change-driven (ADR-0042) | no interpolation between publications; material upgrade |
| Projectiles and trails | server snapshots with bounded interpolation | visibility at combat range; material upgrade |
| Impacts and explosions | committed `IMPACT` / `INTERCEPT` / `MISS` | severity-scaled layering; materials |
| Debris | nothing: hull hits spawn sparks and smoke | a bounded channel naming destroyed cells and a coarse material class |
| Component failure | station routing only (#159, open) | a disclosure-scoped world channel for damaged components |
| Space | no sky renderer; Phase 12 is not composed (#37, #38) | owned by #38 and #40, not this initiative |
| Distant ships | nothing past 192 m | research first ([#261](https://github.com/CrazyMan28/voidcraft-prime/issues/261)) |

## 4. Approaches considered

| | A. Helpers only | **B. Pipeline over Fabric phases (chosen)** | C. Vanilla particles and entities | D. Own deferred / HDR renderer |
|---|---|---|---|---|
| Shape | keep seven hooks; share a transform cache, a clock, and a reset registry | one orchestrator per Fabric phase; ordered passes; frame context; materials with fallback; per-frame arbiter | every effect is a particle or a client-only entity with an `EntityRenderer` | Voidcraft framebuffers, HDR, tone mapping, its own composite |
| Cross-family budget and order | no | **yes** | no; order is the engine's | yes |
| Viewscreen pass awareness | ad hoc | **frame context** | inherits the engine's | own |
| Custom shaders | per renderer | **registry, with fallback** | limited | full |
| Shader-pack compatibility | unchanged | **fallback path under a pack** | best | worst |
| Welded to a moving VS hull | yes | **yes** | poor: particles and entities are not ship-local | yes |
| Migration risk | low | **moderate; staged, no visual change first** | high; rewrites every effect | very high |
| Verdict | too little: #170 still has nowhere to decide | **fits the existing module split and the evidence harnesses** | loses the transform discipline ADR-0023 established | replaces what Minecraft, Sodium, and Iris each expect to own |

## 5. Target architecture

```text
                      VoidcraftClientBootstrap
                               │
   ┌───────── PresentationLifecycle (join, disconnect, level change, invalidate, reload)
   │          PresentationClock    (one tick, timescale-aware, partial tick)
   │
   │   receivers (unchanged) ──► stores (voidcraft-client, unchanged contracts)
   │                                   │
   │   VoidcraftRenderPipeline (adapter-fabric-client), registered once per phase
   │     ├── RenderFrame: pass kind MAIN | VIEWSCREEN, camera (double), partial tick,
   │     │   projection, viewport of the real target, frustum, Fabulous flag,
   │     │   accessibility snapshot, clock, budget grant, material path
   │     ├── ShipRenderTransforms (adapter-vs-client): one lookup per ship per frame
   │     ├── BudgetArbiter (voidcraft-client, pure): CRITICAL / MAJOR / AMBIENT
   │     │                                  → FULL / REDUCED / MINIMAL / DROPPED
   │     ├── passes, in order: shield → exhaust → projectile → trail → point defense
   │     │                      → beam → impact → component damage   (+ debris, post)
   │     ├── EffectMaterials: custom core shader | vanilla fallback | disabled
   │     │                    one pooled builder per material per frame
   │     └── RenderDiagnostics (-Dvoidcraft.renderDiagnostics=true)
   │
   └── outside the pipeline: vanilla particles (budgeted), HUD / consoles / overlay,
       viewscreen targets (own lifecycle), sky renderer (#38)
```

Module placement follows ADR-0023 D3's split, and no new module edge or `permit` line is needed:

| Module | Gains |
|---|---|
| `voidcraft-model` | shared detail-tier and priority vocabulary if two families need it; styles stay per family |
| `voidcraft-client` | the arbiter, the clock's pure core, lifetime helpers, the palette service |
| `voidcraft-adapter-vs-client` | the per-frame ship transform cache; `VsClientShipTransforms` moved to a neutral package |
| `voidcraft-adapter-fabric-client` | the orchestrator, frame context, passes, material registry, lifecycle, diagnostics |
| `voidcraft-client` resources | `shaders/core/*`, effect textures |

## 6. Staged migration

| Stage | Outcome | Issues |
|---|---|---|
| A. Foundation | one orchestrator, frame context, transform cache, lifecycle, clock, arbiter hook at today's caps, diagnostics; all seven renderers become passes **with no visual change** | [#249](https://github.com/CrazyMan28/voidcraft-prime/issues/249) |
| A′. In parallel | the compatibility matrix measured on today's renderers | [#250](https://github.com/CrazyMan28/voidcraft-prime/issues/250) |
| B. Materials and accessibility | custom programs with vanilla fallback, batching, textures, time uniform; every pass honours every accessibility flag | [#251](https://github.com/CrazyMan28/voidcraft-prime/issues/251), [#252](https://github.com/CrazyMan28/voidcraft-prime/issues/252) |
| C. Beams | layered beam material, muzzle and impact, LOD; sustained behaviour once the emission exists | [#254](https://github.com/CrazyMan28/voidcraft-prime/issues/254), [#253](https://github.com/CrazyMan28/voidcraft-prime/issues/253) |
| D. Shields | local surface, sustained contact, decay; then strain, collapse, and recovery from authoritative state | [#255](https://github.com/CrazyMan28/voidcraft-prime/issues/255), [#256](https://github.com/CrazyMan28/voidcraft-prime/issues/256) |
| E. Projectiles, impacts, exhaust | materials, visibility at range, severity-scaled layering; exhaust interpolation | [#257](https://github.com/CrazyMan28/voidcraft-prime/issues/257), #157 |
| F. Damage | bounded debris; component-failure effects | [#258](https://github.com/CrazyMan28/voidcraft-prime/issues/258), [#259](https://github.com/CrazyMan28/voidcraft-prime/issues/259) |
| G. Budgets proved | real grants, combat-load measurement, saturation invariance, CI regression | #170 |
| H. Enhanced and far | bloom, then distortion; beyond 192 m and distant ships | [#260](https://github.com/CrazyMan28/voidcraft-prime/issues/260), [#261](https://github.com/CrazyMan28/voidcraft-prime/issues/261) |

Camera feedback (#169) and the remaining audio cues (#168) keep their own issues and can land at any
point; both read committed events and the accessibility snapshot. The HUD, console, and viewscreen
work of #214, #165, #167, and #172 stays where it is: related, not coupled.

```text
#249 ─┬─► #252
      ├─► #251 ◄── #250
      │     ├─► #254 ◄── #253 (owner decision)
      │     ├─► #255 ─► #256
      │     ├─► #257
      │     ├─► #157 (material upgrade, interpolation)
      │     └─► #260 ◄── #254, #250
      ├─► #258
      ├─► #259   (coordinates with #159)
      └─► #170   (grants, measurement, CI; measures every effect issue)
#261 (research, independent; informs #38 and #48)
```

## 7. Compatibility strategy

| Environment | Status | Behaviour |
|---|---|---|
| Vanilla, Fast / Fancy | **supported baseline** | all passes, custom materials |
| Vanilla, Fabulous | to be measured by [#250](https://github.com/CrazyMan28/voidcraft-prime/issues/250) | `AFTER_TRANSLUCENT` runs before the Fabulous composite; which target each pass should reach is the open question |
| Sodium ≥ 0.5.8 (the Valkyrien Skies floor) | **supported baseline** | as vanilla; verify that the world-render events and depth behave the same |
| Iris, no pack active | enhanced path if verified | as Sodium |
| Iris, shader pack active | best effort | vanilla fallback materials, no post, nothing drawn in a shadow pass |
| Resource packs | supported | may override every effect texture and program by namespaced path |

Detection is `FabricLoader.isModLoaded` plus a guarded reflective call to Iris's public API. There is
no compile-time dependency and no mixin into either mod. The chosen material path and its reason are
logged once and shown by diagnostics.

## 8. Performance strategy

- **Bounded by construction, still.** Store caps remain the upper bound per family; nothing in the
  pipeline may raise one without the test that pins it moving too.
- **Ranked per frame.** Distance LOD first, then the arbiter's grants by priority class, then
  deterministic degradation: most distant first, then oldest. `CRITICAL` effects never drop below
  `MINIMAL`; only `AMBIENT` may drop entirely. Gameplay readability first, major feedback second,
  cosmetic detail last.
- **Viewscreen passes get their own, smaller grant**, and detail is capped in them.
- **Batched by material**, so draw calls scale with materials in use.
- **No per-frame allocation** on the steady-state path once a pass migrates: pooled geometry, reused
  builders, no copies of stores.
- **No whole-ship work.** Nothing in the pipeline scans a ship's blocks; every input is a bounded
  store.
- **Measured the way this project measures.** A reference client does not exist, so CI proves bounded
  work and catches regressions against its own recorded baseline and makes no frame-rate claim.
  Real-GPU numbers come from named hardware, reported with fixture, percentiles, and allocation, as
  `AGENTS.md` requires. What each renderer reports:

| Metric | How |
|---|---|
| Live / drawn / degraded / dropped effects | diagnostics counters, per pass and pass kind |
| Quads and particles emitted | counters at the builder and the particle spawn |
| Prepare and draw time | `System.nanoTime` around each pass; rolling p50 / p95 |
| Allocation | per-thread allocated bytes around the pipeline on HotSpot, harness only |
| Draw calls | one per material flush, counted |
| Frame time | harness runs only, on named hardware; never a CI gate |

Fixtures: one ship, two ships (`dogfight`), three ships (`ambush`), and synthetic store saturation
at every cap, in-process; later a synthetic fleet at `tier-fleet` counts (#170, #48).

## 9. Accessibility strategy

- One snapshot per frame; every pass maps every flag (ADR-0060 D10).
- `flashReduced`: capped peak luminance and no flashing faster than three times a second, for every
  flash in every family — closing today's gaps in beam, impact, launch, and kill flashes.
- `motionReduced`: no scrolling noise, no expanding rings, no pulsing; effects appear at their final
  extent and fade.
- `shakeReduced`: stays upstream of any shake (#169).
- `colorSafePalette`: every effect colour from one palette service.
- A new **effect intensity** setting scales cosmetic layers only, with a tested migration so an
  existing settings file does not read the new field as zero.
- Text alternatives: gameplay facts remain in the alerts and HUD (ADR-0056); world effects stay the
  redundant channel, never the only one.

## 10. Verification plan

**Pure unit tests** (every build): arbiter grants and determinism; lifetime and fade curves;
interpolation; detail selection; accessibility mapping; configuration migration; coordinate
conversion under a transform translated by 10⁶ m and rotated on three axes (the ADR-0023 D4 pattern);
the pass table's order.

**Client tests** (`scripts/client-smoke.sh` under Xvfb, llvmpipe): the pipeline initialises; every
custom program compiles and links, or its material reports `FALLBACK` with a reason; resource reload
and F3+A re-run material selection; disconnect, reconnect, and dimension change leave every store and
GPU resource empty.

**Evidence harnesses** (the `verification/issue-149-beam-vfx` pattern): real-client captures at fixed
poses before and after any change to how something looks.

**Live scenarios** (ADR-0058) as repeatable acceptance environments. Outcomes are never changed to
make a better video; a run that looks wrong is a presentation finding, not a reason to script the
fight differently.

| Scenario | What it must show |
|---|---|
| `dogfight` | spinal and turret beams hit and miss; a torpedo launch, flight, and impact; a shield impact, then that region's collapse; hull hits; thruster exhaust stopping when the aft run loses power and returning after repair |
| `ambush` | two attackers from two bearings; concurrent projectiles; overlapping beams and impacts; a target switch; the arbiter's degradation visible in diagnostics and never touching a `CRITICAL` effect |
| `damage-control` | shield collapse; breach and venting; subsystem loss; repair; return fire |

`/voidcraftdev timescale 0.25` gives slow-motion inspection of the same committed events.

**Performance evidence:** per section 8, with #170's harness as the one place combined cost is
measured.

## 11. Distant ships and fleet scale

Near the player, ships stay real Valkyrien Skies block structures. Past render distance there is
nothing to draw today, and the 192 m interest radius is the same boundary. Possible directions for
[#261](https://github.com/CrazyMan28/voidcraft-prime/issues/261) to evaluate: a far-field presentation channel gated by per-observer
knowledge (ADR-0031); impostors — billboards or coarse hull meshes built once per ship revision —
drawn **in addition to**, never instead of, VS rendering; aggregate combat glows at range; and
what #38's interest and LOD framework can share. Prerequisites: a disclosure decision, a bandwidth
share under ADR-0003, and #37 settling the space coordinate model. Nothing is built before that
research reports.

## 12. Issue map

| Issue | Role | New or reused |
|---|---|---|
| [#248](https://github.com/CrazyMan28/voidcraft-prime/issues/248) | master tracking issue | new |
| [#249](https://github.com/CrazyMan28/voidcraft-prime/issues/249) | pipeline foundation — **first implementation issue** | new |
| [#250](https://github.com/CrazyMan28/voidcraft-prime/issues/250) | compatibility study | new |
| [#251](https://github.com/CrazyMan28/voidcraft-prime/issues/251) | materials, shaders, batching | new |
| [#252](https://github.com/CrazyMan28/voidcraft-prime/issues/252) | accessibility across every pass | new |
| [#253](https://github.com/CrazyMan28/voidcraft-prime/issues/253) | authoritative sustained beam emission | new |
| [#254](https://github.com/CrazyMan28/voidcraft-prime/issues/254) | beam presentation | new |
| [#255](https://github.com/CrazyMan28/voidcraft-prime/issues/255) | localized shield surface | new |
| [#256](https://github.com/CrazyMan28/voidcraft-prime/issues/256) | shield strain, collapse, recovery | new |
| [#257](https://github.com/CrazyMan28/voidcraft-prime/issues/257) | projectiles, trails, impacts, explosions | new |
| [#258](https://github.com/CrazyMan28/voidcraft-prime/issues/258) | bounded debris | new |
| [#259](https://github.com/CrazyMan28/voidcraft-prime/issues/259) | component failure effects in the world | new |
| [#260](https://github.com/CrazyMan28/voidcraft-prime/issues/260) | optional bloom and distortion | new |
| [#261](https://github.com/CrazyMan28/voidcraft-prime/issues/261) | beyond 192 m and distant-ship LOD | new |
| [#170](https://github.com/CrazyMan28/voidcraft-prime/issues/170) | budgets, degradation, measurement, CI | reused |
| [#157](https://github.com/CrazyMan28/voidcraft-prime/issues/157) | thruster exhaust | reused |
| [#169](https://github.com/CrazyMan28/voidcraft-prime/issues/169) | camera feedback | reused |
| [#168](https://github.com/CrazyMan28/voidcraft-prime/issues/168) | combat audio | reused |
| [#38](https://github.com/CrazyMan28/voidcraft-prime/issues/38), [#40](https://github.com/CrazyMan28/voidcraft-prime/issues/40) | space and planet visuals | related |
| [#159](https://github.com/CrazyMan28/voidcraft-prime/issues/159) | component failure at stations | related |
| [#48](https://github.com/CrazyMan28/voidcraft-prime/issues/48), [#49](https://github.com/CrazyMan28/voidcraft-prime/issues/49), [#50](https://github.com/CrazyMan28/voidcraft-prime/issues/50), [#234](https://github.com/CrazyMan28/voidcraft-prime/issues/234) | profiling, networking, release compatibility and accessibility audit, reference hardware | related |

## 13. Risks and open questions

- **Owner decisions needed:** the sustained-fire gameplay model; and, only if anyone proposes one, a
  graded shield strain level beyond #151's binary overload state.
- **Shader compilation on the only GPU CI has** (llvmpipe) is unproven.
- **Fabulous and Iris behaviour** are inferred until the compatibility study runs.
- **The foundation moves seven renderers at once.** It is scoped to no visual change and must bring
  before and after captures.
- **Viewscreen cost.** Two targets re-rendering every effect is a real multiplier; the viewscreen
  grant must be decided with #170.
- **Bandwidth.** ADR-0043 measured point defense alone, at its saturated six-ship tier, at 109% of the
  `high-rate-presentation` class's 8.4 KiB/s share, and recorded it as an open risk; a
  sustained-emission channel adds to the same class, and #170 is where the combined cost is checked.
- **Far-field disclosure.** Seeing a ship at range is sensor information; the research issue must
  not quietly give it away.
