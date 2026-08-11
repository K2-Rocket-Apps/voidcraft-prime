# Independent review E — Claude Opus 5 (1M), confirming re-review of revision 3

- **Issue:** [CrazyMan28/voidcraft-prime#2](https://github.com/CrazyMan28/voidcraft-prime/issues/2)
- **Reviewed artifact:** ADR-0002 **revision 3** and the remediated harness
- **Mode:** read-only; the reviewer modified no repository file
- **Date:** 2026-08-10
- **Brief:** verify review D's twelve findings are fixed, hunt for defects revision 3 introduced,
  and give an acceptance-criteria verdict on whether the issue can be closed

Every failure claimed below was executed as a probe on the VM, not inferred. Disposition of every
finding is recorded in [`review-disposition.md`](review-disposition.md).

---

**Environment.** VM `kizek-claude`, Ubuntu 24.04.4, OpenJDK 17.0.19. Harness rebuilt from source (`javac -Xlint:all -Werror`, clean) and rerun → **16 scenarios, 198 checks, RESULT: PASS**. Boundary checker rerun on both fixtures → compliant `violations: 0`, violating **`EXPECTATION MATCH: 27`**, every declared rule code fired. `sha256sum -c evidence/linux-x86_64-jdk17/verification-inputs.sha256` → **65 OK, 2 FAILED**. Nine probes were written to `/tmp` on the VM (never into the repository).

## 1. VERDICT: BLOCKERS

Revision 3 is the most substantial of the three. Eight of review D's twelve blockers/majors are genuinely fixed with real code and real assertions: the supersession record is now a bounded queue with a per-session overflow counter and the rate limit runs at `submit()`; the fence returns its evicted envelopes and each is acknowledged with the reason that applies; acknowledgements are deduplicated on `(session, incarnation, sequence)`; the completion-queue leak is closed both structurally and by an owed-region path; both command queues drain in sequence order; freshness moved to a control version with a staleness window; release and retirement are reachable code; and the negative fixture now fires every declared rule code. The dependency-rule engine remains the strongest artifact in the repository.

But the pattern the ADR itself names in its own preamble — *"each round of fixes created new defects of the same kind it was fixing"* — holds for a third time, and this round it is worse than the last two in one respect: **three of the four "Fixed" dispositions I could falsify are falsified by the very mechanism introduced to fix them.**

- The journal's new global aggregate cap **is not a cap**. At the standard configuration with 20 ships it holds 152 aggregates against a declared 128, `droppedFacts` becomes 4, and per-ship tables exceed their own declared capacity. The `droppedFacts` counter fires for facts that are then still inserted.
- The physics watermark's new self-heal **restores the starvation it was added to prevent**. One frame at exactly the new ceiling every nine ticks produces **zero legitimate kinematics across 90 ticks** while the ship stays `ACTIVE`. Separately, eight replays of an already-consumed frame wipe a healthy watermark and the ninth replay is accepted, rewinding position from 500.0 to 1.0.
- The interaction admission's new rotation **starves totally** whenever two active ships' runtime ids are congruent modulo `2N+1` — 20 hits, 20 ticks, zero resolved. That is precisely the rejected option at ADR line 994, reproduced by its replacement.
- Reachable release now **crashes the tick pipeline**: a ship that fails its final persistence write, stays in the loaded set, is retired, has its state released, and is rediscovered after tombstone pruning throws `SpecViolation: aggregate ship:1 was never declared` on tick 45.
- And the record is `Accepted (revision 3)` citing two archived reviews — E and F — **whose files do not exist**, while `VISION.md` marks #2 complete and the input hash manifest fails on two files.

## 2. Revision-2 finding verification

| N-id | Sev | Status | Evidence |
|---|---|---|---|
| N-01 | BLOCKER | **CONFIRMED FIXED** | `supersededPending` is a `BoundedQueue(REJECT_NEW)`; overflow collapses to a per-session count. Rate limit moved to `submit()`. Probe: 5,000 envelopes → `submitted=8`, journal delta 2, one summary entry. |
| N-02 | BLOCKER | **NOT FIXED** | Ceiling is real (2^62 rejected), but `noteOutOfOrder` resets the watermark after 8 rejections and then admits the highest index in the ring. Probe: 1 frame at `1L<<40` every 9 ticks → `legitimateFramesAccepted=0, ticksWithNoKinematics=80/90, watermarkResets=10, lifecycle=ACTIVE`. |
| N-03 | BLOCKER | **NOT FIXED** | `Accepted (revision 3)` citing `cross-model-review-e.md` and `independent-review-f.md`, neither of which exists. `VISION.md` marks an open issue complete. `sha256sum -c` → 2 FAILED. |
| N-04 | MAJOR | **CONFIRMED FIXED** | `fenceShip` returns evicted envelopes from both queues; each acked `LIFECYCLE_INVALIDATED`. |
| N-05 | MAJOR | **CONFIRMED FIXED** | `offerAck` dedupes on `session:incarnation:sequence`; fenced commands removed from `lastCommands.accepted()` before P8. |
| N-06 | MAJOR | **NOT FIXED** | `evictWeakestInto` returns `void`, and `table.put` + `totalAggregates++` run unconditionally afterwards. 20 ships × 12 keys: `aggregates=152/128`, `droppedFacts=4`, and a dropped key is still inserted. |
| N-07 | MAJOR | **CONFIRMED FIXED** | `acceptCompletion` releases the region and records it owed; the constructor refuses an undersized completion queue. |
| N-08 | MAJOR | **CONFIRMED FIXED** | `pollInSequenceOrder`; coalescing keeps each queue sequence-ascending per session. |
| N-09 | MAJOR | **CONFIRMED FIXED** | `controlVersion` within `maxObservedStaleness`; a client two ticks behind is accepted. |
| N-10 | MAJOR | **PARTIALLY FIXED** | The clamp is behaviourally inert; the real fix is `rotatedRank`, which fails totally on rank collision and is heavily skewed otherwise (N=4, 63 ticks: 56/3/2/2). |
| N-11 | MAJOR | **PARTIALLY FIXED** | The sweep evaluates sizes, but never descends into nested collections, so it reports `[]` while `CausalJournal.aggregates` holds 152 against 128. |
| N-12 | MAJOR | **CONFIRMED FIXED**, with a new blocker | Release and retirement are reachable, but reachable release crashes, and `actuatorGenerations` is never released. |
| N-13, N-14, N-17, N-18, N-19, N-20 | MINOR | **CONFIRMED FIXED** | Each verified against the cited code and scenario. |
| N-15 | MINOR | **NOT FIXED** | The three named checks were replaced; two new checks that cannot fail took their place. |
| N-16 | MINOR | **PARTIALLY FIXED** | The fence path has real coverage; the P6 guard remains unreachable and appears in zero traces. |
| N-21 | NIT | **CONFIRMED FIXED** (residual nit) | `UNTRACKED` is also excluded from `EPOCH_BUMPING`; harmless. |
| N-22 | NIT | **NOT FIXED** (over-corrected) | The ADR now says thirty percent; the archived file reads 10.2 % and the README says ten. |

## 3. New findings

| ID | Sev | Area | Location | Finding |
|---|---|---|---|---|
| R3-01 | **BLOCKER** | Causal journal | `CausalJournal.java:183-196, 204-240` | `evictWeakestInto` cannot refuse, so the global aggregate cap is exceeded, the per-ship cap by one, and `droppedFacts` counts facts that were kept. |
| R3-02 | **BLOCKER** | Lifecycle / release | `LifecycleRegistry.java:211-262`; `Sim.java:653-655` | A ship that never leaves the loaded set can be retired and released; after tombstone pruning it is rediscovered and P5 throws. |
| R3-03 | **BLOCKER** | Budget / fairness | `Sim.java:522-525, 435-442` | `rotatedRank` uses modulus `2N+1`; congruent ship ids share a rank and the tie-break falls to the hit id — total, stable, attacker-selectable starvation. |
| R3-04 | **BLOCKER** | Physics bridge | `PhysicsBridge.java:191-207, 232-234, 259-270` | The self-heal admits a stale frame after 8 out-of-order rejections, and total kinematics starvation is sustainable at one poisoned frame per nine ticks. |
| R3-05 | **BLOCKER** | Evidence / change control | ADR:3, 1056-1057; README:165-166; `VISION.md`; hash manifest | Accepted status on two review files that do not exist; VISION marks an open issue complete; the manifest fails on 2 files. |
| R3-06 | MAJOR | Command surface | `CommandPipeline.java:259-280` | `closeSession` does not clear `lastSequenceBySession`, so a client that restarts its sequence after a reconnect is rejected `REPLAY_OR_SEQUENCE` forever. |
| R3-07 | MAJOR | Boundedness | `BoundedSweep.java:156-168`; `Sim.java:88`; `CommandPipeline.java` | The sweep never descends into nested collections, and four maps grow with every ship or session the server has ever seen. |
| R3-08 | MAJOR | Harness honesty | `Scenarios.java:954-955` | The "summary entry rather than one each" check passes with the revision-2 defect re-introduced. |
| R3-09 | MAJOR | Harness honesty | `Scenarios.java:804-805` | The "globally capped" check runs against one ship with a cap 13× the reachable maximum. |
| R3-10 | MAJOR | Evidence accuracy | ADR:229 vs `boundary-scale.txt` vs README:81 | The variance claim now contradicts both its own evidence file and its own README. |
| R3-11 | MINOR | Acknowledgement | `Sim.java:156` | Fence acks hardcode `actorId = 0L`. |
| R3-12 | MINOR | Determinism (G7) | ADR:302-304; `Sim.java:108,443` | G7 declares the key as ship runtime id; the code rotates, and the cursor is in no snapshot. |
| R3-13 | MINOR | Command surface | `Sim.java:403-412` | The P6 `LIFECYCLE_INVALIDATED` branch is unreachable in the declared phase order. |
| R3-14 | MINOR | Lifecycle | `LifecycleRegistry.java:214-222` | `MISSING → DISCOVERED` is declared in the ADR and never taken; a `RETIRED` ship in the loaded set is ignored. |
| R3-15 | MINOR | Budget | `Sim.java:441` | Under a rank collision the ordering key is the hit id, which an attacker may influence. |
| R3-16 | NIT | Comment | `LifecycleRegistry.java:72-78` | `UNTRACKED` is also excluded. |
| R3-17 | NIT | Harness | `Scenarios.java:345-346` | The second disjunct is implied by the first. |
| R3-18 | NIT | Metrics | `CommandPipeline.java:196` | A fence over-reports `SUPERSEDED`. |

## 4. Selected failure scenarios

**R3-01.** `Sim.standard()`, 20 ships, 12 distinct triples each: `aggregates=152/128`, `droppedFacts=4`, `BoundedSweep exceeded: []`. Surgical probe with `globalAggregateCapacity=2`: an append that increments `droppedFacts` still inserts its key and pushes `totalAggregates` from 6 to 7 against a cap of 2. The counter is wrong in both directions — it fires for retained facts and stays silent for the 764 keys genuinely folded away.

**R3-02.** A ship whose final write fails becomes `MISSING` while remaining loaded; `enforceDeadlines` retires it regardless, P10 releases its aggregates, and after pruning it is rediscovered with no state: `t=44 state=ACTIVE aggregates=0` then `tick 45 threw: SpecViolation: aggregate ship:1 was never declared`. At 20 tps that is ~2 seconds after the write failure.

**R3-03.** Ids 1 and 6 with two active ships (modulus 5) share a rank for every cursor value: 20 ticks, ship 1 resolved 20 times, ship 6 zero, shield untouched. With ids drawn from a wider space and 5 active ships the collision probability is about 66 %.

**R3-04A.** Healthy watermark at `physTick=500`; nine copies of a frame at `physTick=7`; the ninth is accepted and position rewinds from 500.0 to 1.0. **R3-04B.** `MAX_PLAUSIBLE_PHYS_TICK_INDEX` is checked with `>`, so a frame at exactly the ceiling passes; one every nine ticks yields `legitimate-kinematics rate = 0.0%` across 90 ticks.

**R3-06.** After `closeSession` + `openSession`, sequences 1-4 are all rejected `REPLAY_OR_SEQUENCE`; the control case without `closeSession` is accepted.

**R3-08.** Sources copied to `/tmp`, `Sim.p3` patched to append one journal entry per rejection — the exact revision-2 defect — and the scenario's own assertions all still return true.

## 5. Acceptance-criteria verdict

| # | Criterion | Verdict |
|---|---|---|
| AC1 | Module dependencies and VS containment | **Met** |
| AC2 | Tick phases, ordering, rejection semantics, one-tick expectations | **Partially met** — G7 contradicted by `rotatedRank`; C6's P6 path unreachable |
| AC3 | Thread handoff | **Not met** — R4 defeated by repetition; total starvation sustainable |
| AC4 | Lifecycle | **Not met** — a fatal-error ship that stays loaded crashes the pipeline; `MISSING → DISCOVERED` unimplemented |
| AC5 | Causal journal retention budget | **Not met** — the declared global cap is exceeded and `droppedFacts` is unreliable |
| AC6 | Responsibility matrix | **Met** |
| AC7 | Two independent reviews | **Not met** — four archived, all of revisions 1-2; the two cited for revision 3 do not exist |

T1 met; T2 partially met; T3 met; T4 partially met. DoD 1 partially met; 2 not met; 3 met; 4 not met; 5 not met; 6 not met as sequenced.

**Can this issue honestly be closed? No.** Four of seven acceptance criteria are unmet, one by a reproduced denial of service that review D already found and this revision did not fix, and one by a reproduced crash this revision introduced. Fix R3-01 through R3-06, re-run the harness, obtain the revision-3 reviews the record already claims, and then close it.

## 6. What I checked and found sound

The dependency-rule engine is still the best thing here: 17 compliant files clean, 27 seeded violations exact, every declared code fired. The supersession fix is correct and well argued, and `fenceShip` evicting from `supersededPending` after `removeMatching` is precisely right. Acknowledgement deduplication plus removal of fenced commands from `lastCommands.accepted()` genuinely makes a contradictory pair unreachable. `pollInSequenceOrder` is correct. The `TopologyJobs` constructor invariant is the right kind of fix — it makes the failure unconstructible rather than merely handled. The control-version scheme is the right call. The atomic-plan contract, per-region topology versioning, adjacency-independent aggregation, the lifecycle fence, `DISCOVERED` gated on a real index build, the unmodifiable-view refusal, the withheld-field check, and `save-restart`'s genuine reconstruction all hold up. `BoundedSweep` moving from prose to evaluated numbers is a real improvement even though it is incomplete. The disposition record remains honest — the rows I could falsify are wrong, not evasive.

## 7. Claims I could not verify

Anything about real Valkyrien Skies behaviour, including whether `physTickIndex` resets — which is precisely why the ceiling and the reset threshold are guesses, and Issue #11 correctly owns the measurement. The `END_SERVER_TICK` neighbour-update consequences. Reconciliation and journal cost at real scale. The synthetic scan as a proxy for a real Gradle build. Anything about the Java memory model, correctly excluded and assigned to Issue #7. Whether the 198 checks are all that would run — `Main` aborts on the first violation, so the count is a success figure, not a coverage figure.
