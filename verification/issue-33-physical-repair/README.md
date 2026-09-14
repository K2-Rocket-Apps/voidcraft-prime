# Issue #33 — Physical repair and emergency cabling

Evidence for [Issue #33](https://github.com/CrazyMan28/voidcraft-prime/issues/33). The architecture
record is
[ADR-0038](../../docs/decisions/0038-physical-repair-and-emergency-cabling.md).

## What this pass changed

The repair contract — `RepairSystem`, `EmergencyCableSystem`, their model values, persistence,
application gateways, and Fabric ingress — landed earlier. What Issue #33 was still missing was the
evidence its own section 7 and section 8 ask for: most of the scoped repair families were never
driven through a refusal, the emergency cable was never shown carrying real watts, and nothing
anywhere proved the criterion the whole issue turns on — that a repair restores behaviour by
changing the physical cause rather than by writing the derived state.

Seventy-three executed cases are added across seven new test classes and one new integration
harness, bringing the repair suites to 86.

**One production defect was found and fixed on the way.** Building the evidence honestly — firing a
real hit through `DamageEngine` rather than editing a block and hand-writing a work order — showed
that a conduit severed by committed damage and then repaired through the production path never
came back. `DamageEngine` commits blocks with `commitWithoutStructureNotification` and marks the
component `DESTROYED` rather than removing it, so discovery never learned the cell had emptied;
restoring the block left the stale destroyed record occupying the cell and the restored block
conducted nothing. Acceptance criterion 3 did not hold against real damage at all — only against a
hand-mined block. `RepairSystem.clearDestroyedComponentAt` is the fix: a committed block repair
drops a `DESTROYED` component at that cell so the ordinary discovery path re-authors it from the
block that is now really there. It is the only production change in this pass.

## The criterion that needed a composition, not a unit test

Acceptance criterion 3 says downstream behaviour must be restored "only after topology/system
updates". A fixture that samples blocks cannot answer that, because it has no topology to be
behind. `RepairIntegrationHarness` therefore composes the shipped systems over the fake Ship API —
`IncrementalComponentDiscovery`, `CompartmentTopologySystem`, `CompartmentAtmosphereSystem`,
`PowerNetworkSystem`, `PowerAllocationSystem`, `RepairSystem`, `EmergencyCableSystem` — and drives
them in `VoidcraftBootstrap`'s phase order, with the repair system in P3 and P8 where the
production tick puts it.

`theBlockLandsBeforeThePowerDoes` is the case that falsifies the alternative. It reads the
allocation on the exact tick the repair's P8 mutation commits and asserts the downstream consumer
is still served **zero** watts, then settles and asserts the pre-damage figure returns. A repair
that patched allocation, or a graph, or a pressure, would report the restored figure on that first
tick and fail. Nothing in the suite sets a graph, a pressure, an allocation share, or a component
state by hand.

## Commands

Authoring host: Linux x86-64 (`Linux 6.18.44-fc-v24`), Temurin JDK 17.0.20.1+1.

```bash
./gradlew -Porg.gradle.java.installations.paths=/opt/jdks/jdk-17.0.20.1+1 \
  --dependency-verification=lenient \
  :voidcraft-domain:test :voidcraft-adapter-fake:test
./gradlew -Porg.gradle.java.installations.paths=/opt/jdks/jdk-17.0.20.1+1 \
  --dependency-verification=lenient \
  :voidcraft-model:test :voidcraft-persistence:test :voidcraft-application:test
./gradlew -Porg.gradle.java.installations.paths=/opt/jdks/jdk-17.0.20.1+1 \
  --dependency-verification=lenient \
  checkFormat checkArchitectureSources checkArchitectureBytecode verifySelectedPins
```

### The two flags, and why neither writes protected state

`-Porg.gradle.java.installations.paths` points Gradle at a JDK 17 toolchain. This image ships only
JDK 21 and the build requires 17; the flag selects an installation, it does not change one.

`--dependency-verification=lenient` is needed because upstream re-published the Fabric API 1.20.1
artifacts on 2026-09-01 — the served jars now carry `META-INF/FABRIC1.SF` signatures dated that
day, so their SHA-256 no longer matches the pins committed in `gradle/verification-metadata.xml`,
although each still matches its own upstream `.sha1`. The pins are stale against upstream, not
violated by anything in this change. `verification/issue-30-decompression-bulkheads/README.md`
records the same accommodation for the same class of reason.

**No flag in this change rewrites resolution state.** `--write-locks`,
`--refresh-dependencies`, and `--write-verification-metadata` were never passed;
`gradle/verification-metadata.xml`, `gradle.lockfile`, and `build.gradle` are untouched, as
`git diff` shows.

## What could not be executed here, and why

`./gradlew build`, the root `:test` task, `scripts/dedicated-server-smoke.sh`, and
`scripts/client-smoke.sh` all fail before they start in this environment, on a condition that
predates this change and is independent of it:

```text
Could not resolve all files for configuration ':testRuntimeClasspath'.
> Could not resolve org.lwjgl:lwjgl-glfw:3.3.1.
  > Cannot find a version of 'org.lwjgl:lwjgl-glfw' that satisfies the version constraints:
       ... 'org.lwjgl:lwjgl-glfw:3.3.1'
       ... 'org.lwjgl:lwjgl-glfw:3.3.2'
       Constraint path ... 'org.lwjgl:lwjgl-glfw:{strictly 3.3.1}' because of the following
       reason: dependency was locked to version '3.3.1'
```

The root project's runtime classpath asks for both LWJGL 3.3.1 and 3.3.2 while `gradle.lockfile`
pins 3.3.1 strictly. Resolving it means editing the lockfile, which `AGENTS.md` reserves for the
deliberate dependency-update flow and which is not this issue's work. The same conflict is already
recorded on Issue #33's own thread from 2026-08-27.

Two consequences are stated rather than worked around:

- Every module whose tests are named above **does** run, because those are ordinary Java
  subprojects. That covers all of this change's code.
- The root source roots — `voidcraft-bootstrap`, `voidcraft-adapter-fabric`, `voidcraft-client` —
  **compile** here (`./gradlew compileTestJava` succeeds) but their tests cannot be executed. The
  integration evidence was therefore built in `voidcraft-adapter-fake`, which is the module
  `PowerNetworkIntegrationTest` and `DamageEngineIntegrationTest` already use for exactly this
  purpose, rather than in the Issue #31 cascade harness that lives behind the blocked classpath.

No claim below rests on a command that did not run.

## Acceptance map

| Acceptance criterion | Executed evidence |
|---|---|
| Repair validates actor, role/context, location/range, tool, materials, target version/state, protection, hazard, interruption | `RepairLocationGatewayTest` covers the real reach mapping — all four `ProximityVerdict` branches, the unavailable-ship branch, the exact query it asks, and the ship-local-to-world conversion. `RepairFamilyScenarioTest.aNamedAccessRefusalAtStartSpendsNothingAndIsRepeatableForTheSameActionKey` drives `PROTECTION_DENIED`, `OUT_OF_RANGE`, `TOOL_MISSING`, `ACTOR_UNAUTHORIZED`, `CONTEXT_REFUSED`; `protectionWithdrawnMidWorkRefundsTheEscrowAndLeavesTheBreachOpen`, `anEmptyInventoryRefusesTheStartAndTheSameCrewSucceedsOnceRestocked`, `componentRepairRefusesAStaleRevisionWithoutSpendingTheCrewsMaterial`, `hazardSuppressionRemovesTheRetainedHazardAndRefusesWhenNothingIsBurning`, `eachFamilyEscrowsExactlyTheToolAndMaterialItsServerRecipeNames`, and `workIsRevalidatedEveryTickRatherThanOnlyAtStartAndCommit` |
| Hull sealing changes real blocks/seals and allows atmosphere restoration through normal topology/flow | `RepairRestorationIntegrationTest.sealingARealBreachLetsTheVentedRoomRepressurise` opens a wall with a committed hit — so the cell is a real durable breach minted by `CompartmentTopologySystem.onDamageCommitted`, not a plain hole — watches the published compartment fall below 30% of sea level, seals it through a committed P8 mutation, and watches the same room climb back above 70%. `anUnsealedBreachKeepsVenting` proves the seal is what the recovery depends on, and `lifeSupportDrawsRealWattsWhileRepressurising` proves the unit is drawing allocated power to do it |
| Conduit/component/console/coolant repairs change physical component state and restore downstream behaviour only after topology/system updates | `RepairRestorationIntegrationTest.aSeveredConduitIsRestoredAndDownstreamPowerReturns` and `theBlockLandsBeforeThePowerDoes` (see above); `RepairFamilyScenarioTest.everyPhysicalBlockFamilyRestoresItsOwnBlockTypeThroughAP8MutationPlan`, `componentRepairRestoresTheRegisteredComponentThroughItsRevisionFencedUpdate`, and `coolantPathRepairClearsTheRetainedReactorFaultRatherThanAThermalView` |
| Emergency cable creates a real capacity-limited temporary path with visible risk and clean removal/expiry | **Partly met; see "The one criterion this pass does not close" below.** `anEmergencyCableReconnectsTheRunAsARealConduitAtALowerRating` asserts the placed block is discovered as the ordinary `PowerTypes.CONDUIT` at link rating 4 against a normal conduit's 16 and that the isolated consumer is genuinely served again; `maintainingACableExtendsItsLifetimeThroughTheSameActionContract`, `anExpiredEmergencyCableIsRemovedAndTheRunIsIsolatedAgain`, and `aPermanentRepairAfterTheCableExpiresLeavesNoTemporaryStateBehind` cover maintenance, removal, and cleanup. The rating is real and discovered; the **throttling is not implemented** |
| Inventory/material consumption is atomic/idempotent and refunds/rolls back on defined failures | `RepairInventoryTransactionTest` records the exact ordered sequence of `reserve`/`consume`/`refund` calls the system makes and asserts it for a success, for six distinct failure modes, for a refused start, for five repeated starts of one action key, for a replay after completion, and for a shutdown after an interruption |
| Damage-control tasks update/resolve from committed repair outcomes and reports explain restored/degraded state | `theDamageControlTaskNamesTheCellTheToolAndTheReachPrerequisite` asserts the report carries the cell, the required tool, the `physical:reach` prerequisite, and the hit's own provenance token; `aCommittedRepairResolvesItsOwnTaskAndMovesTheReportVersion` proves the committed repair clears it and moves `taskVersion` again |
| Two-client contention, persistence/restart, abuse, and performance tests pass | `RepairContentionTest` (11 cases, below); `RepairSystemTest`'s restart cases, unchanged; `RepairBurstBenchmarkTest` (6 cases, below) |

## Required-test map

| Required scenario (section 8) | Evidence |
|---|---|
| Each repair family success/failure/interruption/resource/protection/range/version | `RepairFamilyScenarioTest` — 11 cases covering `HULL_SEAL`, `CONDUIT`, `CONSOLE`, `COOLANT_PATH` (block and component forms), `COMPONENT`, and `SUPPRESS_HAZARD`; the two emergency-cable kinds are reached through `startEmergencyCable` in the integration suite instead, because `report` plus `start` cannot mint them |
| Real power/atmosphere/component restoration after topology convergence | `RepairRestorationIntegrationTest` — 18 cases on the production composition, every one of them driven by a real committed hit |
| Emergency cable capacity, overload, duplicate route, damage, expiry, unload/restart, cleanup | `EmergencyCableScenarioTest` — 11 cases, plus four integration cases for rating, reconnection, maintenance, and expiry. **Overload is not covered because it does not exist**; see below |
| Two actors on one target, disconnect/death, replay, stale task | `RepairContentionTest` — contention and hand-over, a same-tick race that commits once, `interruptActor`, `interruptAll`, replay of a settled key, a completed task named again, and a target/task mismatch |
| Inventory transaction/idempotence and rollback | `RepairInventoryTransactionTest` — 8 ordered-ledger cases |
| Repair burst/topology/event/network benchmarks | `RepairBurstBenchmarkTest` — 6 cases: a burst drains at exactly its configured budget, an idle tick over a full backlog performs zero per-task validation, per-tick cost is equal for equal active actions regardless of backlog size, a flooded work-order ingress sits exactly on its bound, a flooded action ingress admits exactly `maxActiveActions` and refuses the rest by name, and the settled-result window is bounded |

## What the benchmarks do and do not claim

They assert the *shape* of the work, not milliseconds. ADR-0003 registers no reference host, so an
absolute per-tick figure measured here would describe this container and nothing else.

What is falsifiable without a reference host is the thing Issue #33 section 9 actually asks for —
that repairs are event-driven and that nothing polls all damaged blocks.
`anIdleTickCostsNothingPerOutstandingTask` runs a hundred ticks over a ship carrying a full
128-task backlog with no crew working and asserts the access gate is consulted exactly zero times;
`perTickWorkScalesWithActiveActionsNotWithTheBacklog` runs two ships with equal active actions and
wildly different backlogs and asserts their validation counts are equal. A per-damaged-block scan
fails both.

## The one criterion this pass does not close

Acceptance criterion 4 asks for a "capacity-limited temporary path with visible risk", and section 8
asks for emergency-cable **overload**. Half of that is delivered and half of it does not exist.

The cable is genuinely discovered as an ordinary conduit component at link rating 4 against a normal
conduit's 16, and that is asserted. But ADR-0012 D6 makes allocation a *declared-capacity contract*
rather than a flow solver: `PowerAllocationSystem` never reads an edge's rating, so a link rated 4
carries whatever its network asks of it. Measured on the fixture, a consumer demanding 8 W is served
8 W over the cable — the same figure the 16-rated conduit delivered.

`theCablesLowerRatingCarriesNoThroughputConsequenceYet` pins that measured fact and says in its own
comment that it must be **rewritten, not deleted**, when edge-limited flow lands. A first draft of
this record claimed overload was proved in the integration harness; an independent reviewer
measured it and found no such case existed. Closing criterion 4 needs edge-limited flow in the
allocator, which is ADR-0012's subject and not this issue's.

## Honest gaps

- **No live dedicated-server or two-process client run.** Blocked by the LWJGL conflict above, not
  substituted for. The contention evidence is two distinct actor identities through the
  authoritative server path, which is where the decision is actually made; it is not a claim about
  two Minecraft clients on a socket.
- **The Fabric ingress is unchanged and still untested by execution.** `FabricRepairAccess` and
  `FabricRepairInventory` need a live `MinecraftServer`. The integration harness substitutes the
  `RepairAccessPort` and `RepairInventoryPort` seams — which ADR-0038 D1 names as the drone and NPC
  extension point — so what is proved is the repair system's *use* of an authoritative verdict and
  an escrow, not those two adapters' own logic. The escrow stub does model the two refusals the
  real port makes (empty stores, and re-reserving after a consume), so `MATERIAL_MISSING` is
  reachable at the integration level. The reach half of the access port is covered directly by
  `RepairLocationGatewayTest`, which names no Minecraft type.
- **`HazardSystem` is not composed in the integration harness**, so `SUPPRESS_HAZARD` is covered
  against the port rather than end to end. That family is currently minted by no production code at
  all — `HazardSystem` raises a `DamageControlTaskKind`, never a `RepairKind` — so there is nothing
  end to end to drive yet.
- **ADR-0038 D5 stands unchanged.** Production combat damage is still fail-closed as
  `PROTECTION_UNCONFIGURED` because `DamageRequest` carries no attacker identity and no claim
  provider exists. That is ADR-0027's recorded decision and a separate issue's work; Issue #33's
  own criteria do not require opening it, because repair tasks are minted from *committed* damage
  plans through `DamageCommitObserver` whatever admitted them. This is named here rather than
  quietly satisfied.

## Review

Two independent reviewers in separate agent contexts were given deliberately different briefs —
test rigour and verification honesty, and architectural and compositional fidelity. Their findings,
the disposition of each, and the re-executed commands are in
[`review/review-disposition.md`](review/review-disposition.md).

The `review:cross-model` label is a recommendation. `AGENTS.md` accepts same-family independent
review unless the repository owner asks otherwise; this work is same-family and is not relabelled
cross-model.
