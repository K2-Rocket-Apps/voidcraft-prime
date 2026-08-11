# Independent review D — Claude Opus 5 (1M), confirming re-review of revision 2

- **Issue:** [CrazyMan28/voidcraft-prime#2](https://github.com/CrazyMan28/voidcraft-prime/issues/2)
- **Reviewed artifact:** ADR-0002 **revision 2** and the remediated harness
- **Mode:** read-only; the reviewer modified no repository file
- **Date:** 2026-08-10
- **Brief:** verify the nine convergent blockers are genuinely fixed, re-audit the acceptance
  criteria and the reviewer's own revision-1 findings, and hunt for defects the remediation
  introduced

Every failure claimed below was executed as a probe on the VM, not inferred. Disposition of every
finding is recorded in [`review-disposition.md`](review-disposition.md).

---

# Confirming re-review of Issue #2 / ADR-0002 **revision 2** — Claude Opus 5 (1M), read-only

**Environment.** VM `kizek-claude`, Ubuntu 24.04.4, OpenJDK 17.0.19. Harness rebuilt from source (`javac -Xlint:all -Werror`, clean) and rerun → **14 scenarios, 173 checks, RESULT: PASS**. Boundary checker rerun on both fixtures → compliant `violations: 0`, violating **`EXPECTATION MATCH: 25`**. `sha256sum -c evidence/linux-x86_64-jdk17/verification-inputs.sha256` → **64/64 OK**, and the list now covers all three review reports and the disposition. Fifteen additional probes were written to `/tmp` on the VM (never into the repository); every failure claimed below was executed, not inferred.

## 1. VERDICT: BLOCKERS

Revision 2 is a large and mostly honest rewrite. Seven of my nine revision-1 blockers/majors are genuinely, verifiably fixed — the per-region topology key, atomic interaction plans, adjacency-independent journal aggregation, epoch-scoped physics watermark, lifecycle-first ordering, the client/VS/bootstrap module split, and the incremental working set are all real code with real assertions, and the three archived reviews plus a per-finding disposition close the evidence-honesty blocker that dominated my last report.

But three defect *classes* the revision claims to have eliminated have reappeared inside the remediation itself, and each is reproducible: the supersession-acknowledgement path added to fix "commands vanish silently" is an unbounded, client-triggerable allocation channel inside the model whose headline claim is that no unbounded work list can exist; the `IMPLAUSIBLE_TICK_INDEX` rule added to stop a poisoned watermark is disabled at exactly the moment a single frame can poison it, reproducing the permanent silent kinematics starvation of F-05; and the record is marked `Accepted (revision 2)` on the strength of three reviews that all reviewed revision 1 and all returned BLOCKERS, against this record's own D8 rule that cross-model review is mandatory for any change to D1–D3.

## 2. Acceptance-criteria audit — revision 2

| # | Criterion | Met? | Note |
|---|---|---|---|
| AC1 | Module dependencies and VS containment | **Met** | Rev-1 F-10/F-11 closed; `VS_IN_PUBLIC_SIGNATURE` fires in the fixture. Gap: `CLIENT_TYPE_ON_SERVER` and `MOJANG_OUTSIDE_PLATFORM` have no negative fixture (N-17). |
| AC2 | Tick phases, ordering, rejection semantics, one-tick expectations | **Partially met** | C1 and C6 contradicted in the model: fenced action commands dropped with no acknowledgement (N-04), fenced desired-state acked with the wrong reason (N-04), one command can receive both `APPLIED` and `REJECTED:LIFECYCLE_INVALIDATED` (N-05). `LIFECYCLE_INVALIDATED` has zero coverage and its P6 branch is unreachable (N-16). |
| AC3 | Thread handoff | **Partially met** | All seven R-rules now exercised; F-05 fix asserted; unmodifiable-view refusal is a good addition. But R5 is bypassable on the first frame of an epoch and reproduces permanent starvation (**N-02**); outbound monotonicity is implemented but exercised by no scenario (N-14); two new unbounded client-fed lists exist (**N-01**). |
| AC4 | Lifecycle | **Partially met** | `QUIESCING` has a real completion contract; `DISCOVERED` gated on a real index build; `RECONCILING` deadline enforced; all three `ErrorClass` values asserted. But cross-dimension has zero evidence, `RETIRED` is unreachable so tombstone pruning is dead (N-18), and `DISCOVERED → MISSING` has no implementation. |
| AC5 | Causal journal | **Partially met** | The rev-1 blocker is genuinely fixed. But the aggregate table has no global bound and no eviction, so `droppedFacts` becomes non-zero at ordinary key cardinality (N-06), and every entry carries an O(active-ships) version map (N-19). |
| AC6 | Responsibility matrix | **Met** | Both rev-1 gaps are now first-class rows. Fully addressed. |
| AC7 | Two independent reviews | **Partially met** (was NOT MET) | Three reviews archived, hashed, and accurately dispositioned. But all three reviewed revision 1; revision 2 rewrote D1, D2, D3, D5, D6 and has had no independent review, while D8 requires one (N-03). |

### Required tests and definition of done

T1 **Met** — `save-restart` now genuinely reconstructs a new `Sim`. T2 **Partially met** — four race scenarios including the right new one; merge, cross-dimension-during-job, and the contradictory-acknowledgement race are unanalysed. T3 **Met** — still the strongest artifact. T4 **Partially met** — the central boundedness claim is again false inside the model, and `BoundedSweep` is an unverified prose allowlist (N-11).

DoD 1 **Met**. DoD 2 **Not met** (AC2/3/4/5/7 partial; the ADR cites monotonicity evidence that does not exist). DoD 3 **Met**. DoD 4 **Partially met** (three claims stronger than the code; two new checks that cannot fail). DoD 5 **Partially met**. DoD 6 **Not met as sequenced** — `VISION.md` marks #2 complete and D-012 accepted while the issue is open, nothing is committed, and the reviews are of the superseded revision.

## 3. Resolution of revision-1 findings

**RESOLVED:** F-02, F-04, F-05, F-08, F-09, F-10, F-11, F-12, F-13, F-15, F-16, F-17, F-21, F-22, F-24, F-25, F-28.
**REJECTED correctly:** F-23. **ACCEPTED-AS-RECORDED honestly:** F-20.
**PARTIALLY RESOLVED:** F-01 (sequencing half not honoured), F-03 (two new strand paths: N-07, N-13), F-06 (fence path not covered: N-04), F-07 (two new unbounded lists: N-01), F-14 (variance understated: N-22), F-18 (no scenario exercises monotonicity: N-14), F-19 (two new non-failing checks: N-15), F-26 (tombstone pruning is dead code: N-18), F-27 (a different O(ships) cost in the same place: N-19).

## 4. New findings

| ID | Sev | Area | Location | Finding |
|---|---|---|---|---|
| N-01 | **BLOCKER** | Command surface / boundedness | `CommandPipeline.java:158,176-181,301`; `CausalJournal.java:77` | The supersession-acknowledgement path accumulates one unbounded `ArrayList` entry per coalesced submission between ticks, amplifying into unbounded rejections, journal appends and ack offers in a single P3. |
| N-02 | **BLOCKER** | Physics bridge | `PhysicsBridge.java:207-213` | `IMPLAUSIBLE_TICK_INDEX` is guarded by `previous >= 0`, so it is disabled on the first frame of every epoch — the only moment one frame can set the watermark arbitrarily high — reproducing permanent silent kinematics starvation. |
| N-03 | **BLOCKER** | Evidence / change control | ADR:3, 943-955; `VISION.md:221,346` | The record is `Accepted (revision 2)` and VISION marks #2 complete on the strength of three reviews that all reviewed revision 1 and all returned BLOCKERS, against D8's own rule. |
| N-04 | MAJOR | Command surface | `CommandPipeline.java:170-171,445-451` | The lifecycle fence evicts queued action commands from a queue with no listener — lost with no acknowledgement — while queued desired-state commands are acked `SUPERSEDED` instead of `LIFECYCLE_INVALIDATED`. |
| N-05 | MAJOR | Acknowledgement integrity | `Sim.java:136-146` vs `:486-493` | One command can receive two contradictory acknowledgements for the same `(actor, sequence)`, and `Ack` carries no incarnation to disambiguate. |
| N-06 | MAJOR | Causal journal | `CausalJournal.java:75,170-175` | The per-ship aggregate table has no global bound and no eviction; the first keys a ship produces hold their slots forever and later distinct facts are dropped. |
| N-07 | MAJOR | Topology jobs | `TopologyJobs.java:108,117,150` | `advanceWorkers` ignores `completed.offer`'s return value, so a refused finished job is discarded while its region stays in `regionsInFlight` forever. |
| N-08 | MAJOR | Command surface | `CommandPipeline.java:310-313` | `validate` drains the entire action queue before any desired-state envelope, so a correctly-sequenced desired-state command is rejected `REPLAY_OR_SEQUENCE`. |
| N-09 | MAJOR | Command surface | `CommandPipeline.java:399-406` | Version freshness demands exact equality against an aggregate the server's own solvers bump every tick, so with one tick of latency every version-required command is rejected. |
| N-10 | MAJOR | Budget / fairness | `Sim.java:438-460` | The forward-progress guarantee subtracts an over-budget plan's full size from `budgetLeft`, driving it negative and deterministically starving the same victims. |
| N-11 | MAJOR | Evidence honesty | `BoundedSweep.java:33-88` | `BoundedSweep` is an allowlist of unverified prose described as a proof; one entry is factually false and two describe dead code. |
| N-12 | MAJOR | Lifecycle / retention | `AuthoritativeState.java:293-299`; `CausalJournal.java:253-260` | `releaseShip` and `CausalJournal.release` are dead code, so D3 step 4 and G9's release promises have no implementation. |
| N-13 | MINOR | Topology | `Sim.java:301-303` | A dirty region belonging to a non-ACTIVE ship is dropped rather than returned, and nothing re-dirties on return. |
| N-14 | MINOR | Harness honesty | `Scenarios.java:168-171` | The check claiming to test frame-version monotonicity actually asserts the phase guard. |
| N-15 | MINOR | Harness honesty | `Scenarios.java:395,439-440,306-309` | Three checks cannot fail as written. |
| N-16 | MINOR | Command surface | `Sim.java:354-362,137-143` | C6's `LIFECYCLE_INVALIDATED` path has zero coverage and its P6 branch cannot fire. |
| N-17 | MINOR | Boundary engine | `rules/module-rules.txt:160,185-186` | `CLIENT_TYPE_ON_SERVER` and `MOJANG_OUTSIDE_PLATFORM` have no seeded violation. |
| N-18 | MINOR | Lifecycle | `LifecycleRegistry.java:160-162,232-240` | `changeDimension` and every transition to `RETIRED` are dead code. |
| N-19 | MINOR | Journal fidelity / scale | `Sim.java:477,587-594` | Every journal entry stores every active ship's versions rather than the ones the change moved. |
| N-20 | MINOR | Replication fidelity | `ReplicationBuilder.java:186-187,210-216` | An observer is marked changed when `hull:<ship>` is dirty, but `emit` only projects from `ship:<ship>`. |
| N-21 | NIT | Comment | `LifecycleRegistry.java:72-74` | The comment contradicts `EPOCH_BUMPING`. |
| N-22 | NIT | Evidence accuracy | ADR:210-214 | The ADR says the scale runs vary by roughly ten percent; the archived runs span 28 %. |

## 5. Selected failure scenarios

**N-01.** One authenticated session with a valid lease submits 200 000 `SET_THROTTLE` envelopes between two ticks. All share the coalescing key, so `desiredState` stays at one entry — but every one of the 199 999 supersessions appends to `supersededThisTick`, a plain `ArrayList`. Probe: `supersededThisTickSize=199999`, `backlog=1`. On the next tick `validate()` copies the whole list into `rejected`, and P3 performs 199 999 `offerAck` and 199 999 `journal.append` calls. The bounded ack queue caps at 64, so 199 935 acknowledgements are lost — C1 fails at scale too. The per-actor rate limit does not help: it runs during validation, long after the amplification happened at `submit()`.

**N-02.** A ship becomes `ACTIVE`, so its `(shipId, epoch)` watermark is empty. The first result frame carries `physTickIndex = 2^62`. Line 211's `previous >= 0` is false, so the implausible-jump check is skipped; the frame is accepted and the watermark set to 2^62. Probe: `acceptedFirst=1 implausibleRejections=0`, then across ten normal physics steps `ticksWithNoKinematics=10/10, outOfOrder=10, lifecycle=ACTIVE`. `race-unload-during-physics` misses it because it establishes a watermark with a well-formed frame first.

**N-07.** With `topologyCompletedCapacity = 1`, two regions finish in the same sweep; the second `completed.offer` is refused and the return value discarded, so the job ceases to exist while its region stays in `regionsInFlight`. Probe after ten ticks: `published=1, betaInFlight=true, dirtyRegions=0, obligationsReturned=0`. `Sim.p4` then requeues it as "already-in-flight" forever.

**N-09.** The client's observed version comes from the P9 payload of tick *T*; with one tick of latency the envelope is validated at P3 of tick *T+2*, by which time P5 and P6 have bumped the same aggregate three times. Probe: `observed=0 current=3 accepted=0 rejected=[STALE_STATE_VERSION]`. Every scenario avoids this because the helper reads the version synchronously at submit time.

**N-10.** `mutationBudget = 1`, two ships. Ship 1's three-intent plan is admitted over budget, then `budgetLeft -= 3` leaves `-2`, so ship 2's single-intent hit is deferred. Over eight ticks: `ADMITTED_OVER_BUDGET=8, DEFERRED=8, refusedQueueOffers=7, ship2ShieldFore=50` — ship 2 took zero damage from eight hits.

**N-12.** Forty load/unload cycles: `lifecycleRecords=40, tombstonesPruned=0, aggregates=80`. `releaseShip` and `CausalJournal.release` are never called from anywhere, and nothing transitions to `RETIRED`.

## 6. What I checked and found sound

The lifecycle-first reordering is correct and correctly tested. Atomic interaction plans are a genuine structural fix — the repair-revert failure cannot be expressed in this model. Per-region topology versioning works and the unrelated-ship case is really tested. Journal aggregation is adjacency-independent and the fixture is the honest one. The dependency-rule engine remains the strongest artifact and got better: Kotlin qualified calls, mixin resources, and `VS_IN_PUBLIC_SIGNATURE` all fire against hand-authored fixtures, 25/25 with no unexpected entry, and the ADR now names Issue #4's bytecode check as the authoritative gate instead of overclaiming. The immutability gate refusing `Collections.unmodifiable*` views is exactly right. `save-restart` reconstructs a genuinely new `Sim`. `idle-cost` tests a real property. The withheld-field check is stronger than I asked for. The evidence is internally consistent and tamper-evident. The disposition record is honest about what it rejected and deferred.

## 7. Claims I could not verify

Anything about real Valkyrien Skies behaviour; the `END_SERVER_TICK` neighbour-update consequences; reconciliation and journal cost at real scale; the synthetic scan as a proxy for the real build; whether the 173 checks are all that ran (`Main` aborts on the first violation); anything about the Java memory model, correctly excluded and assigned to Issue #7; and whether the two Codex reviewers would still return BLOCKERS on revision 2 — given N-01 recurs I2-04/B1 and N-07 recurs I2-09/M3, I would expect them to, but that is an inference.
