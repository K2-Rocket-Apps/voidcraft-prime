# Independent review H — GPT-5.6-Terra (Codex), maximum reasoning effort

- **Issue:** [CrazyMan28/voidcraft-prime#2](https://github.com/CrazyMan28/voidcraft-prime/issues/2)
- **Reviewed artifact:** ADR-0002 **revision 5** and the harness
- **Model family:** OpenAI GPT-5.6 (cross-model with respect to Fable 5, the revision 5 author)
- **Mode:** read-only; the reviewer modified no repository file
- **Date:** 2026-08-10
- **Brief:** verify review F's fourteen findings, adversarially probe the executable model,
  mutation-test the suite, and audit documentation honesty

This review ran concurrently with [review G](independent-review-g.md) and reached the same verdict
independently. The two are largely orthogonal: G found the evidence gap at scale (91 mutations, 38
survivors) while H found three blockers G did not, including a defect in the revision-4 fix for
R3-02. Disposition of every finding is in [`review-disposition.md`](review-disposition.md).

---

# VERDICT: BLOCKERS

Revision 5 fixes several prior defects, but reintroduces physics replay acceptance through an
alternating stale-index sequence, permits permanent command-admission starvation, retains unbounded
live registries behind fixture-only sweep limits, and loses a live session's lease when sessions
share an actor.

## Fix verification

| Finding | Result | What I checked |
|---|---|---|
| R3-01 | CONFIRMED FIXED | Authentication precedes rate/watermark allocation. A forged claim did not prevent a later legitimate sequence 1 from queuing. |
| R3-02 | **NOT FIXED** | The claimed "increasing run" test tracks only the maximum rejected index. Alternating stale indices `1,2,1,2…` reset a high watermark and admit stale index 1. |
| R3-03 | CONFIRMED FIXED | Per-ship/global aggregate caps held under an adversarial tiny-cap workload; residual folding occurred and genuine loss was counted rather than inserted beyond a cap. |
| R3-04 | DEFERRED-HONESTLY | No active `observedStateVersion`, control-version state, or `STALE_STATE_VERSION` code remains. ADR clearly assigns wire replication/persistence and a wire-only scenario to Issue #6/#8. |
| R3-05 | CONFIRMED FIXED | `MISSING → DISCOVERED` requires rehydratable state and loaded ships are held from retirement. The lifecycle scenario exercises both sides. |
| R3-06 | CONFIRMED FIXED | P7 interaction rotation is over sorted active-set ordinal, not raw-ID modulo. Mutating it back to fixed ordering fails the sustained-pressure check. |
| R3-07 | CONFIRMED FIXED | Three interleaved sessions preserved each session's sequence order across both queues. Separate fairness starvation remains a new finding. |
| R3-08 | CONFIRMED FIXED | Submission-time highest-received watermark rejects delayed lower sequence before coalescing; disabling it fails the specific replay/coalescing check. |
| R3-09 | PARTIALLY FIXED | Reconnect replay state is cleared and a single dead session's lease is revoked. However, closing one of two live sessions sharing an actor revokes the other session's usable lease. |
| R3-10 | PARTIALLY FIXED | The constructor rejects undersized ack capacity and dedup-after-offer is covered. But collapsed supersessions are only trace records, not the per-session acknowledgement C1 promises, so the stated demand accounting is incomplete semantically. |
| R3-11 | DEFERRED-HONESTLY | Only two implemented kinds remain, both with real P6 handlers. The deleted command surface and required per-kind handler/scenario work are honestly assigned to Issue #6. |
| R3-12 | CONFIRMED FIXED | A replaying observer remains replaying after one budgeted replay; a new delta joins the buffer and the final outbound throttle is newest. |
| R3-13 | CONFIRMED FIXED | A dropped client-facing journal entry flags observers for resync in the same tick. |
| R3-14 | PARTIALLY FIXED | Nested/transient checks improved, but most maxima are fixture constants rather than enforced runtime limits. `subscribe()` can create arbitrarily many observer queue sets. |

## New findings

| ID | Severity | Area | File:line | Finding |
|---|---|---|---|---|
| H-01 | **BLOCKER** | Physics ordering | `PhysicsBridge.java:288` | "Increasing run" is implemented as maximum-seen index, so alternating stale frames reset a trusted watermark and permit replayed kinematics. |
| H-02 | **BLOCKER** | Command fairness | `CommandPipeline.java:510` | Fixed lower-session-ID tie-breaking has no rotation. A low-ID session can consume every validation slot forever and starve another session. |
| H-03 | MAJOR | Session leases | `CommandPipeline.java:309` | Lease ownership is actor-only. Closing one live session removes all leases held by that actor, including another live session's lease. |
| H-04 | MAJOR | Acknowledgements | `CommandPipeline.java:440` | Collapsed supersessions are logged then cleared, but no `Ack` carries the promised per-session count. |
| H-05 | **BLOCKER** | Boundedness | `ReplicationBuilder.java:79` | Observer subscription has no runtime cardinality limit; static `BoundedSweep` fixture maxima detect growth only after allocation. |
| H-06 | MAJOR | Documentation status | `docs/ARCHITECTURE_PLAN.md:5` | Supporting plans claim ADR-0002 is accepted/approved while the ADR, VISION checkbox, and D-012 correctly say Proposed/under review. |
| H-07 | MAJOR | Verification quality | `Scenarios.java:1261` | Replacing `BoundedSweep.exceededBounds()` with `List.of()` leaves the entire suite PASSing; there is no exceeded-bound positive control. |

## Concrete failures and recommended fixes

### H-01 — alternating stale physics frames reset and replay

Probe: accept physics tick 500, then individually submit stale indices `1,2,1,2,1,2,1,2`, then
submit stale index 1 again.

```text
resets-after-alternating-1-2=1
stale-1-accepted=true position=-999.0
```

`Math.max(streak.lastIndex(), physTickIndex)` proves only that some later rejected value was larger
than the first; it does not prove a strictly increasing run.

Recommended fix: retain the immediately previous rejected index and require each rejected index to
be strictly greater than the previous one. Add the alternating sequence plus post-reset stale-frame
case to `race-unload-during-physics`.

### H-02 — command admission starvation

The same probe first showed correct per-session sequencing:

```text
interleaved=10:1,10:2,20:1,20:2,30:1,30:2
```

It then held a desired-state command for session 2 while session 1 supplied sixteen valid actions
before each tick:

```text
starvation-tick-1 accepted=16 high-applied=false
starvation-tick-2 accepted=16 high-applied=false
starvation-tick-3 accepted=16 high-applied=false
```

There is no livelock, but there is permanent starvation under sustained legal pressure.

Recommended fix: define a deterministic fair-session admission cursor or round-robin ready-session
order, bounded by active queued sessions. If fixed lower-ID priority is retained, the ADR must
explicitly accept this denial-of-service behavior; that conflicts with its "backpressure may not
starve" rule.

### H-03 — closing one session revokes another session's lease

Two live player sessions used actor 42. Closing session 100 removed the helm lease needed by
session 200:

```text
first=1 second=2 queued=true rejection=NO_CONTROL_LEASE
```

Recommended fix: make lease ownership session/incarnation-aware, or reference-count actor leases
across live sessions. `forgetSession` must revoke only leases acquired by that exact session.

### H-04 — collapsed supersessions are not acknowledged

With desired capacity 2, five desired-state submissions created two recorded supersessions and two
collapsed ones:

```text
collapsed-before-tick=2 recorded-supersessions=2
acks=3 values=[Ack[actorId=1, sessionId=1, incarnation=1, sequence=1, outcome=REJECTED:SUPERSEDED], Ack[actorId=1, sessionId=1, incarnation=1, sequence=2, outcome=REJECTED:SUPERSEDED], Ack[actorId=1, sessionId=1, incarnation=1, sequence=5, outcome=APPLIED]] collapsed-traces=1
```

The trace records a count, but the only modeled client-answer channel contains neither a count
acknowledgement nor an equivalent outcome. I did not reproduce an actual `acks` queue overflow for
modeled `Ack` objects; the problem is that C1's stated debt is omitted from that model.

Recommended fix: add a bounded session/incarnation summary acknowledgement type, include it in
demand accounting, and assert that it is emitted exactly once.

### H-05 — static sweep maxima do not bound live subscriptions

A fresh standard `Sim` accepted 100 observer subscriptions:

```text
[Finding[field=ReplicationBuilder.observers, detail=100 exceeds evaluated maximum 64 (one per subscribed observer)], Finding[field=ReplicationBuilder.outbound, detail=100 exceeds evaluated maximum 64 (one queue set per observer)], Finding[field=ReplicationBuilder.outbound[nested], detail=600 exceeds evaluated maximum 512 (total per-class queues across all observers)]]
```

The allocator has already created 100 observer records and 600 queues when the sweep notices. This
is not a runtime bound.

Recommended fix: configure and enforce observer/session/ship cardinality limits at admission,
derive every corresponding sweep maximum from that live configuration, and reject or shed before
allocation.

### H-06 — status claims conflict

The ADR is correctly `Proposed (revision 5)`, but these documents prematurely say
accepted/approved:

- `docs/ARCHITECTURE_PLAN.md:5`
- `docs/NETWORKING_PLAN.md:3`
- `docs/TECHNOLOGY.md:95-96`
- `VISION.md:367`

Recommended fix: change these references to "Proposed / under independent review" until a
revision-5 review is archived and accepted.

### Priority probes that held

```text
forged=false real-sequence-1=true live-rate-count=1 unauth=1
```

```text
first-replay=1 complete=false buffered=1
after-fresh-delta complete=false buffered=2
final-outbound-throttle=3
```

```text
client-facing-drops=1 observer-resync=true retained=3/64 aggregates=0/128
```

```text
detail=3/3 aggregates=3/3 residual-folds=9 dropped=7 sweep=[]
```

The final journal probe intentionally used an extreme global aggregate cap. Its seven unrecoverable
facts were counted as `droppedFacts`; caps did not overflow.

## Mutation testing

All mutations were applied only in separate `/tmp` source copies; `Check.java` was unchanged.

| Mutation | Result |
|---|---|
| Disable submit authentication guard | CAUGHT — `a command from a dead session is refused at submission...` |
| Disable highest-received replay guard | CAUGHT — `a delayed lower sequence ... is refused at submission...` |
| Disable cross-queue earlier-sequence detection | CAUGHT — `all three commands from the two sessions are accepted...` |
| Disable session lease cleanup | CAUGHT — `closing a session revokes its station lease...` |
| Disable ack-capacity constructor guard | CAUGHT — `an acknowledgement channel too small ... is refused at construction...` |
| Complete a snapshot after first replayed payload | CAUGHT — `with more buffered deltas than the replay budget the baseline is not yet complete` |
| Omit P9 journal-overflow resync call | CAUGHT — `the ship's observer is flagged for resync in the same tick...` |
| Disable global-detail enforcement | CAUGHT — `retained detail stays inside the global cap across every ship` |
| Allow repeated stale frames to reset a watermark | CAUGHT — `a repeatedly re-delivered frame is re-delivery...` |
| Replace interaction rotation with fixed ordering | CAUGHT — `the ship behind it is not starved...` |
| Redirect target-lock handler away from `lockedTarget` | CAUGHT — `APPLIED acknowledgement describes a committed effect...` |
| Allow zero-capacity queues | CAUGHT — `an unbounded queue cannot be constructed` |
| Detach lifecycle fence | CAUGHT — `each is acknowledged with the reason that actually applies...` |
| Make `BoundedSweep.exceededBounds()` always return empty | **SURVIVED — `RESULT: PASS`**. It should have tripped `and every declared maximum is evaluated against the live model rather than trusted`; no scenario deliberately exceeds a declared bound. |
| Reverse documented lower-session-ID tie-break | **SURVIVED — `RESULT: PASS`**. No check asserts the ADR's stated lower-session-ID ordering; the closest sequence check only asserts acceptance. |
| Clamp an increasing-run reset watermark to `-1` | **SURVIVED — `RESULT: PASS`**. No check submits a stale index below the rejected run after a genuine reset. |
| Retain collapsed-supersession summaries after P3 | **SURVIVED — `RESULT: PASS`**. No check asserts that a collapsed summary is emitted once and cleared. |
| Initial literal `while (false)` global-cap mutation | Compile-invalid due Java unreachable-code rules; discarded and retried with a runtime-false condition above. |

Tally: **17 valid mutations tried; 13 caught; 4 survived.** One additional compile-invalid
transformation was not counted.

## What I checked and found sound

I ran the archive script on a fresh `/tmp` copy with JDK 17:

```text
violations: 0
violations: 27
EXPECTATION MATCH: 27 seeded violations detected exactly.
scenarios: 16
checks: 233
RESULT: PASS
```

The copied archive's manifest also verified:

```text
hashes_checked=69 hash_failures=0
```

Other verified facts:

- README says revision 5.
- ADR status is `Proposed (revision 5)`.
- All seven ADR-referenced review/disposition files exist on disk.
- `VISION.md:221` leaves Issue #2 unchecked.
- `VISION.md:346` marks D-012 `Proposed`.
- The ADR and README correctly state that this single-threaded model does not prove the Java memory
  model, real VS cadence, unload timing, persistence durability, or production-scale headroom.
- R3-04 and R3-11 deletion/deferment are complete in executable code and honestly described.
- No repository file was modified by this review.

## Claims I could not verify

- Live GitHub issue state, Issue #1 closure, or current dependency status.
- Git worktree attribution/status: `.git` access was permission-denied.
- The archived 5,000-file performance measurement; my archive run used zero synthetic files because
  this was a correctness review.
- Real Fabric/Minecraft/VS threading, Java memory-model behavior, networking, persistence
  durability, or production performance.
