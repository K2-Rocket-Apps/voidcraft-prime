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

**A second pass then closed the one criterion the first left open.** The emergency cable's rating
was real and discovered but throttled nothing, and that was recorded here rather than claimed as
met. Metered cut links (ADR-0038 D3, amending ADR-0012 D6) now enforce it: the cable carries its
rating and no more, the load it refuses is shed as `LINK_LIMITED` with the overloaded link naming
the cable's own cells, and a cable held above its rating burns out. **Forty further cases** cover
it — 19 in `PowerLinkLimitedAllocationTest`, 7 in `MeteredLinkDecompositionTest`, 3 in
`MeteredLinkBenchmarkTest`, 7 more in `EmergencyCableScenarioTest`, 2 more in
`RepairRestorationIntegrationTest` (plus one rewritten in place), and 2 in `PowerInspectorTest`
— taking the suite from 2,345 to **2,385**. Two of them exist because independent review found
two real defects in the first draft of this work; see **What review found** below.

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

### Follow-up pass — metered cut links

Authoring host: Linux x86-64 (`Linux 6.18.44-fc-v24`), OpenJDK 21.0.10.

Gradle could not configure at all in this container: `fabric-loom` fails while remapping the
Valkyrien Skies sources jar (`Could not remap valkyrienskies-120-fabric-2.4.11-sources.jar
fully!`, then a Mercury `NullPointerException`), and before that, forty Fabric API artifacts
fetched through this sandbox's HTTPS proxy fail the committed SHA-256 pins. Both are conditions of
this container, not of the repository — the same gates run clean in CI, which is where the figures
below were re-executed. No file under `gradle/` was touched to work around either.

What ran locally, and what it covers, stated plainly: the eight pure-Java modules were compiled
with `javac` and executed with the JUnit 5 platform console directly, which is every module this
change touches except `voidcraft-bootstrap` (one call site, covered by CI's compile).

```bash
javac -d out/main $(find modules/voidcraft-{model,contract,domain,application,persistence,replication,diagnostics,adapter-fake}/src/main/java -name '*.java')
javac -d out/test -cp out/main:junit-platform-console-standalone-1.10.2.jar \
  $(find modules/voidcraft-*/src/test/java -name '*.java')
java -jar junit-platform-console-standalone-1.10.2.jar execute \
  -cp out/main:out/test -p dev.voidcraft
```

```text
2385 tests found, 2385 successful, 0 failed        (2345 before this pass)
```

The authoritative gates — `./gradlew build`, `checkFormat`, `checkArchitectureSources`,
`checkArchitectureBytecode`, `verifySelectedPins`, `checkLifecycleEvidence`, `checkForceEvidence`,
and the headless dedicated-server smoke — ran in CI on the pull request for this pass, and their
result is recorded on the PR rather than claimed from a run that did not happen here.

### First pass — repair restoration evidence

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
| Emergency cable creates a real capacity-limited temporary path with visible risk and clean removal/expiry | **Met, including the throttling half; see "Closing criterion 4" below.** `anEmergencyCableReconnectsTheRunAsARealConduitAtALowerRating` asserts the placed block is discovered as the ordinary `PowerTypes.CONDUIT` at link rating 4 against a normal conduit's 16 and that the isolated consumer is genuinely served again. `theCablesLowerRatingThrottlesWhatItCarries` then measures what it carries: a consumer demanding 8 W is served exactly **4**, the refusal is `LINK_LIMITED` rather than a shortage of generation, and the overloaded link names the cable's own cell. `aSustainedOverloadBurnsTheCableOut` holds it there for its whole overload budget and the block, the component, and the lease all go; `aCableWithinItsRatingSurvivesItsWholeLifetime` is the control that takes no overload at all. `maintainingACableExtendsItsLifetimeThroughTheSameActionContract`, `anExpiredEmergencyCableIsRemovedAndTheRunIsIsolatedAgain`, and `aPermanentRepairAfterTheCableExpiresLeavesNoTemporaryStateBehind` cover maintenance, removal, and cleanup |
| Inventory/material consumption is atomic/idempotent and refunds/rolls back on defined failures | `RepairInventoryTransactionTest` records the exact ordered sequence of `reserve`/`consume`/`refund` calls the system makes and asserts it for a success, for six distinct failure modes, for a refused start, for five repeated starts of one action key, for a replay after completion, and for a shutdown after an interruption |
| Damage-control tasks update/resolve from committed repair outcomes and reports explain restored/degraded state | `theDamageControlTaskNamesTheCellTheToolAndTheReachPrerequisite` asserts the report carries the cell, the required tool, the `physical:reach` prerequisite, and the hit's own provenance token; `aCommittedRepairResolvesItsOwnTaskAndMovesTheReportVersion` proves the committed repair clears it and moves `taskVersion` again |
| Two-client contention, persistence/restart, abuse, and performance tests pass | `RepairContentionTest` (11 cases, below); `RepairSystemTest`'s restart cases, unchanged; `RepairBurstBenchmarkTest` (6 cases, below) |

## Required-test map

| Required scenario (section 8) | Evidence |
|---|---|
| Each repair family success/failure/interruption/resource/protection/range/version | `RepairFamilyScenarioTest` — 11 cases covering `HULL_SEAL`, `CONDUIT`, `CONSOLE`, `COOLANT_PATH` (block and component forms), `COMPONENT`, and `SUPPRESS_HAZARD`; the two emergency-cable kinds are reached through `startEmergencyCable` in the integration suite instead, because `report` plus `start` cannot mint them |
| Real power/atmosphere/component restoration after topology convergence | `RepairRestorationIntegrationTest` — 20 cases on the production composition, every one of them driven by a real committed hit |
| Emergency cable capacity, overload, duplicate route, damage, expiry, unload/restart, cleanup | `EmergencyCableScenarioTest` — 18 cases, now including the seven overload ones: a burn-out at the budget through the ordinary removal plan, a tick inside the rating clearing the count, an overload elsewhere on the ship not counting, another ship's allocation not touching these cables, and a reinstalled cable getting a fresh budget, a degraded tick neither counting nor clearing, and a restart starting the budget again. Capacity itself is enforced by the allocator and covered by `PowerLinkLimitedAllocationTest` (19 cases) and `MeteredLinkDecompositionTest` (7 cases); the whole chain from a real cut conduit to a throttled consumer to a burned-out cable is in `RepairRestorationIntegrationTest` (3 cases) |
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

## Closing criterion 4

Criterion 4 asks for a "capacity-limited temporary path with visible risk", and section 8 asks for
emergency-cable **overload**. An earlier pass delivered half of it — the cable was discovered at
link rating 4 against a conduit's 16 — and recorded, rather than hid, that the rating throttled
nothing: ADR-0012 D6 made allocation a declared-capacity contract, so no edge rating was ever read
and a consumer demanding 8 W was served 8 W over a link rated 4. This pass implements the other
half.

**What was built.** A link rated below `PowerRating.STANDARD_LINK_CAPACITY` is *metered*. Where a
metered link is also a *cut link* — the only route between the two halves it joins — P4 publishes
it with the view it was computed from (`PowerDeliveryLimits`: each affected network's segments and
the rated links joining them), and P5 delivers no more than its rating across it. Because every
published link is a cut link, one network's segments form a tree, so the watts that must cross each
link are determined by what hangs below it rather than searched for. A load refused because every
route to supply is saturated is shed as `LINK_LIMITED`, distinct from running out of watts.
`EmergencyCableSystem` counts consecutive overloaded ticks and burns a cable out through the same
bounded P8 removal plan an expiry uses. ADR-0038 D3 records the decision; ADR-0012 D6 carries the
amendment.

**Measured, not asserted.** On the production composition, through a real committed hit and a real
repair action:

```text
demand                = 8    (an ordinary consumer)
over the 16 conduit   = 8    baseline, before the cut
over the rating-4 cable = 4  served
shed reason           = LINK_LIMITED
link load             = capacity 4, flow 4, required 8, throttled 4
```

**What it costs, and which quantity bounds which cost.** Two claims live here and conflating them
would overstate the result, so they are separated.

*Publishing* the decomposition is one bridge search and one segment walk over each affected
network, so it is proportional to **that network**, not to the rated-link count: measured at two
chain lengths, p50 ≈ 1.0 ms at 375 nodes and ≈ 3.8 ms at 1,500. What the rated-link count bounds
is the number of **segments** — one cable in a 1,500-link chain yields **two**, though every link
in a chain is a bridge — and that is what bounds the allocator's per-demand walk, whatever the
run's length.

Against an undecomposed run of the same size: publishing costs roughly **1.6–2.6×** (p50 1.1–1.2 ms
against 1.9–2.7 ms) and solving 749 consumers roughly **2×** (p50 ≈ 1.0 ms against ≈ 2.0 ms), each
nearest-rank over 31 repeats after 20 warm-ups, metered and unmetered measured in the same method
so the comparison is not of JIT states. **Absolute figures move by up to a factor of two between
runs on this container**, so the ratios and the segment count are the claims and the milliseconds
are context; `MeteredLinkBenchmarkTest` prints all of them and asserts the shape rather than a
time. A ship carrying no under-rated link is not decomposed at all — it pays one scan of the
retained edge list and walks no connectivity. These are instrument-mode figures and are not
ADR-0003 budget results; ADR-0003 still registers no reference host.

**What is deliberately still not modelled, stated precisely.** Parallel metered links are not
enforced *at all* — not to their combined rating, not to anything. Two cables side by side are
neither of them a cut link, so neither is published as a limit and the pair carries whatever the
network asks, exactly as before this pass. **Nothing prevents that placement**: `canInstall`
refuses a second cable at the same cell and enforces per-ship and server-wide counts, and nothing
else, so a crew bridging a severed two-wide run with two cables gets the old unthrottled
behaviour. `parallelCablesAreNotThrottledAtAll` drives that case through the real engine and
allocator and asserts the measured outcome — 40 W across two links rated 4, shed reason `NONE`,
nothing reported as carrying it — so the gap is pinned by execution rather than described.
Splitting flow between parallel paths is the solver ADR-0012 D2's rejected-options table refuses;
the single-cable case this issue is about is the cut-link case.

**Where the risk is visible, and to whom.** `PowerInspector` — the server-side surface that
answers "why is this consumer dark?" — prints one line per rated cut link: cells, rating, watts
carried, watts needed, whether it is overloaded, and how many loads its rating refused this tick.
Before that it reported a thin link's presence and the consumer's non-isolation and connected
neither to the other. This is a developer surface: **no client projection carries the
decomposition**, and a player learns about the cable the physical way, when it burns out. The
overload count is live risk rather than durable state and restarts at zero, which is the same
budget a freshly placed cable gets (`aRestartRestoresTheCableWithAFreshOverloadBudget`); a
degraded tick neither counts nor clears it, because it allocated no watts
(`aDegradedTickNeitherCountsNorClearsTheOverloadBudget`).

## What review found

Two independent reviewers in separate contexts, with deliberately different briefs, read this
pass. Both found real defects, and both classes of defect are now covered by cases that were
executed against the broken code first and fail on it:

| Found | Effect | Fix | Case that would have caught it |
|---|---|---|---|
| `requiredImports` measured only the side of each link away from the tree's root | A cable throttling a real load reported `requiredWatts = 0` and never burned out, decided by which end held the lower node ids — roughly half of placements | Both sides are measured | `overloadIsReportedWhicheverSideTheGeneratorIsNumberedOn`, and a 400-fixture differential against the two-sided deficit |
| Opposite-direction pulls were both charged to one undirected residual | A cable carrying a *net* 2 W reported itself saturated at 6 W and refused load its rating covered; the segmented solve served less than the unsegmented pool would have | A link's state is its signed net flow, so the two cancel | `oppositeFlowsCancelInsteadOfSaturatingTheLink`, plus a 600-fixture check that a cable with headroom serves exactly what the pool does |
| A degraded tick cleared the overload budget | The structure churn that surrounds fitting a cable would have deferred burnout indefinitely | A degraded tick counts nothing and clears nothing | `aDegradedTickNeitherCountsNorClearsTheOverloadBudget` |
| `overloadedLinks()` claimed edge order from a `Map.copyOf` | Unspecified, per-run-salted iteration order behind two `get(0)` callers | Sorted by edge id | the claim now matches the code |
| An `int` accumulator of raw declared demand | A fixture that merely starves on the pooled path threw on this one | Widened to `long` | `absurdDemandStarvesRatherThanThrowing` |

The remaining findings were about claims rather than code — the cost claim above conflated two
quantities, "no cable placement produces that shape" was false, "the refusal names the cable"
overstated what `LINK_LIMITED` carries, and the millisecond figures were not reproducible. Each is
corrected in place above rather than footnoted.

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
