# Independent review G — Claude Opus 5 (1M context), separate context

- **Issue:** [CrazyMan28/voidcraft-prime#2](https://github.com/CrazyMan28/voidcraft-prime/issues/2)
- **Reviewed artifact:** ADR-0002 **revision 5** and the harness under `verification/issue-2-architecture`
- **Model family:** Claude Opus 5 (cross-model with respect to Fable 5, the revision 5 author)
- **Mode:** read-only; no repository file was created, modified, or deleted, and no git write command was run. All work was done in `/tmp` on `kizek-claude`.
- **Date:** 2026-08-10
- **Brief:** verify review F's fourteen findings, including the honesty of the two answered by deletion; **mutation-test the scenario checks**; hunt for defects revision 5 introduced; audit documentation honesty.

Baseline reproduced independently: `javac -nowarn` over 21 sources, then
`dev.voidcraft.verification.issue2.tick.Main` -> **16 scenarios, 233 checks, `RESULT: PASS`**, exit 0.
Boundary fixtures reproduced: compliant **0 violations / 118 references**; violating
**`EXPECTATION MATCH: 27 seeded violations detected exactly`**.

---

# VERDICT: BLOCKERS

Revision 5's *decisions* are the best this record has had, and both answered-by-deletion findings
are honest and complete. But the record's central evidentiary claim is false. The README states
(lines 96-97) that "the rules are enforced by the model, not by the assertions, so a scenario
cannot break an invariant quietly and still be reported as a successful walkthrough." I broke
**91 invariants in the model** — not in the assertions — and **38 of them still reported
`RESULT: PASS`**. Among the survivors are verbatim reversions of **five defects that previously
blocked this record**, plus one genuine, reproducible defect in revision 5's own new code that
aborts a server tick.

---

## Fix verification — review F's R3-01 ... R3-14

| Finding | Result | What I checked |
|---|---|---|
| R3-01 unauthenticated allocation | **CONFIRMED FIXED** | `CommandPipeline.submit` authenticates before allocating the rate counter (`CommandPipeline.java:396-405`). Mutation M01 (restore revision 4's order) is **caught** by the abuse scenario's transient-point sweep: `submissionsThisWindow, detail=1000 exceeds evaluated maximum 64`. |
| R3-02 watermark erased by re-delivery | **CONFIRMED FIXED** | `PhysicsBridge.noteOutOfOrder:293-300` holds the watermark on a non-increasing run. M07 (remove the guard) is **caught**. The *clamp* that accompanies it is untested — see G-08. |
| R3-03 aggregate slot accounting | **CONFIRMED FIXED (behaviour) / UNTESTED (evidence)** | The stock model holds both caps under pressure I constructed (`total=8 cap=8`; `total=4 cap=4`). But **three separate reversions of this exact defect all survive** — M36, M37, M38, one of which destroys 114 facts. See G-02c. |
| R3-04 control-version freshness | **DEFERRED HONESTLY — complete** | `observedStateVersion` is gone from `Envelope` (`CommandPipeline.java:115-123`); no `STALE_STATE_VERSION` and no control version exists anywhere in the harness; stage 8 is marked `deferred to Issue #6` with a `*(reserved)*` reason (ADR:452); D5 records the wire field's move (ADR:757); the rejected-options table records the deletion (ADR:1136); the Issue #6 consequences entry records the inherited constraint — replicate **and** persist the token, scenario driven **only by wire payloads** (ADR:1166-1172). Nothing claims it works. |
| R3-05 retire a loaded ship | **CONFIRMED FIXED** | `LifecycleRegistry.enforceDeadlines:263-267` holds retirement. M09 (remove the hold) and M68 (unconditional `MISSING -> DISCOVERED`) are both **caught**. |
| R3-06 `rotatedRank` modulus aliasing | **CONFIRMED FIXED** | Rotation is over the sorted-active-set index (`Sim.java:577-588`). M08 (restore `shipId mod 2N+1`) and M95 (remove the cursor advance) are both **caught**; the scenario deliberately uses ids 1 and 6 that the old modulus collided. |
| R3-07 cross-session sequence comparison | **CONFIRMED FIXED** | `pollInSequenceOrder:496-524` never compares sequences across sessions. M02 (restore the raw head comparison) is **caught**. |
| R3-08 coalescing before the replay check | **CONFIRMED FIXED** | Submission-time watermark at `CommandPipeline.java:406-410`. M03 (remove it) is **caught**. |
| R3-09 `closeSession` residue and leases | **CONFIRMED FIXED** | `forgetSession:306-320` revokes leases and clears sequence, watermark and rate state. M10, M11, M12 are each **caught**. |
| R3-10 dedup key before the bounded offer | **PARTIALLY FIXED** | The key is recorded after a successful enqueue (`Sim.offerAck:259-273`), but the refusal path is unreachable (M52 survives) only because the constructor bound is supposed to make it so — **and that bound is wrong**. See blocker G-01: a tick owes 128 acknowledgements against a declared worst case of 112 and the stock model aborts. |
| R3-11 twelve kinds, one implemented | **CONFIRMED FIXED — deletion is honest and complete** | `CommandKind` is exactly `SET_THROTTLE` and `REQUEST_TARGET_LOCK` (`CommandPipeline.java:61-74`), both with real handlers writing authoritative state (`Sim.java:157-165`). No trace of the ten removed kinds anywhere in the harness (grep for all ten: 0 hits). M04 (make the target-lock handler a no-op) is **caught** by a check that reads the committed effect, not the acknowledgement. ADR D5 and the consequences section hand the full surface to Issue #6 with the "handler plus scenario, never before" discipline attached. |
| R3-12 observer marked live before replay drains | **CONFIRMED FIXED** | `ReplicationBuilder.completeSnapshot:156-159`. M05 (clear `snapshotInProgress` early) is **caught**. |
| R3-13 per-tick journal drop without resync | **CONFIRMED FIXED** | `CausalJournal:120-125` plus `Sim.p9:685-687`. M39 (blind `isClientFacing`) and M46 (no-op `flagResyncForShip`) are both **caught**. |
| R3-14 evidence honesty and the sweep | **PARTIALLY FIXED** | Counts agree everywhere I can check them (16/233/PASS in my own run, the archived report, the archived console, ADR:1062). The sweep runs at the transient allocation point and catches M01. **But** only three maxima are derived from configuration (`TopologyJobs.running` and the two journal global caps); every other bound is still a hand-picked constant; and no scenario runs the sweep against a journal under global-aggregate pressure, which is why M36/M37 survive even though the sweep *would* report them (it does, in my probe). One numeric claim is wrong: "six detection origins" is seven. |

---

## New findings

| ID | Severity | Area | File:line | Finding |
|---|---|---|---|---|
| G-01 | **BLOCKER** | Acknowledgement capacity | `Sim.java:120-135`, `Sim.java:259-273` | The declared worst-case per-tick acknowledgement demand `2*desiredStateCapacity + actionCapacity + VALIDATION_BUDGET` is **not** the worst case. Two lifecycle fences in one tick (P0 and P8 — both declared legal by G4) with envelopes admitted between them make one tick owe **128** acknowledgements against a declared 112. A channel the constructor certifies as sufficient then refuses an outcome and the model aborts the tick. Separately, the formula is never tested: replacing it with the literal `2` survives the suite. |
| G-02 | **BLOCKER** | Evidence adequacy | `Scenarios.java` (whole suite) | The 233 checks do not detect verbatim reversion of **five defect classes that previously blocked this record**. Each reversion is a change to the model, each reproduces the original harm, and the suite still reports `RESULT: PASS`. Sub-reproductions G-02a … G-02e. |
| G-03 | MAJOR | Command submission | `CommandPipeline.java:411-416` | Nothing verifies the ADR's stated rule (ADR:471-473) that the replay watermark advances *only* when the envelope is queued. Broken, an envelope refused by a full queue becomes permanently unresubmittable and every later envelope from that incarnation is refused as a replay. |
| G-04 | MAJOR | Supersession accounting | `CommandPipeline.java:194-201` | Nothing verifies that supersessions beyond the bounded record survive as a per-session count. Removing `unreportedSupersessions` loses 7 of 11 facts undetected. C1: "the fact survives, the amplification does not". |
| G-05 | MAJOR | Aggregate versions | `AuthoritativeState.java:143`; `Scenarios.java:261` | A mutation that does not bump the aggregate version is undetected. The check that appears to cover this is **vacuous**: `versionsBefore` is computed as `version() - 1` at journal time, so it compares `v` against `v-1` and is true whatever the version did. |
| G-06 | MAJOR | Phase ownership (G3) | `Phase.java:66-68` | Permitting a system mutation in P7 is undetected. G3 says "Phase P7 stages plans and commits nothing"; with the rule relaxed a probe commits `throttle=99` in P7 and the suite passes. |
| G-07 | MAJOR | Plan admission | `AuthoritativeState.java:234-247`; `Sim.java:619-623` | All three guards behind "only committed plans are journalled" survive removal (M85 epoch, M86 lifecycle, M53 `committedPlanIds`). With M53 the journal records a hull penetration with `committedPlans=0` and `hullFore` unchanged — revision 1's exact defect. The check meant to cover it asserts the guard **never fires** (`trace.count("OUTCOME_NOT_JOURNALLED") == 0`), so it cannot detect the guard's removal. |
| G-08 | MAJOR | Physics watermark reset | `PhysicsBridge.java:302` | Nothing verifies that the self-heal clamps to `firstIndex - 1`. Resetting to `-1` rewinds accepted kinematics from index 500 to index 1 — R3-02's exact harm — and the suite passes. |
| G-09 | MAJOR | Lifecycle gating of structure | `Sim.java:356-359` | Applying a structure event to a `DISCOVERED` ship (index build pending, never fenced) is undetected: the probe mutates `hullFore` to 7 and bumps the version on a ship whose derived indexes do not exist. D4: "Declaring a mega-ship indexed the instant it appears would let commands and physics run against absent derived state." |
| G-10 | MAJOR | Returned obligations | `Sim.java:400-412` | Neither obligation-return path in P4 is covered: dropping the `queue-full` requeue loses 5 dirty regions; dropping the `ship-not-active` requeue loses the region entirely. "Shedding may not lose an obligation" is asserted only through counters. |
| G-11 | MAJOR | Payload validation (stage 2) | `CommandPipeline.java:603-617` | `MALFORMED` appears **zero** times in `Scenarios.java`. Disabling `checkShape` entirely is undetected and a payload carrying `throttle=5000000000` — five thousand times the declared range — reaches authoritative state. |
| G-12 | MAJOR | Stream-class policy | `ReplicationBuilder.java:52-57`, `:288-296` | The declared per-stream-class overflow policies are not asserted anywhere. Switching `DURABLE_DELTA` from `COALESCE` to `DROP_OLDEST` (stale duplicates occupy the queue) and removing the resync flag on a refused causal event both survive. |
| G-13 | MAJOR | Journal residual fold | `CausalJournal.java:266-290` | Reversing the fold victim from weakest to strongest is undetected: the 24-count "hot" key repeatedly loses its identity while a count-1 key holds a slot. The ADR states the selection rule ("lowest count, then oldest") as a decision. |
| G-14 | MAJOR | Validation read barrier | `CommandPipeline.java:532,551-553`; `Scenarios.java:1313-1317` | Removing the read barrier from `evaluate` is undetected, because the only check that exercises the barrier **closes it itself** inside the probe. The ADR's "Stages 1 to 4 execute with authoritative state closed to reads" is unverified by the harness. |
| G-15 | MINOR | Dead guards | several | Seven declared mechanisms cannot fire in this model, so their removal is undetectable *and* their correctness unproven: the P6 lifecycle re-check and the P8 `handledThisTick` gate (`Sim.java:450-462, 598-603`; no phase between P3 and P6 permits a lifecycle transition — probe K); acknowledgement de-duplication (`Sim.java:259-265`); stage 4 `NO_HANDLER` (`NO_HANDLER` appears 0 times in `Scenarios.java`); `TopologyJobs` `COMPLETION_QUEUE_FULL`/`owedRegions` (the constructor makes refusal unreachable); the P7 budget clamp (`budgetLeft` is only compared against `intents.size() >= 1`, so clamping never changes a decision); the epoch component of the physics watermark key (the fence and the ingest-time prefix removal already keep one watermark per ship). |
| G-16 | MINOR | Vacuous / non-discriminating checks | `Scenarios.java:137, 261, 341-344, 843-846, 1471` | Five checks pass whether or not the mechanism they name exists: the membership-reason check compares the two rejections **to each other**, never to `NOT_AUTHENTICATED`; the version check compares `v` to `v-1`; the obligation checks assert a counter and a log flag rather than the region's return; the topology-reject check is a **disjunction** of `EPOCH_CHANGED + SHIP_NOT_ACTIVE + CANCELLED >= 1`, so removing either of the first two entirely is invisible; `duplicateAcksRefused == 0` is true both when de-duplication works and when it is deleted. |
| G-17 | MINOR | Documentation accuracy | `ADR-0002:251`; `README.md:66` | "six detection origins" — the negative fixture fires **seven**: `IMPORT`, `PACKAGE`, `PUBLIC_SIGNATURE`, `QUALIFIED_CALL`, `QUALIFIED_NAME`, `RESOURCE`, `STRING_LITERAL`. An understatement, but a checkable number that is wrong. |

**Counts: 2 BLOCKER, 12 MAJOR, 3 MINOR.**

---

## Concrete failures, with the output that reproduces them

### G-01 — the acknowledgement worst-case formula is under-computed (stock model, unmodified)

`Sim.java:126-129` reasons that fence evictions are bounded by "at most everything queued in both
queues". That is true of *one* fence. G4 permits a lifecycle transition in **P0 and P8**, and
`CommandPipeline.submit` carries **no phase guard** — it is documented as "Submission from any
transport", and the ADR's own tick diagram shows network inbound feeding the tick. So the queues
can be filled, drained by a P0 fence, refilled, and drained again by a P8 fence, in one tick.

Probe: `desiredStateCapacity=32`, `actionCapacity=32`, `VALIDATION_BUDGET=16` -> declared worst
case 112. `ackCapacity` set to exactly 112, which the constructor accepts as sufficient.

```
STOCK MODEL CRASHED -> acknowledgement queue refused an outcome despite the declared
worst-case per-tick demand bound; the demand accounting in the constructor no longer
matches the tick
```

With the channel widened to 4096 so the tick completes, the real demand is measured:

```
OK: acksThisTick=128 distinctKeys=128 declaredWorstCase=2*32+32+16=112 ackCapacity=4096
```

Control — the same two fences with **no** mid-tick submission — stays inside the bound, which
localises the defect precisely:

```
OK: acksThisTick=64 distinctKeys=64 declaredWorstCase=2*32+32+16=112 ackCapacity=112
```

The failure is loud rather than silent, but it aborts the tick, and this bound is the sole reason
R3-10's lost-outcome path is claimed unreachable. Either `submit` must be phase-guarded (and the
assumption stated), or the fence term must account for the number of fences one tick can run.

The formula is also never tested. The only check that exercises it (`Scenarios.java:1274-1279`)
seeds `ackCapacity=1`, which is refused by any formula evaluating to 2 or more:

```
M06b-ack-bound-two:            SURVIVED (rc=0, checks=233)
M06c-ack-bound-no-fence-term:  SURVIVED (rc=0, checks=233)
```

The realistic regression — dropping just the fence term — then admits an undersized channel that
crashes at runtime:

```
== STOCK == X: constructor refused -> acknowledgement capacity 64 cannot answer the
              worst-case per-tick demand of 112 ...
== M06c  == X: constructor ACCEPTED ackCapacity=64
              X: TICK CRASHED -> acknowledgement queue refused an outcome ...
```

### G-02a — the physics plausibility ceiling (revision 3 blocker; ADR:585-589)

The ADR says the strict-inequality bug is "closed, and the scenarios assert the ship keeps
receiving kinematics afterwards rather than merely that a reset happened." The scenario does inject
`1L << 40` (`Scenarios.java:730-738`) — but only when a watermark already exists, where the
**jump rule** feeds the same counter, so the assertion passes for the wrong reason. The case that
matters — a *first* frame of an incarnation at exactly the ceiling — is never tested.

Reverting `>=` to `>` at `PhysicsBridge.java:247`: `M26-plausible-strict: SURVIVED (rc=0, checks=233)`.

```
== STOCK == B ceiling: implausibleRejections=1 outOfOrder=0 normalFramesAcceptedAfterwards=5/5
== M26   == B ceiling: implausibleRejections=0 outOfOrder=5 normalFramesAcceptedAfterwards=0/5
```

One frame sets the watermark to 2^40 and the ship receives **zero** kinematics for the rest of the
session — the denial of service the rejected-options table calls out at ADR:1130.

### G-02b — causal events coalesced or dropped (revision 1 blocker; ADR D6, ADR:1112)

Changing `CAUSAL_EVENT` from `REJECT_NEW` to `DROP_OLDEST` (`ReplicationBuilder.java:55`):
`M43-causal-drop-oldest: SURVIVED (rc=0, checks=233)`.

```
== STOCK == A causal: queued=2 refused=4 resyncRequired=true  retainedJournalRefs=[1, 2] [3, 4]
== M43   == A causal: queued=2 refused=0 resyncRequired=false retainedJournalRefs=[9, 10] [11, 12]
```

Eight journal entries — four causal payloads, including hull-penetration events — vanish from the
client with `causalEventsRefused=0` and `resyncRequired=false`, while the server's journal still
says they happened. Separately undetected: keeping `REJECT_NEW` but removing the resync flag
(`ReplicationBuilder.java:292`) also survives — `refused=4 resyncRequired=false`.

### G-02c — journal aggregate slot accounting (R3-03, revision 3 blocker)

Three independent reversions survive:

```
M36-no-global-agg-cap:    SURVIVED (rc=0, checks=233)
M37-insert-without-slot:  SURVIVED (rc=0, checks=233)
M38-global-fold-own-ship: SURVIVED (rc=0, checks=233)
```

Six ships, per-ship aggregate cap 4, global aggregate cap 8:

```
== STOCK == F journal: totalAggregates=8  globalCap=8 droppedFacts=0   sweep=[]
== M36   == F journal: totalAggregates=24 globalCap=8 droppedFacts=0
             sweep=[CausalJournal.aggregates[nested], 24 exceeds evaluated maximum 8]
== M38   == F journal: totalAggregates=8  globalCap=8 droppedFacts=114 sweep=[]
```

M36 exceeds the global cap threefold. M38 — restoring "global overflow evicts only from the
inserting ship", R3-03's precise wording — **destroys 114 facts**, while `droppedFacts` is the very
counter the scenarios assert stays at zero. Under a tighter configuration M37 also breaks the cap
(`total=5 globalCap=4`, sweep reports it).

Note what this means: `BoundedSweep` **would** catch M36 and M37. No scenario ever runs it against
a journal under global-aggregate pressure, so it never gets the chance.

### G-02d — one global structure version as the topology staleness key (revision 1 blocker; ADR:1097)

Making `AuthoritativeState.regionVersion` return the maximum across all regions:
`M87-global-region-version: SURVIVED (rc=0, checks=233)`.

The scenario's own guard (`Scenarios.java:325-329`, "an unrelated region's edit supersedes
nothing") does not fire, because the unrelated ship is edited only once, so the global maximum
never rises above the in-flight job's input version. Editing the unrelated ship three times:

```
== STOCK == N2: ship1RegionVersion=1 published=1 regionSuperseded=1
== M87   == N2: ship1RegionVersion=3 published=0 regionSuperseded=2
```

Another ship's edits moved ship 1's region version and **nothing published at all** — "at scale
nothing ever publishes", exactly as the rejected-options table describes it.

### G-02e — an outcome journalled for a plan that did not commit (revision 1 blocker; ADR:385)

`M53-journal-uncommitted: SURVIVED`, and so do both plan-admission guards behind it
(`M85-commit-no-epoch-check`, `M86-commit-no-state-check`). A fatal-for-ship transition in P8
before `commitStagedPlans`:

```
== STOCK == H uncommitted: committedPlans=0 weaponHitJournalEntries=0 hullFore=100
== M53   == H uncommitted: committedPlans=0 weaponHitJournalEntries=2 hullFore=100
```

Two journal entries — a `weapon-hit` and a `penetration` carrying `PRESENTATION`, `TASK` and
`ALERT` consumers — describe damage to a hull still at 100. "A presentation event can never
describe a mutation that did not happen" is enforced by no check.

### G-03 — the submission watermark advances on a refused enqueue

```
== STOCK == D resubmit: queueFullRefusal=true sameSequenceResubmitAccepted=true
== M17   == D resubmit: queueFullRefusal=true sameSequenceResubmitAccepted=false
```

ADR:471-473 states this property explicitly. Broken, every subsequent envelope from that session is
refused as a replay for the life of the incarnation.

### G-04 — the surplus supersession count

```
== STOCK == E surplus: supersededPending=4 collapsedCount=7  (11 supersessions, record capacity 4)
== M19   == E surplus: supersededPending=4 collapsedCount=0
```

### G-05 — aggregate versions

```
== STOCK == P version: before=0 after=1 hullFore=42
== M88   == P version: before=0 after=0 hullFore=42
```

The value changed; the version did not; the suite passed. Every C3 guarantee rests on this, and the
one check that looks like it covers it compares `v` to `v-1`.

### G-06 — P7 may commit

```
== STOCK == Q p7Commit: refused -> system mutation of ship:1.throttle attempted in
            P7_RESOLVE_INTERACTIONS; system state changes only in P5, P6, and P8
== M79   == Q p7Commit: ALLOWED, throttle=99
```

### G-09 — structure applied to a `DISCOVERED` ship

```
== STOCK == I2: state=DISCOVERED hullVersion=0 hullFore=100 backlog=0
== M59   == I2: state=DISCOVERED hullVersion=1 hullFore=7   backlog=0
```

The `QUIESCING` case is masked because the fence evicts the queued event first; `DISCOVERED` is
never fenced, so the gate there is load-bearing and untested.

### G-10 — returned obligations

```
== STOCK == R queueFull: dirtyRegionsRetained=5   |  R inactive: dirtyRegionsRetained=1
== M80   == R queueFull: dirtyRegionsRetained=0   |  R inactive: dirtyRegionsRetained=1
== M81   == R queueFull: dirtyRegionsRetained=5   |  R inactive: dirtyRegionsRetained=0
```

### G-11 — stage 2 is decorative

```
== STOCK == V malformed: accepted=0 reason=MALFORMED throttle=0
== M92b  == V malformed: accepted=1 reason=none     throttle=5000000000
```

### G-13 — the fold victim

```
== STOCK == G foldVictim: survivingKeys=[hot=24 rare1=1  other=2]
== M40   == G foldVictim: survivingKeys=[rare0=1 other=20 hot=6]
```

### G-15 — proof that the P6/P8 command guards are unreachable

```
K: transition in P6 refused -> ship lifecycle transition attempted in P6_SOLVE_SYSTEMS;
   lifecycle moves only in P0_RECONCILE_LIFECYCLE and P8_COMMIT
```

No phase between P3 and P6 permits a lifecycle transition, so `Sim.p6`'s invalidation branch never
runs, so `handledThisTick` always contains every accepted command, so `Sim.p8`'s guard never skips.
Removing either (M60, M50) survives. C6 — "a command accepted in P3 but invalidated by a lifecycle
change before it takes effect is acknowledged `LIFECYCLE_INVALIDATED`, never applied silently" — is
declared but not modelled. Likewise both stock and M51 report `duplicateAcksRefused=0`:

```
== STOCK == L: acks=[1:REJECTED:LIFECYCLE_INVALIDATED] duplicateAcksRefused=0
== M51   == L: acks=[1:REJECTED:LIFECYCLE_INVALIDATED] duplicateAcksRefused=0
```

---

## Mutation testing

Method: the harness was copied to `/tmp/rg-h`; each mutation was applied to a **fresh** copy of the
tree, compiled with `javac -nowarn`, and run through `Main`. A mutation is **CAUGHT** if the run
exits non-zero or prints anything other than `RESULT: PASS`; **SURVIVED** otherwise. Every mutation
changes the **model**, never a `Check` call. Where a mutation survived I wrote a throwaway probe in
the same package and ran it against both the stock and the mutated tree, to establish whether the
invariant was genuinely broken or the mutant is equivalent. All 91 results are listed.

**Tally: 91 tried, 53 caught, 38 survived.**
Of the 38 survivors, **24 are genuine invariant breaks with a reproduction above**, and **14 are
equivalent or unreachable mutants** (which is itself findings G-15/G-16).

### Caught (53)

M01 rate counter allocated before authentication (`submit`) ·
M02 compare queue heads' raw sequences across sessions (`pollInSequenceOrder`) ·
M03 remove the submission-time replay watermark (`submit`) ·
M04 `REQUEST_TARGET_LOCK` handler becomes a no-op (`Sim` ctor) ·
M05 clear `snapshotInProgress` before the buffer drains (`completeSnapshot`) ·
M07 remove the re-delivery guard from the watermark reset (`noteOutOfOrder`) ·
M08 rotate `shipId mod 2N+1` instead of the sorted index (`rotatedRank`) ·
M09 retire a ship still in the loaded set (`enforceDeadlines`) ·
M10 keep station leases when a session closes (`forgetSession`) ·
M11 keep `highestReceivedSequence` on close (`forgetSession`) ·
M12 keep `lastSequenceBySession` on close (`forgetSession`) ·
M13 remove the ship-membership check (`evaluate`) ·
M15 split the merged target existence/entitlement reason (`evaluate`) ·
M18 disable the per-session submission limit (`submit`) ·
M20 fence does not release station leases (`fenceShip`) ·
M23 `assertHandlerCoverage` never throws ·
M24 route action commands into the coalescing queue (`submit`) ·
M25 station leases become globally scoped (`leaseKey`) ·
M28 remove the absolute plausibility ceiling entirely (`PhysicsBridge.evaluate`) ·
M30 remove the outbound frame-version monotonicity check (`publishCommandFrame`) ·
M31 remove the outbound non-finite force check (`publishCommandFrame`) ·
M32 remove `ACTUATOR_GENERATION_STALE` ·
M33 remove `EPOCH_MISMATCH` ·
M34 ingest keeps the oldest surviving frame (`ingest`) ·
M35 fence does not clear the physics command slot (`PhysicsBridge.fenceShip`) ·
M39 `isClientFacing` always false (`CausalJournal`) ·
M41 drop the new fact when the aggregate table is full (`evictOldest`) ·
M45 disable the unentitled-field gate (`assertNoHiddenFields`) ·
M46 `flagResyncForShip` becomes a no-op ·
M47 abandoned snapshot does not request a resync (`abandonSnapshot`) ·
M48 derive a payload for every observer every tick (`derive`) ·
M55 remove the forward-progress guarantee (`Sim.p7`) ·
M56 rehydrate a `DISCOVERED` ship with no persisted state (`Sim.p0`) ·
M58 solve every active ship every tick (`workingSet`) ·
M61 accept any lifecycle transition (`transition`) ·
M62 no fence on leaving `ACTIVE` (`transition`) ·
M63 no epoch bump (`transition`) ·
M65 unclassified error defaults to `TRANSIENT` (`classify`) ·
M67 never prune tombstones (`enforceDeadlines`) ·
M68 unconditional `MISSING -> DISCOVERED` (`reconcileLoadedSet`) ·
M71 remove `REGION_SUPERSEDED` (`TopologyJobs.evaluate`) ·
M74 fence does not cancel running jobs (`TopologyJobs.fenceShip`) ·
M75 leak `regionsInFlight` on publication (`publishCompleted`) ·
M77 structural mutation allowed in every phase (`Phase`) ·
M78 journal append allowed in P9/P10 (`Phase`) ·
M82 publish an actuator frame while quiescing (`Sim.p10`) ·
M89 remove the lifecycle validation stage (`evaluate`) ·
M90 remove the control-lease stage (`evaluate`) ·
M91 remove the permission stage (`evaluate`) ·
M93 one journal entry per command rejection (`Sim.p3`) ·
M95 never advance the admission cursor (`Sim.p7`) ·
M96 coalescing queue supersedes silently (`BoundedQueue.offer`) ·
M97 allow a zero-capacity queue (`BoundedQueue` ctor)

### Survived — genuine invariant breaks (24 distinct; 25 mutations)

| Mutation | Target | Finding |
|---|---|---|
| M06 weaken the ack worst-case formula | `Sim` ctor | G-01 |
| M06b formula = literal `2` | `Sim` ctor | G-01 |
| M06c drop the fence-eviction term | `Sim` ctor | G-01 |
| M16 remove the read barrier from validation | `CommandPipeline.evaluate` | G-14 |
| M17 advance the watermark on a refused enqueue | `CommandPipeline.submit` | G-03 |
| M19 lose surplus supersessions | `recordSuperseded` | G-04 |
| M26 strict `>` on the plausibility ceiling | `PhysicsBridge.evaluate` | G-02a |
| M29 reset the watermark to `-1` | `noteOutOfOrder` | G-08 |
| M36 drop the global aggregate cap | `needsSlot` | G-02c |
| M37 insert without obtaining a slot | `evictOldest` | G-02c |
| M38 fold only from the inserting ship | `makeRoom` | G-02c |
| M40 fold the strongest aggregate | `foldWeakest` | G-13 |
| M43 `CAUSAL_EVENT` -> `DROP_OLDEST` | `ReplicationBuilder` | G-02b |
| M44 no resync on a refused causal event | `enqueue` | G-12 |
| M49 `DURABLE_DELTA` -> `DROP_OLDEST` | `ReplicationBuilder` | G-12 |
| M53 journal an uncommitted plan | `Sim.p8` | G-02e |
| M59 apply structure to a non-`ACTIVE` ship | `Sim.p2` | G-09 |
| M79 permit a system mutation in P7 | `Phase` | G-06 |
| M80 no requeue when the topology queue is full | `Sim.p4` | G-10 |
| M81 no requeue for a non-active ship | `Sim.p4` | G-10 |
| M85 commit without the epoch check | `commitStagedPlans` | G-07 |
| M86 commit without the lifecycle check | `commitStagedPlans` | G-07 |
| M87 one global region version | `regionVersion` | G-02d |
| M88 no aggregate version bump | `AuthoritativeState.apply` | G-05 |
| M92b disable `checkShape` entirely | `CommandPipeline` | G-11 |

### Survived — equivalent or unreachable mutants (13)

| Mutation | Why it survives |
|---|---|
| M14 membership failure returns `SHIP_NOT_LOADED` | Indistinguishability is preserved; the check compares the two rejections to each other, never to `NOT_AUTHENTICATED` (G-16). |
| M22 remove the stage-4 `NO_HANDLER` check | Both declared kinds have handlers, so the stage never fires (G-15). |
| M27 drop the epoch from the watermark key | The fence and the ingest-time prefix removal already keep exactly one watermark per ship; probe W is identical on both trees (G-15). |
| M50 acknowledge `APPLIED` without the handler gate | The gate is unreachable (probe K) (G-15). |
| M51 remove acknowledgement de-duplication | No duplicate can be generated (probe L) (G-15). |
| M52 record the dedup key before the offer | Unreachable while the capacity bound holds — but see G-01 (G-15). |
| M54 let `budgetLeft` go negative | `budgetLeft` is only compared against `intents.size() >= 1`, so clamping never changes a decision (G-15). |
| M60 remove the P6 lifecycle re-check | Unreachable (probe K) (G-15). |
| M70 drop the owed region on a refused completion | `completedCapacity >= queueCapacity + maxConcurrent` makes refusal unreachable (G-15). |
| M72 remove the job `EPOCH_CHANGED` check | Masked by the disjunctive check at `Scenarios.java:843-846` (G-16). |
| M73 remove the job `SHIP_NOT_ACTIVE` check | Same disjunction; the `CANCELLED` term fires first (G-16). |
| M76 do not requeue a rejected topology region | A region is necessarily still dirty whenever it is superseded, so the requeue is redundant here; the checks are nonetheless counter-shaped (G-16). |
| M92 remove only the identifier-sign branch of `checkShape` | Unreachable: `submit` guarantees `sequence >= 1` and membership rejects a bad `shipId` first. Superseded by M92b. |

---

## Documentation honesty

Everything numeric I could check is accurate, with one exception.

- **Status is `Proposed (revision 5)`** (ADR:3), with an explicit note that it must not be marked
  Accepted until a report on revision 5 is archived (ADR:1218-1221). Correct — this review is the
  first on revision 5.
- **`VISION.md`**: the issue-#2 checkbox at line 221 is **unchecked**; D-012 at line 346 reads
  **`Proposed` — under independent review on Issue #2**. Correct.
- **Every review file the ADR references exists on disk**: `cross-model-review-a`,
  `cross-model-review-b`, `independent-review-c`, `independent-review-d`, `independent-review-e`,
  `cross-model-review-f`, `review-disposition`. All seven verified present. The revision-2
  documentation-honesty failure is not repeated.
- **16 scenarios / 233 checks / `RESULT: PASS`** — matches my own independent run, the archived
  `traces/scenario-report.txt`, the archived `tick-specification-console.txt`, and ADR:1062.
- **27 seeded violations** — my own run of `BoundaryRuleCheck` reports
  `EXPECTATION MATCH: 27 seeded violations detected exactly`, over 20 fixture files (19 source plus
  1 resource, as claimed), across **12** modules (as claimed), with all **13** declared rule codes
  fired. The compliant fixture reports 0 violations over 118 references.
- **`verification-inputs.sha256`**: all **69** entries verify against the working tree, so the
  archived evidence corresponds to the sources I reviewed.
- **Wrong**: "six detection origins" (ADR:251, README:66). It is seven (G-17).
- **Overclaiming about a single-threaded model**: I found none. D3, the README's "What this model
  cannot do", and the accepted-risk bullet at ADR:1186-1192 are appropriately narrow, and the
  concurrency primitives are assigned to Issue #7 rather than claimed. One sentence *is* falsified
  by this review, but by the mutation results rather than by threading: README:96-97's "a scenario
  cannot break an invariant quietly and still be reported as a successful walkthrough".

---

## What I checked and found sound

- **The decisions themselves.** D1's module split and the reasoning for two VS adapter modules, the
  bootstrap/transport separation, and `VS_IN_PUBLIC_SIGNATURE`; D2's phase order with lifecycle
  first; the atomic-plan contract; D3's bridge shape and its explicit refusal to claim the Java
  memory model; D4's `DISCOVERED` gate and single lifecycle fence; D5's session-derived identity and
  the request-not-outcome discipline; D6's aggregate-rather-than-discard retention. I have no
  architectural objection to any of them, and none of my blockers argues against a decision — they
  argue about the evidence and about one piece of arithmetic.
- **Both deletions.** R3-04 and R3-11 are removed at the root — not stubbed, not flagged — with the
  inherited constraint written into the Issue #6 consequences entry and into the rejected-options
  table, and with no residue anywhere in the harness. This is the correct response to a finding that
  cannot be fixed honestly in scope, and it should be the template for the next one.
- **53 of 91 mutations are caught**, several by genuinely good checks: the abuse scenario's
  transient-point sweep catches the forged-session allocation exactly where revision 4 hid it; the
  target-lock check reads committed authoritative state rather than the acknowledgement; the
  re-delivery-versus-renumbering distinction is tested from both sides using "does the ship keep
  receiving kinematics" rather than "did a reset happen"; the ship-6 starvation check uses ids the
  old modulus collided; and the "exactly one summary journal entry, not one per rejection" check
  explains in its own text why a size bound would not have caught it.
- **The boundary rule engine.** Compliant fixture clean at 118 references; violating fixture an exact
  27/27 match in both directions; comment, string-literal and text-block stripping; Kotlin
  qualified-call detection; public-signature resolution through the file's own imports; resource
  scanning. The honest limits are stated and Issue #4 owns the bytecode gate.
- **`BoundedQueue`, `TickEngine`, `Phase`, `Immutability`** as mechanisms: the unmodifiable-view
  refusal, the phase-order enforcement, and the mutation-class gates are all real and all catch
  their reversions.
- **Evidence integrity**: 69/69 hashes match; no reference to a non-existent report.

---

## Claims I could not verify

- Real Fabric/Minecraft/Valkyrien Skies threading, cadence, unload timing, `END_SERVER_TICK`
  consequences, save durability, and Java-memory-model correctness. The record does not claim these.
- The scale measurement ("roughly two seconds for 5,000 files"). The evidence-generating script
  writes into `evidence/`, and this review is read-only, so I did not run it; I ran only compiled
  classes from a `/tmp` copy.
- Live GitHub issue state, labels, and milestones.
- Reviewer provenance beyond what the archived reports state, including the claim that revision 5
  was written by a different author from revisions 1-4.
- Whether mid-tick command submission — the precondition for G-01 — is intended. `submit` has no
  phase guard and the ADR's transport model is concurrent, which is why I treat it as in scope. If
  the intent is that envelopes are admitted only between ticks, that assumption needs to be stated
  and enforced, and G-01 reduces to its untested-formula half (which still stands).
- Whether the 13 equivalent/unreachable mutants would remain unreachable in a real implementation.
  I established unreachability inside this model only.

No repository file was created, modified, or deleted. No git write command was run.
