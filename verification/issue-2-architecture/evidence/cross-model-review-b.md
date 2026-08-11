# Independent review B — GPT-5.6-Terra (Codex), extra-high reasoning effort

- **Issue:** [CrazyMan28/voidcraft-prime#2](https://github.com/CrazyMan28/voidcraft-prime/issues/2)
- **Reviewed artifact:** ADR-0002 revision 1 and the Issue #2 verification harness, before remediation
- **Model family:** OpenAI GPT-5.6 (cross-model with respect to the Claude Opus 5 author)
- **Mode:** read-only; the reviewer modified no repository file
- **Date:** 2026-08-10
- **Brief:** thread-bridge correctness, unload and shutdown quiesce, split/merge/cross-dimension
  containment, server authority and replication, scale, and honesty of evidence

Line and section references below point at **revision 1** of the ADR and harness, which this review
caused to be rewritten. Disposition of every finding is recorded in
[`review-disposition.md`](review-disposition.md).

---

VERDICT: BLOCKERS

No repository files were modified.

| ID | severity | focus area | file:line or ADR section | one-sentence finding |
|---|---|---:|---|---|
| B1 | BLOCKER | 4 | `ReplicationBuilder.java:44,75-95,132-137`; ADR §D2 642-644 | Baseline-transfer deltas accumulate in an unbounded `ArrayList`, while the normal outbound queue coalesces causal events with durable state. |
| B2 | BLOCKER | 2, 3 | ADR §D2 C1, §D3, §D4; `Sim.java:213-310,356-360` | Entering `RECONCILING` does not fence already accepted commands or clear the physical command slot, so pre-transition effects can commit or be applied after identity becomes ambiguous. |
| B3 | BLOCKER | 2 | ADR §D2 G7, §D3 394-403; `Sim.java:322-343,356-360` | "Flush before release" has no asynchronous completion/ownership protocol and conflicts with the no-I/O-blocking rule, permitting state loss on unload or shutdown. |
| M1 | MAJOR | 1 | ADR §D3; `PhysicsBridge.java:52-174` | The model is single-threaded and specifies neither Java memory visibility/linearization nor restart, stall, malformed-index, or outbound non-finite handling required by the real bridge. |
| M2 | MAJOR | 2, 5 | ADR §D4 454-459; `LifecycleRegistry.java:120-139` | Claimed O(loaded-ships) reconciliation actually copies and visits every persisted lifecycle record every P2, and activates new ships without a bounded index-build gate. |
| M3 | MAJOR | 5 | `AuthoritativeState.java:63-75`; `TopologyJobs.java:159-178`; `Sim.java:186-199` | A single global structure version invalidates every topology job after any structural edit on any ship, allowing unrelated damage to starve all rebuilds. |
| M4 | MAJOR | 4 | ADR §D2 297-322, §D5; `CommandPipeline.java:91-104,208-266` | The command model has no session incarnation or membership check, uses an unscoped station lease, and coalesces side-effecting requests. |
| M5 | MAJOR | 5, 6 | ADR §D6 535-541; `CausalJournal.java:53-131,168-173` | The journal has no global cap, scans all retained rings in P8, leaks sequence-map entries after release, and drops non-adjacent overflow facts rather than coalescing them. |
| M6 | MAJOR | 5 | `AuthoritativeState.java:183-193`; `ReplicationBuilder.java:101-140` | P8/P9 deep-copy all aggregates and P8 rebuilds every observer's entitled fields every tick, even when nothing changed. |
| M7 | MAJOR | 6 | ADR §Review 776-792 | ADR-0002 claims two archived cross-model reports and a disposition, but none of the linked review files exists in the supplied evidence tree. |
| N1 | MINOR | 6 | `Scenarios.java:557-559,390-402,511-539` | Several checks are vacuous or too narrow: the outcome-command assertion is followed by `check.that(true)`, the reconnect test buffers one delta only, and the split test never verifies job cancellation. |

### B1 — replication backpressure

Failure scenario: a slow or malicious client begins a baseline transfer and never completes it. Every P8 appends a payload to `buffered[observer]`; this is not a `BoundedQueue`, so memory grows without limit. Separately, a slow ordinary client receives two causal hit events: both have the same `"ship:<id>:<station>"` coalescing key, so the later payload replaces the earlier causal event despite the networking plan requiring ordered/idempotent causal delivery.

Recommended fix: make snapshot buffering a bounded, byte-accounted, versioned structure. Capture a baseline watermark, coalesce only durable state after that watermark, preserve causal-event sequence ranges separately, and abort/restart resync on overflow. Use distinct queue policies per stream class: durable state may coalesce, high-rate presentation may drop, and causal events must be reliably sequenced or trigger a defined resync.

### B2 — lifecycle containment is not a fence

Failure scenario: at P1, a helm command is accepted under epoch E. At P2, a split hint moves the ship to `RECONCILING`, bumps to E+1, but does not cancel the accepted command or clear the previous actuator slot. P5 still applies the accepted throttle and P7 can commit its staged effects. T-Phys can also read the E actuator command and apply forces before its late result is rejected. Rejecting the result does not undo the force already applied to a potentially split body.

Recommended fix: tag accepted commands, staged intents, and topology work with lifecycle epoch; revalidate ACTIVE+epoch immediately before each P5/P7 effect and turn invalidated work into a single `LIFECYCLE_BUSY` outcome. Make every transition out of ACTIVE invoke one lifecycle-fence operation that stops outbound physics work, drains/discards inbound results, cancels jobs, invalidates accepted work, and preserves a transition snapshot. Do not assume absent force submission neutralizes VS behavior until Issue #11 measures it.

### B3 — quiesce persistence can lose authoritative state

Failure scenario: unload is inferred in P2. The ADR requires persistence flush before release, but G7 forbids phase blocking and P9 only enqueues persistence work. If live state is released after enqueue, process termination or I/O failure can occur before durable completion; if the server waits in P2/P7, it violates G7. The model's `quiesceShip` only clears work/removes the ship and has no persisted-completion acknowledgement.

Recommended fix: introduce a durable `QUIESCING/PERSIST_PENDING` ownership state holding an immutable final snapshot and epoch until an I/O completion acknowledgement succeeds. Server ticks enqueue only; the external save-all/shutdown coordinator waits with a defined timeout/recovery path. Release journals, indexes, and state only after acknowledgement; persist the lifecycle transition itself.

### M1 — real bridge requirements are unspecified

Failure scenario: a backend restart resets `physTickIndex` from 500 to 0. R4 rejects every subsequent frame forever. Likewise, a finite frame with `physTickIndex=Long.MAX_VALUE` is accepted and permanently poisons `lastAcceptedPhysTick`. An outbound NaN force is also accepted because only result position/velocity are checked. The model's `TreeMap` mailboxes provide no happens-before relationship or safe concurrent clear/read behavior.

Recommended fix: specify actual concurrency primitives and ownership: release/acquire publication through `AtomicReference` or `VarHandle` for slots; a proven SPSC/MPSC bounded ring with per-slot sequence publication for results; atomic lifecycle fencing; finite/range validation on both directions; a backend/listener generation plus watchdog/staleness policy; and an explicit policy for zero, many, stalled, and restarted physics steps.

### M2 — loaded-set reconciliation is not bounded by loaded ships

Failure scenario: a long-lived server has one million `SUSPENDED`, `MISSING`, or `RETIRED` records and twelve loaded ships. `reconcileLoadedSet` copies and iterates `records.keySet()` every P2, so idle cost is O(total historical records), not O(loaded/active ships). A newly discovered mega-ship is also transitioned to ACTIVE in the same P2 without a budgeted indexing phase.

Recommended fix: maintain a separate active-ID index and diff only that set against an adapter-produced immutable loaded-set snapshot. Keep new ships in `DISCOVERED` until incremental, bounded index construction completes. Define adapter snapshot/instability behavior rather than assuming the VS collection is safe to iterate as-is.

### M3 — topology staleness is globally coupled

Failure scenario: Ship A receives one structural hit every tick. Each hit increments the global `structureVersion`; completed topology jobs for unrelated ships B…N all fail `INPUT_SUPERSEDED`, never publish, and are repeatedly rebuilt.

Recommended fix: key versions by ship and affected region/topology domain, with a documented dependency overlap rule. A job should reject only if its own immutable input region or declared dependency changed.

### M4 — command identity, leases, and coalescing are unsafe

Failure scenario: actor 10 holds the global `"helm"` lease and has throttle permission for ship 1, then submits a throttle command for active ship 2. The model checks only authentication, generic permission, and the unscoped lease; it has no actor-to-ship membership or session incarnation. Also, two `REQUEST_WEAPON_FIRE` requests from one actor coalesce by `actorId:kind`, silently losing the first acknowledgement and violating C1.

Recommended fix: bind each command and lease to authenticated session incarnation, ship, station, lifecycle epoch, and actor membership; discard inbound commands on session replacement. Permit coalescing only for explicitly idempotent desired-state commands, and return an explicit superseded outcome for any accepted envelope that is replaced.

### M5 — journal semantics and cost disagree with the ADR

Failure scenario: with capacity two, append events A, B, C where A and B have different coalescing keys. Trimming removes A and only increments a counter; A's fact is lost. Across many ships, rings have no global cap, `entriesForTick` scans every retained ring every P8, and `nextSequence` remains after `release`.

Recommended fix: enforce a global retained-byte/entry cap plus bounded tombstones, maintain a per-tick append list rather than scanning all rings, remove all per-ship metadata on release according to a retention policy, and coalesce into a keyed aggregate independently of adjacency.

### M6 — P8 does whole-state work

Failure scenario: with a fleet and no state changes, P8 and P9 still copy every aggregate; P8 then walks every observer's field set and the current journal list. This scales with total tracked state and observer entitlements, contrary to the changed/relevant-state target.

Recommended fix: publish immutable dirty aggregate/version references at P7 and have P8 consume only changed aggregates intersected with incremental interest sets. Build full views only for bounded, chunked baselines/resync.

### M7 — archived review evidence is missing

Failure scenario: a reviewer follows the ADR links for `cross-model-review-a.md`, `cross-model-review-b.md`, or `review-disposition.md`; the supplied evidence directory contains none, so the claimed cross-model review cannot be audited.

Recommended fix: restore the exact immutable reports and disposition, include them in the input hash manifest, or remove the claim until they are available.

### What I checked and found sound

- ADR-0002 explicitly respects ADR-0001's known limits: no assumed server unload event, split/merge treated as hints rather than identity, no VS-thread join, and VS containment behind the adapter boundary.
- The phase model's structural freeze, deterministic ordering, P0 snapshot rule, and P7-before-P8 causal derivation are coherent in the single-threaded specification.
- Epoch/lifecycle rejection correctly prevents a late result from mutating model state in the tested unload/reload race.
- The module-boundary checker passed the compliant fixture and detected exactly the 17 expected violations in the negative fixture.
- The target-existence reason merge is correctly exercised for the modeled absent versus undiscovered case.

Verification run:

```bash
cd verification/issue-2-architecture
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 javac -Xlint:all -Werror -d /tmp/vc2revb $(find tools/src -name '*.java')
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 java -cp /tmp/vc2revb dev.voidcraft.verification.issue2.tick.Main
```

Result: 11 scenarios, 121 checks, `RESULT: PASS`.

The compliant and violating boundary fixtures also passed in a same-process compile/run, with 0 and exactly 17 violations respectively.

### Claims I could not verify

- Real VS physics cadence, force accumulation, listener restart behavior, monotonic tick-index semantics, and loaded-set snapshot safety; no Minecraft/VS adapter exists here. ADR-0002 itself defers much of this to Issues #5 and #11.
- Actual save durability, shutdown ordering, or worker cancellation behavior; the harness has no real I/O or workers.
- Any scale claim at Tier L/M/Fleet: the model uses tiny state and contains the full-copy/global-scan paths above.
- The claimed previous cross-model review findings and dispositions, because their referenced evidence files are absent.
- Recent Git history/worktree status: the read-only `git` command was denied access to this worktree's `.git` directory.
