# Independent review F — GPT-5.6-Sol (Codex), maximum reasoning effort

- **Issue:** [CrazyMan28/voidcraft-prime#2](https://github.com/CrazyMan28/voidcraft-prime/issues/2)
- **Reviewed artifact:** ADR-0002 **revision 3** and the harness
- **Model family:** OpenAI GPT-5.6 (cross-model with respect to the Claude Opus 5 author)
- **Mode:** read-only; the reviewer modified no repository file
- **Date:** 2026-08-10
- **Brief:** verify review D's twelve findings; hunt for defects revision 3 introduced

This review ran concurrently with [review E](independent-review-e.md) and reached the same verdict
independently, converging on four of the same blockers and finding nine further defects that review E
did not. Disposition of every finding is in [`review-disposition.md`](review-disposition.md).

---

# VERDICT: BLOCKERS

Revision 3 is not approvable. The stock harness passes, but adversarial probes reproduce five technical blocker classes, and the record still violates its own review-before-acceptance rule.

## Fix verification

| Finding | Result | What I checked |
|---|---|---|
| N-01 | PARTIALLY FIXED | Same-session supersession is bounded by `supersededPending` and a collapsed counter (`CommandPipeline.java:151-180,193-199`), and rate limiting moved to submission. However, `submit()` allocates `submissionsThisWindow[envelope.sessionId]` before authentication (`:334-340`); 1,000 forged session IDs produced 1,000 map entries against the declared maximum of 64. |
| N-02 | CONFIRMED FIXED | The absolute plausibility check now applies before consulting any watermark, including the first frame. The new self-heal creates a separate blocker, R3-02. |
| N-03 | NOT FIXED | ADR status remains `Accepted (revision 2)`; VISION still claims acceptance after the three revision-1 reviews, while Review D and its disposition are absent from the ADR review table. |
| N-04 | CONFIRMED FIXED | The fence removes both command queues and emits `LIFECYCLE_INVALIDATED` acknowledgements. |
| N-05 | CONFIRMED FIXED | Acknowledgement identity includes session incarnation, and `offerAck` refuses a second outcome for the same key. |
| N-06 | PARTIALLY FIXED | Residual folding preserves a count, but its slot accounting is wrong. The archived trace itself reports five aggregates with a configured per-ship cap of four; a probe exceeded the global cap 10/2. |
| N-07 | CONFIRMED FIXED | Constructor capacity covers pending plus running work; a refused completion removes `regionsInFlight` and returns an owed obligation. |
| N-08 | PARTIALLY FIXED | The single-session case is fixed, but `pollInSequenceOrder()` compares queue heads using sequence numbers from different sessions. A probe accepted A:2 before A:1 because B:100 occupied the desired-state head, then rejected A:1 as replay. |
| N-09 | PARTIALLY FIXED | Validation uses a slowly moving control version and a window, but that version is neither replicated nor persisted. The scenario obtains it by reading server internals. |
| N-10 | PARTIALLY FIXED | `budgetLeft` is clamped at zero. The replacement rotation still permits permanent starvation through modulo aliases. |
| N-11 | PARTIALLY FIXED | Numeric maxima and a live evaluator exist, but the maxima are fixture constants, the evaluator sees only top-level current sizes, and it is not run at the transient allocation point. |
| N-12 | CONFIRMED FIXED | Reachability is real. The MISSING/reappearance path is unsafe, reported separately as R3-05. |

## New findings

| ID | Severity | Area | File:line | Finding |
|---|---|---|---|---|
| R3-01 | BLOCKER | Command admission | `CommandPipeline.java:334-340` | An unauthenticated envelope allocates a rate-map entry under its claimed session ID before identity validation, permitting unbounded between-tick allocation. |
| R3-02 | BLOCKER | Physics ordering | `PhysicsBridge.java:259-269` | Eight rejected stale frames erase the trusted watermark, after which the exact stale `physTickIndex=1` frame is accepted. |
| R3-03 | BLOCKER | Journal retention | `CausalJournal.java:183-240` | Creating a residual consumes the slot supposedly freed, while global overflow evicts only from the inserting ship, allowing the aggregate count to exceed both caps. |
| R3-04 | BLOCKER | Command protocol | `CommandPipeline.java:477-486`; `ReplicationBuilder.java:225-226` | Version-required commands depend on a control token no real client receives and restart snapshots do not retain. |
| R3-05 | BLOCKER | Lifecycle/release | `LifecycleRegistry.java:211-262`; `Sim.java:653-655` | A loaded ship in `MISSING` is ignored, later retired and released while still loaded, then rediscovered after tombstone pruning without state and crashes on activation. |
| R3-06 | MAJOR | Fairness/order | `Sim.java:434-524` | `rotatedRank` aliases ship IDs modulo `2N+1`, allowing permanent starvation, and contradicts the ADR's fixed ship-ID ordering. |
| R3-07 | MAJOR | Sequence merging | `CommandPipeline.java:409-418` | Comparing the heads of two global FIFO queues cannot preserve per-session sequence order when another session blocks one head. |
| R3-08 | MAJOR | Replay/coalescing | `BoundedQueue.java:83-93` | Desired-state coalescing replaces a queued higher sequence with a delayed lower sequence before the replay check, applying the old value or letting a replay erase newer work. |
| R3-09 | MAJOR | Sessions | `CommandPipeline.java:255-280` | `closeSession` leaves sequence, submission, incarnation and lease state behind, while lifecycle-fenced acknowledgements are attributed to actor 0. |
| R3-10 | MAJOR | Acknowledgements | `Sim.java:223-235` | The deduplication key is committed before the bounded ack offer succeeds, so a full queue permanently loses a command outcome. |
| R3-11 | MAJOR | Handler evidence | `Sim.java:137-139,402-418` | Every enum is registered as a "handler," but only `SET_THROTTLE` has application logic; unsupported actions are nevertheless acknowledged `APPLIED`. |
| R3-12 | MAJOR | Replication resync | `ReplicationBuilder.java:134-154` | `completeSnapshot` marks an observer live before buffered replay finishes, allowing a new delta to be followed and overwritten by an older buffered delta. |
| R3-13 | MAJOR | Causal delivery | `CausalJournal.java:101-102,121-132` | The current-tick journal queue drops oldest entries irrespective of consumer, so a causal presentation entry can vanish before P9 without triggering observer resync. |
| R3-14 | MAJOR | Evidence honesty | `BoundedSweep.java`; `README.md`; `ADR-0002:847-850` | The claimed proof is fixture-specific and misses transient/nested growth, while revision and result claims remain stale: 14/173/25 documented versus 16/198/27 executed. |

## Concrete failures and recommended fixes

- **R3-01:** Submitting one envelope under each of 1,000 nonexistent session IDs produced `submissionsThisWindow = 1000`; `BoundedSweep` reported `1000 exceeds declared maximum 64`. Authenticate the transport session before any envelope-keyed allocation, and key a bounded limiter by a server-owned connection object.
- **R3-02:** The archived scenario rejects tick 1 at ticks 12–13, resets at trace line 201, then accepts the same tick 1 at line 217. Rejected data must never reset a trusted watermark; reset only on a server-owned backend-generation handshake.
- **R3-03:** The archived per-ship fixture reports `aggregates=5` with cap 4. A probe with global cap 2 produced `total=10 cap=2 dropped=8`; the "dropped" facts had still been inserted. Reserve a residual slot explicitly, have eviction report whether it freed capacity, select a victim across all ship tables on global pressure, and loop until both limits hold.
- **R3-04:** After one applied command, a replicated payload contained `{hull:1=0, ship:1=5}` while the required control version was `1`; the client has no valid value to echo. Replicate and persist an explicit control version, and test a client consuming only wire payloads before sending delayed commands.
- **R3-05:** `retired=RETIRED loaded=true state=false journalShips=1`; after pruning it reached `resurrect=ACTIVE state=false` and failed with `aggregate ship:1 was never declared`. Retirement must require absence from the loaded snapshot.
- **R3-06:** With ships 1 and 6 and `N=2`, both ranks are identical modulo 5. After eight ticks the probe returned `ship1=42 ship6=50 pending=8`: ship 6 never progressed. Rotate over ordinal positions of the sorted active-ID set.
- **R3-07:** Queue order B desired 100, A desired 1, A action 2 produced `accepted=[A:2,B:100]`, `rejected=[A:1:REPLAY_OR_SEQUENCE]`. Select the next envelope using each session's lowest pending sequence; sequence values from different sessions must never be compared.
- **R3-08:** After sequence 1 was applied, submitting desired-state sequence 3 then delayed sequence 2 produced `throttle=2`, `accepted=[2]`, acknowledgements `3:SUPERSEDED, 2:APPLIED`. Reject an envelope at or below a per-incarnation highest-received watermark *before* coalescing.
- **R3-09:** Closing a session after sequence 10 and reopening produced incarnation 2 but rejected its sequence 1 as `REPLAY_OR_SEQUENCE`; the previous station lease was still held. Key sequencing by `(sessionId, incarnation)` and revoke session-owned leases on close.
- **R3-10:** With ack capacity 1, two rejected commands produced `rejected=2 acks=1 refused=1`; the second outcome has no retry path. Add the dedup key only after successful enqueue.
- **R3-11:** `REQUEST_WEAPON_FIRE` passes validation; P6 does nothing for it, while P8 still emits `APPLIED`. Register actual handler functions and acknowledge only their committed result, or limit the enum to commands the model genuinely implements.
- **R3-12:** A resync probe with replay budget 1 ended with authoritative throttle 3 but the only queued durable delta carried throttle 2. Keep an observer in a `REPLAYING` state until the buffer is empty.
- **R3-13:** With current-tick capacity 2 and three PRESENTATION entries, P9 emitted references `[2,3]`; sequence 1 disappeared and `resync=false`. Partition droppable diagnostics from non-droppable causal entries, or mark affected observers for resync on overflow.
- **R3-14:** The 1,000-session probe is detected if `BoundedSweep` runs immediately, but the stock scenario runs it only after P3 clears the offending map. Derive bounds from runtime configuration, validate transient admission points, and inspect nested collections.

## What I checked and found sound

Harness rerun: **16 scenarios, 198 checks, `RESULT: PASS`**. Boundary: compliant **0 violations**; violating **27 expected violations, exact match**. Also sound: first-frame absolute physics-index validation; fence removal and lifecycle-specific outcomes across both queues; incarnation-aware duplicate-ack refusal; topology completion refusal returning its obligation; reachability of journal release and dormant retirement; `rotatedRank` sorting terminates and is deterministic for a fixed active set (its defect is fairness, not comparator termination); boundary enforcement and VS containment remain strong against the supplied fixtures; checked source and evidence hashes matched the archived manifest.

No repository file was modified, created, or deleted.

## Claims I could not verify

Git status or change attribution (`.git` permission-denied); live GitHub issue state; real Fabric/Minecraft/VS threading and cadence, Java memory-model correctness, persistence durability, production networking; performance and scale claims (the evidence-generating script was not run, as this review was read-only); reviewer provenance beyond what the archived reports state.
