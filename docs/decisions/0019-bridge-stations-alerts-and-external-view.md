# ADR-0019: Physical Helm/Engineering bridge stations, condition-driven alerts, and a bounded external view

- **Status:** **Proposed** — physical Helm, Engineering, and external-view
  console blocks bound through Issue #18's station protocol; Engineering's
  reactor command surface (scram/shutdown/restart/flush/set-target) migrated
  onto that protocol alongside Helm intent and the two power commands;
  ship-wide condition-driven alert derivation with role-gated individual
  causes; role-scoped Helm/Engineering station projections distinct from the
  ship-wide aggregates other observers receive; vanilla
  `AbstractContainerMenu`/`ContainerData`/`clickMenuButton` sync and command
  submission with no bespoke networking; a bounded external-view instrument
  prototype; and accessibility hooks for flash/motion/shake/volume/color/text
  alternatives, one of which — the critical-alert pulse — a real effect
  actually gates on. Proved by unit, integration, and projector tests on
  every `./gradlew build`, plus compilation of the full Fabric/Loom platform
  (both source sets) against the pinned Minecraft/Fabric/Valkyrien Skies
  toolchain. Live dedicated-server two-client station/console play is a
  documented absence, the same honesty Issues #12, #13, and #18 used — this
  environment has no display to run one against.
- **Decision date:** 2026-08-16
- **Owner:** [Issue #19](https://github.com/CrazyMan28/voidcraft-prime/issues/19)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0017](0017-reactor-heat-coolant-overload.md),
  [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md)
- **Verification harness:** `ReactorScramHandler`/`ReactorShutdownHandler`/
  `ReactorRestartHandler`/`ReactorFlushCoolantHandler`/`ReactorSetTargetHandler`
  exercised by `StationIntegrationTest`; `BridgeAlertSystemTest`;
  `BridgeProjectorsTest`; `StationGatewayTest`; plus `checkArchitectureSources`,
  `checkArchitectureBytecode`, `verifyClientOnlyPackaging`, `checkFormat`, and
  full compilation of `voidcraft-adapter-fabric`/`voidcraft-adapter-fabric-client`
  on every `./gradlew build`

## Context

Issue #18 built the station protocol and migrated Helm and two power commands
onto it, but left three things this issue depends on undone by its own
admission: no physical station block/item content, the protocol never
composed into `VoidcraftBootstrap`, and Engineering's reactor commands
(scram/shutdown/restart/flush/target) still lived behind `ReactorCommands`'
own legacy CLIENT-origin gate rather than the shared pipeline. Issue #19 is
also the first issue to put real content in `voidcraft-adapter-fabric`,
`voidcraft-adapter-fabric-client`, and `voidcraft-client` — all three were,
until now, declared-but-empty structure from Issue #4.

The issue asks for physical Helm/Engineering stations, real alerts derived
from causal power/thermal state, a bounded external-view prototype, and
accessibility hooks — a genuinely large vertical slice touching every layer
from domain logic to Fabric block registration. This record is organized
around the decisions that shape, and sometimes had to widen, the boundary
Issue #18 approved.

## Decision D1 — Reactor commands are five more station command kinds, not a special case

`voidcraft:reactor.scram`, `.shutdown`, `.restart`, `.flush_coolant` (actions)
and `.set_target` (desired state) join `StationCommandKinds.registered()`,
each with a handler mirroring `PowerPriorityHandler`/`PowerBreakerHandler`
exactly: stage 9 resolves the reactor component against the registry, stage
10 calls `ReactorCommands` with `PowerCommandOrigin.SERVER` since the station
pipeline already ran the authority/lease/sequence/rate checks that origin
gate exists to repeat for the legacy path. `PowerFaultTranslation` — already
shared by the two power handlers — now also translates `RESTART_BLOCKED` and
`FLUSH_UNAVAILABLE`. No new fault vocabulary was needed.

## Decision D2 — Alerts are a pure read over already-committed state, never a new authority

`BridgeAlertSystem` (`dev.voidcraft.domain.bridge`) takes only
`ReactorThermalSystem` and derives `BridgeAlertView` — a ship-wide
`AlertLevel` plus bounded individual `BridgeAlert`s — from
`ThermalAlarmLevel`, non-`RUNNING`/`SHUTTING_DOWN` reactor mode (the
"impact-independent power loss" the issue names explicitly), and overloaded
`NetworkLoadStatus`. It steps nothing and stores nothing: every alert traces
to a condition another system already computed and committed, matching the
issue's non-goal against fabricated Tactical/Science data by construction —
there is no path to alert on either, because neither name appears in the
sources the derivation reads.

## Decision D3 — Station projections are role-gated, not merely relation-gated

`ReactorShipProjection` (Issue #17) deliberately gives any owner/ally only a
ship-wide aggregate — no node id, no cell — because it goes to *every*
observer with that relation, not only Engineering's crew. Engineering's own
console needs per-reactor and per-network detail, which is a different
disclosure question: not "is this observer allied" but "is this observer's
seated role granted the POWER domain". `HelmStationProjector` and
`EngineeringStationProjector` (`dev.voidcraft.replication.bridge`) take that
permission flag from the caller — already resolved from the requesting
session's role via `StationPermissions` — rather than re-deriving it, keeping
the projector itself as ignorant of station sessions as
`ReactorProjector` is. `BridgeAlertProjector` applies a two-tier version of
the same split: ship-wide severity is crew information every station shares
(it drives ambient lighting any crew member should see), individual alert
entries are role information exactly like Engineering's detail.

## Decision D4 — Physical binding is a direct `StationGateway` call, not the component-discovery catalog

`ComponentDiscoveryCatalog`/`IncrementalComponentDiscovery` (Issues #9/#10)
exist to turn placed blocks into `ComponentRecord`s with health, capability,
and persistence — the right model for thrusters and power nodes, which
`PowerDiscoveryRules`/`ThrusterTypes` already use, but no in-game block
content for either exists yet either (VISION.md: "in-game conduit block/item
content remains for a later content issue"). A station is simpler than a
component: it is (`ship`, `role`, `cell`, `sharing`) with no health and no
capability query. Routing it through the component pipeline would mean
authoring a `bridge/station` component type and its extension codec only to
immediately discard everything that machinery is for. Instead,
`BridgeStationBlockEntity` resolves its own ship and ship-local cell each
tick through `StationGateway.shipAt`/`cellOf` (themselves thin wrappers over
`ShipLocatorPort`/`ShipStatePort`, which application already depends on
domain for) and calls `StationGateway.bindStation` directly once. Binding is
therefore **not persisted** — a restart re-binds from the placed block on its
next tick, which is consistent with Issue #18's own choice not to persist
sessions/leases and is simpler than adding a new persistence surface for one
issue's three block types.

## Decision D5 — Console networking is entirely vanilla; Helm control is discrete presets, not analog packets

Every console (Helm, Engineering, the external-view instrument) is a
`MenuProvider` opened by right-click, syncing state through vanilla
`ContainerData` (the same mechanism a furnace or brewing stand uses — the
server writes into a shared int array each tick and the client receives
automatic deltas) and accepting commands through vanilla
`clickMenuButton`/`ServerboundContainerButtonClickPacket`
(`AbstractContainerMenu.clickMenuButton`, dispatched server-side to
`BridgeStationBlockEntity.handleButton`). No custom Fabric packet channel
exists anywhere in this issue. The tradeoff this forces: Helm cannot offer
true continuous analog stick input over this surface, so
`HelmManeuvers` exposes nine full-deflection presets (six-axis translation,
yaw, all-stop) and an emergency stop rather than a joystick — a bounded,
honest simplification matching a physical ship's helm console more than a
flight-sim HOTAS, and one that keeps the entire transport layer inside
mechanisms this project could get real compiler and architecture-gate
feedback on rather than a hand-rolled packet codec written blind against a
pinned Fabric API version this environment cannot run.

## Decision D6 — `voidcraft-adapter-fabric-client` may now depend on `voidcraft-adapter-fabric`

Discovered, not designed in advance: `MenuScreens.register` needs the exact
`MenuType`/`AbstractContainerMenu` subtype the server registered, and the
`Block`/`BlockEntityType`/`MenuType` registries this issue's console content
needs are common code — correct on a dedicated server and a physical client
alike — but the two Fabric transport modules previously shared no dependency
capable of naming a Minecraft type (`voidcraft-model`/`voidcraft-contract`
are `MINECRAFT_OUTSIDE_PLATFORM`-forbidden). `verification/issue-2-architecture/rules/module-rules.txt`
gains one edge, `allow voidcraft-adapter-fabric-client voidcraft-adapter-fabric`,
scoped in the module's own README to common content, not client-only or
server-only types. `checkArchitectureSources`/`checkArchitectureBytecode`
pass clean against the amended graph. This is the same kind of boundary
correction ADR-0018 Decision D-026 recorded when a real second consumer
proved an earlier per-kind coalescing rule wrong — the graph is amended when
real content proves it incomplete, not worked around silently.

## Decision D7 — The external view is a real instrument display, not a claimed exterior camera

**Superseded in part by ADR-0046 (Issue #215).** The restriction against an exterior render pass
below records the first bridge slice's scope and verification rationale. `BridgeViewportScreen`
remains the original instrument display; ADR-0046 adds the separately named physical hull-camera
and `viewscreen` path, with its own bounded target budget and visual evidence requirements.

The issue explicitly forbids claiming "final viewscreen/window rendering
compatibility" and asks for a "bounded" prototype with "documented
rendering/conflict constraints." A true exterior camera pass (a second render
target, a portal-style framebuffer) is substantial, version-sensitive Fabric
rendering-pipeline work with real risk of subtly wrong behavior that only a
running client on a real display could catch — and this environment has no
display. `BridgeViewportScreen` instead draws the same real, authoritative
kinematics (velocity vector, speed) and ship-wide alert state Helm's console
shows, as a procedural attitude/motion instrument (a ring, a vector, a
numeric readout) — real data, honestly presented as an instrument rather
than a window. **Documented constraints:** no exterior rendering of any
kind; no target, planet, or ship overlays (matching the non-goals exactly,
since nothing here even has that data); a single viewport type with no
multi-viewport composition; unverified against a live display, the same
honesty this ADR's status line states for the rest of the client surface.

## Decision D8 — Accessibility settings gate a real effect, not a declared-but-unused flag

`AccessibilityConfig` (`dev.voidcraft.client.bridge`, engine-agnostic,
JSON-persisted by `voidcraft-adapter-fabric-client`'s `AccessibilityHolder`)
declares `motionReduced`/`flashReduced`/`shakeReduced`/`volumeScale`/
`colorSafePalette`/`textAlternatives`. Only one presentation effect exists in
this issue to gate — a pulsing red border at critical ship alert
(`BridgeAccessibleEffects.borderColor`) — and `flashReduced` genuinely
disables the pulse in favor of a steady color; the other fields are declared
now, ahead of the motion-heavy exterior/damage presentation and alarm audio a
later issue adds, so those effects have one settings surface to check on
arrival rather than needing their own. `textAlternatives` defaults `true`
because every console already draws alert level as text alongside color, not
color alone.

## Decision D9 — Named honest simplifications

- **One session incarnation per actor, not a full reconnect-race model.**
  `SessionKey(actorKey.value(), 1)` is constant; `openSession`'s existing
  reconnect-supersedes-and-revokes behavior is never exercised because a
  disconnect (`ServerPlayConnectionEvents.DISCONNECT`) and a menu-close both
  close the session first. An ungraceful drop is caught by
  `StationPolicy.sessionTimeoutTicks()`'s existing sweep, not by incarnation
  tracking. A full per-connection incarnation counter is future work if a
  faster-than-timeout reconnect race is ever observed to matter.
- **Engineering controls one reactor per ship.** `BridgeStatusSource.primaryReactorComponentKey`
  answers with the first reactor `ReactorThermalSystem.last` reports; a
  multi-reactor selection UI is not built. Named once here rather than
  silently, per this repository's "no silent caps" convention.
- **Command submission and station tick-driving run once per server tick
  from `startTick`, not inside a modeled P3 window with a queued inbox.**
  `StationGateway.submit` is called directly from a block entity's
  interaction handler on the server thread; `StationTickDriver.ingest` then
  drains whatever is queued once per tick. This is close to, but not
  identical to, ADR-0002's phase-exact P3 boundary — building the queued
  variant blind, with no server to time it against, was judged higher risk
  than this documented approximation.
- **No live client verification.** Every claim in this record is proved by
  unit/integration tests and by full compilation of both Fabric/Loom source
  sets against the pinned toolchain; no dedicated-server-plus-client smoke
  run happened, because this environment has no display. This is the same
  documented absence Issues #12, #13, and #18 recorded for their own
  live-client claims.

## Rejected options

- **A custom Fabric networking channel for Helm continuous stick input.**
  Rejected for D5's reasons: real risk of a subtly wrong hand-rolled codec
  against an API version this environment cannot exercise, for a control
  scheme (discrete maneuver presets) that is itself a legitimate, simpler
  design for a physical console.
- **Routing station binding through the component-discovery catalog.**
  Rejected per D4: a station has no health or capability to justify the
  machinery, and no gameplay block content exists yet to mirror.
- **A true rendered exterior camera for the external view.** Rejected per
  D7: the risk/verification tradeoff in an environment with no display was
  judged unacceptable for a first slice; the issue's own acceptance
  criterion asks for a bounded, documented prototype, not a finished window.

## Verification

- `./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.bridge.*'`
  and `--tests 'dev.voidcraft.domain.station.*'` — reactor handlers and alert
  derivation.
- `./gradlew :voidcraft-replication:test --tests 'dev.voidcraft.replication.bridge.*'`
  — role-gated projections.
- `./gradlew :voidcraft-application:test --tests 'dev.voidcraft.application.station.StationGatewayTest'`
  — ship/cell resolution, binding, sessions, leases, submission.
- `./gradlew compileJava compileClientJava` — the full Fabric/Loom platform,
  both source sets, against the pinned Minecraft/Fabric/Valkyrien Skies
  toolchain.
- `./gradlew checkArchitectureSources checkArchitectureBytecode verifyClientOnlyPackaging checkFormat`
  — the amended module graph, client-only packaging (including the
  `verifyClientOnlyPackaging` delimiter defect this issue found and fixed;
  see the verification README), and formatting.
- `./gradlew build` — every module's full test suite plus every gate above,
  green.
