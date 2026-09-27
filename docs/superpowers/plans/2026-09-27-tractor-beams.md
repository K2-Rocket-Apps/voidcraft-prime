# Tractor beams: implementation plan

Status: **planning only; nothing implemented.** Requested by the repository owner as a TODO
("deeply plan the tractor-beam system: gameplay, physics, targeting, power draw, limits/failures,
UI/bridge controls, networking, visuals, and integration with existing ship systems"). Produced by
a separate planning agent from a read-only pass over the code; every `file:line` below was cited
against the tree at commit `3c567d3`. The open questions at the end are the owner's to answer before
T1 starts.

## 0. What the existing code already decides

- **One force frame per ship per tick, one publisher.** The physics thread reads exactly one
  `ActuatorFrame` per ship; an unread frame is replaced, not queued
  (`voidcraft-model/.../physics/ActuatorFrame.java:7-14`). `PropulsionSystem.publish` is the only
  publisher, of the allocator's `achieved` wrench or `Wrench.ZERO` (`domain/propulsion/PropulsionSystem.java:300-325`,
  `:311`). A second publisher (a tractor system) would race that latest-wins slot, so tractor forces
  **must be composed into the same frame**.
- **How Valkyrien Skies applies it.** The adapter re-applies the held wrench every physics step as a
  force at the centre of mass plus a pure couple (`adapter/vs/VsShipAdapter.java:1097`, `:1117-1128`),
  about three steps per server tick at 1× (ADR-0011 D1) and about thirty at the 0.1× developer
  timescale (ADR-0059 D3). A **static body silently discards every force** (`VsShipAdapter.java:1137-1141`).
- **Live tick order** (`bootstrap/VoidcraftBootstrap.java`): P3 power declarations 1389-1407; pinned
  physics view bound 1408 (`FlightTickDriver.bind` :83, private `PinnedKinematics` :149); P5/P6 loop
  1422-1449; locks advance in the P7 block at 1472 (annotated P6); weapon resolution 1474-1477;
  damage commit 1492-1493; flight commit 1510; frame publish 1534; thruster-plume presentation 1539.
- **Line of fire already exists for weapons.** Own-hull walk → `ShipSegmentSweep.firstContact`
  across other hulls → `firstField` filtered to holding shield faces (`domain/weapon/WeaponSystem.java:344-374`).
  A path that starts inside a field ignores that field (`domain/ship/ShipSegmentSweep.java:181`).
- **Power for intermittent loads.** Reserve watts in P3 (`PowerAllocationSystem.reserveTransient`
  :231; `WeaponSystem.declareDemand` :147-158), read the served share in P6 (`WeaponSystem` :164-175).
  Each load kind is a hard-coded branch in `attachedLoads` (:397 on) and `isLoad` (:809).
- **Station commands.** Payloads are a sealed interface; kinds are listed in
  `StationCommandKinds.registered()` (:173); handlers split stage 9 target resolution from stage 10
  apply (`domain/station/WeaponFireHandler.java:54-80`). Tactical holds SHIELDS and WEAPONS
  (`model/station/StationPermissions.java:65`).
- **The Tactical console is full.** A 476×266 panel in a 480×270 GUI
  (`adapter-fabric-client/.../TacticalConsolePanel.java:57-60`), fixed boxes (:217-235), both
  button bars allocated (:249-297). Precedent for swapping the section area for another view: the
  Plot button (:289-291).

## 1. Gameplay

- **Uses.** Tow a disabled or unpowered hull (HOLD, then the Helm flies); hold a target still for
  torpedoes or a spinal shot (HOLD damps its rotation relative to yours); pull small craft, cargo or
  debris to a standoff and switch to HOLD (docking assist — against a heavier or static body, PULL
  moves *you*); push (a pressor) reels the target out to 90% of range and releases with
  `PUSHED_CLEAR`. Honest limit: Valkyrien Skies 2.4.11 never splits a hull (ADR-0005 O5), so
  "debris" means small, separately assembled ships.
- **Operator.** Tactical, WEAPONS domain: the designated path consumes the seat's own designation
  and lock; no new role or domain (an Operations console is an open question).
- **Feel.** Heavy and deliberate: a critically damped spring at ω = 1 rad/s settles in 5–6 s; force
  ramps in over 1 s after latch; the hum rises with strain and the beam flickers near breaking; low
  power makes it go limp rather than cut out.
- **Engaging.** *Boresight*: no designation; grabs the first foreign hull straight ahead. *Designated*:
  needs a guiding lock; aims at the lock's believed position within a 45° cone of the emitter's facing.
- **Counterplay.** The target's engines pull against it (sustained overload breaks it,
  `OVERSTRAINED`); raising the shield face the beam enters; a hull (yours or a third ship's) in the
  path; shooting the emitter (damage reduces force, destruction breaks it); cutting its conduit;
  leaving range or cone. EWAR affects only acquisition, through the lock; a latched beam is contact.
- **Everyone uses the same capability.** Consoles, `ScriptedCrew` (a new `TractorPresets` mirroring
  `TacticalFirePresets`), `/voidcraftdev` and future enemy AI (#46/#47) all submit the same station
  commands (AGENTS.md "same fundamental ship capabilities").

## 2. Physics

- **Mechanism.** A new seam, `ExternalWrenchSource` (`voidcraft-domain/.../propulsion`):
  `PropulsionSystem.publish` publishes `achieved + external(ship, tick)`, checked for freshness (same
  tick, same incarnation) exactly as `solution` is (:308-310). **No new Valkyrien Skies calls;
  `voidcraft-adapter-vs` untouched.** VS joints/constraints are rejected: an unqualified VS surface
  outside the Ship API that would need a new adapter, conformance rows and an ADR.
- **Spring–damper** (pure `model/tractor/TractorSpringMath`). E = emitter cell centre in the source's
  model space; A = latched cell centre in the target's; P* = E + ℓ·u₀ (u₀ captured at latch, ℓ the
  commanded length). In world axes: e = A_w − P*_w; v_rel = (v_T + ω_T × (A_w − c_T)) − (v_S + ω_S × (P*_w − c_S));
  F_w = −(k·e + c·v_rel), k = μω², c = 2ζμω, ω = 1 rad/s, ζ = 1. μ is the generalised effective mass
  at the attachment points, μ = 1/(w_S + w_T), w = 1/m + (r×n)·I⁻¹(r×n), minimum over three axes —
  an off-centre point is lighter than the hull, and hull-mass gains would be over-stiff there. Needs
  `InertiaTensor.inverseTimes` (move the adjugate inverse from `FakeShipWorld.java:664-679` into
  `InertiaTensor` so the fake and the tractor share one tested implementation). Angular damping pair
  τ = −c_rot·(ω_T − ω_S), c_rot = 1 s⁻¹ × I_eff, equal and opposite.
- **Clamps.** |F| ≤ F_max × strength × served fraction × health × range falloff × latch ramp, and
  |F| ≤ a_max × min(m_S, m_T) with a_max = 20 m/s² (the Helm stick's, `AssistGains.STANDARD` :63).
- **Both ships.** Target: `Wrench.fromForceAt(frameT.toModel(F_w), A, comT)`; source:
  `Wrench.fromForceAt(frameS.toModel(−F_w), E, comS)` (`Wrench.java:59`). Off-centre attachment gives
  torque automatically. Linear momentum is conserved exactly; the lateral part of a HOLD is a couple
  (a rigid-lever beam) — the ADR must say so.
- **Stability** (re-derive in `TractorStabilityTest`; spectral radius ρ < 1):

  | Hold period T (s) | Cadence | ρ, no delay | ρ, one full-sample delay | ρ + Helm damping 1.3/s |
  |---|---|---|---|---|
  | 0.05 | 1.0× | 0.957 | 0.961 | 0.983 |
  | 0.25 | 0.2× | 0.824 | 0.843 | 0.919 |
  | 0.5 | 0.1× | 0.695 | 1.094 (does not occur) | 0.846 |

  Real measurement lag is at most one physics step (1/60 s), and a 1/60 s-step simulation with that
  lag decays for every ω ≤ 2 even at 0.1×, so ω = 1 has about 2× margin. A heavier-than-modelled body
  (static, grounded, friction) only lowers ω′ and ζ′: softer, never unstable. Gains fixed, not
  rescaled by timescale (ADR-0059 D3 precedent).
- **Modes.** HOLD: ℓ fixed. PULL: ℓ shortens at the reel rate to `minStandoff` (12 m), then HOLD.
  PUSH: ℓ lengthens to 0.9R, then releases `PUSHED_CLEAR`. Reel rate 2 m/s × strength, in Voidcraft
  ticks (ADR-0059 D2). Range falloff: full to R/2, linear to 40% at R = 96 m; breaks at 1.1R.
- **Edge cases.** Static target: its force is discarded but the reaction applies (you dock to a
  pinned station). Sleeping target: undocumented (ADR-0011 never observed sleep); the strain rule
  covers a body that does not respond. Gravity: the target sags g/ω² ≈ 10 m, no feed-forward (VS owns
  gravity; space will have none). Publication skew: both frames publish in the same P10 but not
  atomically; momentum error bounded at ΔF × 1/60 s. In-tick rotation drift (the ADR-0011 residual).
  Guards: L < 0.5 m reuses the last direction; any non-finite value breaks with `NUMERIC_FAULT`.
- **Coordinates** (`TractorCoordinateGoldenTest`, rotated frames): cell → model via
  `BlockCell.centreInModel`; model → world via `ShipFrame.toWorld`; world force → each ship's model
  axes via `ShipFrame.toModel(WorldVector)`; inertia in model axes about the centre of mass.
- **Out of scope.** Terrain targets (no body, a "grapple the ground" exploit, no world raycast in the
  Ship API) and entities/items (a later issue could use the ADR-0035 entity port).

## 3. Targeting

- **Acquisition.** P3 stores the desired mode; P7 resolves the engage after `locks().tick()` (1472),
  beside `weapons().resolveFire`. Designated: the target is the submitting seat's own designation,
  resolved server-side (`ObserverDirectory` → `TargetDesignationRegistry`, ADR-0050 D5); the payload
  carries no ShipKey. Lock quality via `LockQualityProvider.query` (`KnowledgeLockQualityProvider`),
  requiring `LockState.guiding()`, else `NO_LOCK`; aim at `TargetSolution.aimPoint` or the designated
  subsystem. Boresight casts along `placement().forward()`.
- **Line of fire.** A new `TractorLineOfFire` composes `WeaponRaycast.trace` →
  `ShipSegmentSweep.firstContact` → `firstField` + holding, in `WeaponSystem`'s order: own hull first
  → `OWN_HULL_OCCLUDED`; the designated target first → latch at that cell; another ship first →
  `LINE_OCCLUDED` (never grab a bystander); the target's holding face first → `TARGET_SHIELDED`, a
  third party's → `LINE_OCCLUDED`; nothing in range → `NO_HULL_ON_LINE` (decoys, stale positions;
  validation stays spatial per ADR-0041).
- **Shields block, not resist.** A holding face on the path refuses the engage; a face coming back
  up while engaged breaks it after a 10-tick grace. Your own shields never block your own beam.
- **Limits.** Range 96 m; engage cone 45°, hold cone 60°.
- **Keeping the link.** Once latched the link is physical; losing the lock does not break it (a
  Tactical officer standing up retires that seat's locks, which must not drop a tow). Line re-checked
  every 5 ticks per link, server-wide budget 8 checks a tick on a rotating cursor (ADR-0002 G7), 10-tick
  grace; a `DamageCommitObserver` on the struck ship forces a re-check; a destroyed latch cell
  re-latches within 2 m along the line or breaks `ATTACHMENT_LOST`. Target gone / lifecycle fence →
  `TARGET_GONE`; no physics view for over 10 ticks → `VIEW_LOST`.
- **Protection.** Consult the configured `ProtectionPolicy` with the `StationAttackPrincipal` at
  engage; refusal → `TARGET_PROTECTED`.

## 4. Power and heat

- W = 40 + 200 × strength × (0.5 + 0.5·L/R), 40–240 W (a beam weapon charges at 200 W,
  `WeaponTuning.java:66`; sandbox cores give 450 W each). Declared in P3 from the *commanded* strength
  and last tick's length, never the instantaneous force (no power↔force loop).
- Priority NORMAL (with shields and sensors, below thrusters and weapons,
  `PowerAllocationSystem.java:433`); Engineering can raise it with `power.set_priority` once `isLoad`
  includes the emitter.
- Underpowered: force cap scales with the served fraction; under 25% served for 20 ticks →
  `POWER_LOST`; zero served goes limp at once.
- Heat rises with delivered force / F_max and cools passively; warning, trip and damage thresholds as
  tuning data; trip → `EMITTER_OVERHEATED`; damage heat costs 1 HP a tick **committed in P8** (do not
  copy `WeaponSystem.solve`'s P6 health write, :178-185, which bends ADR-0002 G2). Heat on
  `TractorEmitterExtension`, written only per whole quantum, persisted by the component store.
- Health scales force linearly; DEGRADED works; DESTROYED/INOPERATIVE → `EMITTER_DESTROYED`/`EMITTER_OFFLINE`.

## 5. Limits, failures, provenance

`model/tractor/TractorFaultCode`:

| Code | Refuses engage | Breaks link | Grace |
|---|---|---|---|
| `NO_EMITTER`, `EMITTER_OFFLINE`, `EMITTER_DESTROYED` | ✓ | ✓ | – |
| `NO_DESIGNATION`, `NO_LOCK`, `SELF_TARGET`, `LINK_CAP` | ✓ | – | – |
| `OUT_OF_RANGE`, `OUT_OF_ARC` | ✓ | ✓ | hysteresis |
| `OWN_HULL_OCCLUDED`, `LINE_OCCLUDED`, `TARGET_SHIELDED` | ✓ | ✓ | 10 ticks |
| `NO_HULL_ON_LINE`, `TARGET_PROTECTED` | ✓ | – | – |
| `OVERSTRAINED` (strain ≥ 20) | – | ✓ | accumulator |
| `POWER_LOST` / `EMITTER_OVERHEATED` | ✓ | ✓ | 20 ticks / – |
| `ATTACHMENT_LOST`, `TARGET_GONE`, `SOURCE_LIFECYCLE`, `VIEW_LOST`, `NUMERIC_FAULT` | – | ✓ | – / 10 ticks |
| `RELEASED_BY_CREW`, `PUSHED_CLEAR` | – | ✓ (not faults) | – |

- Strain grows by (|F_unclamped|/F_cap − 1) a tick while overloaded, decays 0.05 a tick otherwise.
- Provenance: `CausalKind.TRACTOR_LINK`, `CausalOutcome.TractorLink` (link, emitter, fault, strain,
  served); every presentation event carries the journal id (ADR-0002 C3); the readiness row carries
  the last fault; `inspect tractor` shows all.
- Alerts: `TRACTOR_LOST` (source; WARNING, WEAPONS, 100-tick event, SEATED; any break but crew
  release) and `TRACTOR_HELD` (target; CAUTION → WARNING by strain band; FLIGHT/WEAPONS/SHIELDS;
  condition, ANNOUNCED; **never names the source**).

## 6. Blocks and components

- `domain/tractor/TractorTypes`: component `voidcraft:tractor/emitter`, capability of the same id,
  block `voidcraft:tractor_emitter`, required `TractorEmitterExtension` + codec.
- `TractorDiscoveryRules` (ADR-0049 D1 pattern): the block's facing *is* the beam axis
  (`BlockFacingAxes.shipLocalAxis`, not the thrusters' opposed axis); no facing → refused;
  invalidation `POWER_TOPOLOGY` + `COMPONENT_INDEX`; health 100; power by face adjacency (ADR-0016 D5).
- `adapter-fabric/tractor/TractorEmitterBlock` with FACING via `getNearestLookingDirection`
  (`WeaponMountBlock.java:39`); add to `ProductionMaterialCatalog`'s `ship_system` list; assets
  (six-way blockstate, block/item models, textures, lang key, creative tab, three subtitles,
  `sounds.json`, mono Oggs from `scripts/render-combat-sounds.py`) under `ClientAssetCompletenessTest`;
  add the block to `SchematicPalette` (the whole-ship systems display).
- Fixture route first (T1): `DevFixtureRig` installs one emitter, as weapons did before ADR-0049.

## 7. UI and bridge controls

- **Tactical.** The Plot button becomes a three-state view selector (Sections → Plot → Tractor); the
  Tractor view replaces the section area, title/alert band/designation/fire bar stay live. One row per
  emitter (two shown, then "+N more"): slot, state, target as this seat's own contact token or
  `UNKNOWN (no contact)`, range, strain bar, power, heat, last fault. Buttons [Hold] [Pull] [Push]
  [Release] [−] [+]; Hold/Pull/Push aim at the designation if any, else boresight (tooltip says which).
  An engaged beam puts a text cue on the view button; breaks surface in the alert band.
- **Helm:** a compact "Tow: TOWING / HELD / —" row in `HelmConsolePanel` from a byte on
  `HelmStationProjection` (FLIGHT-gated). **Engineering:** the emitter in the power views.
  **Captain, Science, Damage Control:** alerts only (and the whole-ship display).
- Accessibility: text cue for every non-normal state, `ConsolePalette.stateArgb`, reduced flash stops
  the strain flicker, tooltips everywhere, Tab/Enter focus, no hold-to-activate; extend the
  `TacticalConsolePanelTest` audit to the new view.

## 8. Networking

- **Controls:** `TRACTOR_SET_MODE` (`TractorModePayload(TractorMode, TractorAim)`) and
  `TRACTOR_SET_STRENGTH` (`TractorStrengthPayload(int permille)`, 100–1000), WEAPONS, desired-state,
  coalesced per (kind, emitter), target `OnComponent(emitter)`; a mode to a linked emitter changes the
  mode only (retarget needs Release). Via the existing `clickMenuButton` → `StationGateway` path — **no
  new client-to-server packet**, existing per-session limits apply.
- **Readouts:** `TacticalReadinessProjection` v2 (`TacticalReadinessCodec.VERSION` 1 → 2, :33) with a
  `TractorEmitterReadiness` list (≤ 4 rows, ~14 B each, quantised to display), WEAPONS seats only
  (ADR-0050 D1); the Helm tow byte rides `voidcraft:bridge_readout`.
- **Visuals:** `voidcraft:tractor_beam`, one packet per source ship: source VS id (8) + count (1), then
  per beam emitter point (24), target VS id (8), attachment point (24), mode (1), strain band (1),
  phase (1); ≤ 9 + 4×59 = **245 B**, pinned by a test. **No ShipKey, forces, power, heat or faults**
  (the `WeaponFirePacket` disclosure rule). Cadence as `ThrusterPlumeCoordinator`: immediate on
  engage/break/mode, strain-band changes at most every 4 ticks, keep-alive every 20, a cut repeated
  3×, client expiry after 60 ticks silent; interest 192 m (`WeaponFireBroadcast`), lossy presentation
  class.

## 9. Visuals and audio

- Translucent pale blue-white cone-ribbon emitter → latch point; bands travel toward the source when
  pulling, away when pushing, shimmer when holding; a glow disc at the emitter and a grip halo on the
  target; rising strain adds shimmer and a near-break flicker.
- Built only from the packet, each end welded to its own ship's render transform
  (`VsClientShipTransforms.renderShipToWorld`): `adapter-vs-client/tractor/TractorBeamGeometry`,
  `model/tractor/TractorBeamStyle`, `client/tractor/TractorBeamEffects`,
  `adapter-fabric-client/tractor/TractorBeamRenderer` (after translucent).
- Budget: ≤ 8 live beams × 6 quads; beyond 96 m a single ribbon. Reduced motion: static gradient;
  reduced flash: no flicker; colour-safe: Okabe–Ito sky blue, mode by chevron direction, not hue.
- Audio (`CombatCue`): `TRACTOR_ENGAGE`, `TRACTOR_LOOP` (pitch by strain band, capped like
  `ThrusterLoopController.MAX_LOOPS`), `TRACTOR_BREAK` (not on crew release).
- Capture harness `verification/tractor-beam-vfx/` (issue-149 pattern).

## 10. Integration and tick ordering

| Phase | Where (`VoidcraftBootstrap`) | Work |
|---|---|---|
| P3 | drain (1368); per-ship loop 1389-1407 | handler stores mode; `tractors().declareDemand(ship)` |
| P3 | after `flight().bind` (1408) | `tractors().bind(directory, flight().pinned(state))` — a public `pinned(...)` on `FlightTickDriver` so both read one view (ADR-0002 G5) |
| P6 | before `flight().solve` (1449) | `tractors().solve(...)`: forces, strain, heat, staged breaks; fill the tick-stamped `TractorWrenchLedger` |
| P7 | beside `resolveFire` (1474-1477) | engage resolution, budgeted line checks, staged only (G3) |
| P8 | after damage commit (1493) | commit transitions, heat quanta, self-damage, journal, hook, alerts; **clear a breaking link's ledger entry** |
| P9/P10 | readouts (1529-1531); after `flight().publish` (1534) | readiness v2, alerts, `TractorBeamCoordinator`; `PropulsionSystem.publish` sums the ledger |

- Helm: the target's damping/velocity-match assists fight the tow (emergent counterplay); the source's
  resist the reaction; no feed-forward; stable with assists on (§2 table).
- Collision: the minimum standoff keeps a pull short of contact; VS owns collision. No damage in
  phase 1. IFF: open question.
- **Links are not persisted** — a restart releases every beam, like locks and sessions; heat persists.
- `TractorSystem` implements `ShipLifecycleListener` and `ComponentListener`.
- Dev: `/voidcraftdev tractor <ship> <emitter> <hold|pull|push|release> [boresight|designated]` and
  `… strength <permille>` via a SERVER seat at the lowest Tactical station through `StationGateway`
  (ADR-0055 D1/D2); `inspect tractor <ship>` names targets, so permissioned, rate-limited and audited
  (`PermissionedTractorInspector`, after `PermissionedLockInspector`); `inspect flight` gains
  "4b external: tractor F=… T=…" between achieved and published (`DevInspections.java:124-131`).
- Scenario `scenario tow`; docs `docs/tractor-beams.md`, `docs/dev-commands.md`, AGENTS.md pointer.

## 11. Testing and verification

- **Model:** `TractorSpringMathTest` (net force zero, torque r×F, clamps, effective mass drops
  off-centre, no NaN); `TractorStabilityTest` (ρ < 1 for T ∈ {0.05, 0.1, 0.25, 0.5}, one-step lag, mass
  ratios 1:1, 1:100, 100:1, static target, Helm damping); `TractorPowerHeatMathTest`,
  `InertiaTensorInverseTest`, `TractorCoordinateGoldenTest`.
- **Boundary:** nothing new crosses it; `checkArchitectureSources/Bytecode` keeps VS out of
  `domain.tractor`; `TractorPublishedWrenchTest` (frame = achieved + external, freshness/incarnation);
  `TractorFakeShipIntegrationTest` (`integratePublishedWrenches`, `FakeShipWorld.java:438`:
  m₁Δv₁ + m₂Δv₂ ≈ 0, angular sign matches r×F; the fake holds orientation, :434-436).
- **Authority** (`TractorAuthorityTest`): client origin refused; Helm refused (no domain); another
  seat's lease refused; another ship's designation unusable; `NO_DESIGNATION` when the contact is
  lost; readiness to WEAPONS seats only; reflection proves the visual packet carries no ShipKey,
  force or fault.
- **Scenario:** `TractorScenarioIntegrationTest`: tow a dead drone (HOLD → PULL → Helm flies → PUSH);
  a fleeing corvette → `OVERSTRAINED`; a raised face → `TARGET_SHIELDED`; restart → no link; a 0.25×
  timescale variant.
- **Live:** `scripts/block-built-tractor-smoke.sh` (boresight latch; equal and opposite 4b lines;
  published = achieved + external; physics consumed the frame; release gives zero; breaking the block
  → `EMITTER_DESTROYED`; shielded face → `TARGET_SHIELDED`). VS does not integrate motion with no
  player connected, so motion is proven by `scripts/combat-scenarios-live.sh tow` with a real client.
- **Gate experiments:** `tractor-reaction-sign` (seeded sign flip fails the spring test);
  `tractor-external-dropped` (publish ignores the ledger fails the published-wrench test); live, a
  zeroed ledger makes the smoke fail with `EXTERNAL_WRENCH_MISSING`.
- **Performance** (`TractorBudgetTest`): 64 links across 16 ships; line checks within budget; zero
  graph visits; no allocation growth; visual bytes per observer bounded; `TacticalBandwidthBudgetTest`
  updated for readiness v2; milliseconds reported, not asserted, until a reference server exists (#234).

## 12. Phasing

ADR-0061 (simulation: external forces through the one actuator frame, the spring and its stability
envelope, physical-after-latch, shields block, boresight vs designated, no terrain/entity targets, no
persistence) and ADR-0062 (presentation: channel, cadence, disclosure, the Tactical view, cues).
Check numbering at PR time (0036, 0046, 0047, 0049 and 0054 are already duplicated; the whole-ship
systems display work may also claim 0061).

| # | Deliverable | Needs | Acceptance | Non-goals / risks |
|---|---|---|---|---|
| T1 | Fixture-installed emitter; `TractorSystem` boresight-only; spring, power, heat, faults; `ExternalWrenchSource`; dev command; `inspect tractor`/`flight` 4b; ADR-0061 | – | math, stability, published-wrench, fake-momentum, authority-origin tests; build and gates green | gain choice — stability test, physics review brief |
| T2 | Placed block, discovery, assets, material price, headless smoke | T1 | discovery/parity tests, `ClientAssetCompletenessTest`, smoke green | no new VS calls |
| T3 | Station kinds, handler, designated engage and lock, shields and occlusion, protection, alerts, `TractorPresets`, ScriptedCrew | T1 | authority suite; fault codes asserted by name | EWAR after latch excluded |
| T4 | Tactical Tractor view, readiness v2, Helm tow row | T3 | presentation tests, panel layout audit, bandwidth test | mount selection past slot 1 (like #211) |
| T5 | Beam packet, coordinator, renderer, three cues, accessibility, capture harness, ADR-0062 | T1 (parallel with T3/T4) | packet size and disclosure tests, budget test, captures | viewscreen appearance checked in captures |
| T6 | `scenario tow`, live client run, `TractorBudgetTest`, gate experiments, docs, VISION entry | T2–T5 | scenario green; live run records motion; seeded defects fail | optional three-backend momentum matrix (ADR-0011 pattern) |

Recommended order: T1 → T2 → T3 (T5 in parallel) → T4 → T6.

## Open questions for the owner

1. Tactical under WEAPONS (proposed), or a new Operations console and command domain?
2. Shields block (proposed), or resist and drain charge?
3. A latched beam ignores EWAR (proposed), or targeted jamming reduces its force?
4. Balance: F_max = 1.5 MN proposed — out-pulls a maneuvering thruster (250 kN,
   `ThrusterDiscoveryRules.java:60`), loses to a full main-engine burn (2.5 MN, :68). Should several
   emitters' forces add on one target (proposed yes)?
5. Boresight: acceptable that anyone can grab the hull dead ahead without a lock? (It is also what
   lets the headless smoke run without a developer lock waiver.)
6. Protection unconfigured: the production default denies everything (`PROTECTION_UNCONFIGURED`),
   which would disable tractors on unconfigured servers. Allow non-damaging interactions, or fail closed?
7. Does an active beam count as hostile conduct for IFF?
8. Confirm terrain and entity targets, beam persistence and a gravity feed-forward are out of scope.
9. Overload the Plot button as a three-way view selector, or change a bar layout?
