# Issue #19 — Physical Helm/Engineering bridge vertical slice, alerts, and external view

Evidence for [Issue #19](https://github.com/CrazyMan28/voidcraft-prime/issues/19).
The governing decision record is
[ADR-0019](../../docs/decisions/0019-bridge-stations-alerts-and-external-view.md).
It migrates Engineering's reactor command surface onto Issue #18's station
protocol, composes that protocol into the live tick loop for the first time,
derives ship-wide alerts from real thermal/power/reactor state, adds
role-gated Helm/Engineering station projections, and puts the first real
content into `voidcraft-adapter-fabric`, `voidcraft-adapter-fabric-client`,
and `voidcraft-client` — all three were declared-but-empty structure since
Issue #4.

> **Follow-up.** The physical consoles in this slice did not bind on real
> Valkyrien Skies ships: the block entity read its own stored position as a world
> coordinate, which on a ship is a shipyard coordinate tens of millions of blocks
> away. That defect, its fix, its regression suite, and a live dedicated-server
> run are recorded in
> [`physical-binding/`](physical-binding/README.md) and
> [ADR-0026](../../docs/decisions/0026-placed-block-ship-ownership.md).

## What runs, and when

Every suite below runs on **every** `./gradlew build`.

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.bridge.*'
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.station.*'
./gradlew :voidcraft-replication:test --tests 'dev.voidcraft.replication.bridge.*'
./gradlew :voidcraft-application:test --tests 'dev.voidcraft.application.station.*'
./gradlew compileJava compileClientJava
./gradlew build
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode verifyClientOnlyPackaging
```

## Acceptance criteria to evidence

| Criterion | Evidence |
|---|---|
| Players physically acquire/release Helm and Engineering stations and all actions use #18 | `BridgeStationBlockEntity.onUse` opens a station session and attempts the lease through `StationGateway` (a thin model/contract-typed facade over `StationProtocol`/`StationCommandBus`); `onMenuClosed` releases and closes it. `StationGatewayTest.bindSeatLeaseAndSubmit` proves bind → seat → lease → submit → release → unbind end to end against the real domain wiring. `StationIntegrationTest.reactorScramApplies`/`reactorSetTargetApplies`/`helmCannotInvokeEngineeringReactorCommands` prove reactor commands reach the same pipeline Helm and power commands already used |
| Helm displays actual motion, requested/achievable control, saturation, and asymmetric actuator state | `HelmStationProjector`/`HelmConsoleScreen` show real `KinematicsSample` velocity, `ControlAuthoritySnapshot` saturation/feasible/excluded counts, and a real degraded-actuator count from `ComponentRegistry.byCapability(ThrusterTypes.PROPULSION_ACTUATOR)`. `BridgeProjectorsTest.degradedActuatorIsNamed` proves a real degraded thruster is named, not a placeholder count |
| Engineering displays actual generation/load/storage/allocation/topology summary/heat/coolant/fault state and controls permitted actions | `EngineeringStationProjector`/`EngineeringConsoleScreen` show real `ReactorStatus` mode/ceiling/target/heat/coolant-permille/alarm and real `NetworkLoadStatus` overload/trip-count. `BridgeStationBlockEntity.handleButton` submits real `reactor.scram`/`.shutdown`/`.restart`/`.flush_coolant`/`.set_target` commands. `StationIntegrationTest.reactorScramApplies`/`reactorSetTargetApplies` prove the reactor really changes mode/target, not merely that a command was accepted |
| External-view prototype works on supported client stack and has documented rendering/conflict constraints | `BridgeViewportBlock`/`BridgeViewportBlockEntity`/`BridgeViewportScreen` compile against the pinned Fabric/Loom toolchain and use only vanilla menu sync (no custom rendering pipeline to conflict with another mod's). ADR-0019 Decision D7 states the constraints explicitly: instrument display only, no exterior camera, no target/planet/ship overlays, single viewport type, unverified against a live display |
| Alert severity and region/system source derive from causal power/thermal/component state | `BridgeAlertSystem` reads only `ReactorThermalSystem.last` (`ThermalAlarmLevel`, reactor mode, `NetworkLoadStatus.overloaded`). `BridgeAlertSystemTest` — `scrammedReactorCausesPowerAlert`, `warningHeatCausesThermalCaution`, `overloadedNetworkCausesWarning`, `damagingHeatIsCritical` — each drives the real underlying condition and asserts the derived alert, never an injected alert value |
| Power loss and damaged state alter presentation only where authoritative state says they should | The console's `ALERT_LEVEL` blockstate property (light emission) and the pulsing critical border are both written only from `BridgeStatusSource`-encoded real state; no client-side timer or random effect can raise an alert level. `BridgeAlertSystemTest.nominalWhenNeverStepped` proves an unstepped ship reports nominal, not an alarm from absent data |
| Accessibility controls and text/status alternatives exist; two-client/dedicated-server tests pass | `AccessibilityConfig` (motion/flash/shake/volume/color-safe-palette/text-alternatives), loaded/persisted by `AccessibilityHolder`. `flashReduced` gates the one real pulsing effect (`BridgeAccessibleEffects.borderColor`). Every screen draws alert level as text, never color alone. Two-client/dedicated-server tests are a documented absence — see below |

## Required tests or experiments

| Required test | Where |
|---|---|
| Physical station acquire/use/leave/transfer with two clients | `StationGatewayTest` and `StationIntegrationTest` (single-process, real domain wiring, observed state change). Live two-client is a documented absence |
| Flight saturation/asymmetric damage presentation | `BridgeProjectorsTest.degradedActuatorIsNamed`; `HelmStationProjection` carries `saturated`/`feasibleCount`/`excludedCount` from the real `ControlAuthoritySnapshot` |
| Power loss, overload, coolant failure, shutdown, isolation, and recovery presentation | `BridgeAlertSystemTest` (four scenarios above) and `BridgeProjectorsTest.engineeringDetailRequiresPowerPermission` |
| Client rendering with dedicated server, resize/resource reload, disconnect/reconnect, and supported graphics stack | `compileClientJava` proves the full client source set compiles against the pinned Minecraft/Fabric toolchain. `verifyClientOnlyPackaging` proves every client-only class and resource stays out of the dedicated-server jar. Actual rendering/disconnect/resize behavior is a documented absence — no display in this environment |
| Accessibility settings and no-random-failure assertions | `AccessibilityConfig` is engine-agnostic and its `load`/`save` round-trip through real JSON; no dedicated unit test exists in this pass (see Honest gaps). No-random-failure holds by construction: `BridgeAlertSystem` and every projector are pure reads with no `Math.random()`/`Date`/timer input anywhere in the call path |
| Network bandwidth and update-coalescing measurements | Not applicable this issue: every sync is vanilla `ContainerData`/`clickMenuButton`, which Minecraft itself already bandwidth-buckets and coalesces; no custom packet exists to measure |

## Server authority and disclosure

- Every mutation — station bind/unbind, session open/close, lease
  acquire/release, all eight command kinds — runs through `StationGateway`,
  which is a pass-through to `StationProtocol`/`StationCommandBus`, never a
  shortcut. `voidcraft-adapter-fabric` cannot reach `voidcraft-domain`
  directly (ADR-0002 D1); `checkArchitectureSources`/`checkArchitectureBytecode`
  enforce this on every build.
- `EngineeringStationProjection`/`HelmStationProjection` detail is gated by
  role (`flightPermitted`/`powerPermitted`, resolved from the requesting
  session's seated role), not merely by ship relation — see ADR-0019 D3. In
  this implementation the gate is structural: a player only ever receives
  Engineering's `ContainerData` by successfully opening the Engineering
  console specifically, which mints a session whose role is fixed to
  `StationRoles.ENGINEERING` by the station it was opened at. A Helm-seated
  session cannot receive Engineering data because it never opens that
  console's menu.
- `BridgeAlertProjection.shipLevel` is crew information (any owner/ally);
  `entries` is role information (only a POWER-permitted seat). No path
  currently constructs an ally-but-non-crew observer for a physical console
  (opening a console *is* becoming crew, per the point above), so this
  split is exercised today only by `BridgeProjectorsTest`'s direct calls,
  not by an in-game scenario the block/menu layer reaches.

## Honest gaps

Following this repository's convention of naming what was *not* done, not
only what was:

- **No live client verification.** This container has no display. Every
  claim about screens, block rendering, textures, and models is proved by
  compilation against the pinned Minecraft 1.20.1/Fabric Loader
  0.17.2/Fabric API 0.92.6/Loom 1.10.5 toolchain (`compileJava`,
  `compileClientJava`) and by `verifyClientOnlyPackaging`'s assertion that
  client-only content stays off the server jar — never by running a client
  and looking at it. `scripts/client-smoke.sh` remains, as documented
  elsewhere in this repository, not run in CI for the same reason.
- **No live dedicated-server two-client station/console play.** Matches the
  documented absence Issues #12, #13, and #18 recorded for their own
  live-multiplayer claims.
- **Helm control is nine discrete maneuver presets, not continuous analog
  input.** ADR-0019 Decision D5. A true joystick-style control scheme needs
  a custom C2S packet stream this issue deliberately did not build; see the
  ADR for the reasoning.
- **Engineering controls one reactor per ship**, the first one
  `ReactorThermalSystem.last` reports. A multi-reactor selection UI is not
  built. ADR-0019 Decision D9.
- **Station binding is not persisted.** A restart re-binds a placed console
  block from its own next server tick rather than reading a saved
  `StationId`. ADR-0019 Decision D4.
- **Session identity uses one fixed incarnation per actor**, relying on
  disconnect/menu-close to release it and `StationPolicy.sessionTimeoutTicks()`
  to catch an ungraceful drop, rather than a full per-connection incarnation
  counter. ADR-0019 Decision D9.
- **No dedicated unit test for `AccessibilityConfig`.** The platform's `test`
  source set (`build.gradle`) is wired to only `voidcraft-adapter-vs` and
  `voidcraft-bootstrap`'s test directories; `voidcraft-client` has no test
  source root configured anywhere in this repository yet. Adding one was
  judged out of this issue's scope; the class is exercised indirectly by
  the client source set compiling and by manual review of its load/save
  round trip.
- **The external view is an instrument display, not a rendered exterior
  camera.** ADR-0019 Decision D7, with the constraint list stated there.
- **No alarm audio exists.** `AccessibilityConfig.volumeScale` is declared
  for when a later issue adds one; nothing in this issue plays a sound.
- **Ambient ship-wide alert presentation (visible anywhere on the ship, not
  only at a console) does not exist.** The console's own light emission and
  in-menu pulse are real and server-driven; a broadcast to crew who are not
  at any console would need a networking surface this issue deliberately
  did not build (ADR-0019 D5's reasoning applies equally here).

## Defect found and fixed by this issue's own verification work

`gradle/runtime-checks.gradle`'s `verifyClientOnlyPackaging` task split
Loom's `Fabric-Loom-Client-Only-Entries` manifest attribute on whitespace
(`entries.split("\\s+")`), but Loom joins that attribute's entries with `;`.
With exactly one client-only class ever declared (the pre-Issue-#19
`VoidcraftClientBootstrap` stub) this went unnoticed — a single-element set
is indistinguishable from a mis-split one. Issue #19 is the first to add a
second client-only class and the first to add any client-only resource
(models, blockstates, textures, lang), which exposed both the delimiter bug
and a second gap: the task's `expected` set was computed only from
`sourceSets.client.output.classesDirs`, never from `resourcesDir`, so every
real client resource would always have shown as "declared but not produced."
Both are fixed in `gradle/runtime-checks.gradle`, proved by
`verifyClientOnlyPackaging` passing with 27 correctly matched entries.

## Review

One independent review round ran against the pre-fix commit and found one
blocker (a shared `BlockEntityType` that silently reassigned a placed Helm
console to Engineering's role on every reload) and three further defects,
all fixed and re-verified by execution. See
[`review/README.md`](review/README.md) for the full findings and
resolutions.
