# ADR-0047: Placed power blocks — the reactor core as a fifth block, and a breaker's blockstate as a projection

- **Status:** **Proposed** — `power_breaker`, `power_generator`, `power_storage`, `power_consumer`,
  and `reactor_core` are registered Minecraft blocks and items following the
  `RepairRegistrations`/`PropulsionRegistrations` pattern; `PowerDiscoveryRules` (already wired
  since Issue #15) gains one more block-to-type rule for `reactor_core`; a breaker's placed
  blockstate is a read-only presentation of its committed `PowerLinkExtension.closed()`, pushed by
  a bootstrap-supplied status callback rather than decided by the block. Proved by discovery-rule,
  registration, client-asset, and fake-adapter placement/oracle/persistence tests on every
  `./gradlew build`.
- **Decision date:** 2026-09-22
- **Owner:** [Issue #127](https://github.com/CrazyMan28/voidcraft-prime/issues/127)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0012](0012-incremental-power-network-topology.md),
  [ADR-0016](0016-power-generation-storage-allocation.md),
  [ADR-0017](0017-reactor-heat-coolant-overload.md),
  [ADR-0026](0026-placed-block-ship-ownership.md),
  [ADR-0046](0046-placed-thruster-orientation-and-discovery-refusal.md)
- **Verification harness:** `PowerDiscoveryRulesTest`, `PowerBlockRegistrationTest`,
  `ClientAssetCompletenessTest`, and `PowerBlockPlacementIntegrationTest`, on every
  `./gradlew build`; `scripts/power-block-flight-smoke.sh` against a real dedicated server

## Context

Issue #15 (ADR-0012) registered five power component types and their discovery rules —
`PowerDiscoveryRules.registerInto` has authored `power/conduit`, `power/breaker`,
`power/generator`, `power/storage`, and `power/consumer` from placed blocks since that issue, and
`VoidcraftBootstrap` has wired it into the composition root the whole time. Only
`voidcraft:power_conduit` (Issue #33) and its temporary cousin `voidcraft:emergency_cable` were
ever registered as real Minecraft blocks. `power_breaker`, `power_generator`, `power_storage`, and
`power_consumer` had a `BlockTypeId`, a rule, a component type, and a codec — and no way for a
player to place one. Issue #130 registered the two thruster blocks and hit exactly this gap for
watts: a hand-built hull's actuators are correctly `POWER_STARVED`, because nothing a player could
place ever generates.

This issue closes that gap and adds the one thing that did not already have a rule: a placeable
reactor core.

## Decision D1 — `reactor_core` is a fifth registered block, sharing `power/generator`'s component type

ADR-0017 D1 gave generation ratings a ramped ceiling and a tuning profile **by role**, not by a
distinct component type: `ReactorThermalSystem.adoptDiscoveredReactors` adopts every published
`PowerNodeRole.GENERATOR` contribution into its reactor map, and `ReactorTuning.profileFor` picks
the warp-core profile purely from declared capacity (`declaredCapacityWatts >=
warpCoreThresholdWatts`, 512 W by default). There is no `PowerTypes.REACTOR` component type to
register and no separate discovery path to add. ADR-0046's own "what this does not decide" section
read that fact and drew the wrong conclusion from it — that Issue #127's "reactor core" therefore
names the same *block* as `power_generator`. It does not; that paragraph is corrected in place
rather than left to mislead the next reader.

The issue's own scope and acceptance criteria are explicit and were checked against the merged
code before writing a line of this: "Register a `voidcraft:reactor_core` block and its discovery
rule" is a bullet distinct from the one registering the other four, and "All four remaining power
blocks and `reactor_core` are registered as blocks and items" counts five. So `PowerTypes` gains a
seventh `BlockTypeId` (`CONDUIT_BLOCK`, `EMERGENCY_CABLE_BLOCK`, `BREAKER_BLOCK`, `GENERATOR_BLOCK`,
`STORAGE_BLOCK`, and `CONSUMER_BLOCK` already existed):

```java
public static final BlockTypeId REACTOR_CORE_BLOCK = new BlockTypeId("voidcraft", "reactor_core");
```

and `PowerDiscoveryRules.registerInto` gains one more registration, mapping it onto the *existing*
`GENERATOR` component type at a new constant, `DEFAULT_REACTOR_CAPACITY` (1024 W) — deliberately
at least `ReactorTuning.defaults().warpCoreThresholdWatts()` (512 W), so a placed reactor core is
adopted under the warp-core profile rather than the small auxiliary one an ordinary
`power_generator` gets. This is exactly the relationship `emergency_cable` already has to
`power_conduit`: two block types, one component type, different defaults — not a new discovery
path, not a new component schema, and not a change to `PowerTypes.descriptor` or
`PowerLinkExtensionCodec`, both of which key on component type and therefore need nothing new.
`PowerDiscoveryRulesTest.reactorCoreCapacityClearsTheWarpCoreThreshold` pins the relationship
against the shipped tuning defaults rather than a copied literal, so a future tuning change that
raises the threshold above 1024 fails loudly instead of silently downgrading every placed reactor
core to the auxiliary profile.

`ProductionMaterialCatalog` prices `reactor_core` the same `ship_system` profile the other five
power ids already use — that the id was previously *absent* from the catalog's list is further,
independent confirmation that it was never the same id as `power_generator`.

## Decision D2 — A breaker's blockstate is a projection, pushed by a bootstrap-supplied read callback

The issue's own invariant: "A breaker's authoritative open/closed value lives in its component
extension and is mutated only through `ComponentRegistry.update` via a component event — placing
or breaking the block must not become a second mutation path." `PowerNetworkSystem.setBreaker` is
already the only place `PowerLinkExtension.closed()` changes (reached from the Engineering console
or `/voidcraftdev power breaker`); this issue adds nothing to that surface. What it adds is a way
for the placed block to *show* the committed value.

`PowerBreakerBlock` (`voidcraft-adapter-fabric`) is a `BaseEntityBlock` with one boolean property,
`OPEN`, defaulting to `false` — closed, matching `PowerDiscoveryRules`' own default and the issue's
invariant that a freshly placed breaker must not silently cut a live network in half.
`PowerBreakerBlockEntity` ticks server-side only and, every tick, re-derives which ship and
ship-local cell it occupies (`StationGateway.siteOfPlacedBlock`, the same general-purpose "which
ship am I on" lookup ADR-0026 built for physical consoles — not a station-specific fact, despite
living in the station application package) and asks a new bootstrap-supplied callback,
`PowerBlockStatusSource.breakerClosed(ShipKey, BlockCell)`, what the breaker component there is
currently committed to. When that disagrees with the block's own presented `OPEN` value, it writes
the block state and nothing else.

**Why a read callback rather than a P8 block-mutation plan.** `ShipBlockPort.commit` — the
authoritative way a domain system changes a block — was considered first, mirroring
`EmergencyCableSystem`'s P8 removal plan. It was rejected for this narrow case: it would have
required teaching the shared, sealed `BlockMutation.SetBlock` a new optional field purely to carry
one block's boolean switch state (the same shape `BlockMutation.SetBlock`'s `facing` field already
took on for Issue #130, but for a presentation concern with no structural consequence — no
component is registered, removed, or reconciled by a breaker's blockstate flipping), and it would
have put a domain system in the business of driving Minecraft-visible state for a single block
class. The precedent this issue actually follows is `BridgeStationBlockEntity.updateAlertLight`,
which does exactly this — a `BlockEntity` re-deriving committed state every tick through a
bootstrap-supplied status source and writing its own presentation property when it changes,
guarded so an unchanged tick writes nothing. `PowerBlockBridge` is the same static-seam shape
`BridgeStationBridge` and `RepairInteractionBridge` already use: `voidcraft-adapter-fabric` may
depend only on `voidcraft-model`, `voidcraft-contract`, and `voidcraft-application` (ADR-0002 D1),
so a block entity that needs to read live `voidcraft-domain` state needs a callback the composition
root installs, not a direct import. `PowerBlockBridge` carries its own `StationGateway` reference
(the same instance `BridgeStationBridge` holds, installed alongside it) for exactly this reason:
`PowerBreakerBlockEntity` reaches `siteOfPlacedBlock` through the power package's own seam rather
than importing the station-named `BridgeStationBridge` for a capability that has nothing to do
with bridge consoles.

`PowerBlockStatusSourceImpl` (`voidcraft-bootstrap`) implements the callback with the same bounded
single-cell `ComponentRegistry.inRegion` query `IncrementalComponentDiscovery.reconcile` and
`inspect component` already use — no new registry index, no per-tick ship-wide scan. Re-deriving
every tick rather than latching the presented state is the same choice `PhysicalStationHost`
already made for station binding, for the same reason: a component discovery that has not caught
up yet, or a ship that unloads and returns, must recover on its own.

**Component discovery cannot itself flip a breaker's blockstate back to closed.**
`IncrementalComponentDiscovery.reconcile` revalidates a same-type, same-placement component rather
than re-registering it (ADR-0046 D4) — it does not call `registry.update` and does not touch the
existing extension. So even if a blockstate-only write happened to be observed as a structural
change (it is not routed through `ShipBlockPort.commit` at all, and nothing in this repository
treats a block-entity-owned property write as one), the worst case would be a harmless
revalidation, never a reset of a tripped breaker's `closed` flag. `PowerBreakerBlockEntity` never
calls anything that could register, update, or remove a component; the write goes to
`ServerLevel.setBlock` only.

## Decision D3 — Placement authority is a documented absence, not a policy invented here

The issue's multiplayer section asks: "Who may add a generator to someone else's ship is a real
question; if ADR-0026 does not already answer it, surface that as a blocker rather than inventing a
policy here." It does not. ADR-0026 answers *which ship owns an already-placed block* and *where a
physical station binds*; it says nothing about who may place a block on a ship they do not own.
Issue #130 registered two placeable blocks under the same silence and did not invent a policy
either — ordinary Minecraft block placement, gated by whatever protection or claim system already
governs the world a ship's blocks are stored in, is what decides today, for every placeable
Voidcraft block including these five. This record does not change that, and repeats Issue #130's
own posture rather than papering over the gap a second time: a real policy question, named, not
answered here.

## What this does not decide

- **No new allocator, topology, or reactor semantics.** `PowerDiscoveryRules.DEFAULT_LINK_CAPACITY`,
  `DEFAULT_GENERATION_CAPACITY`, `DEFAULT_STORAGE_CAPACITY`, and `DEFAULT_CONSUMER_DEMAND` are
  untouched; only `DEFAULT_REACTOR_CAPACITY` is new, and it is a discovery-rule default, not a
  balance change to `ReactorTuning`.
- **No per-block rating variation, no recipes, no progression.** Creative placement only, as the
  issue's explicit non-goals ask.
- **No coolant block content.** `voidcraft:coolant_conduit` (Issue #33) is unchanged; a reactor
  core functions under `ReactorThermalSystem`'s existing coolant model with no coolant block, the
  same honest gap ADR-0017 already recorded.
- **No engineering UI work.** The Engineering console (Issue #19) already reads and commands
  whatever the ship's first reactor is; a placed `reactor_core` becomes reachable through that
  existing surface with no console change.
- **No placement-authority policy.** See Decision D3.

## Verification

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.power.PowerDiscoveryRulesTest'
./gradlew test --tests 'dev.voidcraft.bootstrap.power.PowerBlockRegistrationTest'
./gradlew test --tests 'dev.voidcraft.bootstrap.assets.ClientAssetCompletenessTest'
./gradlew :voidcraft-adapter-fake:test --tests 'dev.voidcraft.adapter.fake.PowerBlockPlacementIntegrationTest'
./gradlew build
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode verifySelectedPins
scripts/dedicated-server-smoke.sh
scripts/client-smoke.sh
scripts/power-block-flight-smoke.sh
```
