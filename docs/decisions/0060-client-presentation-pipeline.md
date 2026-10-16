# ADR-0060: The client presentation pipeline — one frame, ordered passes, shared materials, and budgets by importance

- **Status:** **Proposed** — a planning decision with no production code. It records how the
  combat presentation the client already draws (beams, shield ripples, thruster plumes, projectile
  bodies, trails, impacts, point-defense streaks, the viewscreen pass) grows into one coherent
  Voidcraft-owned layer **on top of** Minecraft, Fabric, and Valkyrien Skies rendering, and how every
  existing renderer migrates into it without a rewrite. The work is decomposed into the issues of
  the *Voidcraft Rendering & Combat Presentation Pipeline* initiative, tracked by
  [#248](https://github.com/CrazyMan28/voidcraft-prime/issues/248); the first implementation issue is
  [#249](https://github.com/CrazyMan28/voidcraft-prime/issues/249).
- **Decision date:** 2026-09-27
- **Owner decisions recorded (2026-09-27):** the repository owner decided two questions this record
  had left open — sustained fire is a true server-authoritative held-beam session, and vanilla plus
  Sodium are the target supported baselines with a graceful fallback for shader packs. Both are
  recorded in *Owner decisions* below and applied in D8 and D9. The rest of this record remains
  Proposed.
- **Owner:** [#248](https://github.com/CrazyMan28/voidcraft-prime/issues/248)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0006](0006-ship-api-coordinate-lifecycle-and-error-model.md),
  [ADR-0022](0022-shield-frequency-warfare-and-impact-feedback.md),
  [ADR-0023](0023-client-shield-impact-presentation.md),
  [ADR-0029](0029-beam-fire-presentation-and-combat-verification-harness.md),
  [ADR-0031](0031-per-observer-sensor-knowledge-and-disclosure.md),
  [ADR-0042](0042-thruster-exhaust-presentation.md),
  [ADR-0043](0043-point-defense-engagement-presentation.md),
  [ADR-0044](0044-hull-impact-presentation.md),
  [ADR-0046 (viewscreen)](0046-main-viewscreen-exterior-camera-pass.md),
  [ADR-0059](0059-developer-simulation-timescale.md)
- **Companion plan:** [`docs/RENDERING_PLAN.md`](../RENDERING_PLAN.md) — the audit this record
  rests on, the options compared, the staged migration, the verification plan, and the issue map.
- **Verification harness:** none yet. This record changes no code. Each decision names the issue
  whose tests will prove it; until those land, every claim below about *future* behaviour is a
  decision, not a result, and every claim about *current* behaviour is taken from the code at
  `ef2f8bc2` and cited in the companion plan.
- **Review:** two independent same-family reviews with different briefs (factual accuracy against
  the code; architecture, authority, and disclosure) found real errors in the first draft — among
  them a priority class that needed a target the wire deliberately omits, a lifecycle that would have
  erased held shield state on F3+A, and an entitlement that would have mapped a ship's interior for a
  boarder. This revision is the fix; see *Review record* at the end.

## Context

Voidcraft already renders a surprising amount of combat, and it renders it honestly. Each world
effect has its own narrow, disclosure-reviewed server channel, its own engine-agnostic store in
`voidcraft-client` that owns lifetime, coalescing, and hard caps, a geometry builder that converts
to camera-relative space in `double` — in `voidcraft-adapter-vs-client` for the ship-anchored
effects, in `voidcraft-adapter-fabric-client` for the world-space ones — and a renderer in
`voidcraft-adapter-fabric-client`. ADR-0023, ADR-0029, ADR-0042, ADR-0043, and ADR-0044 each got that
chain right for their own effect.

What they did not get — because none of them was asked to — is a shared layer. At `ef2f8bc2`:

1. **Seven independent world-render hooks.** `WeaponBeamRenderer`, `ShieldFieldRenderer`,
   `ThrusterPlumeRenderer`, `ProjectileRenderer`, `TorpedoTrailRenderer`, `ImpactRenderer`, and
   `PointDefenseRenderer` each register their own `WorldRenderEvents.AFTER_TRANSLUCENT` callback,
   each set up and tear down GL state, each read the camera and partial tick, and each draw in
   immediate mode through `Tesselator` with a vanilla program. Four of them (beam, shield, plume,
   point defense) look up ship render transforms per effect; the other three draw world-space
   payloads. Draw order is registration order in `VoidcraftClientBootstrap`.
2. **No shared frame.** The viewscreen (ADR-0046) re-enters `LevelRenderer.renderLevel` for up to
   two 512×288 targets per frame, which fires every one of those hooks again with a secondary
   camera. None of them knows it is in the secondary pass; the beam's screen-space width floor reads
   the *main window's* height inside it; and every per-frame budget is silently spent up to three
   times.
3. **Budgets are per store, never per frame.** Every store is hard-capped and pinned by a test,
   which is exactly right, but nothing adds them up and nothing ranks them. The worst case the caps
   permit in one main pass is about **3,080 quads**. Stores evict by age or recency, never by
   importance.
4. **Lifecycle and clocks are copied, not shared.** About eight receivers wire their own join and
   disconnect resets; among the stores only the beam store resets on a level change (the viewscreen
   target pool detects one too); roughly seven state holders keep their own client tick; only the
   projectile clock follows ADR-0059's timescale, and only the alert board follows pause.
5. **No material layer.** No custom shader, no post-processing, no noise texture — no way to express
   an animated core, a Fresnel edge, a hex mask, or a soft ribbon edge.
6. **The simulation has no sustained beam.** A turret fires at most once per 20 ticks and its tracer
   lives 6; a spinal mount once per 100 and its tracer lives 10.
7. **`weapon_fire` is emitted before damage resolves.** `WeaponFireEvent` fires inside
   `WeaponSystem.resolveFire` right after the raycast: its `hit` means *the ray found a solid cell*,
   not *damage committed*, and on a cross-ship hit its endpoint is expressed in the **firing** ship's
   model space. Both are fine for a 6-tick tracer and both are wrong for a beam that must stop at a
   shield or stay on a moving target.
8. **The visible-combat ceiling is 192 m.** The six spatial combat channels (weapon fire, point
   defense, shield impact, hull impact, thruster plumes, projectiles) broadcast inside 192 m — the
   reference client's render distance — and every renderer culls there. `decompression_state` is
   scoped by station role, not distance. The shipped scenarios stage their ships 190 m apart.
9. **Accessibility is applied unevenly across world effects.** The shield path routes every damping
   through `ShieldImpactPresentation`; the viewscreen, HUD, and consoles honour their settings; but
   no other world effect — beam ribbons and flashes, projectile bodies, trails and launch flashes,
   impacts, point-defense streaks and kill flashes, plumes, particle bursts — reads any setting.
10. **Compatibility is undeclared.** Nothing depends on Sodium or Iris, and that is right; but no
    decision says what the target renderer baseline is, what happens under Fabric's "Fabulous" mode,
    or what a shader pack should do to a custom effect.

VISION.md's open design question 8 — "which rendering approach can support windows/viewscreens,
shields, planet LOD, and large coordinates without unacceptable mod conflicts?" — is the umbrella
over all of this. This record answers the part of it combat presentation needs.

## Decision D1 — The authority direction is fixed, and restated as a pipeline rule

```text
server simulation commits an outcome (P7/P8)
        ↓  presentation derives from committed state (ADR-0002 D6)
narrow per-family channel, disclosure-reviewed, interest- or role-gated
        ↓
client store: lifetime, coalescing, hard caps          (voidcraft-client, engine-agnostic)
        ↓
pass: detail, geometry, material                       (adapter-vs-client / adapter-fabric-client)
        ↓
Minecraft / Fabric / Valkyrien Skies rendering
```

The server decides **what happened**; the presentation layer decides **how it looks**. That
relationship never reverses. A pass never raycasts to decide a hit, never infers a collapse, a
breach, or a kill, never extrapolates a committed trajectory past the bounded horizon it already has,
and never writes to anything a simulation reads. Seeded cosmetic variation is allowed and must not
change which fact an effect represents (ADR-0043 D4, generalised).

**A presentation that needs a fact the wire does not carry gets a new narrow channel or field,
designed with its own disclosure and byte cost — never a client-side inference.** Three follow from
this at once: a beam that stops at a shield needs a committed, NONE-safe terminus
([#262](https://github.com/CrazyMan28/voidcraft-prime/issues/262)); a sustained beam needs a
server-owned held-beam session, which the owner has decided to build
([#253](https://github.com/CrazyMan28/voidcraft-prime/issues/253)); and a
priority class may not be derived from a target the wire deliberately withholds (D6).

## Decision D2 — One channel per effect family stays; no generic presentation bus

The wire keeps one narrow channel per effect family. Each existing channel's payload was reviewed
for what it discloses (ADR-0023 D5, ADR-0042 D2–D3, ADR-0043 D3, ADR-0044 D3) and measured against
ADR-0003's `high-rate-presentation` share; a generic "presentation event" payload would re-open all
of those reviews at once and make the narrowest guarantee the widest one's problem.

On the client the receiver-then-store split stays. What becomes shared is everything **after** the
store: lifecycle, clocks, transforms, frame context, pass order, materials, budgets, accessibility, and
diagnostics. No client-side event bus is introduced; the stores already are the presentation state
layer. A future consumer that needs a cross-family signal (camera feedback, #169, is the likely first)
adds a narrow fan-out at the receivers, the way `AlertCueSink` and `LockCueSink` already do.

## Decision D3 — One pipeline orchestrator, ordered passes, registered once per Fabric phase

`voidcraft-adapter-fabric-client` gains a pipeline orchestrator that registers **once** per Fabric
world-render phase it uses and dispatches an ordered list of passes. A pass declares an id, a phase,
and an order, and has two steps: *prepare*, which turns store contents into camera-relative geometry,
and *draw*, which emits it through the materials of D5. Each pass runs isolated: a pass that throws is
caught, counted, and logged once, and cannot skip later passes or leave GL state dirty. The pass
table:

| Phase | Order | Pass | Blend / depth | Today's source |
|---|---:|---|---|---|
| `AFTER_ENTITIES` | 10 | Debris (future, #258) | opaque, lit, depth-writing | — |
| `AFTER_TRANSLUCENT` | 10 | Shield surface | alpha, depth test, no depth write | `ShieldFieldRenderer` |
| `AFTER_TRANSLUCENT` | 20 | Thruster exhaust | additive | `ThrusterPlumeRenderer` |
| `AFTER_TRANSLUCENT` | 30 | Projectile bodies | additive | `ProjectileRenderer` |
| `AFTER_TRANSLUCENT` | 40 | Trails and launch flashes | additive | `TorpedoTrailRenderer` |
| `AFTER_TRANSLUCENT` | 50 | Point defense | additive | `PointDefenseRenderer` |
| `AFTER_TRANSLUCENT` | 60 | Beams | additive | `WeaponBeamRenderer` |
| `AFTER_TRANSLUCENT` | 70 | Impacts and explosions | additive | `ImpactRenderer` |
| `AFTER_TRANSLUCENT` | 80 | Component damage (future, #259) | additive | — |
| `AFTER_TRANSLUCENT` | 90 | Seat hologram rig, the local player's own seat only ([ADR-0130](0130-seat-hologram-rig-and-display-classes.md)) | additive, depth test, no depth write | `SeatHoloRenderer` |
| `LAST` | 10 | Post composite (optional, #260) | — | — |

The alpha-blended shield pass runs before the additive passes, which commute. The foundation keeps
the shield pass drawing in store order, as today; far-to-near sorting arrives with #255 as a stated
visual change. The table is data: an issue that adds a pass adds a row here in the same change.

Four things deliberately stay **outside** the orchestrator:

- **Vanilla particles** (`ELECTRIC_SPARK`, `SMOKE`, `CLOUD`, `POOF`) keep going through Minecraft's
  `ParticleEngine`, the most shader-pack-compatible path there is. They are spawned per tick at the
  receivers, so their budget is applied at spawn time (D6), not by the frame.
- **HUD, console, and overlay drawing** share the palette, the accessibility snapshot, and the clocks,
  and nothing else. A beam pass does not know a GUI exists.
- **The viewscreen** keeps owning its render targets and its nested pass (ADR-0046); it tells the
  pipeline which pass kind and target size it is drawing (D4).
- **The sky and space background** belong to the space dimension's sky renderer
  (`DimensionRenderingRegistry.registerSkyRenderer`), owned by #38 and #40. They reuse this record's
  material and compatibility policy; they are not an effect pass.

A renderer migrates by becoming a pass whose *prepare* and *draw* are its existing body, with no
visual change, before anything about how it looks is touched (D11).

## Decision D4 — Every pass reads one immutable frame context

The orchestrator builds one frame context per world render and hands it to every pass: a frame id;
the **pass kind** (`MAIN`, or `SECONDARY` for any nested render into a Voidcraft-owned target — the
viewscreen today, the full-screen sights of #218 and #219 later) together with the **target's own
size**; the camera position in `double`; the partial tick; the projection matrix and viewport of the
target actually being drawn; the Fabric frustum; whether advanced ("Fabulous") translucency is on; the
accessibility snapshot (D10); both clock readings (D7); and the material path in force (D5).

This is what fixes the beam's screen-space floor inside a viewscreen (a declared change, since it
alters what a viewscreen shows), lets budgets follow the size of the target rather than a fixed pass
kind (D6), and lets a pass cull against the frustum it is actually drawn with — which none of today's
renderers does.

## Decision D5 — Materials are a registry with a guaranteed fallback, and draws batch without reordering

A **material** is a named, immutable description: program, vertex format, blend mode, depth test and
write, culling, and bound textures. The registry lives in `voidcraft-adapter-fabric-client`.

- **Custom programs** are registered through Fabric's `CoreShaderRegistrationCallback` from
  `assets/voidcraft/shaders/core/`. They target the feature set Minecraft 1.20.1 itself requires
  (OpenGL 3.2 core): no compute or geometry shaders, no SSBOs, no extension vanilla does not already
  use.
- **Every custom material declares a fallback** to a vanilla program that reproduces today's look.
  The path in force is `CUSTOM`, `FALLBACK`, or `DISABLED`, chosen at load, re-chosen on render-state
  invalidation and resource reload, logged once per change, and shown by diagnostics. A program that
  fails to compile or link degrades to its fallback and never throws out of a render callback.
- **Vertex formats** prefer vanilla `DefaultVertexFormat` layouts, packing per-vertex scalars into
  existing colour and UV attributes, so the same geometry draws on either path. A custom format needs
  a written reason.
- **Batching.** Fabric documents `WorldRenderContext.consumers()` as unavailable at
  `AFTER_TRANSLUCENT` (in 0.92.6 it is in fact still set, but a documented contract is the one to
  build on), so the pipeline owns its own immediate buffer source. Geometry batches **by material
  within a pass**, and is flushed **per frame context, in pass-table order**: a `MAIN` and a
  `SECONDARY` render never share a batch (their vertices are relative to different cameras), and no
  batch lets an additive layer draw before the alpha-blended shield pass.
- **Animation time** reaches a shader as one Voidcraft uniform per frame, taken from the clock the
  pass's store already uses (D7), so `motionReduced` can freeze it and ADR-0059's timescale affects
  only what it already affects.
- **Textures** (hex lattice, noise, soft flashes) are generated by committed scripts into
  `assets/voidcraft/textures/effect/`, as `shield_field.png` and `weapon_flash.png` already are, and
  stay overridable by a resource pack.
- **GPU resources** are created lazily, owned by the registry, and released through the render
  lifecycle of D7.

## Decision D6 — Budgets are arbitrated by importance, at store admission and per frame

This decision lands with Issue #170, which owns the numbers; the foundation (#249) only provides the
pass boundary and counters it plugs into. A budget mechanism whose only initial effect is to prove it
changes nothing is not built ahead of its consumer.

**Priority classes are derived only from data already on the wire, and are a presentation
heuristic, never a claim about intent.** No channel may gain a target, lock, or guidance field to
feed this classification — `ProjectileSnapshotPacket` withholds its target deliberately, as sensor
knowledge ([ADR-0031](0031-per-observer-sensor-knowledge-and-disclosure.md), [ADR-0040](0040-target-locks-guidance-quality-ewar-and-bounded-spoofing.md)).

| Class | What falls in it |
|---|---|
| `CRITICAL` | a shield or hull impact whose ship is the one the viewer is aboard; a beam whose committed endpoint lies within that ship's bounds; a round within a stated radius of that ship, or closing on it within the projectile store's existing extrapolation horizon |
| `MAJOR` | every other weapon discharge, shield impact, hull impact, round in flight, detonation, point-defense streak, and kill flash |
| `AMBIENT` | exhaust, trails, sparks, smoke, debris, component-damage dressing |

| Detail tier | Meaning |
|---|---|
| `FULL` | every layer the family draws |
| `REDUCED` | fewer layers and segments, no cosmetic particles |
| `MINIMAL` | one emissive primitive that still reads as the right kind of thing in the right place |
| `DROPPED` | nothing |

- **Store admission is class-aware.** When a store is full, it evicts `AMBIENT` before `MAJOR`, and
  never a `CRITICAL` entry while a lower-class one is resident. Today's age- and recency-ordered
  eviction becomes the tie-break within a class. This is where Issue #170's "one shared degradation
  policy used by every effect store" is met — in the stores, not only in a renderer.
- **Per frame**, distance level of detail runs first (each family's pure `…Detail` selector), then
  grants degrade deterministically within a class: most distant first, then oldest.
- **The floor is bounded.** In a `MAIN` render, `CRITICAL` and `MAJOR` never go below `MINIMAL`, so
  the irreducible cost is the sum over non-ambient families of their store cap times their `MINIMAL`
  cost — finite, and pinned by a test when #170 lands. A `SECONDARY` render has no floor: its grant
  follows the target's size and it may drop anything, because gameplay facts never depend on it.
- **Particles** are budgeted at spawn time, per tick, by the same classes.
- Degradation is client-side only. A struggling client never asks the server for less, and no
  authoritative outcome can depend on what a client chose to draw.

## Decision D7 — Two lifecycles and two clocks, and no silent change to what either means

- **Session lifecycle** (stores): join, disconnect, and a change of `Minecraft.level` identity (Fabric
  publishes no client dimension-change event). Every store and state holder is registered with it by
  the composition code in `voidcraft-adapter-fabric-client` — `voidcraft-client` has no dependency
  edge to that module and does not gain one.
- **Render lifecycle** (GPU only): render-state invalidation (F3+A, video-setting changes), resource
  reload, window resize, and the viewscreen target pool's own close. It releases and recreates GPU
  resources and **never** touches a store: held shield state from #151's edge-only transitions has no
  resync, and an F3+A must not erase a collapsed region's look. A test holds that.
- **Clocks.** One clock service exposes the **client tick** (what every store except the projectile
  store ages on today, and what ADR-0023 D6 chose so that a paused world still expires effects) and a
  **scaled tick** — client ticks multiplied by the replicated ADR-0059 scale, never the arrival of
  server ticks, so a stalled server does not freeze effects. The foundation keeps every state holder
  on the clock it uses today. Moving any holder to the other clock is a behaviour change that must
  amend ADR-0059 D5 ("every other presentation plays … at normal speed") or ADR-0023 D6 explicitly.

## Decision D8 — Coordinate spaces are named at every boundary

| Space | Precision | Where it comes from |
|---|---|---|
| Ship-local (model) | `double` | the wire; the client only reads it |
| World, ship-anchored | `double` | `voidcraft-adapter-vs-client`, from the frame-interpolated render transform |
| World, from the wire | `double` | world-space payloads (projectile snapshots and events), interpolated only within the store's existing bounded horizon |
| World, client-integrated | `double` | cosmetic state the client moves after a committed spawn (debris, #258); never read by any simulation |
| Camera-relative | `double`, cast to `float` only at vertex emission | the pass, by subtracting the frame's camera position |

Points go through `transformPosition` and directions through `transformDirection`; the camera is
subtracted in `double` before any `float` exists; a pass never uses `PoseStack.translate` for a world
offset (ADR-0023 D4, now binding on every pass). A per-frame **ship render transform cache** in
`voidcraft-adapter-vs-client` resolves each ship's render transform once per frame and serves every
ship-anchored pass, returning JOML types only, so no Valkyrien Skies type leaves the adapter and the
module rules need no new `permit` line.

- **Two-frame effects.** An effect that joins two ships — a beam from a firer to a struck hull —
  carries each end in its own ship's model space and converts each through its own render transform.
  A single-frame endpoint is what `weapon_fire` carries today, and it is only acceptable for a
  momentary tracer.
- **Missing transforms.** If a ship an effect is anchored to has no render transform on this client
  this frame, that effect is skipped for the frame, as today. A two-frame effect may fall back to a
  committed single-frame endpoint only if its channel carries one; it never invents one.
- **Sustained channels on an unreliable class.** A held-beam session's channel (#253, #263) rides
  `high-rate-presentation`, which drops oldest. It therefore carries full state in every heartbeat, so
  a lost start or update is repaired by the next one, and a lost end is covered by a client stale
  horizon; nothing about the emission may depend on a single packet arriving.

## Decision D9 — Compatibility: target supported baselines, an enhanced path, and a graceful fallback

- **Target supported baselines (owner decision):** the vanilla renderer at Fast and Fancy, and Sodium
  at or above the 0.5.8 floor Valkyrien Skies 2.4.11 itself declares. Effects must be correct there in
  every render kind. No CI gate can enforce Sodium — this project deliberately does not put it on the
  dependency graph — so the baselines are **verified by a manual matrix per release** (#250 now, #50 at
  release), and a regression found there is a bug in this pipeline.
- **Enhanced path:** custom materials (D5) and optional post-processing (bloom first), enabled only
  where the baseline is verified and no shader pack is active.
- **Shader packs (Iris):** a graceful fallback, never a hard dependency, and **no claim of
  shader-pack compatibility** until #250 proves one for a named pack and version. When Iris is present
  and a pack is active, materials take
  their vanilla fallback — the programs Iris is *expected* to redirect, which #250 must verify —
  post-processing is off, and nothing is drawn in a shadow pass if #250 finds the world-render events
  fire there. Iris is detected with `FabricLoader.isModLoaded("iris")` and a guarded reflective call to
  its public API; there is **no compile-time dependency and no mixin** into Sodium or Iris.
- **"Fabulous" graphics:** undecided until measured. Fabric documents that `AFTER_TRANSLUCENT` runs
  before the Fabulous composite and that the right target depends on which translucent buffer is
  intended; #250 establishes what actually happens to each pass and may amend this decision.
- **Resource packs** may override every effect texture and program by namespaced path.

Post-processing is never required for an effect to be readable. Bloom uses one reduced-resolution
auxiliary target composited additively at `LAST` — the same kind of bounded, Voidcraft-owned target the
viewscreen already uses, and not the replacement renderer rejected below. It is off under a shader
pack, off or cheaper in a `SECONDARY` render, and reduced under `flashReduced`.

## Decision D10 — Accessibility is applied once per frame, and to every pass

The frame context carries one accessibility snapshot, and every pass must map every flag:
`flashReduced` caps a flash's peak and forbids flashing faster than three times a second;
`motionReduced` stops scrolling noise and expanding rings (an effect appears at its final extent and
fades, as ADR-0023 D7 already does for the ripple); `shakeReduced` stays upstream of any shake;
`colorSafePalette` applies to every effect colour through one palette service, never a colour literal
in a renderer or style. A new **effect intensity** setting scales cosmetic layers only — the
information-bearing layer of every effect keeps a floor. Adding fields to `AccessibilityConfig` must
not turn an existing settings file into zeros: Gson's record support fills a missing primitive with
its default, so a missing intensity would read as zero, and the migration must be tested.

Colour is never the only channel for a fact the crew needs; world effects remain the redundant
channel, and the alert and HUD text of ADR-0056 remains the primary one.

## Decision D11 — Migration is incremental, and a working renderer is never removed blind

1. **Foundation** (#249): orchestrator, frame context with render kind and target size, transform
   cache, the two lifecycles, the clock service keeping every holder on its current clock,
   diagnostics counters and overlay, and all seven renderers moved behind it with **no visual change**
   other than the declared viewscreen floor fix.
2. **In parallel:** the compatibility study (#250), the accessibility rules and palette service
   (#252), and the committed NONE-safe terminus (#262).
3. **Materials** (#251), then **discrete-shot beams** (#254), **the shield surface** (#255), **shield
   strain, collapse, and recovery with a late-observer state snapshot** (#256), **projectiles and
   impacts** (#257), **debris** (#258), **component damage** (#259), and exhaust (#157).
4. **Budgets** (#170): class-aware admission, per-frame grants, the `SECONDARY` share, the measurement,
   and the CI gate.
5. **Sustained beams:** the held-beam session's design (#253, model decided by the owner),
   implementation (#263), then presentation of
   the held beam and its shield contact (#264).
6. **Optional post-processing** (#260), and the far-field research (#261).

Every step keeps `./gradlew build` and every gate green. A renderer whose look changes is compared
against real-client captures at the same poses its original evidence used, following the
`verification/issue-149-beam-vfx` pattern, before the old path is deleted.

## Decision D12 — Diagnostics are a developer facility, off by default

`-Dvoidcraft.renderDiagnostics=true` enables a client overlay and a periodic log line: per pass and
render kind, live and drawn counts (and degraded and dropped ones once #170 lands); quads and
particles emitted; prepare and draw time as rolling p50 and p95; the material path and the reason for
any fallback; and whether a shader pack was detected. Counters cost almost nothing when the flag is
off. It is documented in `docs/dev-commands.md` and pointed to from `AGENTS.md` when it lands.

## Decision D13 — Beyond 192 m is a research question, not a renderer change

The 192 m interest radius is the reference client's render distance, past which Valkyrien Skies does
not draw a ship's blocks at all. Drawing combat beyond it needs a new server channel whose disclosure
is tied to per-observer knowledge (ADR-0031) — a far-away ship seen without sensors is exactly what
that record governs — and any distant-ship representation must be **additive**, never a replacement
for Valkyrien Skies' own ship rendering, whose implementation packages this project may not touch.
[#261](https://github.com/CrazyMan28/voidcraft-prime/issues/261) owns the research. Nothing is built
before it reports.

## Owner decisions

Recorded 2026-09-27 from the repository owner, on the two questions this record had left open.

**Sustained fire is a true server-authoritative held-beam session.** The server owns its start, its
continuation, the authoritative interaction and damage cadence, resource consumption, and every stop
condition. The client may render the beam continuously between committed updates, but must not infer
any gameplay outcome from it. A held beam is **not** modelled as cosmetic repetition of discrete
one-shot fire — unless #253's investigation proves a held-fire state architecturally impossible, in
which case #253 reports that finding for a new decision rather than falling back on its own. #253
designs the session inside this model; #263 implements it; #264 presents it.

**Vanilla and Sodium are the target supported baselines for the presentation pipeline.** Iris and
shader packs must have a graceful vanilla/fallback path and must never be a hard dependency. No
universal shader-pack compatibility is claimed; any compatibility claim waits for #250 to prove it
for a named pack and version.

## Rejected options

| Option | Reason rejected |
|---|---|
| Keep seven independent renderers and add helper utilities only | Solves duplication but not ordering, cross-family budgets, the secondary render kind, or batching |
| Express every effect as vanilla particles or client-only entities | Best shader-pack compatibility, but a 200 m beam defeats entity frustum culling, particles cannot be welded to a moving Valkyrien Skies hull, and neither offers draw order or a frame budget |
| A Voidcraft deferred/HDR renderer that owns the main framebuffers | Replaces what Minecraft, Sodium, and Iris each expect to own; unverifiable on the hardware this project can test; the owner's direction for this initiative rules out replacing Minecraft's renderer. (Small auxiliary targets composited onto the main one — the viewscreen's, bloom's — are not this.) |
| A generic presentation packet or client event bus | Re-opens every channel's disclosure review at once and duplicates the stores that already are the state layer (D2) |
| Coalescing discrete beam shots into a sustained-looking beam on the client | Draws energy the server never spent (D1); ruled out by the owner's held-beam decision |
| Deriving "incoming" from a target or lock field added to the wire | Hands every client lock and guidance knowledge ADR-0031 and ADR-0040 keep per observer (D6) |
| A budget arbiter in the foundation with grants equal to today's caps | Scaffolding whose only test proves it does nothing; it lands with its first real consumer in #170 (D6) |
| One lifecycle for store and GPU resets | F3+A or a resource reload would erase held shield state that no channel resends (D7) |
| A hard dependency on Iris, or mixins into Sodium or Iris | Couples the mod to third-party internals and makes the baseline depend on a shader pack (D9) |
| Geometry or compute shaders for effect geometry | Outside what Minecraft 1.20.1 guarantees and hostile to shader-pack pipelines; the CPU already builds bounded, capped geometry |
| Replacing Valkyrien Skies ship rendering with impostors at distance | Needs VS implementation packages, which ADR-0001 and the module rules forbid (D13) |
| Deciding the world-camera shake question here | Issue #169 owns it and was written to investigate before deciding; this record only requires that whatever it chooses reads committed events and the accessibility snapshot |

## Consequences

- Every future effect has a place to go — a store in `voidcraft-client`, a geometry builder where its
  coordinate conversion lives, and a pass with a material — and no longer invents its own reset,
  transform lookup, GL state, or batch.
- Issue #170 gains a defined mechanism for its shared degradation policy, at admission and per frame.
- Once #170 sets the `SECONDARY` share, a viewscreen stops spending the main render's budget.
- The beam and shield visual targets become reachable without a custom renderer, and the parts of
  them the simulation cannot yet back are separate issues instead of half-open ones.
- The foundation carries real migration risk — seven renderers move — which is why it is scoped to no
  visual change beyond the declared viewscreen fix, and proved by the existing geometry, store, and
  benchmark tests plus before-and-after captures.

## Honest gaps and open questions

- **No custom shader has ever been compiled in this repository.** Whether llvmpipe under Xvfb — the
  only GPU `scripts/client-smoke.sh` has — compiles and links the planned programs is unknown until
  #251 runs it.
- **Fabulous, Sodium, and Iris behaviour is inferred, not observed.** #250 verifies the baselines
  and the fallback; D9's policy for Fabulous and shader packs may change with what it finds.
- **No `ref-client` exists** (ADR-0003 D1), so no frame-time number from this project's hosts is a
  budget; CI can prove bounded work and catch regressions against its own baseline, nothing more.
- **The held-beam session's details are still to be designed.** The owner decided the model (see
  *Owner decisions*); per-kind applicability, costs, cadence, and numbers are #253's ADR, and #253 must
  report back rather than fall back if it finds a held-fire state architecturally impossible.
- **Shield state is sent as transitions, not as state.** #151 broadcasts `IMPACT` (a collapse is an
  `IMPACT` with `collapsed` set), `OVERLOAD_ENGAGED`, `OVERLOAD_CLEARED`, and `RECOVERY`, and
  `ShieldImpactEffects` holds collapse and overload until the next transition. An observer who arrives
  mid-overload sees nothing, and one who leaves before the clearing transition keeps a stale look.
  #256 closes that with a per-region state snapshot on join and interest entry. A *graded* strain
  level beyond #151's binary overload would disclose more than today and needs its own decision.
- **`CRITICAL` is a heuristic.** Built from wire data only, it will sometimes rank a round that will
  miss the viewer's ship above one that will hit a neighbour. That is the price of not disclosing
  targets, and it is accepted.
- **Debris needs committed destroyed-cell data** that no channel carries today; #258 designs that
  channel rather than inferring it from client-side block updates.

## Review record

The first draft (commit `b9a37ded`) was reviewed by two independent agents with different briefs.
Findings acted on in this revision, each re-checked against the code at `ef2f8bc2`:

- `CRITICAL` was defined by "aimed at the viewer", which needs a target the wire withholds → D6
  derives classes from wire data only and forbids adding a target field for it.
- Stores evict by age or recency, so a per-frame floor could not be honoured, and the floor had no
  stated bound → class-aware admission and a stated bound (D6); the arbiter moves to #170.
- One lifecycle would have let F3+A erase held collapse state; the store registration direction
  crossed a module edge → two lifecycles, registered from the Fabric client module (D7).
- A single simulation-coupled clock contradicted ADR-0059 D5 and ADR-0023 D6 → two clocks, nothing
  moved silently (D7).
- Batching "once per material per frame" would mix main and viewscreen cameras and could reorder
  alpha after additive → per frame context, in pass-table order (D5).
- D8 lacked the two-frame beam rule, a missing-transform policy, and world-space rows; `weapon_fire`'s
  pre-commit derivation and firer-frame endpoint were not stated → context item 7, D8, and #262.
- Several facts were wrong: four renderers, not seven, look up ship transforms; decompression is
  role-scoped, not 192 m; the enum is `ShieldPresentationTransition.IMPACT`/`RECOVERY`/`OVERLOAD_*`,
  with collapse as an `IMPACT`; `consumers()` is documented as unavailable rather than being null.
- D9 presented a Sodium support commitment no gate can enforce as decided → a target baseline
  verified by a manual matrix, pending the owner — who has since decided it (*Owner decisions*).
- Issue structure: the terminus was decided in three issues → #262 owns it; the beam and shield
  issues each had a half blocked on an open owner decision → split into #263 and #264; #253 is now the
  design issue only.
