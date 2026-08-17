# VOIDCRAFT PRIME — Canonical Vision and Progress Tracker

> This file is the long-term source of truth for project intent, phase status, major decisions, and milestone progress. Future agents must update it when merged work changes those facts. A checked box means the outcome is implemented, verified, and merged—not merely planned or started.

## CURRENT PROJECT STATUS

| Field | Status |
|---|---|
| Current phase | **Phase 8 — Weapons and physical damage** (Phase 7 complete; Phase 12's architecture proposed out of order by Issue #37, not yet accepted) |
| Completed milestones | **Phase 0 complete.** Issue #1 toolchain, dependency, public-API, and packaged-native baseline verified; Issue #2 architecture, authority, tick phases, and causal flow accepted as ADR-0002; Issue #3 scale tiers, budgets, fixtures, replication contract, and profiling policy accepted as ADR-0003. **Phase 1 complete.** Issue #4 delivered the reproducible build, CI, quality gates, and hardened runner pool, and accepted ADR-0004 on licensing; Issue #5 qualified the Valkyrien Skies runtime — two clients plus a dedicated server, all three physics backends, both Loader/API matrices, and the negative native cases — and accepted ADR-0005. **Phase 2 complete.** Issue #6 specified the Ship API and landed it as the first real code in `voidcraft-model` and `voidcraft-domain`, accepted as ADR-0006 on two independent reviews under the owner's standing review bar. Issue #7 landed both adapters, the physics bridge's concurrency primitives, and one contract suite proved live against a real dedicated server (43/45 checks passed, 2 skipped for a Valkyrien Skies capability gap), accepted as ADR-0007. Issue #8 made `ShipKey` durable across a server restart — a versioned byte codec and file store in `voidcraft-persistence`, an async off-tick-thread write path per ADR-0003 D7, and the fail-safe policy for a split/merge nothing on the qualified Valkyrien Skies release can trigger yet — proved by 24 unit tests and a live restart run, accepted as ADR-0008. **Phase 3 complete.** Issue #9 landed the component registry — stable `ComponentKey`, typed capabilities, ship-local placement through `ShipFrame`, health, dirty per-ship persistence, spatial and capability indexes, bounded diagnostics, and a disclosure filter that omits unauthorized observers entirely — proved by unit, golden, fake-ship, and microbenchmark tests, accepted as ADR-0009. Issue #10 added bounded incremental discovery and removal, typed invalidation, causal telemetry, ownership migration, permissioned inspection, and asynchronous persistence capture — proved by oracle, lifecycle, restart, burst, retention, authority, benchmark, client-smoke, and dedicated-server tests, accepted as ADR-0010 after two independent same-family reviews found and drove fixes for disjoint blockers. Issue #11 measured force units, torque about the centre of mass, physics cadence, changing CoM lever-arm, and all three Krunch backends on a dedicated server with two clients, recorded as [ADR-0011](docs/decisions/0011-force-torque-cadence-and-backend-policy.md) after independent cross-model review found mapping and gate blockers that were fixed and re-verified by execution. Issue #14 selected spanning-forest connectivity with a bounded rebuild fallback as the power-topology algorithm, proved two incremental engines against a full-rebuild oracle, and recorded instrument-mode visit and persist-size measurements as [ADR-0012](docs/decisions/0012-incremental-power-network-topology.md). Issue #20 landed six ship-local shield regions, deterministic classification against a versioned `ShipFrame`, independent per-region base state, emitter association, persistence, and two-observer spoof refusal, recorded as [ADR-0013](docs/decisions/0013-six-region-shield-classification.md). Issue #12 landed placement-aware thrusters and main engines as registry components, named feasibility reduction, a deterministic bounded control allocator with exact residual accounting, the inertia tensor consumed on the physics view about the centre of mass, one actuator frame per active ship per tick, and fake-adapter motion verification, recorded as [ADR-0014](docs/decisions/0014-placement-aware-propulsion-and-control-allocation.md). Issue #13 landed validated Helm intent, a temporary server-owned control token, assists that feed the same allocator, P1 ingest that consumes actuator generation (R6), kinematics/authority replication with presentation-only interpolation, and fake-adapter asymmetric-damage and power-starvation evidence, recorded as [ADR-0015](docs/decisions/0015-server-authoritative-helm-assists-and-replication.md) after an independent GPT-5.6 Sol review found transfer, lifecycle, R6-timing, and coalescing blockers that were fixed and re-verified by execution. Fake-adapter and unit evidence run on every `./gradlew build`; live dedicated-server two-client Helm motion is a documented absence, the same honesty Issue #12 used. Issue #15 landed the authoritative conduit network on ADR-0012's engine: five power component types with a required link extension, physical discovery rules on `POWER_TOPOLOGY`, component events as the only graph mutation path, breakers mapped onto incident edge flags, validated/rate-limited/causally journaled engineering switch commands, P4 pumping through `PowerTickDriver`, dirty-only power-graph persistence with checksum-framed refusal of corrupt or newer bytes, bounded aggregate-only replication summaries, and a bounded power inspector — proved by oracle-equality system tests, burst/randomized-edit convergence, fake-adapter block-placement/breaker/unload-reload integration, persistence round-trip, projection-disclosure, and inspector tests on every `./gradlew build`; in-game conduit block/item content remains for a later content issue. Issue #16 landed generation, storage, consumers, priorities, and allocation against that published view: a declared-capacity P5 allocator that conserves integer watts, sheds by priority, charges xor discharges storage, attaches actuators by adjacency, degrades on dirty or ownership-invalid topology, accepts SERVER-only same-tick transients, persists stored energy and non-default priorities dirty-only, and writes actuator power fractions before P6 — proved by conservation/property tests, command/rate/authority tests, persistence refusal of corrupt or newer bytes, projection-disclosure, inspector, and fake-adapter adjacent-versus-gapped thruster tests on every `./gradlew build`; heat, overload, and in-game block/item content remain later issues. Issue #17 landed reactor output ceilings, heat, coolant, overload stress, and recoverable cascades on that allocator, recorded as [ADR-0017](docs/decisions/0017-reactor-heat-coolant-overload.md); its roadmap box was left unchecked by the merge that delivered it and is corrected here. **Phase 6 begun.** Issue #18 replaced both of the placeholders the previous two phases left behind — Helm's self-minted control token and power's stub switch predicate — with one authoritative station protocol: namespaced extensible roles, stations bound to ship-local cells with no room or deck model, sessions and control leases owned by an exact `(session, incarnation)` covering acquire/deny/share/transfer/entitled-takeover/timeout/death/disconnect/reconnect/station-removal and the lifecycle fence, ADR-0002 Decision D5's ten validation stages in order with nothing allocated under an unauthenticated claim, stage 7 answered by the Ship API proximity port rather than by any position, Helm and Engineering migrated onto that single path, role-scoped projections with incremental interest, and a bounded audit that links accepted commands to outcomes — recorded as [ADR-0018](docs/decisions/0018-station-sessions-leases-and-the-shared-command-surface.md). Proved by value, protocol, pipeline, integration, replication, inspector, driver, and two-client fake-adapter authority tests on every `./gradlew build`; live dedicated-server two-client station contention is a documented absence, the same honesty Issues #12 and #13 used. Physical consoles, Captain order gameplay, and client packet ingress remain later issues. **Phase 6 complete.** Issue #19 migrated Engineering's five reactor commands onto Issue #18's station protocol, composed that protocol into the live tick loop for the first time (`StationRegistry`, `StationProtocol`, all eight command handlers, `StationTickDriver`'s P2 bind and P3 ingest), and put the first real content into `voidcraft-adapter-fabric`, `voidcraft-adapter-fabric-client`, and `voidcraft-client` — physical Helm and Engineering console blocks with vanilla `ContainerData`/`clickMenuButton` sync, a `BridgeAlertSystem` that derives ship-wide alert severity and per-alert cause purely from real `ThermalAlarmLevel`/reactor-mode/network-overload state, role-gated `HelmStationProjection`/`EngineeringStationProjection`/`BridgeAlertProjection` disclosure, an instrument-only external-view console, and an `AccessibilityConfig` (motion/flash/shake/volume/color-safe-palette/text-alternative) hook — recorded as [ADR-0019](docs/decisions/0019-bridge-stations-alerts-and-external-view.md). Proved by station-integration, gateway, alert-system, and projector tests on every `./gradlew build`; the same live dedicated-server two-client absence Issues #12, #13, and #18 documented applies here too, alongside discrete (not analog) Helm maneuvering, single-reactor Engineering control, and an unpersisted physical station binding, all named in ADR-0019 and the issue's verification README. **Those consoles did not work on real ships, and a later fix says so**: the block entity read its own stored position as a world coordinate, which on a Valkyrien Skies ship is a shipyard coordinate tens of millions of blocks from the hull, so every console bound nothing and opened nothing when right-clicked, silently. [ADR-0026](docs/decisions/0026-placed-block-ship-ownership.md) adds the named placed-block lookup, moves the console's decisions into `voidcraft-application` where they can be tested at all, re-derives the binding each tick so a reload or restart recovers, and names every failure behind `-Dvoidcraft.bridgeDiagnostics=true` — proved by a regression suite that fails against the old implementation and by a live dedicated-server run that places both console blocks on a real ship. **Phase 7 begun.** Issue #21 turned each of the six shield regions into an independent power-backed simulation — recharge demand as same-tick transient reservations on the region's operational emitters over the ADR-0016 allocator's adjacency rule, delivered watts split into base charge and commanded overcharge under exact integer energy and heat identities, deterministic overcharge stress driving protective trips, collapse, recovery, and bounded emitter/relay/console damage intents committed in P8, Engineering `shield.set_allocation` and Tactical `shield.set_overcharge` on the ADR-0018 station pipeline, schema-2 shield persistence with a version-1 migration, role-scoped revision-coalesced replication, and a six-quadrant combat-rate benchmark — recorded as [ADR-0021](docs/decisions/0021-shield-power-overcharge-collapse.md); emitter block content, weapon absorption (Issue #24), and live dedicated-server two-client shield contention remain documented absences. **Phase 7 complete.** Issue #22 gave the ADR-0013 frequency placeholder its real meaning: a fixed 1.0–100.0 GHz design range in exact tenths, deterministic triangle-wave oscillation around a Tactical-commanded target that only advances (and so only replicates) when a server opts into a positive amplitude, a data-driven four-zone match-distance-to-bypass curve reduced by a Tactical-commanded reinforcement level, and a privileged impact resolver that drains a region's actual charge and collapses it through the exact ADR-0021 mechanism on overflow. `shield.set_frequency` and `shield.set_reinforcement` join the ADR-0018 station pipeline; role-scoped replication carries a ship's own frequency detail and a bounded, energy-free impact projection that cannot name an attacker's frequency; `BridgeAlertSystem` now also reads committed shield state (and a real defect — alerts silently skipping shields whenever a ship's reactor system had never been stepped — was found and fixed by the added test, not by review alone); and `ShieldImpactPresentation` ships engine-agnostic, accessibility-gated shake/flash/audio/text/ripple parameters — recorded as [ADR-0022](docs/decisions/0022-shield-frequency-warfare-and-impact-feedback.md). Its presentation half then landed and closed two of its own recorded absences, as [ADR-0023](docs/decisions/0023-client-shield-impact-presentation.md): a committed impact now carries a ship-local face anchor clamped against the same field geometry the classifier used; `voidcraft-adapter-vs-client` is populated for the first time with the client render-transform lookup and the ship-local-to-world ripple geometry, so an effect stays welded to a moving, rotating hull; one 47-byte `voidcraft:shield_impact` event per visible hit reaches nearby clients carrying no frequency, energy, bypass, or `ShipKey`; a bounded client store keyed on `(ship, region)` coalesces repeat hits without restarting them and caps work at six effects per ship and twenty-four in total; the colour accessibility channel Issue #22 named exists at last as an Okabe–Ito ramp that separates by luminance as well as hue, and the Issue #19 console border now pulses in it; the HUD, the impact audio, and `BridgeViewportScreen` all show the same committed severity; and `/voidcraftdev shield hit` now resolves energy as well as classifying, so one in-game command exercises the whole path. Weapon integration (Issues #24/#25) calling the resolver for real and sensor-discovered attacker frequency (Issue #35) remain documented absences, as do world-camera shake and — the largest one — any visual or live two-client verification, because this repository environment is headless. **Phase 12 architecture proposed, not yet accepted.** Issue #37 chose the world topology every later space issue builds on, recorded as [ADR-0025](docs/decisions/0025-space-dimension-sectors-celestial-registry-and-transitions.md): one space dimension partitioned into a fixed, symmetric, integer sector lattice — chosen over per-system dimensions because ADR-0001 found no approved Valkyrien Skies teleport contract, so every departure would have been unimplementable — with an envelope of ±6,500,000 m held to a measured under-2 nm round-trip bound; a celestial registry in exact `long` metres over a ~423 light-year volume, whose orbits are integer elements evaluated as a pure `StrictMath` function so celestial simulation costs nothing per tick and a reconnecting client agrees with the server without being told; per-observer interest bounded by a capped sector neighbourhood and disclosed to clients as directions and angular sizes carrying neither a registry coordinate nor a distance, so no vertex is ever emitted at a magnitude a `float` cannot hold and a client cannot reconstruct a position from what it is sent; a three-stage sector transition that is idempotent per stage, roll-forward-only after commit, and recovered from a persisted record on every boot; and schema-2 `space.dat` with a version-1 migration, a lattice-mismatch refusal, and a refusal for every way the bytes can be wrong. Proved by 184 cases across model, domain, persistence, replication, and a fake-adapter prototype, all on every `./gradlew build`. Two independent same-family reviews with deliberately different briefs found **disjoint** blocker sets — one arithmetic and state-machine bugs (a non-idempotent restore that leaked a chunk-ticketed sector for ever, a ship-keyed index that dropped a live transition, a commit that resurrected an unloaded hull, a stale-sky coalescing key, the `(long)(x + 0.5)` rounding defect), one false claims and dead surface (a published benchmark figure that did not reproduce, two enum values nothing could produce, a quarantine that the next save would have deleted, and a projection whose distance field made its own no-coordinates guarantee false) — and all were fixed and re-verified by execution. **The roadmap box stays unchecked**: acceptance criterion 6 is only partly met, because this environment is headless — the prototype repositions a hull rather than flying it, its two observers are server-side positions rather than connected clients, and render and network behaviour are unmeasured. **No hull can change sector on the qualified engine** — `ShipRelocationPort.unsupported()` is what a Valkyrien Skies adapter would bind, the same shape as ADR-0008's split/merge fail-safe — no chunk ticket is taken, and nothing outside these packages constructs any of it yet; Issue #38 is the consumer. |
| Next milestone | Implement authoritative block/component damage, explosions, and topology events (Issue #24) |
| Blocking dependencies | **No reference server is registered, so every absolute benchmark gate is blocked on infrastructure.** The tick reserve ADR-0003's budgets assume is now measured — about 1 ms of a 50 ms tick on an idle four-vCPU server ([ADR-0005](docs/decisions/0005-vs-runtime-lifecycle-and-backend-support-policy.md)) — but that is one host, not the reference hardware. Force units, cadence, and the wrench-to-engine mapping are measured ([ADR-0011](docs/decisions/0011-force-torque-cadence-and-backend-policy.md)): wrenches are newtons, `PhysTickEvent.delta` is seconds at 60 Hz, and `applyModelForce` at the centre of mass plus `applyModelTorque` agrees with a force at a point. The inertia tensor is now consumed on `ShipKinematics` about the centre of mass on model axes ([ADR-0014](docs/decisions/0014-placement-aware-propulsion-and-control-allocation.md)); that reference point is inferred from ADR-0011 D2 rather than measured, and the falsifying `τ = I·α` experiment is queued for the next live dedicated-server run. Sleep was not observed on the Issue #11 fixture; server unload and identity-level split events remain documented Valkyrien Skies 2.4.11 absences rather than measured successes. Scaled ships are quarantined pending an issue that measures them; and Windows, macOS, and AArch64 remain unqualified because no run has happened on them. ADR-0002's boundary grammar has `signature-forbid` with no `signature-permit`, so no module can implement a Valkyrien Skies SPI whose methods name engine types; no adapter has needed such an implementation yet, but a future one may. **Valkyrien Skies 2.4.11 still emits no identity-level split or merge event** (ADR-0005 O5), so Issue #8's `RECONCILING`-deadline fail-safe has no live trigger. Issue #10 delivered the bounded ownership-migration consumer and proved it against fake split/merge fixtures without inventing an engine signal; Issues #27 and #28 remain the expected connectivity and damage-side trigger work |
| Suggested next issue | [#24 - Implement authoritative bounded block/component damage, explosions, and topology-dirty events](https://github.com/CrazyMan28/voidcraft-prime/issues/24) |
| Suggested model | **Claude Fable 5**; fallback **GPT-5.6 Sol** |

### Planning/bootstrap completion

- [x] Canonical vision and design pillars recorded.
- [x] Draft architecture, technology, networking, and performance plans recorded.
- [x] GitHub milestones, labels, 50 issues, and native dependencies configured.
- [x] Planning-only repository initialized with agent and issue workflow guidance.
- [x] Two repository-scoped self-hosted runners registered and the planning integrity workflow verified.
- [x] Phase 0 research decisions validated through executable issues.
- [x] Reproducible Fabric/Valkyrien Skies build, CI, formatting/lint/architecture/coverage gates, dependency locking and checksum verification, and contributor documentation established (Issue #4).
- [x] Self-hosted runner pool hardened: each Voidcraft listener runs as a dedicated unprivileged identity that cannot read another repository's runner credentials, and no job holds a secret (Issue #4).
- [ ] Any gameplay implementation begun.

## Vision

Voidcraft Prime turns Minecraft into a deeply simulated multiplayer starship game. A vessel is an actual moving, multi-deck, block-built place: bridge, engineering, reactors, conduits, shield rooms, weapons, corridors, quarters, cargo bays, hangars, maintenance spaces, and damaged compartments all occupy real ship-local positions.

The defining experience is causal simulation. A torpedo can strike a directional shield, penetrate armor, remove hull blocks, open a compartment to vacuum, sever a conduit, depower a maneuvering thruster, change the ship's force/torque envelope, trigger localized alarms, and send the crew to repair the physical damage. The bridge, exterior effects, audio, and consoles communicate that actual chain—not an unrelated animation over a global health number.

The long-term target is a mega-scale vessel operated by a coordinated human crew, a mixture of humans and NPCs, or a single player with automation. Enemy ships use the same simulation framework and suffer the same physical failures.

## Design pillars

1. **The ship is a place.** Players physically move between rooms, decks, machinery, damage, and repair sites.
2. **Systems connect.** Propulsion, power, heat, atmosphere, shields, weapons, sensors, damage, navigation, bridge state, and crew tasks exchange explicit state and events.
3. **Damage has physical consequences.** Hull and components fail at real locations; topology changes drive downstream effects.
4. **Ship-local space matters.** Position, orientation, center of mass, hit direction, subsystem location, and force application are first-class.
5. **The server is authoritative.** Clients present and predict but never decide critical outcomes.
6. **Performance is a feature.** Work scales with changed, active, or relevant state—not every block every tick.
7. **Feedback tells the truth.** Light, sound, shake, particles, consoles, alarms, and viewscreens are projections of simulation state.
8. **Failure is understandable.** State changes retain causal provenance so players and developers can answer “why did this fail?”
9. **Crew share one reality.** Humans, automation, NPC crew, and enemy command logic use the same ship capabilities and rules.
10. **Build extensible boundaries, then testable slices.** Preserve the vision without speculative machinery that has no near-term consumer.

## Architecture principles

### Valkyrien Skies is a foundation, not the gameplay architecture

Valkyrien Skies 2 is planned to own moving block structures, transforms, rigid-body state, collision, mass/center-of-mass data where reliable, and physics integration. Voidcraft owns starship semantics: propulsion components and control allocation, power, heat, coolant, atmosphere, shields, weapons, physical damage, sensors, targeting, bridge operations, crew, space, planets, navigation, warp, and AI.

Gameplay depends on a Voidcraft-owned Ship API. VS-specific discovery, attachment, transform, block access, and force calls remain in an adapter. Direct VS types must not leak into domain systems merely for convenience.

```text
Weapons ───────┐
Shields ───────┤
Atmosphere ────┤
Power ─────────┼── Voidcraft Ship API ── VS adapter ── Valkyrien Skies
Thrusters ─────┤
Sensors ───────┤
Navigation ────┤
Warp ──────────┘
```

### Authoritative simulation and bounded replication

The logical server owns hits, damage, shield state, power, atmosphere, inventories, component condition, navigation transitions, and AI decisions. Clients receive snapshots, events, and dirty deltas scoped by relevance; interpolation and limited prediction may improve feel, but reconciliation preserves server truth. Whole-ship state is never broadcast every tick.

### Derived topology rather than repeated block scans

Minecraft blocks are the authored source for structure, rooms, conduits, components, and damage. Runtime simulation primarily uses indexed components and smaller graphs. Seal- or network-affecting mutations mark localized regions dirty; bounded jobs rebuild only affected topology and safely publish results back to the server thread.

### Causal state pipeline

Commands are validated, systems simulate in a documented order, authoritative changes are journaled with causes, dependent graphs are invalidated, and presentation events are derived from committed outcomes. Random effects may add variation in presentation but cannot claim damage or failure that did not occur.

## Complete feature map

### Moving ship and physics foundation

- [ ] Stable ship identity across assembly, unload/reload, save/restart, reconnect, split/merge, and future migration.
- [ ] Explicit world-space, ship-space, block-space, physics-space, and render-space conversions with precision tests.
- [ ] Voidcraft Ship API for transforms, block access, lifecycle, spatial queries, rigid-body state, and force application.
- [ ] Isolated VS adapter plus fake/test adapter and automated boundary enforcement.
- [x] Evaluated physics backend behavior, native dedicated-server support, splitting/connectivity behavior, and error recovery.

### Propulsion and handling

- [x] Thrusters with ship-local position, orientation, thrust, health, power availability, and control state.
- [x] Force-at-position produces physically meaningful torque around changing center of mass.
- [x] Main engines, maneuvering thrusters, spinal/forward alignment constraints, and component damage share one model.
- [x] Control allocation distributes desired linear/angular acceleration across currently available actuators.
- [ ] Configurable damping and flight assists improve playability without hiding physical actuator loss.
- [x] Destroying one side's thrusters changes the real force/torque envelope and requires compensation.

### Components, topology, and failure provenance

- [x] Stable component IDs, type/capability registry, position/orientation, health, ownership, versioned persistence, and spatial index.
- [x] Incremental discovery/removal and topology-dirty events on assembly, block change, damage, split, merge, and repair.
- [ ] Causal journal connects commands, hits, component failures, topology changes, alerts, and presentation.
- [ ] Debug inspection explains current state, upstream dependencies, degraded paths, and the cause of failure.

### Physical power, reactor, heat, and coolant

- [ ] Main reactor/warp core, auxiliary generation, batteries, and capacitors expose real generation and storage.
- [x] Physical conduits form capacity-limited, incrementally maintained networks with breakers, isolation, and alternate routes.
- [ ] Consumers include propulsion, shields, weapons, life support, sensors, navigation, computers, doors, lighting, and repair systems.
- [x] Engineering allocates priorities, sheds load, reroutes around damage, isolates faults, and restores paths.
- [ ] Weapons and shields create transient loads; conduits and relays can overload.
- [ ] Reactor output, requested load, heat, coolant loops/flushes, damaged relays, emergency shutdown, and recoverable cascading failures create gameplay.

### Bridge and crew stations

- [x] Physical bridge supports Helm and Engineering; Tactical, Science/Sensors, Captain, and Communications remain later issues.
- [x] Station sessions, permissions, control leases, disconnect recovery, and validated commands support multiplayer crews.
- [x] Helm controls thrust and heading through nine discrete maneuver presets; velocity matching, orbit, navigation, and warp engagement remain later issues.
- [ ] Tactical controls weapons, locks, subsystem targeting, shield reinforcement, frequencies, guided weapons, and defenses.
- [x] Engineering controls one reactor's mode/target and coolant flush; multi-reactor selection, conduit isolation UI, and repair reports remain later issues.
- [ ] Science controls scans, knowledge, subsystem/frequency discovery, planetary/anomaly analysis, and EWAR.
- [ ] Captain receives operational overview, alerts, orders, and tactical context without bypassing station authority.
- [x] Bridge viewport shows an instrument-only external velocity/attitude display; a rendered exterior camera and target/planet/ship overlays remain a later issue.
- [x] Alert lighting (console light emission and border pulse) and text-alternative status derive from actual thermal/power/network state, with a colour-blind-safe alert ramp; bounded HUD/viewscreen shake and impact audio arrive with Issue #22's shield feedback, while world-camera shake, flicker, sparks, and console degradation presentation remain later issues.

### Six-quadrant shields and frequency warfare

- [x] Forward, Aft, Port, Starboard, Dorsal, and Ventral regions are selected from hit direction in ship-local space.
- [x] Each quadrant independently tracks capacity, recharge, power, emitter health, heat, overload, collapse, and frequency (a real, deterministically oscillating value as of Issue #22, commanded through Tactical's `shield.set_frequency`).
- [x] Crew can reroute power and temporarily overcharge a region beyond nominal capacity at physical risk.
- [ ] Overcharge can overheat relays, damage emitters/consoles, cause sparks/fires/explosions, and fail locally.
- [ ] Sensors estimate an opponent's changing frequency; Tactical modulates weapon frequency (Tactical modulates defensive shield frequency and reinforcement as of Issue #22; weapon frequency and sensor-discovered attacker frequency remain Issues #25 and #35).
- [x] A configurable match curve may bypass approximately 50% on an excellent match; that value remains balance data, not architecture.
- [x] Exterior shield regions become visible on impact with intensity/ripples/collapse appropriate to the real hit (localized hull-hugging ripples on the struck region only — never a whole-ship bubble — anchored in ship-local space and drawn through the Valkyrien Skies render transform, as of Issue #22's presentation half; no visual verification has been possible in a headless environment).
- [x] Viewscreens/windows and interior feedback show the same authoritative impact and penetration outcome (screen flash, bounded HUD/viewscreen shake, impact audio, and an always-present text status, all from the same committed severity; penetration itself remains Issue #24's outcome to report).

### Weapons, targeting, and physical damage

- [ ] Shared authoritative pipeline: weapon/projectile → shield → bypass/absorption → armor/material → penetration → block/component damage → secondary effects → topology consequences.
- [ ] Beam/phaser and spinal weapons integrate aiming, frequency, power, heat, and local physical effects.
- [ ] Torpedoes and missiles integrate ammunition, locks, guidance, sensor quality, EWAR, and point-defense interception.
- [ ] Material and armor response supports bounded penetration and explosion behavior rather than a global hull-health shortcut.
- [ ] Physical hull blocks and internal components can be damaged or destroyed with safe mutation budgets and protection hooks.
- [ ] Sensors gate discovery and accuracy for targeting engines, warp, emitters, arrays, sensors, reactor systems, maneuvering thrusters, and other components.
- [ ] Ship splits/merges and ownership migration preserve or deliberately reconcile identities, networks, compartments, and authoritative effects.

### Atmosphere and decompression

- [ ] Minecraft blocks determine sealed compartments, doors, bulkheads, leaks, breaches, and vacuum connections.
- [ ] Incremental compartment/connection topology replaces per-tick air-block flood fills.
- [ ] Pressure, oxygen/atmospheric state, life support, and bounded inter-compartment/vacuum flows are simulated on the graph.
- [ ] Breaches and opened connections depressurize the correct physical region.
- [ ] Entities, items, and crew experience bounded forces toward breaches.
- [ ] Powered/configurable emergency bulkheads respond to real topology and pressure events.
- [ ] Diagnostics visualize topology and explain pressure changes; replication sends relevant deltas rather than full room state.
- [ ] Voidcraft atmosphere does not depend on VS's evolving air-pocket/connectivity implementation.

### Damage control and repair

- [ ] Fires, coolant leaks, secondary hazards, localized alarms, and damage tasks derive from causal system state.
- [ ] Players physically seal breaches, replace conduits, repair components/consoles, extinguish fires, restore atmosphere, and deploy temporary emergency connections.
- [ ] Damage-control workflows prioritize consequences and sometimes require leaving the bridge.
- [ ] Repair tools obey materials, access, reachability, server authority, and protection rules.
- [ ] Repair drones can later execute the same task/action interfaces rather than receive magical repairs.

### Sensors, targeting, and electronic warfare

- [ ] Information is per observer/contact and has confidence, scan depth, update rate, decay, and disclosure rules.
- [ ] Basic scans reveal position, velocity, and rough size; deeper scans reveal shields, weapons, engines, subsystems, frequencies, cargo/internal data where allowed, and weaknesses.
- [ ] The server never sends undiscovered authoritative enemy state to an unentitled client.
- [ ] Target-lock quality and guidance depend on sensor knowledge rather than perfect global information.
- [ ] EWAR can degrade scans/locks, disrupt missile guidance, and later support carefully bounded spoofing.

### Space environments

- [ ] Space has an explicit dimension/origin/coordinate-scale strategy compatible with VS and multiplayer.
- [ ] Data-driven celestial registry represents stars, systems, planets, moons, orbits, stations, and routes.
- [ ] Initial environments include stars, asteroids, stations, derelicts, anomalies, and other vessels; nebulae and factions can extend the model.
- [ ] Rendering, chunk activity, hazards, and interest management work at space scale rather than treating space as an empty black room.

### Planets and orbit

- [ ] From space, planets provide convincing scale, rotation, atmosphere, cloud layers, rings, moons, day/night, and data-driven surface identity.
- [ ] Categories support Terran, Desert, Frozen, Volcanic, Oceanic, Barren, Irradiated, Gas Giant, moons, and unusual worlds.
- [ ] Practical first path: space → upper orbit → low orbit → atmospheric transition → surface world/dimension.
- [ ] Transitions are authoritative, save/reconnect-safe, and preserve a future path toward more seamless or spherical techniques.
- [ ] City lights, storms/weather, and fully spherical voxel terrain remain research extensions rather than version-one requirements.

### Galaxy navigation and warp

- [ ] Destination hierarchy: Galaxy → Region/Sector → Star System → Planet/Moon → Orbit → Surface Target.
- [ ] Helm map exposes distance, travel time, warp/power requirement, hazards, security/faction context, anomalies, and obstacles when known.
- [ ] Route calculation uses data-driven celestial relationships and sensor/navigation knowledge.
- [ ] Warp is a state machine distinct from ordinary thruster physics and checks core power, route validity, ship condition, and synchronized crew state.
- [ ] Transit, abort, arrival, failure recovery, hazards, and future interdiction have extension points without pretending to simulate relativity.

### NPC crew, automation, and enemy ships

- [ ] Human and AI operators share role, station, command, task, permission, and capability interfaces.
- [ ] NPCs understand assigned role, ship state, emergencies, priority, equipment, reachability, and physical moving-ship pathfinding.
- [ ] Engineering/damage-control NPCs travel to real failures and repair them only when reachable and equipped.
- [ ] Solo automation provides bounded assistance; coordinated human crews retain information and response advantages.
- [ ] Enemy command logic uses normal navigation, power, shields, weapons, sensors, repair, and escape commands.
- [ ] Enemy ships experience disabled engines, local shield failure, weapon loss, breaches, decompression, and reactor failures rather than a separate global-health model.

### Multiplayer, persistence, and scale

- [ ] Events, dirty deltas, interest management, rate limits, sequencing, snapshots/resync, and interpolation replace whole-ship tick broadcasts.
- [ ] Command validation, permissions, range/context checks, replay protection, abuse limits, and observability protect authority.
- [ ] Saves are versioned, transactional where needed, migration-tested, and resilient to unload/reload, restart, reconnect, split, cross-dimension transfer, and partial failure.
- [ ] Representative small, large, mega, multi-ship, and end-to-end combat fixtures drive benchmarks and regression budgets.
- [ ] Expensive topology work is bounded and may use safe immutable snapshots asynchronously, with stale-result rejection and server-thread publication.
- [ ] Long-running soak, reconnect, failure injection, and multiplayer battle tests precede release claims.

## Milestones and progress

The original Phase 3/4 order is intentionally reversed: the core component framework must exist before thrusters can have stable identity, persistence, health, power, and spatial placement. Performance and networking also begin in Phase 0 and remain acceptance gates throughout; Phase 17 is hardening, not their first appearance.

### Phase 0 — Research & architecture

- [x] [#1 Pin the supported toolchain and physics-backend matrix](https://github.com/CrazyMan28/voidcraft-prime/issues/1)
- [x] [#2 Approve system architecture, authority, tick phases, and causal event flow](https://github.com/CrazyMan28/voidcraft-prime/issues/2)
- [x] [#3 Define scale tiers, budgets, fixtures, replication contract, and profiling policy](https://github.com/CrazyMan28/voidcraft-prime/issues/3)

### Phase 1 — Fabric/Valkyrien Skies bootstrap

- [x] [#4 Create the reproducible Fabric/VS development and CI baseline](https://github.com/CrazyMan28/voidcraft-prime/issues/4)
- [x] [#5 Prove client, dedicated-server, persistence, reconnect, splitting, and backend smoke scenarios](https://github.com/CrazyMan28/voidcraft-prime/issues/5)

### Phase 2 — Voidcraft Ship API

- [x] [#6 Specify the Voidcraft Ship API and coordinate model](https://github.com/CrazyMan28/voidcraft-prime/issues/6)
- [x] [#7 Implement isolated VS and fake adapters with contract enforcement](https://github.com/CrazyMan28/voidcraft-prime/issues/7)
- [x] [#8 Implement stable ship identity and versioned persistence](https://github.com/CrazyMan28/voidcraft-prime/issues/8)

### Phase 3 — Core ship-component framework

- [x] [#9 Implement component identity, capability, health, persistence, and spatial query](https://github.com/CrazyMan28/voidcraft-prime/issues/9)
- [x] [#10 Implement incremental discovery, invalidation, causal telemetry, and inspection](https://github.com/CrazyMan28/voidcraft-prime/issues/10)

### Phase 4 — Thrusters and flight integration

- [x] [#11 Verify force/torque, coordinate frames, center of mass, and backend behavior](https://github.com/CrazyMan28/voidcraft-prime/issues/11)
- [x] [#12 Implement placement-aware thrusters and constrained control allocation](https://github.com/CrazyMan28/voidcraft-prime/issues/12)
- [x] [#13 Implement server-authoritative helm, assists, replication, and asymmetric-damage handling](https://github.com/CrazyMan28/voidcraft-prime/issues/13)

### Phase 5 — Power, reactor, heat, and coolant

- [x] [#14 Research and benchmark incremental power-network topology](https://github.com/CrazyMan28/voidcraft-prime/issues/14)
- [x] [#15 Implement conduits, capacity, routing, breakers, isolation, and local rebuilds](https://github.com/CrazyMan28/voidcraft-prime/issues/15)
- [x] [#16 Implement generation, storage, consumers, priorities, and allocation](https://github.com/CrazyMan28/voidcraft-prime/issues/16)
- [x] [#17 Implement reactor output, heat, coolant, overload, and recoverable cascades](https://github.com/CrazyMan28/voidcraft-prime/issues/17)

### Phase 6 — Basic bridge and crew stations

- [x] [#18 Implement station command, permission, and control-lease protocol](https://github.com/CrazyMan28/voidcraft-prime/issues/18)
- [x] [#19 Deliver a physical Helm/Engineering vertical slice with real alerts and external view](https://github.com/CrazyMan28/voidcraft-prime/issues/19)

### Phase 7 — Six-quadrant shields

- [x] [#20 Implement local-space quadrant selection and shield state](https://github.com/CrazyMan28/voidcraft-prime/issues/20)
- [x] [#21 Implement allocation, emitters, heat, overcharge, collapse, and physical failures](https://github.com/CrazyMan28/voidcraft-prime/issues/21)
- [x] [#22 Implement frequency warfare and actual-state shield/bridge feedback](https://github.com/CrazyMan28/voidcraft-prime/issues/22)

### Phase 8 — Weapons and physical damage

- [x] [#23 Approve the physical damage pipeline, material model, mutation budgets, and split behavior](https://github.com/CrazyMan28/voidcraft-prime/issues/23)
- [ ] [#24 Implement authoritative block/component damage, explosions, and topology events](https://github.com/CrazyMan28/voidcraft-prime/issues/24)
- [ ] [#25 Implement beam and spinal weapons with power, heat, shields, and targeting](https://github.com/CrazyMan28/voidcraft-prime/issues/25)
- [ ] [#26 Implement guided weapons, ammunition, locks, guidance, and point defense](https://github.com/CrazyMan28/voidcraft-prime/issues/26)

### Phase 9 — Atmosphere and decompression

- [ ] [#27 Select an incremental compartment topology and safe async/versioning strategy](https://github.com/CrazyMan28/voidcraft-prime/issues/27)
- [ ] [#28 Implement compartment/connection topology, seals, doors, bulkheads, and vacuum](https://github.com/CrazyMan28/voidcraft-prime/issues/28)
- [ ] [#29 Implement pressure, oxygen, flow, life support, conservation, and persistence](https://github.com/CrazyMan28/voidcraft-prime/issues/29)
- [ ] [#30 Implement decompression effects, leaks, and automatic bulkhead behavior](https://github.com/CrazyMan28/voidcraft-prime/issues/30)
- [ ] [#31 Pass the end-to-end torpedo-to-breach-to-system-failure vertical slice](https://github.com/CrazyMan28/voidcraft-prime/issues/31)

### Phase 10 — Damage control and repair

- [ ] [#32 Implement fires, secondary hazards, localized alarms, and causal repair tasks](https://github.com/CrazyMan28/voidcraft-prime/issues/32)
- [ ] [#33 Implement physical repairs for hull, conduits, components, coolant, consoles, and emergency cabling](https://github.com/CrazyMan28/voidcraft-prime/issues/33)

### Phase 11 — Sensors, targeting, and EWAR

- [ ] [#34 Define authoritative per-observer contacts, scan depth, confidence, and disclosure](https://github.com/CrazyMan28/voidcraft-prime/issues/34)
- [ ] [#35 Implement scanning and physically discovered subsystem/frequency targeting](https://github.com/CrazyMan28/voidcraft-prime/issues/35)
- [ ] [#36 Implement locks, guidance quality, EWAR degradation, and spoofing hooks](https://github.com/CrazyMan28/voidcraft-prime/issues/36)

### Phase 12 — Space environment

- [ ] [#37 Approve space dimension, origin/scale, celestial, chunk, and VS boundary architecture](https://github.com/CrazyMan28/voidcraft-prime/issues/37)
- [ ] [#38 Implement the data-driven space environment and LOD/interest framework](https://github.com/CrazyMan28/voidcraft-prime/issues/38)

### Phase 13 — Planets and orbit

- [ ] [#39 Approve and prototype the planet/orbit/surface transition architecture](https://github.com/CrazyMan28/voidcraft-prime/issues/39)
- [ ] [#40 Implement data-driven planet categories, visuals, rotation, atmosphere, clouds, rings, moons, and day/night](https://github.com/CrazyMan28/voidcraft-prime/issues/40)
- [ ] [#41 Implement authoritative orbit-to-surface handoff, persistence, reconnect, and recovery](https://github.com/CrazyMan28/voidcraft-prime/issues/41)

### Phase 14 — Navigation and warp

- [ ] [#42 Implement galaxy-to-surface destination data, routes, and Helm navigation](https://github.com/CrazyMan28/voidcraft-prime/issues/42)
- [ ] [#43 Implement the warp state machine, transit, abort, arrival, power/condition checks, and hazard hooks](https://github.com/CrazyMan28/voidcraft-prime/issues/43)

### Phase 15 — NPC crew and solo automation

- [ ] [#44 Implement shared role, task, action, station, priority, and permission framework](https://github.com/CrazyMan28/voidcraft-prime/issues/44)
- [ ] [#45 Implement moving-ship pathfinding and an Engineering/Damage-Control NPC vertical slice](https://github.com/CrazyMan28/voidcraft-prime/issues/45)

### Phase 16 — Enemy ship AI

- [ ] [#46 Implement enemy command through normal navigation, power, shields, weapons, sensors, and repair APIs](https://github.com/CrazyMan28/voidcraft-prime/issues/46)
- [ ] [#47 Implement combat decisions and multi-ship fairness, observability, and performance validation](https://github.com/CrazyMan28/voidcraft-prime/issues/47)

### Phase 17 — Mega-scale performance, networking, and polish

- [ ] [#48 Profile and optimize agreed mega-scale/multi-ship fixtures with regression budgets](https://github.com/CrazyMan28/voidcraft-prime/issues/48)
- [ ] [#49 Harden replication, interest, dirty deltas, rate limits, resync, reconnect, abuse, and soak behavior](https://github.com/CrazyMan28/voidcraft-prime/issues/49)
- [ ] [#50 Complete release-readiness, migration, compatibility, diagnostics, accessibility, actual-state feedback, and documentation](https://github.com/CrazyMan28/voidcraft-prime/issues/50)

## Cross-cutting gates

- **G0 — Architecture ready:** **Passed.** Issues #1–#3 established versions, authority/threading, budgets, and measurement, each with archived executable evidence and independent cross-model review. No gameplay implementation may bypass this gate.
- **G1 — Engine boundary proven:** Issues #5–#8 prove dedicated-server behavior, the Ship API, adapter isolation, and persistence.
- **G2 — Physical ship baseline:** Issues #10, #13, and #17 prove component damage and power availability alter actual physical handling.
- **G3 — Core vertical slice:** Issue #31 proves the defining chain from weapon impact through shields, hull, topology, power, propulsion, atmosphere, and bridge feedback.
- **G4 — Simulated opponents:** Issue #47 proves human, NPC, and enemy control operate the same systems.
- **G5 — Release scale:** Issues #48–#50 harden scale and readiness using budgets that existed from Phase 0.

## Major decisions

| ID | Decision | Status |
|---|---|---|
| D-001 | Use Minecraft 1.20.1, Java 17, Fabric Loader 0.17.2, Fabric API 0.92.6+1.20.1, Mojang mappings, Fabric Loom 1.10.5, Gradle 8.12, VS 2.4.11, and VS Core 1.1.0+cf208d8b56. Keep Classic, PhysX, and Jolt unranked; Issues #5 and #11 measured them and selected none. See [ADR-0001](docs/decisions/0001-toolchain-vs-physics-baseline.md), [ADR-0005](docs/decisions/0005-vs-runtime-lifecycle-and-backend-support-policy.md), and [ADR-0011](docs/decisions/0011-force-torque-cadence-and-backend-policy.md). | Accepted by Issue #1 |
| D-002 | Gameplay depends on a Voidcraft-owned Ship API; VS code is isolated in an adapter. | Accepted principle |
| D-003 | Critical gameplay is server authoritative; replication is relevance-scoped events/deltas/snapshots. | Accepted principle |
| D-004 | Power and atmosphere simulate cached graphs with dirty/localized topology work, never full block scans every tick. | Accepted principle |
| D-005 | Presentation consumes causal authoritative state; disconnected fake damage feedback is prohibited. | Accepted principle |
| D-006 | Human, automation, NPC, and enemy operators share ship commands/capabilities. | Accepted principle |
| D-007 | Qualify Linux x86-64/JDK 17 only; support all three Krunch backends there without ranking them; keep the conservative Loader/API pair as the baseline and treat the upgrade candidate as runtime-qualified; do not build on a VS server-side unload, and verify the backend that is actually running. See [ADR-0005](docs/decisions/0005-vs-runtime-lifecycle-and-backend-support-policy.md). | Accepted by Issue #5 |
| D-007 | Normal flight and warp are separate execution models joined by navigation, power, condition, and transition contracts. | Accepted principle |
| D-008 | Version one does not require spherical voxel planets; staged orbit/atmosphere/surface worlds preserve future evolution. | Accepted principle |
| D-009 | Voidcraft owns atmosphere topology and does not build on VS's evolving air-pocket/connectivity feature. | Accepted principle |
| D-010 | Core components precede thrusters (original Phases 3 and 4 swapped) to prevent disposable identity/persistence machinery. | Accepted roadmap change |
| D-011 | Performance and networking are requirements in every phase; Phase 17 is integrated hardening. | Accepted roadmap change |
| D-013 | Four scale tiers built from three ship classes (S 4×patrol, L 2×capital+4×patrol, M 1×mega+2×capital+4×patrol, Fleet 4×capital+12×patrol) with declared component, compartment, entity, observer, and active-system counts; five hardware profiles of which exactly one may assert that a budget was met; per-ADR-0002-phase tick budgets whose totals may never exceed half the 50 ms tick, leaving at least 25 ms for Minecraft, Valkyrien Skies, and I/O; allocation, retained-heap, GC, queue, journal, network, late-join, resync, save, load, and soak budgets by tier; six replication stream classes of which lifecycle snapshots and causal events may neither coalesce nor drop; deterministic versioned fixtures with six canonical workloads, each declaring whether the budgets absorb it; a 53-field profiling report that is refused if incomplete; nearest-rank percentiles with bounded sample retention; and regression thresholds under which any change to the correctness checksum fails however favourable the timings. See [ADR-0003](docs/decisions/0003-scale-tiers-budgets-fixtures-replication-profiling.md). | **Accepted** - ADR-0003 revision 3, approved by independent review D on Issue #3 after reviews B and C each rejected an earlier revision |
| D-014 | Licence selection stays deferred with binding constraints rather than being chosen under no time pressure: the repository is private, `fabric.mod.json` declares `ARR`, no job may publish the jar to any distribution channel, no dependency may narrow the choice without an issue that states its licence, and contributions are limited to the owner and project agents. Valkyrien Skies is LGPL-3.0 and is depended on rather than bundled, which is the constraint a future issue must analyse. See [ADR-0004](docs/decisions/0004-licensing-and-contribution-terms.md). | Accepted by Issue #4 |
| D-015 | Two complementary architecture gates rather than one: the ADR-0002 source scan runs as a fast lint with `file:line` errors, and a new bytecode gate over compiled classes is authoritative, because a source rule provably cannot see a reference the compiler emits from a `var`-inferred type. Both read the same committed rules file, and a seeded experiment proves the source scan passes while the bytecode gate fails on exactly that case. | Accepted by Issue #4 |
| D-016 | Each Voidcraft self-hosted runner listener runs as a dedicated unprivileged system identity instead of the shared `ubuntu` account that all nine listeners on the VM previously used, closing a cross-repository exposure in which a Voidcraft job could read another repository's runner OAuth credentials. The boundary is a POSIX user boundary, not a sandbox, so no job may hold a build, publish, or deployment secret. See [`docs/RUNNERS.md`](docs/RUNNERS.md). | Accepted by Issue #4 |
| D-017 | The Voidcraft Ship API is an approved signature set rather than a set of conceptual names: identity is a `ShipKey`, a reference is an epoch-stamped `ShipHandle`, and a stale one is refused instead of silently addressing its replacement; five coordinate spaces with typed point and vector families in which render space deliberately has no server-side type; an anchored transform with published round-trip tolerances and a scaled ship quarantined rather than approximated; immutable kinematic snapshots on the game thread only, with the inertia tensor recorded on `PhysicsForceSnapshot` by ADR-0011 rather than on `MassProperties`; bounded block reads and one atomic mutation plan committed in phase P8 alone; one net wrench per ship per tick on ship axes; a proximity port that answers a question and never returns a position; and a fault taxonomy in which recoverable faults are returned and caller defects are thrown. Stage 8 command freshness is specified but not switched on, and the operator command-kind surface is delegated — both are deliberate narrowings of ADR-0002's inherited-work list and are recorded as such. See [ADR-0006](docs/decisions/0006-ship-api-coordinate-lifecycle-and-error-model.md). | **Accepted** by Issue #6 on two independent reviews, which between them ran eleven mutations, returned six blocking findings, and re-verified every fix by execution. ADR-0002 D8's cross-model review did not happen; the owner's standing bar is that independent review by a separate context suffices, with cross-model review on request, and D8's own text would need a superseding record to match |
| D-018 | The Ship API's two adapters are held to **one** executable contract rather than to two suites written separately, because the interesting cases are the refusals and nobody writes the same refusal twice: 45 checks take a backend and return a report, the fake executes every row on every build with nothing skipped, and a capability a backend genuinely cannot supply is reported as skipped with its reason rather than passing quietly. The physics bridge's lifecycle fence is one atomic swap of a whole incarnation, so a listener still holding the previous one writes into a ring nothing drains ΓÇö epoch rejection expressed as ownership rather than as a comparison somebody has to remember. The result ring is Vyukov's bounded queue because ADR-0002 asks both for per-slot sequence publication and for the producer to drop the oldest frame, which a single-producer ring cannot do without racing its consumer. The fake's chunk claim is deliberately larger than its blocks, which is the only reason ADR-0006 D6's claim-is-not-occupancy rule is observable at all. See [ADR-0007](docs/decisions/0007-ship-api-adapters-bridge-and-conformance.md). | **Proposed** by Issue #7, and proved by execution on both halves: the fake on every build, the live adapter inside a dedicated server against a real assembled ship. The live run is what found that the locator was querying the wrong coordinate space, that the fake was more permissive than the engine, and that `getShipAABB`'s maximum is exclusive ΓÇö none of which a unit test could have found |
| D-012 | Fourteen named modules with an executable, build-failing dependency rule that also forbids a Valkyrien Skies type in any public signature and keeps transport modules out of the domain; eleven ordered server tick phases, lifecycle reconciled first, structure frozen from P3 through P7, interactions committed as atomic plans; a latest-wins actuator command slot and bounded result ring between the server and physics threads with epoch-scoped stale rejection instead of joining the VS thread; eight ship lifecycle states with unload inferred from a bounded loaded-set reconciliation, a single lifecycle fence, and ownership held until persistence is acknowledged; one session-authenticated command surface for humans, automation, NPCs, and enemies that names requests and never outcomes; and a bounded causal journal that aggregates rather than discards, from which all presentation is derived. See [ADR-0002](docs/decisions/0002-boundaries-authority-tick-thread-model.md). | **Accepted** - ADR-0002 revision 7, approved by independent review L on Issue #2 |
| D-019 | The component registry is a Voidcraft-owned `ComponentKey` bound to a `ShipKey`, with namespaced type/capability ids rather than a closed gameplay enum, ship-local placement transformed through `ShipFrame`, distinct health and operating state, typed codec-owned extension state, identity/capability/spatial indexes, dirty per-ship persistence in Voidcraft bytes, bounded diagnostics, and a disclosure filter that omits unauthorized observers entirely. Split detection is not this issue's. See [ADR-0009](docs/decisions/0009-component-registry.md). | **Proposed** by Issue #9, proved by unit, golden, fake-ship, and microbenchmark tests on every build |
| D-021 | A ship's power graph is Voidcraft-owned nodes and undirected edges with a conducting definition (enabled, undamaged, positive capacity, both endpoints conducting). Incremental connectivity is a spanning forest with a bounded BFS rebuild fallback; an affected-network rebuild is a viable alternative; a full reconstruction oracle is tests-only. Network ids survive live split/merge by majority remnant and are rebuilt on reload. Async jobs consume immutable snapshots keyed by ship, epoch, and topology version. Allocation is a declared-capacity contract, not a solver. See [ADR-0012](docs/decisions/0012-incremental-power-network-topology.md). | **Proposed** by Issue #14, proved by oracle, fixture, async, persistence, and instrument-mode benchmark tests on every build. Independent cross-model review found publication, bound, and vacuous-test blockers that were fixed and re-verified by execution |
| D-023 | Propulsion actuators are two component types with one `propulsion/actuator` capability and a required, codec-owned extension (rating, control state, power fraction, committed demand, optional alignment cone) persisted through the component store — no separate propulsion store. The inertia tensor is consumed on `ShipKinematics`, about the centre of mass on model axes, an inference from ADR-0011 D2 with its falsifying live experiment named. Health, power, and alignment reduce the feasible set before solving with every removal named; the allocator is box-constrained least squares by cyclic projected coordinate descent — deterministic, `O(sweeps × actuators)`, nonnegative throttles, exact `requested = achieved + residual` accounting, and a named `ACHIEVED`/`SATURATED`/`INFEASIBLE` outcome. One actuator frame per active ship publishes in P10 (zero wrench included); the actuator generation turns over only on feasibility-relevant change, never on a demand write-back. The fake adapter gains opt-in deterministic wrench integration; live VS motion verification is a documented absence queued for the next dedicated-server run. See [ADR-0014](docs/decisions/0014-placement-aware-propulsion-and-control-allocation.md). | **Proposed** by Issue #12, proved by golden solver, feasibility, 250-case property, codec, system, inspector, fake-integration, and 24/120/400-actuator benchmark tests on every build |
| D-024 | Helm admits validated stick/assist intent through a temporary server-owned control token (an explicit Issue #18 placeholder, not a station lease). Same-tick later sequences coalesce (latest wins) up to an eight-packet abuse cap. Assists add to one `AccelerationRequest`; Issue #12's allocator is the only force path. Rotation stick `(x, y, z)` is pitch/yaw/roll about ship axes. Actuator generation advances at the feasibility-changing event so P1 can reject R6 before P6. Bind uses the P1-accepted kinematics view. Kinematics travel on `high-rate-presentation` (DROP_OLDEST); authority on `durable-delta` with residual-class dirty. Interpolation/reconciliation are presentation-only. The projector does not clear dirty flags. Live VS two-client Helm motion is a documented absence. See [ADR-0015](docs/decisions/0015-server-authoritative-helm-assists-and-replication.md). | **Proposed** by Issue #13, proved by unit, ingest, driver, projector, inspector, and fake-adapter tests on every build. Independent GPT-5.6 Sol review found real blockers that were fixed and re-verified by execution |
| D-025 | P5 allocation is a declared-capacity contract per published conducting network, not a Kirchhoff solver. Declared capacity is watts (generation/demand) or watt-ticks (storage). Conservation is exact integer arithmetic; ship-level isolated demand is provenance and is not added into a network's identity. Priorities then id order sheds load; storage charges xor discharges; attached actuators join by same-cell or face adjacency. A dirty or ownership-invalid view degrades. Transients are SERVER-only and expire after the solve. Stored energy and non-default priorities persist dirty-only. P5 runs before P6 and writes actuator power fractions. Heat remains Issue #17. See [ADR-0016](docs/decisions/0016-power-generation-storage-allocation.md). | **Proposed** by Issue #16, proved by conservation, command, persistence, projection, inspector, and fake-adapter tests on every build |
| D-026 | One station protocol is the surface every human, automation routine, NPC, and enemy uses. Roles are namespaced values rather than an enum, and a station is a ship-local cell with no room model. A control lease is scoped to `(ship, station)` and owned by the exact `(session, incarnation)`; a reconnect revokes its predecessor's; an exclusive station denies rather than switches, and takeover is a separate entitlement checked against the roles the requesting actor already holds on that ship. A lease grants permission to request, never authority over outcomes. Stages 0-3 allocate nothing under an unauthenticated claim and read no ship state; the replay watermark advances only when an envelope is queued; both queues drain in one per-session sequence order; a declared kind without a handler fails startup. Coalescing is keyed on `(kind, target)`, because ADR-0002's per-kind rule was written for untargeted throttle and heading and would have discarded one of two consumers' priority bands. Stage 7 asks `ShipProximityPort` a question rather than for a position, and physical versus remote is server policy, never an actor property. Helm's control token is now the lease id and the power-switch predicate is real crew state. Seats are crew information; subsystem topics are role information from the same permission table. Live VS two-client station contention is a documented absence. See [ADR-0018](docs/decisions/0018-station-sessions-leases-and-the-shared-command-surface.md). | **Proposed** by Issue #18, proved by value, protocol, pipeline, integration, replication, inspector, driver, and two-client fake-adapter authority tests on every build |
| D-022 | Six shield regions are model-space faces (`+Z` forward, `+X` starboard, `+Y` dorsal). Classification is bounded arithmetic against a configurable model-space box and a versioned `ShipFrame`, with a documented tie order; it never scans blocks or intersects a mesh. Resolve is P7 and commit is P8 against a frame bound from `ShipStatePort.frameOf` after P1. Each region persists independent capacity, charge, enabled, collapsed, a frequency placeholder, and emitter `ComponentKey`s. Clients cannot name a region. Debug faces are derived from the same geometry and frame. Live conversion is `VsConversions.frameOf`; a dedicated-server projectile is Issue #25's. See [ADR-0013](docs/decisions/0013-six-region-shield-classification.md). | **Proposed** by Issue #20, proved by golden, fake-adapter `frameOf`, `VsConversions.frameOf`, persistence, two-observer projector, diagnostics, and 100k-hit microbenchmark tests on every build. Independent GPT-5.6 Sol review found lifecycle-wiring, plan-ownership, emitter-reload, tick-freshness, and epsilon blockers that were fixed and re-verified by execution |
| D-027 | Engineering's five reactor commands (scram, shutdown, restart, flush coolant, set target) join Helm's intent and power's priority/breaker commands on ADR-0018's single station command bus rather than keeping a parallel path; each is a stage-9/10 handler mirroring `PowerPriorityHandler`/`PowerBreakerHandler` exactly. `BridgeAlertSystem` derives one crew-wide `AlertLevel` and a bounded, sorted list of `BridgeAlert`s purely from `ReactorThermalSystem.last` — per-reactor `ThermalAlarmLevel` and non-running mode, per-network overload — never from an injected or timer-driven value. `HelmStationProjection`/`EngineeringStationProjection` detail is gated by a caller-resolved role flag (`flightPermitted`/`powerPermitted`), not merely ship relation, while `BridgeAlertProjection.shipLevel` stays crew-wide and only `entries` is role-gated. Physical consoles use only vanilla `ContainerData`/`clickMenuButton` sync — no custom packets — which bounds Helm to nine discrete maneuver presets instead of continuous analog input and Engineering to one reactor per ship. Station binding is not persisted; a restart re-binds from the placed block on its own next server tick. `voidcraft-adapter-fabric-client` was granted a documented, reviewed dependency edge onto `voidcraft-adapter-fabric` to reach the `MenuType`s it registers screens for, since neither `voidcraft-model` nor `voidcraft-contract` may name a Minecraft type. See [ADR-0019](docs/decisions/0019-bridge-stations-alerts-and-external-view.md). | **Proposed** by Issue #19, proved by station-integration, gateway, alert-system, and projector tests on every build. Live dedicated-server two-client station/console play is a documented absence, the same honesty Issues #12, #13, and #18 used |
| D-029 | The 1.0–100.0 GHz design range is fixed architecture in exact tenths of a GHz; every zone width, oscillation amplitude/period, bypass value, reinforcement ceiling, and heavy-impact threshold inside it is `ShieldFrequencyTuning` data. `ShieldRegionState` gains a commanded target, an internal oscillation phase, and a commanded reinforcement level; `ShieldFrequencyMath.step` is a deterministic triangle wave with no randomness, composed onto `ShieldPowerMath.tick`'s already-proven result inside the same P5-staged/P8-committed mutation, and locks to the target with zero per-tick churn at the shipped zero-amplitude default. The match curve is a four-zone step function (excellent/partial/poor/out-of-range), never interpolation, reduced by reinforcement and floored at zero. `resolveImpact` splits an incoming stimulus into bypassed/absorbed/overflow against a region's actual remaining charge under an ADR-0020-style exact identity; overflow on an enabled, uncollapsed region collapses it through the exact ADR-0021 fields, never a second mechanism; a disabled or already-collapsed region absorbs nothing. `shield.set_frequency` and `shield.set_reinforcement` mirror `shield.set_overcharge` exactly on the ADR-0018 pipeline; `ShieldPowerSystem.applyTestImpact` is the privileged SERVER-origin stand-in for the weapon integration Issues #24/#25 own, the same shape `injectHeat` established for Issue #21. Replication adds a ship's own frequency/target/reinforcement to the existing role-scoped detail row and a bounded, energy-free `ShieldImpactProjection` (region, severity, collapsed, sequence) to the existing owner/ally `lastHit` surface; reflection tests assert neither can name an attacker's frequency or exact energy. `BridgeAlertSystem` optionally reads committed shield state the same way it reads reactors — fixing this surfaced a real defect where the whole view silently returned nominal whenever the reactor system had never been stepped, hiding shield alerts entirely, found and fixed via the added test. `ShieldImpactPresentation` is a pure, engine-agnostic function of severity and `AccessibilityConfig` alone; no rendered exterior mesh or console screen consumes it yet. See [ADR-0022](docs/decisions/0022-shield-frequency-warfare-and-impact-feedback.md). | **Proposed** by Issue #22, proved by unit, benchmark, persistence-migration, station-authority, bridge-alert, and replication-entitlement/no-leak tests on every build |
| D-028 | The weapon-to-physical-consequence pipeline is ten named stages across P7 resolve and P8 atomic commit. Energy is exact integer arithmetic with two identities the record refuses to exist without, and `floor(incoming * permille / 1000)` is the only rounding rule. Materials are data with declared balance boundaries whose binding constraint is that one cell's destroy cost fits the largest energy one hit may carry; the Ship API still does not answer hardness. Occupancy is an Amanatides-Woo ray or a bounded-selection Euclidean ball, never an all-block scan, and a radius past the configured cap is refused before a cell is named. ADR-0003's two mutation numbers are enforced at different stages: the maximum single plan bounds one plan in **units** (a cell may hold any number of occupants, so counting cells does not bound it) and stops the walk before charging the cell it cannot fit; the per-tick commit budget bounds the sum, with ADR-0002's forward-progress exception; and a server-wide total, resetting on the tick stamp rather than on a call somebody must remember, bounds the fleet. How many cells a hit may **sample** is a separate limit from how many mutations it may commit, because using the budget as the cell cap made a projectile's reach a function of the victim's tier and left a hollow hull immune. A resolve that stops with energy in hand and cells it was not allowed to look at reports `truncated`. P7 resolves against a tick-local view, without which a second same-tick plan's absolute health value resurrects a component the first destroyed. P8 is whole or not at all on an undo log bounded by the plan's own units. The topology obligation is a versioned `TopologyInvalidation` carrying the plan's `BlockRegion` on the existing coalescing queue, not a bare topic set; crew tasks ride `STATION_STATE` and presentation is a journal consumer rather than a topic. Split observation is Voidcraft-owned and multi-source, so the verdict is a function of the geometry rather than of which seed came first; it counts only cells that become air as a cut, never reports a budget-truncated walk as a split, spends one budget across the seed sweep and the walk alike, and mints no `ShipKey`: `INCONCLUSIVE`, and `DISCONNECTED` without caller-held successor evidence, are the supported safe deferral, and migration goes to Issue #10's real engine. Configuration and protection policy are server-owned; no caller may pass a verdict in. A secondary explosion is a proposal for a later tick that may propose nothing further. See [ADR-0020](docs/decisions/0020-authoritative-damage-pipeline.md). | **Accepted** by Issue #23, proved by golden, geometry, causal, fan-out, burst, lifecycle, threat, ownership, replication, inspector, and radius-16 benchmark tests on every build, plus a fake-adapter test that drives the real Issue #10 migration engine. Four independent same-family reviews across two rounds found six blockers and twenty-two further defects, all fixed and re-verified by execution — including round 2's finding that two of round 1's own regression witnesses could not detect the bugs they were named for, which is why the split walk is now multi-source and order-independent by construction rather than merely order-preserving. Cross-model review did not happen and is not required unless the owner asks |
| D-032 | A block that belongs to a Valkyrien Skies ship is stored in the ship's shipyard region, not at the world position the ship is rendered at — a live run measured a plate built at world `(8, -60, 8)` assembling into shipyard chunk `[-1791872, 768127]`. `ShipLocatorPort.shipOwningPlacedBlock(DimensionKey, BlockCell)` is the named lookup for that case, deliberately separate from the world-space `shipManagingChunkAt`, and it answers with the ship-local cell so the shipyard/model identity stays an engine fact on the adapter's side of the port. A physical console's bind/seat/leave/unbind decisions move into `PhysicalStationHost` in `voidcraft-application`, where they are testable without a Minecraft runtime; binding is re-derived every tick rather than latched, so a retired ship, a reload, and a restart all recover without the block being replaced. `StationBindingDiagnosis` and `StationSeatDisposition` name every failure, reported once per change at `DEBUG` or at `INFO` under `-Dvoidcraft.bridgeDiagnostics=true`. A second defect on the same symptom, found only by independent review, is recorded there too: `VsShipAdapter`'s proximity port read an `ActorKey` as a Minecraft entity id, so every physical station session on a live server was refused with `WRONG_CONTEXT` and a correctly bound console still opened nothing — an adapter resolves a Voidcraft identity onto an engine one by lookup, never by cast. See [ADR-0026](docs/decisions/0026-placed-block-ship-ownership.md). | **Accepted**, proved by `PhysicalStationBindingTest` on every build — sixteen of its seventeen cases fail against the shipped implementation seeded back in — and by `scripts/station-binding-smoke.sh` against a real dedicated server, where a `voidcraft:helm_console` and a `voidcraft:engineering_console` placed at shipyard coordinates bound stations at their own ship-local cells. Seating and the control lease are proved against the real `StationProtocol` rather than live: that needs a client, and this environment is headless. Two independent same-family reviews with different briefs found **disjoint** blockers — the entity-id actor refusal, and a break-while-refused that orphaned a station in the registry permanently — both fixed and re-verified by execution |


## Explicit non-goals and deferred research

These are not rejected forever; they are intentionally outside the first coherent implementation path until prerequisites and evidence justify issues.

- Fully spherical Minecraft voxel planets and seamless surface curvature.
- Literal relativistic spacetime simulation for warp.
- City lights, sophisticated planetary weather/storms, and planet-scale civilization simulation.
- Mines and specialized weapon families beyond the initial beam/spinal and guided/projectile families.
- Full repair-drone autonomy before the physical repair and shared task APIs exist.
- Deep Communications, faction diplomacy/economy, boarding, and Security gameplay before the core multi-crew simulation is proven.
- A second gameplay implementation that bypasses the common ship systems for NPC or enemy performance.
- Multi-loader support before the Fabric/VS baseline is stable and the cost is justified.
- Public release or license selection during planning bootstrap.

## Open design questions

1. How are component IDs, networks, compartments, crew/tasks, and damage ownership reconciled when VS splits or merges ships? ADR-0002 fixed the containment — reconcile, bump the epoch, reject commands, cancel jobs, retain orphaned components — and [ADR-0005](docs/decisions/0005-vs-runtime-lifecycle-and-backend-support-policy.md) supplied the observation the policy was waiting on: on VS 2.4.11 cutting a ship in half changes its mass and nothing else, so there is no VS-side split to reconcile with. [ADR-0008](docs/decisions/0008-ship-identity-persistence-and-migration.md) landed the fail-safe half of the policy — a `RECONCILING` ship past a deadline fails safely to `MISSING` rather than guessing ownership — but nothing on this VS release calls it. [ADR-0010](docs/decisions/0010-incremental-component-discovery-causal-topology.md) landed the bounded ownership-migration consumer and proved it against fake split/merge fixtures without inventing an engine signal. [ADR-0011](docs/decisions/0011-force-torque-cadence-and-backend-policy.md) confirmed that a live CoM/mass change still emits no split event. Issues #27 and #28 remain the expected connectivity and damage-side trigger work.
2. ~~Which concrete block/component/compartment/crew/concurrent-ship tiers define “mega-scale,” and on what reference hardware?~~ **Answered by ADR-0003** (Issue #3). The reserve underneath them is now partly measured: [ADR-0005](docs/decisions/0005-vs-runtime-lifecycle-and-backend-support-policy.md) records about 1 ms of a 50 ms tick for an idle dedicated server with Valkyrien Skies loaded on a four-vCPU virtual machine. That is a floor on one host with one 7x7 fixture, not the reference hardware and not a mega-ship, so ADR-0003's 25 ms reserve is still unconfirmed at scale.
3. ~~Is Krunch, Jolt, or a tested compatibility matrix the supported physics-backend policy?~~ **Answered by ADR-0005 and ADR-0011:** all three Krunch backends are supported on Linux x86-64 and none is canonical. Classic remains the effective default because it is upstream's. Jolt is more damped (~15 % lower horizontal units ratio on the Issue #11 fixture) but still inside the gates. Gameplay-scale CPU comparison is still unmeasured.
4. What transactional model governs assembly/disassembly, unloaded chunks, save/restart, and cross-dimension transfer? ADR-0002 accepted the lifecycle states, epochs, quiesce protocol, and error classes. [ADR-0008](docs/decisions/0008-ship-identity-persistence-and-migration.md) answered save/restart directly — an asynchronous, off-tick-thread write on quiesce, a synchronous flush on shutdown, and a checksum-verified, version-refusing file format — and disassembly is handled by presumption rather than detection, since VS confirms neither: a ship absent from the loaded set is presumed to be returning until a six-hour retention window expires, then tombstoned. The staging and rollback model for a partially failed **cross-dimension** transfer specifically remains open; no issue has built cross-dimension transfer yet.
5. Does initial atmosphere model scalar pressure plus oxygen fraction, or a more general gas composition?
6. What grief-protection, block-damage, salvage, rollback, and recovery policies should multiplayer servers control?
7. Is initial space one large dimension, per-system dimensions, or instanced regions, and how does that interact with coordinates and VS?
8. Which rendering approach can support windows/viewscreens, shields, planet LOD, and large coordinates without unacceptable mod conflicts?

## Model assignment strategy

Model labels are recommendations, not dependencies. Claude Opus 5 leads architecture, integration, root-cause analysis, and difficult review; Claude Fable 5 is reserved for exceptionally difficult coherent simulations and AI; Claude Sonnet 5 handles bounded Fabric/UI/content/network implementation; GPT-5.6 Sol / Codex handles independent architecture, physics, performance, concurrency, and adversarial review; GPT-5.6 Terra / Codex handles bounded parallel implementation, tests, serialization, data structures, and routine refactors.

For high-risk work, implementation and review should intentionally cross model families. Only the recommended model receives a GitHub model label; the fallback remains explicit in the issue body so assignment is unambiguous.
