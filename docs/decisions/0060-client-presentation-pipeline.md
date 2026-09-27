# ADR-0060: The client presentation pipeline — one frame, ordered passes, shared materials, and budgets by importance

- **Status:** **Proposed** — a planning decision with no production code. It records how the
  combat presentation the client already draws (beams, shield ripples, thruster plumes, projectile
  bodies, trails, impacts, point-defense streaks, the viewscreen pass) grows into one coherent
  Voidcraft-owned layer **on top of** Minecraft, Fabric, and Valkyrien Skies rendering, and how every
  existing renderer migrates into it without a rewrite. The work is decomposed into the issues of
  the *Voidcraft Rendering & Combat Presentation Pipeline* initiative, tracked by
  [#248](https://github.com/CrazyMan28/voidcraft-prime/issues/248); the first implementation issue is [#249](https://github.com/CrazyMan28/voidcraft-prime/issues/249).
- **Decision date:** 2026-09-27
- **Owner:** [#248](https://github.com/CrazyMan28/voidcraft-prime/issues/248)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0006](0006-ship-api-coordinate-lifecycle-and-error-model.md),
  [ADR-0023](0023-client-shield-impact-presentation.md),
  [ADR-0029](0029-beam-fire-presentation-and-combat-verification-harness.md),
  [ADR-0042](0042-thruster-exhaust-presentation.md),
  [ADR-0043](0043-point-defense-engagement-presentation.md),
  [ADR-0044](0044-hull-impact-presentation.md),
  [ADR-0046](0046-main-viewscreen-exterior-camera-pass.md),
  [ADR-0059](0059-developer-simulation-timescale.md)
- **Companion plan:** [`docs/RENDERING_PLAN.md`](../RENDERING_PLAN.md) — the audit this record
  rests on, the options compared, the staged migration, the verification plan, and the issue map.
- **Verification harness:** none yet. This record changes no code. Each decision names the issue
  whose tests will prove it; until those land, every claim below about *future* behaviour is a
  decision, not a result, and every claim about *current* behaviour is taken from the code at
  `ef2f8bc2` and cited in the companion plan.

## Context

Voidcraft already renders a surprising amount of combat, and it renders it honestly. Every world
effect is drawn from a narrow, disclosure-reviewed server channel that carries a **committed**
outcome (`voidcraft:weapon_fire`, `shield_impact`, `hull_impact`, `thruster_plumes`,
`projectile_snapshot`/`projectile_event`, `point_defense_fire`, `decompression_state`), into an
engine-agnostic store in `voidcraft-client` that owns lifetime, coalescing, and hard caps, through a
geometry builder in `voidcraft-adapter-vs-client` that converts ship-local to world to
camera-relative space in `double`, and out through a renderer in `voidcraft-adapter-fabric-client`.
ADR-0023, ADR-0029, ADR-0042, ADR-0043, and ADR-0044 each got that chain right for their own effect.

What they did not get — because none of them was asked to — is a shared layer. At `ef2f8bc2`:

1. **Seven independent world-render hooks.** `WeaponBeamRenderer`, `ShieldFieldRenderer`,
   `ThrusterPlumeRenderer`, `ProjectileRenderer`, `TorpedoTrailRenderer`, `ImpactRenderer`, and
   `PointDefenseRenderer` each register their own `WorldRenderEvents.AFTER_TRANSLUCENT` callback,
   each set up and tear down GL state, each resolve the camera, the partial tick, and every ship's
   render transform for themselves, and each draw in immediate mode through `Tesselator` with a
   vanilla program (`position_color` or `position_tex_color`). Draw order between them is the
   order `VoidcraftClientBootstrap` happened to register them in.
2. **No shared frame.** The viewscreen (ADR-0046) re-enters `LevelRenderer.renderLevel` for up to
   two 512×288 targets per frame, which fires every one of those hooks again with a secondary
   camera. None of them knows it is in the secondary pass; the beam's screen-space width floor
   reads the *main window's* height inside it; and every per-frame budget is silently spent up to
   three times.
3. **Budgets are per store, never per frame.** Every store is hard-capped and pinned by a test,
   which is exactly right, but nothing adds them up and nothing ranks them. The worst case the
   caps permit in one main pass is about **3,080 quads**: shields 768, projectile bodies 768,
   trails and launch flashes 543, point defense and kill flashes 352, impacts 312, plumes 288, beams
   48. Nothing says which of those a saturated client should keep. That is Issue #170's question,
   and it has no mechanism to answer it with.
4. **Lifecycle and clocks are copied, not shared.** About eight stores each register their own
   join/disconnect reset; only the beam store also resets on a dimension change; each store keeps
   its own private client tick; only the projectile clock honours ADR-0059's timescale.
5. **No material layer.** There is no custom shader, no post-processing, no noise texture, and no
   way to express an animated core, a Fresnel edge, a hex mask, or a soft ribbon edge. The look
   ceiling is a flat-coloured additive quad and a soft textured billboard.
6. **The simulation has no sustained beam.** A beam shot is one discrete `WeaponFireEvent`: a
   turret fires at most once per 20 ticks and its tracer lives 6; a spinal mount once per 100 ticks
   and its tracer lives 10. A beam that holds on target for one, five, or twenty seconds is
   something the server does not model, so no renderer may draw one.
7. **The visible-combat ceiling is 192 m.** Every channel's interest radius is 192 m — twelve
   chunks, the reference client's render distance — and past it nothing is sent and nothing is
   drawn. The shipped scenarios stage their ships 190 m apart.
8. **Accessibility is applied unevenly.** The shield path routes every damping through
   `ShieldImpactPresentation`; the beam's muzzle and impact flashes, the impact renderer, the
   torpedo launch flash, the point-defense kill flash, the plumes, and the particle bursts read no
   accessibility setting at all.
9. **Compatibility is undeclared.** Nothing depends on Sodium or Iris, and that is right; but no
   decision says what the supported renderer baseline is, what happens under Fabric's "Fabulous"
   mode, or what a shader pack should do to a custom effect.

VISION.md's open design question 8 — "which rendering approach can support windows/viewscreens,
shields, planet LOD, and large coordinates without unacceptable mod conflicts?" — is the umbrella
over all of this. This record answers the part of it that combat presentation needs.

## Decision D1 — The authority direction is fixed, and restated as a pipeline rule

```text
server simulation commits an outcome (P7/P8)
        ↓  P9 derives presentation from committed state only (ADR-0002 D6)
narrow per-family channel, disclosure-reviewed, interest-gated
        ↓
client store: lifetime, coalescing, hard caps          (voidcraft-client, engine-agnostic)
        ↓
pass: detail tier, geometry, material                  (adapter-vs-client / adapter-fabric-client)
        ↓
Minecraft / Fabric / Valkyrien Skies rendering
```

The server decides **what happened**; the presentation layer decides **how it looks**. That
relationship never reverses. A pass never raycasts to decide a hit, never infers a collapse, a
breach, or a kill, never extrapolates a committed trajectory past a bounded horizon, and never writes
to anything a simulation reads. Seeded cosmetic variation is allowed and must not change which fact
an effect represents (ADR-0043 D4's rule, generalised).

**A presentation that needs a fact the wire does not carry gets a new narrow channel, designed with
its own disclosure and byte cost — never a client-side inference.** The first consequence is
Decision D8: a sustained beam needs an authoritative emission lifecycle before it can be drawn.

## Decision D2 — One channel per effect family stays; no generic presentation bus

The wire keeps one narrow channel per effect family. Each existing channel's payload was reviewed
for what it discloses (ADR-0023 D5, ADR-0042 D2–D3, ADR-0043 D3, ADR-0044 D3) and measured against
ADR-0003's `high-rate-presentation` share; a generic "presentation event" payload would re-open all
of those reviews at once and make the narrowest guarantee the widest one's problem.

On the client the receiver-then-store split stays exactly as it is. What becomes shared is
everything **after** the store: lifecycle, clock, transforms, frame context, pass order, materials,
budget arbitration, accessibility, and diagnostics. No client-side event bus is introduced; the
stores already are the presentation state layer, and a bus would add a second copy of it. A future
consumer that needs a cross-family signal (camera feedback, #169, is the likely first) adds a
narrow fan-out at the receivers, the way `AlertCueSink` and `LockCueSink` already do.

## Decision D3 — One pipeline orchestrator, ordered passes, registered once per Fabric phase

`voidcraft-adapter-fabric-client` gains a pipeline orchestrator that registers **once** per Fabric
world-render phase it uses and dispatches an ordered list of passes. A pass declares an id, a phase,
an order, a priority class (D6), and two steps: *prepare*, which turns store contents into
camera-relative geometry and a cost demand, and *draw*, which emits that geometry through the
materials of D5. The initial pass table:

| Phase | Order | Pass | Blend / depth | Today's source |
|---|---:|---|---|---|
| `AFTER_ENTITIES` | 10 | Debris (future) | opaque, lit, depth-writing | — |
| `AFTER_TRANSLUCENT` | 10 | Shield surface | alpha, depth test, no depth write, sorted far→near | `ShieldFieldRenderer` |
| `AFTER_TRANSLUCENT` | 20 | Thruster exhaust | additive | `ThrusterPlumeRenderer` |
| `AFTER_TRANSLUCENT` | 30 | Projectile bodies | additive | `ProjectileRenderer` |
| `AFTER_TRANSLUCENT` | 40 | Trails and launch flashes | additive | `TorpedoTrailRenderer` |
| `AFTER_TRANSLUCENT` | 50 | Point defense | additive | `PointDefenseRenderer` |
| `AFTER_TRANSLUCENT` | 60 | Beams | additive | `WeaponBeamRenderer` |
| `AFTER_TRANSLUCENT` | 70 | Impacts and explosions | additive | `ImpactRenderer` |
| `AFTER_TRANSLUCENT` | 80 | Component damage (future) | additive | — |
| `LAST` | 10 | Post composite (optional, D9) | — | — |

Alpha-blended passes run before additive ones; additive passes commute, so their relative order only
matters for diagnostics. The table is data: an issue that adds a pass adds a row here in the same
change.

Four things deliberately stay **outside** the orchestrator:

- **Vanilla particles** (`ELECTRIC_SPARK`, `SMOKE`, `CLOUD`, `POOF`) keep going through
  Minecraft's `ParticleEngine`, which is the most shader-pack-compatible path there is. They join the
  pipeline only through the budget of D6.
- **HUD, console, and overlay drawing** (`HudRenderCallback`, container screens, the conformal
  overlay, alert strips, the Helm and Tactical panels) share the palette, the accessibility
  snapshot, and the clock, and nothing else. A beam pass does not know a GUI exists.
- **The viewscreen** keeps owning its render targets and its nested pass (ADR-0046); it tells the
  pipeline which pass kind it is in (D4).
- **The sky and space background** belong to the space dimension's sky renderer
  (`DimensionRenderingRegistry.registerSkyRenderer`), owned by #38 and #40. They reuse this record's
  material and compatibility policy; they are not an effect pass.

A renderer migrates by becoming a pass whose *prepare* and *draw* are its existing body, with no
visual change, before anything about how it looks is touched (D11).

## Decision D4 — Every pass reads one immutable frame context

The orchestrator builds one frame context per world render and hands it to every pass:
a frame id; the **pass kind** (`MAIN` or `VIEWSCREEN`); the camera position in `double`; the partial
tick; the projection matrix and the **viewport of the target actually being drawn**; the Fabric
frustum; whether advanced ("Fabulous") translucency is on; the accessibility snapshot (D10); the
presentation clock reading (D7); the budget grant for this pass kind (D6); and the material path in
force (D5). A nested viewscreen render builds its own context with `VIEWSCREEN`, its own viewport,
its own far plane (128 m today), and its own, smaller grant.

This is what fixes the beam's screen-space floor inside a viewscreen, stops a viewscreen pass
spending the main pass's budget, and lets a pass cull against the frustum it is actually drawn with —
which none of today's renderers does.

## Decision D5 — Materials are a registry with a guaranteed fallback, and draws batch by material

A **material** is a named, immutable description: program, vertex format, blend mode, depth test and
write, culling, and bound textures. The registry lives in `voidcraft-adapter-fabric-client`.

- **Custom programs** are registered through Fabric's `CoreShaderRegistrationCallback` from
  `assets/voidcraft/shaders/core/`. They target the GLSL and GL feature set Minecraft 1.20.1 itself
  requires (OpenGL 3.2 core). No compute shaders, no geometry shaders, no SSBOs, and no extension
  that vanilla does not already depend on.
- **Every custom material declares a fallback** to a vanilla program — today's `position_color` or
  `position_tex_color` look, which is known to work. The path in force is one of `CUSTOM`,
  `FALLBACK`, or `DISABLED`, chosen at load, re-chosen on `InvalidateRenderStateCallback` and on
  resource reload, logged once per change, and shown by diagnostics (D12). A program that fails to
  compile or link degrades that material to its fallback and never throws out of a render callback.
- **Vertex formats** prefer vanilla `DefaultVertexFormat` layouts, packing per-vertex scalars
  (age, intensity, distance along a beam) into existing colour and UV attributes, so the same
  geometry can be drawn by either path. A custom format is added only when a shader cannot work
  without one, and it must say why.
- **Batching.** Fabric's shared `consumers()` buffer source is `null` at `AFTER_TRANSLUCENT`, so the
  pipeline owns its own immediate buffer source: one pooled builder per material per frame, flushed
  once per material. Draw calls then scale with materials in use, not with passes × kinds × layers.
- **Animation time** reaches a shader as one Voidcraft uniform set once per frame from the
  presentation clock (D7), so pause, the developer timescale, and reduced motion apply to animated
  noise exactly as they apply to lifetimes.
- **Textures** (hex lattice, noise, soft flashes) are generated by committed scripts into
  `assets/voidcraft/textures/effect/`, as `shield_field.png` and `weapon_flash.png` already are, and
  stay overridable by a resource pack.
- **GPU resources** — programs, textures, buffers, and the optional post targets of D9 — are
  created lazily, owned by the registry, and released on world change, disconnect, and render-state
  invalidation through the lifecycle of D7.

## Decision D6 — Budgets are arbitrated per frame, by importance, deterministically

Distance level of detail stays where it is — in each family's pure `…Detail` selector — and runs
first. Then every pass submits a **demand**: for each candidate effect, a priority class, a
relevance key, and a cost in quads and particles. A pure arbiter in `voidcraft-client` grants each
effect a detail tier:

| Tier | Meaning |
|---|---|
| `FULL` | every layer the family draws |
| `REDUCED` | fewer layers and segments, no cosmetic particles |
| `MINIMAL` | one emissive primitive that still reads as the right kind of thing in the right place |
| `DROPPED` | nothing — permitted **only** for the `AMBIENT` class |

| Priority class | What falls in it |
|---|---|
| `CRITICAL` | anything aimed at, striking, or on the viewer's own ship: an incoming round, a hit on own shield or hull, a beam striking own ship |
| `MAJOR` | weapon discharges, shield impacts, and detonations anywhere else |
| `AMBIENT` | exhaust, trails, sparks, smoke, debris, component-damage dressing |

Grants are deterministic: within a class the arbiter degrades the most distant, then the oldest,
never at random, so a saturated frame looks the same every time it is reached. `CRITICAL` never
drops below `MINIMAL`. The existing store caps stay as the *upper* bound per family; the arbiter only
ever spends less. The first grant table sets every family's budget to its current cap, so adopting
the arbiter changes nothing on screen; Issue #170 owns the real numbers, the combat-load
measurement, the saturation-invariance proof, and the CI regression gate. The `VIEWSCREEN` pass kind
receives its own grant, a fraction of the main one that #170 sets.

Degradation is client-side only. A struggling client never asks the server for less, and no
authoritative outcome can depend on what a client chose to draw.

## Decision D7 — One lifecycle and one clock

- **Lifecycle.** One registration handles join, disconnect, a change of `Minecraft.level` identity
  (Fabric publishes no client dimension-change event, which is why the beam store detects it by
  identity today), render-state invalidation, and resource reload. Every store and every GPU
  resource registers a reset or a close with it. No store wires its own connection events any more.
- **Clock.** One presentation clock advances once per client tick and exposes a
  simulation-coupled tick that honours ADR-0059's timescale and the pause state, plus the partial
  tick. Stores stop owning private counters as they migrate. Purely decorative UI motion may keep
  using real time; nothing in the world pipeline may.

## Decision D8 — Coordinate spaces are named at every boundary, and converted once per ship per frame

| Space | Precision | Who may produce it |
|---|---|---|
| Ship-local (model) | `double`, from the wire | the server; the client only reads it |
| World | `double` | `voidcraft-adapter-vs-client`, from the frame-interpolated render transform |
| Camera-relative | `double`, cast to `float` only at vertex emission | the pass, by subtracting the frame's camera position |

Points go through `transformPosition` and directions through `transformDirection`; the camera is
subtracted in `double` before any `float` exists; a pass never uses `PoseStack.translate` for a
world offset (ADR-0023 D4, now binding on every pass). A per-frame **ship render transform cache**
in `voidcraft-adapter-vs-client` resolves each ship's render transform once per frame and serves
every pass, returning JOML types only, so no Valkyrien Skies type leaves the adapter and the module
rules need no new `permit` line. `VsClientShipTransforms` moves out of its historical `shield`
package into a neutral one as a mechanical, separately reviewed commit. World-space payloads
(projectile snapshots) keep their bounded interpolation in `ProjectileTracks`.

A **sustained beam** follows from D1 and this decision together. It needs an authoritative
emission — start, bounded updates when the endpoint or the thing it is striking changes, and
end with its reason — derived from a server model of continuous fire, carried on the
`high-rate-presentation` class that `docs/NETWORKING_PLAN.md` already lists for "beam endpoints".
Coalescing discrete shots on the client into something that looks continuous would draw energy the
server never spent, and is rejected. Designing that server model is its own issue
([#253](https://github.com/CrazyMan28/voidcraft-prime/issues/253)), and it needs the owner's decision on the gameplay model before it
is built.

## Decision D9 — Compatibility: a supported baseline, an enhanced path, and a graceful fallback

- **Supported baseline:** the vanilla renderer at Fast and Fancy, and Sodium at or above the 0.5.8
  floor Valkyrien Skies 2.4.11 itself declares. Effects must be correct there, in both the main and
  the viewscreen pass.
- **Enhanced path:** custom materials (D5) and optional post-processing (bloom first, distortion
  later), enabled only where the baseline is verified and no shader pack is active.
- **Shader packs (Iris):** best effort. When Iris is present and a pack is active, materials take
  their vanilla fallback — the programs Iris is known to redirect — post-processing is off, and no
  effect is drawn in a shadow pass. Iris is detected with `FabricLoader.isModLoaded("iris")` and a
  guarded reflective call to its public API; there is **no compile-time dependency and no mixin**
  into Sodium or Iris.
- **"Fabulous" graphics:** undecided until measured. Fabric's own documentation says
  `AFTER_TRANSLUCENT` runs before the Fabulous composite and that the right target depends on which
  translucent buffer is intended; [#250](https://github.com/CrazyMan28/voidcraft-prime/issues/250) establishes what actually happens to
  each pass and may amend this decision.
- **Resource packs** may override every effect texture and program by namespaced path.

Post-processing is never required for an effect to be readable. Bloom is a Voidcraft-owned
reduced-resolution emissive target composited at `LAST`, off under a shader pack, off or cheaper in
the viewscreen pass, and reduced under `flashReduced`.

## Decision D10 — Accessibility is applied once per frame, and to every pass

The frame context carries one accessibility snapshot, and every pass must map every flag:
`flashReduced` caps a flash's peak and forbids flashing faster than three times a second;
`motionReduced` stops scrolling noise and expanding rings (an effect appears at its final extent and
fades, as ADR-0023 D7 already does for the ripple); `shakeReduced` stays upstream of any shake;
`colorSafePalette` applies to every effect colour through one palette service, never a hard-coded
table in a renderer. A new **effect intensity** setting scales cosmetic layers only — the
information-bearing layer of every effect keeps a floor. Adding fields to `AccessibilityConfig`
must not turn an existing settings file into zeros: Gson fills a missing primitive with its default,
so a missing intensity would read as zero, and the migration must be tested.

Colour is never the only channel for a fact the crew needs; world effects remain the redundant
channel, and the alert and HUD text of ADR-0056 remains the primary one.

## Decision D11 — Migration is incremental, and a working renderer is never removed blind

1. **Foundation** ([#249](https://github.com/CrazyMan28/voidcraft-prime/issues/249)): orchestrator, frame context, pass kind,
   transform cache, lifecycle, clock, the arbiter hook with today's caps as the grants, diagnostics,
   and all seven renderers moved behind it **with no visual change**.
2. **Materials and compatibility** ([#251](https://github.com/CrazyMan28/voidcraft-prime/issues/251),
   [#250](https://github.com/CrazyMan28/voidcraft-prime/issues/250)) and **accessibility** ([#252](https://github.com/CrazyMan28/voidcraft-prime/issues/252)).
3. **Beams and shields** on the new materials; the sustained parts wait for their authoritative
   channels.
4. **Projectiles, impacts, exhaust, debris, and component damage.**
5. **Optional post-processing**, then far-field and fleet-scale work.

Every step keeps `./gradlew build` and every gate green. A renderer whose look changes is compared
against real-client captures at the same poses its original evidence used, following the
`verification/issue-149-beam-vfx` pattern, before the old path is deleted.

## Decision D12 — Diagnostics are a developer facility, off by default

`-Dvoidcraft.renderDiagnostics=true` enables a client overlay and a periodic log line: per pass and
pass kind, live, drawn, degraded, and dropped counts; quads and particles emitted; prepare and draw
time as rolling p50 and p95; the material path and the reason for any fallback; whether a shader pack
was detected; and an optional debug draw of each effect's bounds and anchor. The counters are
maintained unconditionally because the arbiter needs them anyway; everything else costs nothing when
the flag is off. It is documented in `docs/dev-commands.md` and pointed to from `AGENTS.md` when it
lands.

## Decision D13 — Beyond 192 m is a research question, not a renderer change

The 192 m interest radius is not an arbitrary constant: it is the reference client's render distance,
past which Valkyrien Skies does not draw a ship's blocks at all. Drawing combat beyond it needs a new
server channel whose disclosure is tied to per-observer knowledge (ADR-0031) — a far-away ship seen
without sensors is exactly what that record governs — and any distant-ship representation must be
**additive**, never a replacement for Valkyrien Skies' own ship rendering, whose implementation
packages this project may not touch. [#261](https://github.com/CrazyMan28/voidcraft-prime/issues/261) owns the research. Nothing is
built before it reports.

## Rejected options

| Option | Reason rejected |
|---|---|
| Keep seven independent renderers and add helper utilities only | Solves duplication but not ordering, per-frame budgets across families, the viewscreen pass kind, or batching; Issue #170 would still have nowhere to put a cross-family decision |
| Express every effect as vanilla particles or client-only entities | Best shader-pack compatibility, but a 200 m beam defeats entity frustum culling, particles cannot be welded to a moving Valkyrien Skies hull, and neither offers draw order or a frame budget |
| A Voidcraft deferred/HDR renderer with its own framebuffers | Replaces what Minecraft, Sodium, and Iris each expect to own; unverifiable on the hardware this project can test; the owner's direction for this initiative rules out replacing Minecraft's renderer |
| A generic presentation packet or client event bus | Re-opens every channel's disclosure review at once and duplicates the stores that already are the state layer (D2) |
| Coalescing discrete beam shots into a sustained-looking beam on the client | Draws energy the server never spent (D1, D8) |
| A hard dependency on Iris, or mixins into Sodium or Iris | Couples the mod to third-party internals and makes the baseline depend on a shader pack (D9) |
| Geometry or compute shaders for effect geometry | Outside the feature set Minecraft 1.20.1 guarantees and hostile to shader-pack pipelines; the CPU already builds bounded, capped geometry |
| Replacing Valkyrien Skies ship rendering with impostors at distance | Needs VS implementation packages, which ADR-0001 and the module rules forbid (D13) |
| Deciding the world-camera shake question here | Issue #169 owns it and was written to investigate before deciding; this record only requires that whatever it chooses reads committed events and the accessibility snapshot |

## Consequences

- Every future effect has a place to go: a store in `voidcraft-client`, a geometry builder where
  the coordinate conversion lives, and a pass with a priority class and a material — and no longer
  invents its own clock, reset, transform lookup, GL state, or budget.
- Issue #170 gains the mechanism its "one shared degradation policy" criterion needs.
- The viewscreen pass stops silently tripling effect work.
- The beam and shield visual targets become reachable without a custom renderer, and the parts of
  them the simulation cannot yet back are named as dependencies instead of being faked.
- The foundation issue carries real migration risk — seven renderers move — which is why it is
  scoped to *no visual change* and proved by the existing geometry, store, and benchmark tests plus
  a before/after capture.

## Honest gaps and open questions

- **No custom shader has ever been compiled in this repository.** Whether llvmpipe under Xvfb — the
  only GPU `scripts/client-smoke.sh` has — compiles and links the planned programs is unknown until
  the materials issue runs it.
- **Fabulous, Sodium, and Iris behaviour is inferred, not observed.** D9 is written so the
  compatibility study can change it.
- **No `ref-client` exists** (ADR-0003 D1), so no frame-time number from this project's hosts is a
  budget; CI can prove bounded work and catch regressions against its own baseline, nothing more.
- **The sustained beam needs an owner decision** on its gameplay model: continuous fire, its power
  and heat, and how damage and shield load accrue over time. Shield strain does not: Issue #151
  already broadcasts each region's committed `OVERLOAD_ENGAGED`, `OVERLOAD_CLEARED`, `COLLAPSE`, and
  `RECOVERY` transitions, so strain, collapse, and recovery have authoritative drivers today. Only a
  *graded* strain level — a glow that follows a region's real charge — would disclose more than that
  binary state, and would need a disclosure decision before anyone builds it.
- **Debris needs committed destroyed-cell data** that no channel carries today; the debris issue
  must design that channel, not infer it from client-side block updates.
