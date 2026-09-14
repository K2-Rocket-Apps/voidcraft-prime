# Issue #33 — independent review, findings, and disposition

Two reviewers ran in separate agent contexts against the first cut of this change, with
deliberately different briefs, as `AGENTS.md` prescribes. Both ran the suites themselves; one wrote
throwaway probes to measure behaviour rather than reason about it.

| Reviewer | Brief |
|---|---|
| A | Test rigour and verification honesty: which of these tests would still pass if the thing they name were broken? |
| B | Architectural and compositional fidelity: does the harness actually reproduce the production tick, and does it respect ADR-0002's module edges? |

The briefs were disjoint by design and the findings bear that out: only one finding was reported by
both, and it was the most serious one.

## The finding that mattered most, and what it uncovered

**Both reviewers, independently:** `RepairSystem.onDamageCommitted` had *zero* test coverage
anywhere in the repository, and the harness's `cutAndReport` helper bypassed it — editing a block
and hand-writing a work order — while its javadoc claimed to be "the exact call `onDamageCommitted`
makes". Reviewer B enumerated six ways the two differed, and pointed out that
`DamageEngineIntegrationTest` in the same source set already composes a real `DamageEngine` over
the fake Ship API, so nothing forced the shortcut.

Acting on it changed the outcome of the issue. The harness now fires a real one-cell ray through
`DamageEngine.submit`, and every task in every integration case is minted by
`onDamageCommitted` reading a committed `DamagePlan`. Doing that immediately failed six cases, and
the reason was not the tests:

```text
blockAfterHit     = minecraft:air
compAfterHit      = ComponentRecord[... operatingState=DESTROYED, revision=rev#2 ...]
wattsAfterHit     = 0
blockAfterRepair  = voidcraft:power_conduit
compAfterRepair   = ComponentRecord[... operatingState=DESTROYED, revision=rev#2 ...]
wattsAfterRepair  = 0
```

A conduit severed by real damage and then repaired through the production path **never came back**.
Damage commits blocks with `commitWithoutStructureNotification` and marks the component
`DESTROYED` rather than removing it, so discovery never learns the cell emptied; putting the block
back then leaves the stale destroyed record occupying the cell, and the restored block conducts
nothing. Issue #33's acceptance criterion 3 did not hold against committed damage at all — only
against a hand-mined block, which is what the first cut's shortcut had been simulating.

The production fix is `RepairSystem.clearDestroyedComponentAt`: a committed block repair drops a
`DESTROYED` component at that cell so the ordinary discovery path re-authors it from the block that
is now really there. It is deliberately narrow — a merely damaged component is the `COMPONENT`
family's work and keeps its identity — and it also makes a cell refilled with a *different* block
(an emergency cable over a lost conduit) author as what it now is. `wattsAfterRepair` is the
pre-damage figure after the fix, and `theBlockLandsBeforeThePowerDoes` proves it arrives through
topology rather than by patching.

This is the review bar `AGENTS.md` asks for: a reviewer found something real, the fix was made, and
it was re-verified by execution.

## Reviewer A — test rigour

| # | Finding | Disposition |
|---|---|---|
| 1 | The emergency cable's "capacity limit" was claimed as proved and is not. `PowerAllocationSystem` never reads an edge rating (ADR-0012 D6 makes allocation a declared-capacity contract), so a cable rated 4 carries a demand of 8 in full. The class javadoc asserted overload was "proved against the real power topology in the integration harness"; no such case existed, and `deliveredWatts <= baseline` was satisfied by equality. | **Fixed, and the claim reversed.** The false javadoc is gone. `theCablesLowerRatingCarriesNoThroughputConsequenceYet` now pins the measured truth — full demand served over a rating-4 link — and says in its own comment that it must be rewritten, not deleted, when edge-limited flow lands. ADR-0038 D3, `VISION.md`, and the evidence README now all record the gap instead of claiming the criterion. |
| 2 | `aFloodedIngressStaysWithinItsRetainedBounds` was a dead loop asserting `0 <= 64`: the earlier rounds saturated the task cap, so every `report` returned empty, `start` was never called, and the assertion would pass with the active-action bound deleted. | **Fixed.** Split into two cases. The task-cap case now asserts the bound *exactly*. The action-cap case is sized to keep task headroom, asserts exactly `maxActiveActions` starts, asserts every refusal is `TASK_BUSY` by name, and asserts escrow is held for exactly the admitted ones. |
| 3 | `onDamageCommitted` and `kindFor` had no coverage; the harness chose the kind, so a `power_conduit → HULL_SEAL` regression passed the whole suite. | **Fixed** — see above. `committedDamageAloneDerivesTheFamilyAndTheReplacementBlock` asserts the family, the replacement block, and the tool are all derived from the committed plan, for two different block types. |
| 4 | `MAINTAIN_EMERGENCY_CABLE` was untested through `RepairSystem` anywhere, while `RepairFamilyScenarioTest`'s javadoc claimed "every scoped repair kind". | **Fixed both halves.** `maintainingACableExtendsItsLifetimeThroughTheSameActionContract` drives a second click on a live cable through the real action path. The javadoc now names the six kinds it covers and says why the two cable kinds are covered elsewhere. |
| 5 | `RepairLocationGateway` — the real range and reach code, and a named ship-local-to-world conversion — had no test, while every range case stubbed the access port. | **Fixed.** `RepairLocationGatewayTest` (8 cases) covers all four `ProximityVerdict` branches, the unavailable-ship branch, the exact query contents, a component target's own cell, the `worldTarget` conversion against a translated frame, and the null-port guards. |
| 6 | `run(600)` bought nothing: `assertTrue(restored > vented)` passed after a single tick. | **Fixed with measurements.** The curve was measured (45% of sea level at 300 ticks, ~12% equilibrium by 1,500; refilling to 100% by 3,500 after sealing). The case now vents 700 ticks and asserts below 30%, then seals and asserts above 70%. A companion case proves an *unsealed* breach does not recover over the same window, so the seal is what the recovery depends on. |
| 7 | The harness's "`VoidcraftBootstrap`'s order, not a convenient one" claim was inaccurate at P4 and in the P8 tail. | **Fixed** — see Reviewer B 3 and 4. |
| 8 | `RepairFixtures`' 4-arg `hull(...)` returned an `inventory()` wired to nothing, and non-`full` fixtures returned `hazards()`/`coolant()` the system never consults. | **Fixed.** Those accessors now throw a named `IllegalStateException` naming the remedy, rather than handing back a decoy that passes assertions for the wrong reason. |
| 9 | The ledger recorded `reserve` only on success, so "never asked" and "asked and refused" were indistinguishable. | **Fixed.** It now records `reserve` or `reserve-refused` unconditionally. |
| 10 | The six failure cases asserted the ledger and `INTERRUPTED`, never the fault code, so `protection`, `range`, and `tool` were indistinguishable from each other. | **Fixed.** Each case now carries and asserts its own expected `RepairFaultCode`. |
| 11 | `startMany` used `orElse(null)`, so exhausting task headroom surfaced as an opaque NPE rather than a readable failure. | **Fixed.** It throws a named `AssertionError`, and the backlog case now leaves explicit headroom for the actions it starts. |
| 12 | Smaller: `SPARE_INTERIOR` was unused scaffolding; the block-family case never checked `blocks().committed()`; the damage-control assertions checked only non-emptiness. | **All fixed.** The unused cell is deleted; the family case asserts exactly one plan containing exactly one `SetBlock` at its own cell; `theDamageControlTaskNamesTheCellTheToolAndTheReachPrerequisite` asserts the tool, the `physical:reach` prerequisite, and the hit's own provenance. |

Reviewer A found nothing real on flakiness or on assertions-against-self beyond the two listed, and
said so rather than padding.

## Reviewer B — architectural and compositional fidelity

| # | Finding | Disposition |
|---|---|---|
| 1 | `cutAndReport` differed from `onDamageCommitted` in six ways, and no durable breach cell was ever minted — so the hull cases were sealing a plain hole, not a breach. | **Fixed** — see above. Hull cases now seal a real breach cell minted by `CompartmentTopologySystem.onDamageCommitted`. |
| 2 | The harness passed `Optional.empty()` for the hazard and coolant ports while claiming shipped wiring, making `SUPPRESS_HAZARD` structurally unreachable — and `RepairFixtures.full(...)` in the same change already wired them correctly. | **Fixed for coolant, disclosed for hazards.** The coolant seam is now the real `ReactorThermalSystem` (`coolingDamaged`/`repairCooling`), exactly as production composes it. Hazards stay out with the reason written into the constructor: no production path mints a `SUPPRESS_HAZARD` task at all today, so composing `HazardSystem` would add a collaborator no case could reach through the repair loop. |
| 3 | P8 ran ownership before the mirror sweep; production is the reverse, letting the harness converge a tick earlier than production for registry-driven changes. | **Fixed.** Swapped to production's order. This mattered: one-tick separation is exactly what the suite's flagship case measures. |
| 4 | P4 published atmosphere before power; production is the reverse. | **Fixed.** Swapped. |
| 5 | `CountingInventory` never refused `reserve` (so `MATERIAL_MISSING` was unreachable across the whole integration suite) and granted a re-reserve after consume, where `FabricRepairInventory` refuses. | **Fixed.** Both guards ported from the production port. `anEmptyStoreRefusesTheRepairAtTheIntegrationLevel` now reaches `MATERIAL_MISSING`. |
| 6 | `repairTaskAt` filtered by cell alone; production resolves a click through `RepairSystem.taskAt`, which filters by cell **and** equipped tool. | **Fixed.** It delegates to `repairs.taskAt`, and `theWrongToolFindsNoWorkAtADamagedCell` proves a hull sealer is not offered a severed conduit. |
| 7 | Composition was a subset of production's without saying so: no `damage.addCommitObserver`, no `governGeneration`, no P0 `reconcileLifecycle`, no `DecompressionSystem`. | **Mostly fixed, remainder disclosed.** Both commit observers, `governGeneration(reactors)`, and P0 `reconcileLifecycle()` are now wired. `DecompressionSystem`, `HazardSystem`, shields-as-a-system, replication, and persistence are named as deliberate omissions in the class javadoc and in `step`'s own comment. |
| 8 | Budgets were doubled against production's, and one was a bare literal. | **Fixed.** Three named constants carrying `VoidcraftBootstrap`'s own values (4,096 / 4,096 / 256). |
| 9 | Same decoy-collaborator finding as Reviewer A 8. | **Fixed** — see above. |
| 10 | The evidence README linked to this file before it existed. | **Fixed** — this file. |
| Conventions | Import order, undocumented package-private fields and accessors, `atmosphereGas` vs `gas` naming against the composition root, ignored return values in two helpers. | **Fixed.** The ten collaborator fields and both identity accessors are documented, the gas system is renamed `atmosphereGas` to match `VoidcraftBootstrap`, and `repairAndReadWattsOnCommitTick` now fails loudly on a refused start instead of after 128 wasted ticks. |

Reviewer B confirmed ADR-0002 module-boundary conformance is clean — every import in the new
`voidcraft-adapter-fake` files resolves to `adapter.fake`, `domain`, `model`, `java.util`, or JUnit
— and noted for future reviews that `checkArchitectureBytecode` scans `sourceSets.main` only, so
test sources are covered by the source gate alone.

## Re-verification after the fixes

```bash
./gradlew -Porg.gradle.java.installations.paths=/opt/jdks/jdk-17.0.20.1+1 \
  --dependency-verification=lenient \
  :voidcraft-domain:test :voidcraft-adapter-fake:test :voidcraft-application:test \
  :voidcraft-model:test :voidcraft-persistence:test \
  checkFormat checkArchitectureSources checkArchitectureBytecode verifySelectedPins
```

All green. 86 repair cases across the eight classes, of which 73 are new in this change.

## What review did not reach

Neither reviewer could execute the root project's `:test` task, and neither treated that as a
finding about this change: the root `testRuntimeClasspath` asks for both LWJGL 3.3.1 and 3.3.2
against a lockfile pinning 3.3.1 strictly, a conflict recorded on Issue #33's own thread since
2026-08-27. The Fabric ingress adapters and the Issue #31 cascade harness therefore remain
unexecuted here, and the evidence README states that rather than working around it.
