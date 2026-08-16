# Issue #23 independent review

Two independent reviewer contexts were run against commit `9323c9d` — the
handoff state — with deliberately different briefs, per AGENTS.md's review bar.
Both found real defects; every valid finding below was fixed and **re-verified by
execution**, and the fixes are what the current suite asserts.

Cross-model review **did not happen**. AGENTS.md records that cross-model review
is not required unless the repository owner asks for it, including on an issue
labelled `review:cross-model`. The work was reviewed by two separate same-family
contexts and by the authoring context's own re-read; nothing here is relabelled
as cross-model.

| Context | Brief | Outcome |
|---|---|---|
| Reviewer A | Correctness and state-machine defects: ADR-versus-code divergence, sequence and admission bookkeeping, energy edge cases, ray and ball geometry, partition soundness, vacuous tests. Compiled `9323c9d` standalone and executed probes against it | 1 blocker, 5 major, 3 major-test, 5 minor |
| Reviewer B | Contract compliance and honesty: every scope bullet, invariant, acceptance criterion, required test, and definition-of-done item, plus silently reduced criteria and unearned claims | 17 ranked gaps |

## Findings and disposition

Severity is the reviewer's. "Fixed" means the production change landed **and** a
test that fails without it landed with it.

| # | Sev | Finding | Resolution |
|---|---|---|---|
| A1 | BLOCKER | **No tick-local buffer.** Every hit in a tick resolved against pre-tick state. Two hits on one cell both carried an absolute `healthAfter`; committing them in order let the second *resurrect* a component the first destroyed, and charged the budget twice for one block. ADR-0002 line 381 requires the buffer; ADR-0019 claimed not to re-decide ADR-0002 | `DamagePipeline` now overlays every plan admitted this tick on committed occupancy, for both blocks and component health, and `beginTick` discards it. `DamageLifecycleTest.tickLocalView` fails against the old code with a resurrected component |
| B1 | BLOCKER | **Non-deterministic split verdict.** `StructuralPartition` built its cut with `Set.copyOf`, whose iteration order the JVM randomises per run, then seeded the BFS from that order. On an asymmetric hull the verdict alternated between `DISCONNECTED` and `INCONCLUSIVE` across runs. Invisible to the suite because every partition test removed exactly one cell | The cut preserves the caller's order. `DamagePipelineGoldenTest.Split.deterministicAcrossRuns` resolves the same asymmetric cut eight times and requires one verdict |
| A2 | MAJOR | **A solid remnant was treated as a hole.** A destroyed cell was added to the partition cut even when its remnant was a solid block, so an intact hull reported `DISCONNECTED` — which would have driven a migration of a ship that was never cut | Only cells that become air join the cut. `solidRemnantIsNotACut` and `mergeObservation` fail against the old code |
| A3 | MAJOR | **P8 was not atomic.** The rollback wrapped only `applyPlan`, whose two writes cannot throw; every step that *can* throw — the journal append, which really does throw on an out-of-order tick — ran outside it. A reviewer probe left the hull mutated, the sequence advanced, and `lastCommit` published, with the exception escaping | The guard covers the whole commit and restores occupancy, health, the sequence watermark, `lastCommit`, and the invalidation version. The whole-hull `snapshot`/`restore` was replaced by an undo log bounded by the plan's own units. `commitRollsBackOnThrow` drives the reviewer's exact scenario |
| A4 | MAJOR | **Plans were not bounded.** The cap counted cells; the budget counts mutation units. A 96-cell ray with one component per cell was 192 units against a tier maximum of 96, and a probe reached 501 units from one cell with stacked occupants. ADR-0003's *maximum single plan* was enforced nowhere, and a test asserted the violation as correct | `DamageBudget` now names its two numbers separately; the resolve stops at the unit ceiling before charging the cell it cannot fit, marks the plan truncated, and the ledger still balances. `planIsBoundedByUnitsNotCells` and `stackedOccupantsCannotEscapeTheCap` |
| A5 | MAJOR | **`lastSplit` attached to the wrong plan.** A pipeline-wide field was overwritten by every resolve and read at commit, so committing an earlier plan after a later resolve recorded another hit's observation — and `DamageOwnershipPolicy` then declined a migration the caller had evidence for | The observation travels on the plan |
| A6 | MAJOR | **`REGION_NOT_RESIDENT` handled two ways in one function,** and the seed branch was dead: `map` on an unavailable result never runs its lambda, so the seed loop deferred the interaction while the walk loop returned `INCONCLUSIVE` from identical geometry | Both branches return `INCONCLUSIVE`, and ADR-0019 D4 now states precisely which samples the whole-interaction deferral covers — the mutation list, not the read-only sweep. `inconclusiveAroundAnUnloadedNeighbour` |
| B2 | MAJOR | **"Typed dirty regions" had been reduced to a bare topic set** that nothing consumed, while `TopologyInvalidation`, `InvalidationSource.COMMITTED_BLOCK_MUTATION`, and `BoundedInvalidationQueue` already existed for exactly this. Coalescing — §9 of the issue — was absent entirely | `DamagePipeline.invalidationFor` produces a versioned obligation carrying the plan's bounding `BlockRegion`; `DamageFanOutTest.invalidationIsARegionAndCoalesces` offers two to the real queue and asserts they collapse with an exact cause count |
| B3 | MAJOR | **The causal-feedback stage had zero coverage** while the ADR claimed it proved on every build, and `DamageHit.causeRef` never reached the journal — the record carried a synthetic `"weapon-hit-<id>"` label instead of the declared cause | `causeRef` is carried on the plan and into both entries, along with the dirty region. `DamageCausalTest` (3 cases) is new; the journal path had no test at all before |
| A7 | MAJOR | **Admission trusted the hit id, not the plan.** A probe committed a hand-built 200-mutation plan on a 1-unit admission | Admission stores the admitted plan and `commit` requires identity |
| B4 | MAJOR | **Configuration and balance boundaries were absent,** and §10's "protection policy is *server configured*" was contradicted by a per-hit verdict the caller supplied | `DamageConfig` holds every limit with validated ranges; `ProtectionPolicy` is held by the pipeline and cannot be passed in — a reflective assertion keeps it that way. `MaterialProfile` declares its ranges and the binding destroy-cost boundary |
| B5 | MAJOR | **Total-work limit and inter-plan ordering undefined** (§9) | `DamageWorkBudget` is shared across ships with `SERVER_BUDGET_DEFERRED` and a first-plan exception; ADR-0019 D5 states the ordering rule. `serverTotalIsEnforcedAcrossShips` |
| B6 | MAJOR | **"Secondary explosion" had been reduced to "a blast is a hit kind"** with no destruction-to-explosion trigger and no entry in the unresolved list | `SecondaryBlast` on the material, `SecondaryProposal` on the plan, and `DamageKind.SECONDARY_BLAST` which may propose nothing further. `secondaryProposal` asserts both directions |
| B7 | MAJOR | **Performance evidence met none of AGENTS.md's six required elements,** and the pathological cases §9 asks for were never run — the largest blast tested was radius 3 against a cap of 16 | The benchmark now reports host, JVM, warm-up, iteration count, and min/p50/p95/max for four fixtures including radius 16 into solid matter, times the resolve alone, and asserts on units and visits rather than on a timing. Numbers are recorded in the ADR and the verification README |
| A8/B8 | MAJOR | **Vacuous and bounds-only assertions** in the suite the ADR named as its harness: `assertTrue(units >= 0)`, `assertTrue(nanos > 0)`, `unitsUsed <= hard \|\| firstPlanAdmitted` (true in every reachable state), and `<=` where the golden value was known | Every golden assertion is now an exact value; the burst test asserts convergence *and* that deferral and rate limiting were observed; the inspector test pins all six phrases verbatim |
| A9 | MAJOR | **No negative-direction geometry witness.** Replacing the `step < 0` branch of `boundaryT` with a constant left the whole suite green. The implementation was correct; the witness was missing | Four negative-octant cases added to `GridTraversalGoldenTest`, plus the underflow direction |
| B9 | MAJOR | **Ownership migration was claimed but never called;** merge had no scenario and cross-owner was one fabricated `ShipKey`, not a two-hull prototype | `DamageOwnershipTransfer` plus `DamageOwnershipTransferTest` (6 outcomes) and `DamageOwnershipMigrationIntegrationTest`, which binds the sink to the real `IncrementalComponentDiscovery::enqueueOwnershipMigration`. `crossOwner` is now a genuine two-hull prototype |
| B10 | MAJOR | **No independent-review artifact, and VISION.md not updated** | This file; VISION.md decision row D-027 and the Issue #23 status |
| A10 | MINOR | Rate limit consumed before the replay watermark, so replays were charged as flood | Order swapped; `duplicateEvent` drives 40 replays and asserts the rate budget is untouched |
| A11 | MINOR | Blast ball materialised and sorted in full before truncation — 17077 cells retained to return 96 | Bounded max-heap selection; the retained set is O(maxCells) |
| A12 | MINOR | `applyHealth` swept every occupant on the ship per strike; `snapshot()` copied the whole ship per commit | Key index; undo log |
| A13 | MINOR | Dead branches: `DamageFanOut`'s duplicate topic, `GridTraversal`'s unreachable zero-step guards, `StructuralPartition`'s duplicated `INCONCLUSIVE`, `DamageHit`'s unreachable radius check, `enumerationCells` never called | Removed or wired: the ray radius check is now a real refusal, and `enumerationCells` is what the configured cap is compared against |
| A14 | MINOR | The bypass floor was undocumented and unpinned | ADR-0019 D2 states it; `DamageValueTest.energyIdentities` pins three cases |
| A15 | MINOR | Cross-tick commit reported `BUDGET_DEFERRED`, whose ADR definition did not describe what happened | D6 now defines it as "not admitted in the open tick"; `commitOnceInOneWindow` |

## Not treated as an acceptance failure

- **Live dedicated-server projectile.** Issues #25 and #26 own production
  weapons. Recorded as a documented absence, not a pass.
- **Cross-model review.** Not required unless the owner asks (AGENTS.md).
- **`stopped` is always zero.** Per-cell persisted integrity is unresolved item 1
  for Issue #24; the term exists in the ledger so adding it changes no identity.

## Re-verification

Every fix above was re-verified by running the suite that asserts it, then the
whole gate set:

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew build
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode verifySelectedPins
./gradlew checkLifecycleEvidence checkForceEvidence
scripts/dedicated-server-smoke.sh
scripts/client-smoke.sh
scripts/gate-failure-experiments.sh
```
