# Issue #2 review disposition

Every finding from every independent review of ADR-0002, and what happened to
it. Each row is either **Fixed**, **Rejected** (with a reason), or **Deferred**
(handed to a named later issue, recorded in the ADR's inherited-work section).

| Round | Reports | Revision reviewed | Outcome |
|---|---|---|---|
| 1 | [A — GPT-5.6-Sol](cross-model-review-a.md), [B — GPT-5.6-Terra](cross-model-review-b.md), [C — Claude Opus 5](independent-review-c.md) | 1 | All three BLOCKERS; nine convergent defects; revision 2 written |
| 2 | [D — Claude Opus 5](independent-review-d.md) | 2 | BLOCKERS; the remediation reintroduced two of the same defect classes; revision 3 written |
| 3 | [E — Claude Opus 5](independent-review-e.md) and [F — GPT-5.6-Sol](cross-model-review-f.md), concurrent | 3 | Both BLOCKERS, converging independently on four blockers. E's findings drove revision 4; F's remaining findings — which revision 4 had not addressed — drove revision 5, written by a different author |
| 4 | [G — Claude Opus 5](independent-review-g.md) and [H — GPT-5.6-Terra](cross-model-review-h.md), concurrent | 5 | Both BLOCKERS. G: 2 blockers, 12 majors, 3 minors; H: 3 blockers, 4 majors. Their findings drove revision 6 |

Post-remediation state: **17 scenarios / 340 checks / PASS**, boundary compliant
fixture **0 violations**, boundary negative fixture **27 of 27 seeded violations
detected exactly**, and `sha256sum -c` clean on 72 inputs including reviews G,
H, and J.

The pattern across rounds is worth recording for whoever revises this next:
**each round of fixes introduced new defects of the same kind it was fixing, and
in every case an independent reviewer found them rather than the author.** That
is the argument for D8's rule that any change to D1 through D3 needs cross-model
review, and it is why every report here is labelled with the revision it read.

## Convergent blockers

Nine defects were found independently by two or three reviewers. These drove the
revision.

| # | Defect | Found by | Disposition |
|---|---|---|---|
| 1 | Lifecycle reconciliation ran at P2, after physics ingest and command validation, leaving a full tick of stale-lifecycle acceptance | A I2-02, B B2, C F-09 | **Fixed.** `P0_RECONCILE_LIFECYCLE` is now first, and every departure from ACTIVE runs a single lifecycle fence. New scenario `race-lifecycle-during-tick` asserts the queued frame and queued command are both discarded in the tick that notices the departure. |
| 2 | Journal "coalescing" destroyed differently keyed facts while incrementing a counter named coalesced | A I2-08, B M5, C F-02 | **Fixed.** Aggregation is now keyed by `(causeKind, system, region)` independently of adjacency, with a bounded per-ship aggregate table, a global detail cap, and a separate `droppedFacts` counter. New scenario `journal-retention` seeds exactly the alternating sequence that used to lose the root cause and asserts `droppedFacts == 0`. |
| 3 | One global structure version invalidated every ship's topology job, and a rejected result stranded its region forever | A I2-09, B M3, C F-03 | **Fixed.** Staleness is keyed per region; a rejected result returns its region to the dirty set with a counted obligation. `topology-change` asserts an unrelated ship's edit supersedes nothing and that the obligation returns. |
| 4 | Budget-deferred mutations carried absolute values and could revert a completed repair | A I2-03, C F-04 | **Fixed.** Interactions resolve into atomic plans admitted whole or deferred whole; a deferred interaction is re-resolved against fresh state next tick. Only committed plans are journalled. |
| 5 | Unbounded lists (resync buffer, persistence, staged intents, structure events, hits) inside a model claiming none could exist | A I2-04, B B1, C F-07 | **Fixed.** All are bounded queues with declared overflow policies, and `BoundedSweep` reflectively proves every collection field in the model is either a bounded queue or carries a written bound. |
| 6 | Causal events coalesced into durable deltas and vanished | A I2-12, B B1, C F-08 | **Fixed.** One bounded queue per stream class per observer; causal events and lifecycle snapshots may not coalesce or drop, and backpressure on them flags a resync instead. |
| 7 | Command identity trusted from the wire envelope; no membership or session incarnation | A I2-06, B M4, C F-16 | **Fixed.** Identity, kind, and membership come from the authenticated session; a superseded incarnation is refused and its queued work evicted. Membership is checked at stage 1 behind the read barrier, so it cannot become a ship-existence oracle. |
| 8 | The `adapter-fabric → domain` edge let a packet handler mutate domain state | A I2-01 | **Fixed.** Transport modules may reach only the shared contract and the application ingress; a separate `voidcraft-bootstrap` composition root wires everything and is itself forbidden `net.minecraft.network`. Negative fixture added. |
| 9 | Quiesce had no completion contract and contradicted the no-blocking rule | B B3 | **Fixed.** New `QUIESCING` state holds the ship's final snapshot and ownership until a persistence acknowledgement moves it to `SUSPENDED`; a failed write quarantines as `MISSING`. The tick never blocks. |

## Review A — GPT-5.6-Sol

| ID | Disposition |
|---|---|
| I2-01 | **Fixed** — convergent blocker 8. |
| I2-02 | **Fixed** — convergent blocker 1. |
| I2-03 | **Fixed** — convergent blocker 4. |
| I2-04 | **Fixed** — convergent blocker 5. |
| I2-05 | **Partly fixed, partly deferred.** The immutability gate now refuses `Collections.unmodifiable*` aliases. The Java memory model cannot be proved by a single-threaded model, so ADR-0002 D3 now *specifies* the required primitives (atomic slot publication, a proven bounded SPSC ring, atomic fencing, backend generation and watchdog) and states plainly that the harness does not prove them. Concurrency tests are assigned to Issue #7. |
| I2-06 | **Fixed** — convergent blocker 7, plus version discipline (a negative or future observed version is `MALFORMED`) and a bounds check that no longer relies on `Math.abs`. |
| I2-07 | **Partly fixed, partly deferred, and the ADR's claim corrected.** Added: Kotlin lowercase fully qualified call detection, non-source resource scanning, and a `signature-forbid` rule that rejects a VS type in any public or protected signature — which closes the raw-return-type leak the review described. Not fixable at source level: inferred types, constructed names, generated code. ADR-0002 D1 now states this explicitly and **requires Issue #4 to add a bytecode-level dependency check as the authoritative gate**, with the source scan as the fast lint. |
| I2-08 | **Fixed** — convergent blocker 2, including the global cap and clearing `nextSequence` on release. |
| I2-09 | **Fixed** — convergent blocker 3. The observation that a published topology result is not consumed by the solvers is **accepted and deferred**: modelling real graph contents is Issue #14's and #27's work, and this record only fixes publication and staleness. |
| I2-10 | **Fixed.** Coalescing is now per kind: only idempotent desired-state commands coalesce, and the superseded envelope is acknowledged `SUPERSEDED`. Handler coverage is asserted, so accepting a kind the tick cannot apply fails the specification. Same-tick resource reservation is **deferred to Issue #16**, which owns allocation. The lexical outcome-name guard is retained but the ADR now calls it a lint and names D1 as the real guarantee. |
| I2-11 | **Fixed.** `DISCOVERED` is now gated on a real index-build publication, `RECONCILING` has an enforced deadline, tombstones are pruned on a bounded window, reconciliation diffs a dedicated active-id set, and `save-restart` constructs a **new** `Sim` from an exported snapshot instead of reusing the object. |
| I2-12 | **Fixed** — convergent blocker 6, plus a bounded resync buffer with a per-tick replay budget and abandon-and-restart on overflow. |
| I2-13 | **Fixed.** All three review reports and this disposition are archived and hashed by the verification script. The ADR no longer claims a review it cannot show. |
| I2-14 | **Fixed.** The ADR no longer quotes a scan time as if it were stable; it points at the archived file and states the run-to-run variance. |

## Review B — GPT-5.6-Terra

| ID | Disposition |
|---|---|
| B1 | **Fixed** — convergent blockers 5 and 6. |
| B2 | **Fixed; revision 6 restates the command half** — convergent blocker 1. Queued commands fenced before validation are acknowledged `LIFECYCLE_INVALIDATED`; an accepted P3 command necessarily runs in P6 before a legal P8 transition and remains `APPLIED`. Staged plans are still revalidated at P8. The reviewer's caution that rejecting a result does not undo an already-applied force remains accepted and assigned to Issue #11. |
| B3 | **Fixed** — convergent blocker 9. |
| M1 | **Partly fixed, partly deferred** — see I2-05. Fixed in the model: epoch-scoped watermark, implausible-jump rejection, outbound finiteness validation, frame-version monotonicity. Deferred to Issue #7: real primitives and concurrency tests. |
| M2 | **Fixed.** Reconciliation diffs a dedicated active-id index. The reviewer's point that a mega-ship should not be declared ACTIVE without a budgeted index build is also fixed via the `DISCOVERED` gate. Adapter loaded-set snapshot semantics are **deferred to Issue #7**, which owns the adapter. |
| M3 | **Fixed** — convergent blocker 3. |
| M4 | **Fixed** — convergent blocker 7, plus ship-and-station-scoped leases. |
| M5 | **Fixed** — convergent blocker 2, plus a per-tick append list so P9 no longer scans every ring, and full metadata removal on release. |
| M6 | **Fixed.** The full-state deep copy is gone; P9 consumes the tick's dirty aggregate set and skips unchanged observers. New scenario `idle-cost` asserts an idle fleet performs no solve and produces no payloads. |
| M7 | **Fixed** — see I2-13. |
| N1 | **Fixed.** The `check.that(true, …)` is replaced by a positive control that asserts the guard actually catches an outcome-shaped name; the reconnect scenario now buffers to the bound and overflows it; the split scenario asserts the fence and job cancellation. |

## Review C — Claude Opus 5

| ID | Disposition |
|---|---|
| F-01 | **Fixed** — see I2-13. The sequencing objection is also honoured: `VISION.md` and the ADR status are only updated as part of the same reviewed change that archives the reviews. |
| F-02 | **Fixed** — convergent blocker 2. |
| F-03 | **Fixed** — convergent blocker 3. |
| F-04 | **Fixed** — convergent blocker 4. |
| F-05 | **Fixed.** The watermark is scoped to `(shipId, shipEpoch)` and cleared on epoch change; `flight` asserts a reloaded ship keeps receiving kinematics after a backend index restart. |
| F-06 | **Fixed** — superseded commands are acknowledged. |
| F-07 | **Fixed** — convergent blocker 5. |
| F-08 | **Fixed** — convergent blocker 6. |
| F-09 | **Fixed** — convergent blocker 1. The reviewer's preferred fix (move structure application ahead of commands) is adopted and extended: lifecycle first, then physics, then structure, then commands. The rejected-options table now records it. |
| F-10 | **Fixed.** `voidcraft-adapter-fabric-client` and `voidcraft-bootstrap` are added, so the presentation module can be wired without becoming a second undeclared composition root. |
| F-11 | **Fixed.** `voidcraft-adapter-vs-client` is added with client-only permissions and a `SERVER_TYPE_IN_CLIENT` rule, and the mirror `CLIENT_TYPE_ON_SERVER` rule is added for the server-side modules. |
| F-12 | **Fixed.** P5 and P6 solve a working set with a bounded cadence refresh; `idle-cost` asserts an idle fleet costs no solve. |
| F-13 | **Fixed.** The ADR fixes the hook at `END_SERVER_TICK`, once per server, and records the resulting T+1 neighbour-update semantics as a row in the latency table and as an Issue #5 confirmation item. |
| F-14 | **Fixed** — see I2-14. |
| F-15 | **Fixed as far as a lexical guard can be.** The marker list is extended and a positive control proves it catches a regression; the ADR now states plainly that the guard is a lint and D1 is the real guarantee. |
| F-16 | **Fixed** — membership is a stage-1 session check. |
| F-17 | **Fixed** — the hard-coded pass is gone. |
| F-18 | **Fixed** — frame-version monotonicity is now enforced by the bridge rather than asserted about the test's own copy. |
| F-19 | **Fixed** — each of the five is either strengthened or replaced. The withheld-field check now also asserts the field exists in committed state, so the projection provably withheld something rather than describing an absent value. |
| F-20 | **Accepted and recorded.** The projection gate is a backstop; on the production path fields are built from the entitlement set. The ADR and the harness README both say so rather than implying the gate proves more than it does. |
| F-21 | **Fixed** — Kotlin lowercase fully qualified calls are detected, with a `.kt` negative fixture. Kotlin's implicit `public` on declarations is a remaining gap in signature detection, recorded in the README and closed by the Issue #4 bytecode check. |
| F-22 | **Fixed** — mixin configs, mod metadata, service declarations, and build scripts are scanned, with a `.mixins.json` negative fixture. |
| F-23 | **Rejected, with the reason recorded.** Open modules are deliberately open to platform APIs; the control that stops an unplanned third-party dependency there is ADR-0001's locked and checksummed graph, because a module cannot import what the build does not put on the classpath. The rules file now says so. |
| F-24 | **Fixed** — the port fixture passes an immutable list rather than an array. |
| F-25 | **Fixed** — the wording now distinguishes model refusals from ordinary assertions. |
| F-26 | **Fixed** — reconciliation visits the active-id index, and tombstones are pruned. |
| F-27 | **Fixed** — see M6. |
| F-28 | **Fixed** — D5 now states the client prediction limits explicitly rather than leaving them to the networking plan. |

## Review D — Claude Opus 5, on revision 2

Review D verified the nine convergent fixes (seven CONFIRMED FIXED, two
partially) and then found that the remediation itself had reintroduced two of
the defect classes it was meant to close.

| ID | Sev | Disposition |
|---|---|---|
| N-01 | BLOCKER | **Fixed.** The supersession record is a `BoundedQueue` with a per-session overflow counter; the per-tick journal append list is bounded; the rate limit moved from validation to submission; a burst of rejections produces one summary journal entry rather than one each. New scenario `abuse-resistance` reproduces the 5,000-envelope burst and asserts every bound holds. |
| N-02 | BLOCKER | **Fixed.** `IMPLAUSIBLE_TICK_INDEX` now applies an absolute ceiling to every frame including the first of an incarnation, and a self-healing watermark reset recovers from any numbering the backend actually uses. `race-unload-during-physics` now attacks the watermark *before* any well-formed frame exists, which is the case revision 2's scenario skipped. |
| N-03 | BLOCKER | **Fixed.** The record is revision 3, every review is labelled with the revision it read, the §Review table has a "revision reviewed" column, and the status is set only after reviews of *this* revision. |
| N-04 | MAJOR | **Fixed.** `CommandPipeline.fenceShip` returns the envelopes it evicted, from both queues, and each is acknowledged `LIFECYCLE_INVALIDATED`. `race-lifecycle-during-tick` asserts an action command and a desired-state command are both acknowledged with that reason. |
| N-05 | MAJOR | **Fixed.** Acknowledgements are keyed on session, incarnation, and sequence; a duplicate is refused and counted; a previous incarnation's queued work is dropped with a counter rather than acknowledged to the new incarnation. |
| N-06 | MAJOR | **Fixed.** A global aggregate cap was added, and a full table now folds its weakest aggregate into a per-ship residual bucket instead of dropping the new fact. `journal-retention` seeds more distinct keys than the table holds and asserts `droppedFacts` is still zero. |
| N-07 | MAJOR | **Fixed; simplified in revision 6.** The constructor requires room for all pending and running jobs, so completion refusal is unreachable and now fails loudly if arithmetic and implementation disagree. The unused owed-region registry and reason were deleted. Reachable P4 schedule refusal preserves the exact dirty region; publication rejection requeues it, redundantly when a superseding edit already left it dirty. |
| N-08 | MAJOR | **Fixed.** Both queues are drained in sequence order, so an action can no longer advance the replay window past a correctly sequenced desired-state command. `abuse-resistance` asserts the interleaved case is accepted with no false replay rejection. |
| N-09 | MAJOR | **Fixed.** Freshness is measured against a control version that only command application and structural change move, within a declared staleness window. `abuse-resistance` asserts a client two ticks behind is accepted. |
| N-10 | MAJOR | **Fixed; made observable in revision 6.** Explicit `budgetExhausted` state, rather than an arithmetic clamp with no consumer, governs every later admission. Rotated order still proves a ship behind sustained over-budget pressure resolves. |
| N-11 | MAJOR | **Fixed.** `BoundedSweep` now requires a numeric maximum per field and evaluates it against the live object graph after each scenario; a field with no declared maximum fails the sweep. |
| N-12 | MAJOR | **Fixed.** A dormant ship is retired after a declared window, its journal is released on persistence acknowledgement and its state on retirement, and tombstones are pruned. New scenario `retention-and-release` runs twelve load-and-unload cycles and asserts the lifecycle table, the aggregate store, and every declared bound stay bounded. |
| N-13 | MINOR | **Fixed.** A dirty region belonging to a non-ACTIVE ship is returned to the dirty set rather than dropped. |
| N-14 | MINOR | **Fixed.** The monotonicity rule is now exercised inside the publish phase, where publication is legal, rather than tripping the phase guard and calling that evidence. A non-finite outbound force is exercised the same way. |
| N-15 | MINOR | **Fixed.** The three checks that could not fail are replaced with assertions that can. |
| N-16 | MINOR | **Fixed; simplified in revision 6.** `LIFECYCLE_INVALIDATED` has positive coverage through the queued-work fence. The unreachable P6 recheck and P8 handler gate were deleted instead of retained as unproved defence in depth. |
| N-17 | MINOR | **Fixed.** Negative fixtures added for `CLIENT_TYPE_ON_SERVER` and `MOJANG_OUTSIDE_PLATFORM`; every declared rule code now fires in at least one fixture. |
| N-18 | MINOR | **Fixed.** `changeDimension` is exercised by `race-split-and-dimension-change`, and retirement is reachable and asserted. |
| N-19 | MINOR | **Fixed.** A journal entry carries only the aggregate its change moved; `weapon-hit` asserts the version map has exactly one entry. |
| N-20 | MINOR | **Fixed.** Entitled fields are projected from both the system and the structural aggregate; `weapon-hit` asserts an entitled structural field reaches the observer. |
| N-21 | NIT | **Fixed.** The comment now matches `EPOCH_BUMPING`. |
| N-22 | NIT | **Fixed.** The ADR now states the observed variance and points at the archived file rather than quoting a figure as stable. |

## Review E — Claude Opus 5, on revision 3

Review E confirmed eight of review D's twelve findings fixed and then reproduced
five blockers, three of which were the *same* defect classes revision 3 claimed
to have closed, wearing the fix's name.

| ID | Sev | Disposition |
|---|---|---|
| R3-01 | BLOCKER | **Fixed.** `evictWeakestInto` could not refuse, so the insert ran regardless and neither cap held. A slot must now be obtained before an insert (`makeRoom`), the global cap folds from the widest table anywhere, and a fact is folded into the residual rather than inserted when no slot can be freed. Verified by probe: 20 ships × 12 keys → `aggregates=128/128, droppedFacts=0`, sweep clean. |
| R3-02 | BLOCKER | **Fixed.** A ship still in the loaded set is never retired (`RETIREMENT_HELD`), and `MISSING → DISCOVERED` recovery is conditional on there being state to rehydrate from. Verified by probe: the crash sequence now runs 60 ticks and ends `state=ACTIVE`, no throw. |
| R3-03 | BLOCKER | **Fixed.** The rotation is over the ship's index in the sorted active set rather than its raw id modulo `2N+1`, so ranks cannot collide. Verified by probe with the reviewer's own ids: ship 6 resolved on 7 of 20 ticks against sustained pressure from ship 1, where it previously resolved on 0. |
| R3-04 | BLOCKER | **Fixed.** The plausibility ceiling is now inclusive, and the watermark resets only on an *increasing* run — a re-delivery run does not reset it — with the replacement clamped just below where the run started. Verified by probe: `replayAccepted=false, resets=0, ceilingFrameRefused=true`. |
| R3-05 | BLOCKER | **Fixed.** The status is `Proposed (revision 4)`; the review table lists only reports that exist; `VISION.md` no longer marks the issue complete and D-012 is `Proposed`; the hash manifest is clean on 68 inputs. |
| R3-06 | MAJOR | **Fixed.** `closeSession` and `openSession` share one `forgetSession`, so a client that restarts its sequence after a clean disconnect is accepted. Asserted in `disconnect-reconnect`. |
| R3-07 | MAJOR | **Fixed.** The sweep measures nested totals; `actuatorGenerations` and the physics per-ship structures are released on retirement; a global incarnation counter replaces the per-session map; `forgetActor` releases grants. `retention-and-release` now runs 80 ship cycles and 200 sessions — more than any declared maximum. |
| R3-08 | MAJOR | **Fixed.** The check asserts exactly one summary journal entry in the tick alongside more than one rejection, rather than a size bound the ring imposes anyway. |
| R3-09 | MAJOR | **Fixed.** The global-cap assertion moved into the multi-ship sub-scenario where six ships times a per-ship table exceeds the cap, and the sweep is asserted there too. |
| R3-10 | MAJOR | **Fixed.** The ADR quotes no figure and points at the archived file; the README's wording is left as the single statement of variance. |
| R3-11 | MINOR | **Fixed.** Fence acknowledgements resolve the real actor through `CommandPipeline.actorFor`. |
| R3-12 | MINOR | **Partly fixed, partly deferred.** G7's wording now describes the rotation; carrying the admission cursor in the save snapshot is left to Issue #8, which owns the persistence schema. |
| R3-13 | MINOR | **Accepted, then deleted in revision 6.** The review correctly identified the P6 guard as unreachable in the declared phase order. Revision 6 removes it and the paired P8 gate; the queued fence remains the reachable invalidation path. |
| R3-14 | MINOR | **Fixed.** `MISSING → DISCOVERED` is taken when the structure reappears and there is state to rehydrate from, and asserted. |
| R3-15 | MINOR | **Fixed by R3-03.** With a collision-free rotation the interaction id is a tie-break within one ship rather than between ships. |
| R3-16 | NIT | **Fixed.** The comment names the exception correctly. |
| R3-17 | NIT | **Fixed.** The redundant disjunct is gone. |
| R3-18 | NIT | **Fixed.** A fence no longer over-reports `SUPERSEDED`. |

## Review F — GPT-5.6-Sol, on revision 3 (concurrent with review E)

Review F used its own R3-xx numbering, distinct from review E's. Its findings
were addressed by revision 5; where revision 4 had independently fixed the same
defect (both reviews read revision 3), that is stated. Two findings were
resolved by **deleting the mechanism** rather than repairing it — the pattern
every previous round fell into was patching, and both mechanisms were
unfixable inside this issue's scope.

| ID | Sev | Disposition |
|---|---|---|
| R3-01 | BLOCKER | **Fixed (revision 5).** `submit()` now authenticates the transport session before any allocation keyed by the envelope's claimed session id; a forged claim is refused and counted as `NOT_AUTHENTICATED` with nothing allocated. `abuse-resistance` submits one thousand forged session ids and runs `BoundedSweep` at the transient allocation point, where revision 4 held a thousand rate-map entries against a declared maximum of 64. |
| R3-02 | BLOCKER | **Fixed by revision 4** (same defect as review E's R3-04): the watermark resets only on an *increasing* run of out-of-order rejections; re-delivery holds it. Verified against revision 5 by `race-unload-during-physics`. |
| R3-03 | BLOCKER | **Fixed by revision 4** (same defect as review E's R3-01): a slot is obtained before an insert (`makeRoom`/`foldWeakest`/`foldIntoResidual`), the global cap folds from the widest table anywhere. Verified by `journal-retention`. |
| R3-04 | BLOCKER | **Deleted and deferred to Issue #6 (revision 5).** The control version was never replicated to clients and never persisted, so no wire-driven client could obtain the token stage 8 demanded; the scenario passed only because the test helper read `sim.state.controlVersion` — server internals. Repairing it here would mean inventing a wire contract and a persistence field this issue's scope excludes (packet formats and the Ship API are explicit non-goals). The model no longer carries `observedStateVersion`, the control version, or `STALE_STATE_VERSION`; ADR-0002 D2 records stage 8 as reserved, states the design constraint that binds Issue #6 (a slowly-moving control token, replicated and persisted, proved by wire-only scenarios), and the rejected-options table records why the modelled version proved nothing. |
| R3-05 | BLOCKER | **Fixed by revision 4** (same defect as review E's R3-02): a ship still in the loaded set is never retired (`RETIREMENT_HELD`), and `MISSING → DISCOVERED` requires a rehydration source. Verified by `race-lifecycle-during-tick`. |
| R3-06 | MAJOR | **Fixed by revision 4** (same defect as review E's R3-03): admission rotates over the ship's index in the sorted active set. Verified by `budget-and-backpressure` with ids 1 and 6, which the modulus rotation collided. |
| R3-07 | MAJOR | **Fixed (revision 5), made fair in revision 6.** The drain never compares sequences across sessions: only a session's lowest pending sequence across both queues is eligible. Revision 6 replaces fixed lower-id priority with a deterministic cursor over the bounded sorted set of sessions with queued work. The cross-session ordering probe still accepts all three commands with no false replay; a sustained low-id refill probe proves the high-id session progresses. |
| R3-08 | MAJOR | **Fixed (revision 5).** A per-incarnation highest-received watermark refuses a delayed lower sequence at submission, before coalescing can see it; the watermark advances only when the envelope is queued, so a refusal by a full queue does not burn the sequence. The reviewer's probe (apply 1, submit 3 then delayed 2) is now a scenario check: 2 is refused, throttle commits at 3, and 3 is acknowledged `APPLIED`. |
| R3-09 | MAJOR | **Fixed (revision 5).** The replay-window half was fixed in revision 4; revision 5 closes the rest: `closeSession` (and a reconnect through `openSession`) revokes the departing session's station leases. Asserted in `disconnect-reconnect`. |
| R3-10 | MAJOR | **Fixed; formula corrected in revision 6.** The deduplication key is recorded only after the bounded queue accepts the outcome. The constructor now accounts for superseded records, the validation budget, and both legal fence phases; the standard demand witness drives all 176 acknowledgements. Duplicate accepted-command injection positively exercises deduplication. |
| R3-11 | MAJOR | **Cut (revision 5).** The enum now declares exactly the kinds the model applies — `SET_THROTTLE` and `REQUEST_TARGET_LOCK`, each with real application logic run in P6 — and `APPLIED` is acknowledged only for a command whose handler ran. Ten kinds are removed and recorded as Issue #6's surface, to be added one at a time with handler and scenario. `adversarial-invariants` asserts the accepted lock is committed authoritative state, which fails against a no-op handler. |
| R3-12 | MAJOR | **Fixed (revision 5).** `completeSnapshot` keeps the observer in the replaying state until the buffer drains; a delta derived during replay joins the back of the buffer. `disconnect-reconnect` drives the reviewer's probe with replay budget 1 and asserts the last queued durable delta carries the newest committed value. |
| R3-13 | MAJOR | **Fixed (revision 5).** The per-tick append list may still drop diagnostics, but a dropped client-facing entry (presentation, task, or alert consumer) flags every observer of that ship for resync in the same tick. `journal-retention` asserts both halves: a diagnostic-only overflow flags nothing; a presentation overflow flags the observer. |
| R3-14 | MAJOR | **Fixed in part, stated in part; extended in revision 6.** The sweep derives journal caps, topology concurrency, observer cardinality, and nested observer queues from live configuration, and `abuse-resistance` evaluates transient allocation. A controlled 65-entry probe asserts the exact exceeded-bound finding. Remaining static maxima are fixture envelopes whose production values belong to Issue #3. Current count: 17 scenarios / 340 checks. |

Review F also re-verified review D's findings (its N-01 to N-12 table). Its
three PARTIALLY FIXED verdicts map onto R3-01/R3-08 (N-01, N-08), R3-04 (N-09),
R3-06 (N-10), and R3-14 (N-11) above; its NOT FIXED verdict (N-03, the Accepted
status citing unarchived reports) was fixed by revision 4, which reset the
status to Proposed, and revision 5 adds review F itself to the ADR review table.

## Review G — Claude Opus 5, on revision 5

Review G mutation-tested 91 model invariants and found 38 surviving mutations.
Revision 6 dispositions:

| ID | Disposition |
|---|---|
| G-01 | **Fixed.** The constructor demand is `desired + validation + 2 * (desired + action)`; the standard fixture drives 64 P0 fence, 32 supersession, 16 validation, and 64 P8 fence outcomes, exactly 176. |
| G-02 | **Fixed for the five named defect classes.** Each sub-reproduction below is now a discriminatory runtime check, not an inferred guard claim. |
| G-02a | **Fixed.** A fresh incarnation's first frame at exactly `1L << 40` is implausible, and a following normal frame is accepted. |
| G-02b | **Fixed.** A full two-slot causal queue refuses the new payload, requires resync, and preserves the original journal references; repeated durable updates leave one newest coalesced payload. |
| G-02c | **Fixed.** Multi-ship aggregate pressure asserts the configured global cap, a positive residual fold, and `droppedFacts() == 0`. |
| G-02d | **Fixed.** Three unrelated ship-2 edits do not supersede or prevent publication of ship 1's version-1 region job. |
| G-02e | **Fixed.** Lifecycle, epoch, and committed-plan-id guards have independent fixtures; every rejection leaves state and causal journal unchanged. |
| G-03 | **Fixed.** A sequence refused by a full one-slot action queue is accepted when resubmitted after the earlier sequence drains. |
| G-04 | **Fixed by evidence and honest narrowing.** Eleven supersessions retain four detail records plus an exact diagnostic count of seven. C1 no longer calls the collapsed count an acknowledgement or payload. |
| G-05 | **Fixed.** Scenarios capture actual pre-mutation versions and assert real increases; committed plans capture their own before/after maps at mutation time. |
| G-06 | **Fixed.** A P7 system mutation raises a phase violation and leaves throttle unchanged. |
| G-07 | **Fixed with G-02e.** Lifecycle, epoch, and committed-id gates are independently observable; no rejected plan mutates hull or emits `weapon-hit` or `penetration`. |
| G-08 | **Fixed.** After accepting 500 and a strict 100–107 reset run, index 1 remains rejected by the 99 clamp and 108 proves recovery. |
| G-09 | **Fixed.** A DISCOVERED ship's structure event changes neither hull nor version and is requeued under a bounded examined-work budget until the ship is ACTIVE. |
| G-10 | **Fixed and simplified.** Fixtures assert every exact refused/inactive region remains dirty. Unreachable completion-overflow debt was deleted; reachable result requeue is documented as redundant after a superseding edit. |
| G-11 | **Fixed.** An authenticated throttle of 5,000,000,000 is rejected `MALFORMED` and cannot change authoritative throttle. |
| G-12 | **Fixed with G-02b.** Causal refusal/resync/reference preservation and durable newest-only coalescing are asserted independently. |
| G-13 | **Fixed.** The detail-1/aggregate-3 fixture preserves `hot=24`, folds `rare0`, retains `rare1=1`, and records residual `other=2`. |
| G-14 | **Fixed.** `withStateReadsClosed` is scoped with `try/finally`; direct reads fail inside it and ordinary command evaluation increments the scope-entry witness. |
| G-15 | **Fixed primarily by deletion.** Unreachable P6/P8 command gates, runtime `NO_HANDLER`, enum-only placeholders, completion debt, redundant epoch watermark storage, and the no-op clamp were removed. Deduplication has duplicate-injection coverage; explicit budget-exhausted state governs later admission. |
| G-16 | **Fixed.** Membership asserts `NOT_AUTHENTICATED`; versions use real pre/post values; obligations assert exact membership; epoch and lifecycle topology rejections are separate; dedup has a positive duplicate; the sweep has an exact 65-over-64 positive control. |
| G-17 | **Fixed.** ADR, README, and the negative-fixture explanation now say seven detection origins and list all seven. |

## Review H — GPT-5.6-Terra, on revision 5

| ID | Disposition |
|---|---|
| H-01 | **Fixed.** Physics renumbering compares each rejected index to the immediately previous rejection; alternating `1,2,1,2...` cannot reset, and a post-run stale frame remains rejected. |
| H-02 | **Fixed.** Validation rotates a deterministic cursor over the bounded sorted set of sessions with queued work; a continuously refilled low-id session no longer starves a high-id session. |
| H-03 | **Fixed.** Lease ownership is `(sessionId, incarnation, actorId)`; closing a sibling session for the same actor revokes only leases acquired by that exact session incarnation. |
| H-04 | **Fixed by narrowing the false claim.** Collapsed supersessions remain an exact bounded diagnostic count, traced then cleared; C1 and the README no longer claim an acknowledgement or payload delivers it. |
| H-05 | **Fixed.** Observer cardinality is admitted from live configuration before any six-queue allocation, and sweep maxima derive from the same limit. |
| H-06 | **Fixed before revision-6 implementation.** README and supporting plans consistently identify ADR-0002 as Proposed; the five already-corrected status files were not modified in this round. |
| H-07 | **Fixed.** A controlled 65-entry `loadedShips` probe asserts the exact `65 exceeds evaluated maximum 64` finding. |

## Findings deliberately not acted on in this issue

| Finding | Reason |
|---|---|
| Real concurrency primitives and JCStress-style tests (A I2-05, B M1) | Cannot be proved by a specification model. ADR-0002 D3 specifies the contract; Issue #7 owns the tests. |
| Same-tick resource reservation across competing commands (A I2-10) | Allocation is Issue #16's decision; this record fixes only that the rejection reason exists. |
| Topology results carrying real graph contents (A I2-09) | Graph representation belongs to Issues #14 and #27. |
| Adapter loaded-set snapshot semantics (B M2) | Belongs to Issue #7, which writes the adapter. |
| Byte-accounted replication budgets (B B1) | Issue #3 owns numeric budgets, including byte accounting. |
| Open-module external allowlisting (C F-23) | Rejected; ADR-0001's locked graph is the control. |
| Control-version freshness and the `observedStateVersion` wire field (F R3-04) | Deleted from the model. No client-visible source of the token can exist before Issue #6's replication contract and Issue #8's schema carry it; three revisions modelled it against server internals and proved nothing. |
| The full operator command-kind surface (F R3-11) | Issue #6 owns the Ship API. A kind is added with its handler and its scenario, never as a registered name acknowledged `APPLIED`. |
| Numeric values for the sweep's fixture-scale maxima (F R3-14) | Issue #3 owns every numeric budget; the sweep derives from the model's own configured capacities where one exists and declares the rest as fixture envelopes. |
