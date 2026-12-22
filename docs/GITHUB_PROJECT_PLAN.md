# GitHub Project Plan

This document mirrors the planned GitHub milestones, labels, issues, and native `blocked by` relationships. GitHub issues are the executable units of work; `VISION.md` remains the canonical feature/progress tracker.

Milestones 1 and 2 describe the start on Valkyrien Skies, which still moves every ship. On 2026-12-22 the owner approved replacing it with Voidcraft's own ship engine, in ten phases of its own that are separate from the milestones below and not listed here.

## Milestones

| Phase | Milestone | Exit gate |
|---:|---|---|
| 0 | Research & architecture | Versions, architecture/thread ownership, scale tiers, budgets, and profiling policy approved with evidence. |
| 1 | Fabric/Valkyrien Skies bootstrap | Reproducible client and dedicated-server baseline proves VS lifecycle, persistence, reconnect, and backend smoke cases. |
| 2 | Voidcraft Ship API | Gameplay-facing ship contracts, isolated live/fake adapters, stable identity, and versioned persistence are verified. |
| 3 | Core ship-component framework | Stable component identity/capabilities/health/spatial queries and incremental causal invalidation exist. |
| 4 | Thrusters and flight integration | Placement/power/health produce real force and torque; server-authoritative Helm handles asymmetric damage. |
| 5 | Power, reactor, heat & coolant | Physical conduit topology, allocation, transient loads, thermal/coolant behavior, and recoverable failures work at budget. |
| 6 | Basic bridge & crew stations | Shared station command/permission protocol and a physical Helm/Engineering vertical slice project real state. |
| 7 | Six-quadrant shields | Local-space quadrants, allocation/overcharge/failure, frequency warfare, and actual-state feedback integrate. |
| 8 | Weapons & physical damage | Authoritative beams/guided weapons cause bounded physical hull/component/topology consequences. |
| 9 | Atmosphere & decompression | Incremental compartments, pressure/oxygen/flow, decompression, and the defining cross-system cascade pass. |
| 10 | Damage control & repair | Real fires/hazards/tasks and physical repair of hull, conduits, components, coolant, and consoles work. |
| 11 | Sensors, targeting & EWAR | Per-observer knowledge gates scans, subsystem/frequency targeting, locks, guidance, and interference. |
| 12 | Space environment | Coordinate/dimension strategy and data-driven, scalable celestial/space content framework are proven. |
| 13 | Planets & orbit | Scalable planet visuals and authoritative, recoverable orbit/atmosphere/surface handoff work. |
| 14 | Navigation & warp | Hierarchical destinations/routes and condition/power-aware warp transit/abort/arrival work. |
| 15 | NPC crew & solo automation | AI uses shared station/task actions and physically executes an engineering/damage-control slice. |
| 16 | Enemy ship AI | Enemies command the common simulation and make observable, fair combat/repair/escape decisions. |
| 17 | Mega-scale performance, networking & polish | Mega/fleet budgets, networking hardening, persistence/migration, compatibility, accessibility, and release evidence pass. |

The original Phase 3 and Phase 4 are swapped because thrusters require stable component identity, health, persistence, and spatial lookup. Performance/networking begin in Phase 0 and remain criteria throughout.

## Labels

### Area

`area:architecture`, `area:tooling`, `area:ships`, `area:physics`, `area:components`, `area:persistence`, `area:power`, `area:thermal`, `area:bridge`, `area:shields`, `area:weapons`, `area:damage`, `area:atmosphere`, `area:repair`, `area:sensors`, `area:space`, `area:planets`, `area:navigation`, `area:ai`, `area:networking`, `area:performance`, `area:rendering`, `area:audio`

### Type

`type:architecture`, `type:feature`, `type:research`, `type:integration`, `type:performance`, `type:test`, `type:tooling`, `type:documentation`

### Recommended model

`model:opus-5`, `model:fable-5`, `model:sonnet-5`, `model:gpt-5.6-sol`, `model:gpt-5.6-terra`

Only the recommended model receives a label. The fallback is stated in the issue body so assignment is not ambiguous.

### Priority and workflow

`priority:critical`, `priority:high`, `priority:normal`, `review:cross-model`, `blocked`

Native GitHub dependencies are authoritative for repository-local prerequisites. The `blocked` label is reserved for an external or otherwise non-modeled blocker and must include an explanation.

## Issue index and dependency order

| # | Phase | Issue | Native `blocked by` | Labels (principal) | Recommended → fallback |
|---:|---:|---|---|---|---|
| [1](https://github.com/CrazyMan28/voidcraft-prime/issues/1) | 0 | Verify and pin Minecraft, Fabric, Java, VS, VSCore, mappings, and physics-backend matrix | — | tooling, research, critical | Opus 5 → GPT-5.6 Sol |
| [2](https://github.com/CrazyMan28/voidcraft-prime/issues/2) | 0 | Approve architecture: boundaries, authority, tick/thread ownership, command/event flow, fault provenance | #1 | architecture, critical | Opus 5 → GPT-5.6 Sol |
| [3](https://github.com/CrazyMan28/voidcraft-prime/issues/3) | 0 | Define scale tiers, tick/memory/network/save budgets, benchmark fixtures, and profiling policy | #2 | performance/networking, critical | GPT-5.6 Sol → Opus 5 |
| [4](https://github.com/CrazyMan28/voidcraft-prime/issues/4) | 1 | Create reproducible Fabric/VS workspace, CI, lint, tests, and contributor baseline | #1, #2, #3 | tooling, integration, critical | Sonnet 5 → GPT-5.6 Terra |
| [5](https://github.com/CrazyMan28/voidcraft-prime/issues/5) | 1 | Prove dedicated-server/two-client VS lifecycle, persistence, reconnect, split, and backend smoke matrix | #4 | ships/networking, test, critical | Sonnet 5 → GPT-5.6 Sol |
| [6](https://github.com/CrazyMan28/voidcraft-prime/issues/6) | 2 | Specify Voidcraft Ship API and coordinate/error/lifecycle model | #2, #5 | ships, architecture, critical | Opus 5 → GPT-5.6 Sol |
| [7](https://github.com/CrazyMan28/voidcraft-prime/issues/7) | 2 | Implement isolated VS and fake adapters with live/mock contract tests and import enforcement | #5, #6 | ships, integration, critical | GPT-5.6 Sol → Opus 5 |
| [8](https://github.com/CrazyMan28/voidcraft-prime/issues/8) | 2 | Implement stable ship identity and versioned lifecycle persistence/migration | #3, #7 | ships/persistence, feature, high | GPT-5.6 Terra → Sonnet 5 |
| [9](https://github.com/CrazyMan28/voidcraft-prime/issues/9) | 3 | Implement component registry: stable IDs, capabilities, placement, health, persistence, spatial queries | #8 | components/ships, feature, critical | Sonnet 5 → GPT-5.6 Terra |
| [10](https://github.com/CrazyMan28/voidcraft-prime/issues/10) | 3 | Implement incremental discovery/removal, dirty invalidation, causal telemetry, and debug inspection | #3, #9 | components/performance, feature, critical | GPT-5.6 Sol → Opus 5 |
| [11](https://github.com/CrazyMan28/voidcraft-prime/issues/11) | 4 | Verify VS force/torque and frame conversions with changing center of mass and backend tests | #7, #9 | physics, research, critical | GPT-5.6 Sol → Opus 5 |
| [12](https://github.com/CrazyMan28/voidcraft-prime/issues/12) | 4 | Implement placement-aware thrusters/main engines and constrained force/torque allocation | #10, #11 | physics, feature, critical | GPT-5.6 Sol → Fable 5 |
| [13](https://github.com/CrazyMan28/voidcraft-prime/issues/13) | 4 | Implement server-authoritative Helm, assists/damping, replication, and asymmetric-damage handling | #3, #5, #12 | physics/networking, integration, critical | GPT-5.6 Sol → Opus 5 |
| [14](https://github.com/CrazyMan28/voidcraft-prime/issues/14) | 5 | Research and benchmark incremental physical power-graph algorithms and thread ownership | #3, #10 | power/performance, research, critical | GPT-5.6 Sol → Opus 5 |
| [15](https://github.com/CrazyMan28/voidcraft-prime/issues/15) | 5 | Implement conduits, capacity, routing, breakers, isolation, alternate paths, and dirty topology | #14 | power, feature, critical | Fable 5 → GPT-5.6 Sol |
| [16](https://github.com/CrazyMan28/voidcraft-prime/issues/16) | 5 | Implement generation, storage, consumers, priorities, allocation, and real transient loads | #12, #15 | power, feature, high | Sonnet 5 → GPT-5.6 Terra |
| [17](https://github.com/CrazyMan28/voidcraft-prime/issues/17) | 5 | Implement reactor output, heat, coolant, overload, and recoverable cascading failures | #16 | power/thermal, feature, critical | Fable 5 → GPT-5.6 Sol |
| [18](https://github.com/CrazyMan28/voidcraft-prime/issues/18) | 6 | Implement shared station command, permission, and control-lease protocol | #8, #13, #16 | bridge/networking, architecture, critical | Opus 5 → GPT-5.6 Sol |
| [19](https://github.com/CrazyMan28/voidcraft-prime/issues/19) | 6 | Deliver physical Helm/Engineering vertical slice, external view, and condition-driven alerts | #17, #18 | bridge/rendering, feature, high | Sonnet 5 → GPT-5.6 Terra |
| [20](https://github.com/CrazyMan28/voidcraft-prime/issues/20) | 7 | Implement six ship-local shield regions and authoritative hit mapping/state | #7, #9 | shields/physics, feature, critical | GPT-5.6 Sol → Opus 5 |
| [21](https://github.com/CrazyMan28/voidcraft-prime/issues/21) | 7 | Implement quadrant allocation/recharge, emitters, heat, overcharge, collapse, and component failure | #10, #16, #17, #20 | shields, feature, critical | Fable 5 → GPT-5.6 Sol |
| [22](https://github.com/CrazyMan28/voidcraft-prime/issues/22) | 7 | Implement frequency-bypass curve, controls, replication, impact/ripple, and bridge feedback | #19, #21 | shields/rendering/networking, feature, high | Sonnet 5 → GPT-5.6 Terra |
| [23](https://github.com/CrazyMan28/voidcraft-prime/issues/23) | 8 | Approve damage pipeline/material model, mutation budgets, splitting, and ownership migration | #2, #3, #10, #20 | damage, architecture, critical | Opus 5 → GPT-5.6 Sol |
| [24](https://github.com/CrazyMan28/voidcraft-prime/issues/24) | 8 | Implement authoritative bounded block/component damage, explosions, and topology-dirty events | #17, #21, #23 | damage/performance, feature, critical | Fable 5 → GPT-5.6 Sol |
| [25](https://github.com/CrazyMan28/voidcraft-prime/issues/25) | 8 | Implement beam/spinal weapons with power, heat, frequency, aiming, and actual-state feedback | #16, #22, #24 | weapons, feature, high | Sonnet 5 → GPT-5.6 Terra |
| [26](https://github.com/CrazyMan28/voidcraft-prime/issues/26) | 8 | Implement torpedoes/missiles, ammunition, guidance/locks, and point-defense interception | #16, #24 | weapons/networking, feature, high | Sonnet 5 → GPT-5.6 Terra |
| [27](https://github.com/CrazyMan28/voidcraft-prime/issues/27) | 9 | Compare/prototype incremental compartment split/merge algorithms and async version strategy | #3, #10, #23 | atmosphere/performance, research, critical | Fable 5 → GPT-5.6 Sol |
| [28](https://github.com/CrazyMan28/voidcraft-prime/issues/28) | 9 | Implement compartments/connections, seals, doors, bulkheads, vacuum, and localized rebuilds | #10, #27 | atmosphere, feature, critical | Fable 5 → Opus 5 |
| [29](https://github.com/CrazyMan28/voidcraft-prime/issues/29) | 9 | Implement pressure, oxygen, flow, life support, persistence, and conservation | #16, #28 | atmosphere, feature, critical | Fable 5 → GPT-5.6 Sol |
| [30](https://github.com/CrazyMan28/voidcraft-prime/issues/30) | 9 | Implement decompression effects, leaks, and powered/configurable automatic bulkheads | #24, #29 | atmosphere/physics, feature, critical | Fable 5 → GPT-5.6 Sol |
| [31](https://github.com/CrazyMan28/voidcraft-prime/issues/31) | 9 | Pass end-to-end torpedo→shield→breach→conduit→thruster→decompression→bridge cascade | #13, #17, #19, #22, #26, #30 | integration/performance/networking, test, critical | GPT-5.6 Sol → Opus 5 |
| [32](https://github.com/CrazyMan28/voidcraft-prime/issues/32) | 10 | Implement fires/secondary hazards, localized alarms, and explainable damage-control tasks | #17, #24, #30 | repair/damage, feature, high | Sonnet 5 → GPT-5.6 Terra |
| [33](https://github.com/CrazyMan28/voidcraft-prime/issues/33) | 10 | Implement physical hull/conduit/component/coolant/console repair and emergency cabling | #15, #28, #32 | repair, feature, high | Sonnet 5 → GPT-5.6 Terra |
| [34](https://github.com/CrazyMan28/voidcraft-prime/issues/34) | 11 | Define per-observer contact, confidence, scan depth, decay, and disclosure model | #3, #8 | sensors/networking, architecture, critical | Opus 5 → GPT-5.6 Sol |
| [35](https://github.com/CrazyMan28/voidcraft-prime/issues/35) | 11 | Implement scanning and physical subsystem/frequency targeting with permitted disclosure | #18, #22, #24, #34 | sensors/bridge, feature, high | Sonnet 5 → GPT-5.6 Terra |
| [36](https://github.com/CrazyMan28/voidcraft-prime/issues/36) | 11 | Implement target locks, guidance quality, EWAR degradation, and spoofing hooks | #26, #35 | sensors/weapons, feature, high | Fable 5 → GPT-5.6 Sol |
| [37](https://github.com/CrazyMan28/voidcraft-prime/issues/37) | 12 | Approve space dimension, coordinate/origin, celestial, chunk, and VS-boundary architecture | #1, #2, #3, #6 | space, architecture, critical | Opus 5 → GPT-5.6 Sol |
| [38](https://github.com/CrazyMan28/voidcraft-prime/issues/38) | 12 | Implement data-driven space environment and LOD/interest framework | #5, #37 | space/rendering, feature, high | Sonnet 5 → GPT-5.6 Terra |
| [39](https://github.com/CrazyMan28/voidcraft-prime/issues/39) | 13 | Approve and prototype planet/orbit/surface transition preserving future spherical path | #37, #38 | planets, architecture, critical | GPT-5.6 Sol → Opus 5 |
| [40](https://github.com/CrazyMan28/voidcraft-prime/issues/40) | 13 | Implement data-driven planet visuals/categories, rotation, atmosphere, clouds, rings, moons, day/night | #39 | planets/rendering, feature, high | Sonnet 5 → GPT-5.6 Sol |
| [41](https://github.com/CrazyMan28/voidcraft-prime/issues/41) | 13 | Implement authoritative orbit→atmosphere→surface handoff, save/reconnect, and recovery | #5, #8, #40 | planets/networking, integration, critical | GPT-5.6 Sol → Opus 5 |
| [42](https://github.com/CrazyMan28/voidcraft-prime/issues/42) | 14 | Implement galaxy→sector→system→body→orbit data, route calculation, and Helm map | #18, #37, #39 | navigation/bridge, feature, high | Sonnet 5 → GPT-5.6 Terra |
| [43](https://github.com/CrazyMan28/voidcraft-prime/issues/43) | 14 | Implement power/condition-aware warp state machine, transit, abort, arrival, and hazard hooks | #8, #17, #41, #42 | navigation/networking, feature, critical | Opus 5 → GPT-5.6 Sol |
| [44](https://github.com/CrazyMan28/voidcraft-prime/issues/44) | 15 | Implement shared AI task/action/role/station framework and human-equivalent permissions | #18, #32, #34 | ai, architecture, critical | Fable 5 → Opus 5 |
| [45](https://github.com/CrazyMan28/voidcraft-prime/issues/45) | 15 | Implement moving/damaged-ship pathfinding and Engineering/Damage-Control NPC vertical slice | #8, #10, #33, #44 | ai/performance, feature, critical | Fable 5 → GPT-5.6 Sol |
| [46](https://github.com/CrazyMan28/voidcraft-prime/issues/46) | 16 | Implement enemy command through normal navigation, power, shields, weapons, sensors, and repair APIs | #17, #22, #26, #36, #42, #44 | ai, integration, critical | Fable 5 → Opus 5 |
| [47](https://github.com/CrazyMan28/voidcraft-prime/issues/47) | 16 | Implement enemy combat decisions and multi-ship fairness/observability/performance tests | #31, #45, #46 | ai/performance, feature, high | Fable 5 → GPT-5.6 Sol |
| [48](https://github.com/CrazyMan28/voidcraft-prime/issues/48) | 17 | Run mega/fleet profiling campaign, remove hotspots, and establish regression budgets | #31, #41, #43, #47 | performance, performance, critical | GPT-5.6 Sol → Opus 5 |
| [49](https://github.com/CrazyMan28/voidcraft-prime/issues/49) | 17 | Harden dirty-delta/interest networking, limits, resync, interpolation, reconnect, abuse, and soak | #3, #48 | networking/performance, critical | GPT-5.6 Sol → Opus 5 |
| [50](https://github.com/CrazyMan28/voidcraft-prime/issues/50) | 17 | Complete migration/compatibility/release-readiness, diagnostics, accessibility, feedback, and docs | #33, #43, #47, #49 | integration/test, high | Opus 5 → Sonnet 5 |

## Post-roadmap initiative: Voidcraft Rendering & Combat Presentation Pipeline

Milestone: [*Voidcraft Rendering & Combat Presentation Pipeline*](https://github.com/CrazyMan28/voidcraft-prime/milestone/21) (milestone 21), holding #248–#264; the *Blocked by* column below is also recorded as native GitHub dependencies. Master issue: [#248](https://github.com/CrazyMan28/voidcraft-prime/issues/248). Architecture: [ADR-0060](decisions/0060-client-presentation-pipeline.md) (Proposed); plan: [`RENDERING_PLAN.md`](RENDERING_PLAN.md). Issues #249–#264 are native sub-issues of #248. The existing issues it reuses — #170 (budgets, class-aware admission; blocked by #249), #157 (exhaust), #169 (camera), and #168 (audio) — stay sub-issues of #147 in the *Playable Combat Vertical Slice* milestone so that umbrella keeps its progress.

| # | Blocked by | Issue | Labels (principal) | Recommended → fallback |
|---:|---|---|---|---|
| [248](https://github.com/CrazyMan28/voidcraft-prime/issues/248) | — | Master tracking issue for the initiative | rendering/vfx/client/performance, architecture, high | Opus 5 → GPT-5.6 Sol |
| [249](https://github.com/CrazyMan28/voidcraft-prime/issues/249) | — | Presentation pipeline foundation, with no visual change beyond the declared viewscreen floor fix — **first implementation issue** | rendering/client/performance, feature, critical | Opus 5 → GPT-5.6 Sol |
| [250](https://github.com/CrazyMan28/voidcraft-prime/issues/250) | — | Renderer compatibility study: vanilla modes, Sodium, Iris and packs, secondary renders | rendering/client, research, high | Opus 5 → Sonnet 5 |
| [251](https://github.com/CrazyMan28/voidcraft-prime/issues/251) | #249, #250 | Effect materials: custom core shaders with vanilla fallback, batching, textures, time uniform | rendering/vfx/client, feature, high | Opus 5 → GPT-5.6 Sol |
| [252](https://github.com/CrazyMan28/voidcraft-prime/issues/252) | #249 | Accessibility for world combat effects and the effect palette service | rendering/vfx/ui, feature, high | Sonnet 5 → GPT-5.6 Terra |
| [253](https://github.com/CrazyMan28/voidcraft-prime/issues/253) | — | Design the server-authoritative held-beam session (ADR; model decided by the owner): cadence, accrual, stop conditions, channel | weapons/shields/networking, architecture, high | Opus 5 → GPT-5.6 Sol |
| [254](https://github.com/CrazyMan28/voidcraft-prime/issues/254) | #249, #251, #252, #262 | Beam presentation v2 for discrete shots | vfx/rendering/weapons, feature, high | Opus 5 → Sonnet 5 |
| [255](https://github.com/CrazyMan28/voidcraft-prime/issues/255) | #249, #251, #252 | Localized shield surface v2 for discrete impacts | vfx/rendering/shields, feature, high | Opus 5 → Sonnet 5 |
| [256](https://github.com/CrazyMan28/voidcraft-prime/issues/256) | #255 | Shield strain, collapse, recovery, and the late-observer state snapshot | shields/vfx/rendering, feature, normal | Sonnet 5 → Opus 5 |
| [257](https://github.com/CrazyMan28/voidcraft-prime/issues/257) | #249, #251, #252, #262 | Projectiles, trails, impacts, and explosions on the material pipeline | vfx/rendering/weapons, feature, normal | Sonnet 5 → GPT-5.6 Terra |
| [258](https://github.com/CrazyMan28/voidcraft-prime/issues/258) | #249, #252 | Bounded debris from committed structural destruction | vfx/damage/rendering/networking, feature, normal | Sonnet 5 → GPT-5.6 Sol |
| [259](https://github.com/CrazyMan28/voidcraft-prime/issues/259) | #249, #252 | Component failure effects in the world, entitlement-scoped | vfx/components/damage, feature, normal | Sonnet 5 → Opus 5 |
| [260](https://github.com/CrazyMan28/voidcraft-prime/issues/260) | #250, #251, #254 | Optional post-processing: bloom, then distortion | rendering/vfx/client, feature, normal | Opus 5 → GPT-5.6 Sol |
| [261](https://github.com/CrazyMan28/voidcraft-prime/issues/261) | — | Research: combat visibility beyond 192 m and distant-ship LOD | rendering/networking/performance/sensors, research, normal | Opus 5 → GPT-5.6 Sol |
| [262](https://github.com/CrazyMan28/voidcraft-prime/issues/262) | — | Committed NONE-safe impact terminus (shield or hull) for beam shots and guided rounds | weapons/shields/networking, feature, high | Opus 5 → GPT-5.6 Sol |
| [263](https://github.com/CrazyMan28/voidcraft-prime/issues/263) | #253 | Implement sustained beam emission: simulation, station and dev commands, emission channel | weapons/shields/networking, feature, high | Opus 5 → GPT-5.6 Sol |
| [264](https://github.com/CrazyMan28/voidcraft-prime/issues/264) | #254, #255, #263 | Sustained beam and shield-contact presentation (1 s, 5 s, 20 s) | vfx/rendering/weapons/shields, feature, normal | Opus 5 → Sonnet 5 |

## Issue body contract

Every issue above contains these sections:

1. Context
2. Goal
3. Scope
4. Explicit non-goals
5. Dependencies / prerequisite issues
6. Architectural invariants
7. Acceptance criteria
8. Required tests or experiments
9. Performance considerations
10. Multiplayer / server-authority considerations
11. Recommended AI model
12. Fallback AI model
13. Definition of done

Research issues must distinguish facts, measurements, inferences, and decisions; cite primary/current sources; record rejected options; and leave actionable constraints for implementation. Implementation issues must remain independently testable and avoid absorbing an entire later phase.

## Cross-model review policy

High-risk issues receive `review:cross-model`: VS adapter/API (#6–#7), force/control (#11–#13), power topology/thermal failure (#14–#17), damage (#23–#24), atmosphere (#27–#31), AI/pathfinding (#44–#47), and scale/networking (#48–#49). The recommended implementation model and an independent reviewer should come from different model families when practical.

## Deferred issue creation

Communications, faction systems, boarding/security, mines, repair-drone autonomy, city lights, sophisticated weather, seamless spherical terrain, and advanced warp hazards remain visible in `VISION.md` but are not prematurely decomposed. Their issues should be created only after the prerequisite shared systems and the Phase 9 vertical slice expose real constraints.

