# Issue #110 — independent review

`AGENTS.md` sets the bar: independent review in a separate agent context, met by the same model
family, and it *counts only when the reviewer found something and the something was fixed and
re-verified by execution*. A review that ran and found nothing is not evidence.

Two reviewers ran concurrently in separate contexts, on deliberately different briefs, against the
uncommitted working tree. Both found real defects. Both sets are fixed, and every fix that could be
is pinned by a case that was confirmed to fail against the defect it names.

| | Brief |
|---|---|
| **Reviewer A** | Server authority, disclosure and role scoping, and correctness of the new replication path: the coordinator's cursor and clear logic, the codec's faithfulness and safety, and whether any observer can be told something their seat is not entitled to. |
| **Reviewer B** | Whether the claims match the code, and whether scope was honoured: AC1 enumerated literally, whether any test is vacuous, whether an existing Issue #31 assertion was weakened, and whether the documentation states anything untrue. |

Reviewer B could not execute any gate — the container had no JDK 17 and the build refuses to
select a toolchain it does not have — so its findings are from reading the code and the committed
evidence. That is stated here rather than left for a reader to infer: its findings were reproduced
and fixed by execution, but the reviewer did not itself observe a green build.

## What Reviewer A found

**1. The interval gate throttled sends, not projections — so in the settled state it exists for, it
was permanently open.** `Delivered.tick` was written only on a successful `sink.send`, and the
change comparison returns before that. So the first tick a readout was suppressed as unchanged left
the cursor at the last *send*, and from the next tick onwards `pastInterval` was always true: every
seated observer was fully projected every tick, forever. That is not cheap — `BridgeAlertSystem.view`
re-derives the whole alert list from reactors, networks, shields, decompression and hazards with no
cache, `HelmStationProjector` streams every propulsion actuator, `EngineeringStationProjector`
rebuilds up to 128 rows, and `StationProjector.projectCrew` re-queries every session and lease. It
also contradicted the class's own stated design and ADR-0045 D4.

**2. Same hole, worse: a pair the transport refused had no cursor at all.** No `Delivered` is
written on a refusal, so `previous` stayed null and the gate was skipped entirely — not "retried at
the next interval" as `BridgeReadoutSend` and ADR-0045 D5 both claimed, but re-projected and
re-offered *every tick*. Two production triggers, both real: `ServerPlayNetworking.canSend` is false
for a client that has not declared the channel, and `FabricSink.send` returns false while Valkyrien
Skies has not yet published an engine id for an otherwise active ship. Reviewer A also noted that
the existing test asserting `retainedPairs() == 0` after a refusal *pinned* this rather than
catching it.

**3. A seat change inside the interval window left the previous role's scope on the client for up to
three ticks.** The cursor key was `(observer, ship)` and carried neither the station nor the
permission flags, so an operator moving from Helm to a seat with no `FLIGHT` grant stayed in the
frame under the same key and was rate-limited — still drawing Helm's kinematics, control authority
and actuator component keys. Bounded and not a fresh leak, but the class doc presented active
clearing as the answer to exactly this, and clearing only covers a pair that leaves the frame
entirely, not one whose scope shrinks.

**4. "Crew" means "holds an open station session", which the station protocol grants on proximity
and not on ownership.** `StationProtocol.openSession` → `requireContext` checks replay, ship-loaded,
descriptor-belongs-to-ship and then a `ProximityVerdict` (or the remote-access policy) — no
ownership, no allegiance. So a boarder who reaches an enemy console is in that ship's entitlement
frame as `OWNER`, and this channel newly discloses the crew roster with player names, the per-cause
alert list, the lease holder and the exact lease countdown to them. The code comment asserting that
"sitting at one of its stations is the strongest possible answer" to whether an observer is crew was
simply not true of the protocol.

Reviewer A found nothing in four categories it checked explicitly, and said so: codec faithfulness
(it walked `write`/`read` field by field, including the argument-evaluation-order cases, and
independently computed the widest legal readout at ~8.3 KiB against the measured 8 309), whether a
non-`RuntimeException` can escape the client receiver, whether a rate-limited pair can be wrongly
cleared, and version monotonicity across refusal, clear, disconnect and reconnect.

## What Reviewer B found

**5. The ADR claimed a rule now runs that no production input can reach.** `BridgeReadoutEntitlements`
is the only production constructor of an `Observer` and always passes `ObserverRelation.OWNER`, so
`BridgeAlertProjector`'s owner-or-ally gate — and `BridgeReadoutProjector`'s `omitted()` branch —
are unreachable on the production path. Three domain rules now run; the relation gate does not, and
the record said four.

**6. The ADR named `CascadeAuthorityTest` in its verification harness.** That class names no bridge
type at all and could not fail on a regression in any of this.

**7. Two assertions that could not fail.** `assertTrue(arrivals.size() * MIN_INTERVAL <= ticks)` is
entailed by the gap loop immediately above it by pigeonhole, while its comment claimed it carried
"the claim Issue #110's performance note asks for". And `assertFalse(observer.alertReadout().available())`
became guaranteed by a field initialiser once the accessor was rewired to read decoded bytes: the
observer is queued nothing, so the field is never written. Before this change the same line
exercised `BridgeAlertProjector`'s relation gate for real.

**8. An Issue #31 assertion was narrowed with an unverifiable justification.** The quiet-tail case
was switched from the client's whole byte series to the decompression channel's own, which left no
test anywhere asserting a quiet tail for the new channel — and the in-code reason ("the ship's alert
level is still moving late in this run") was asserted in a comment and printed nowhere, so a reader
could not check it. Reviewer B also noted the decode-cost measurement was not carried over.

**9. Six documentation defects.** Stale numbers in `docs/NETWORKING_PLAN.md` (7,059 / 8 KiB, left
behind when the caps changed); a custom-payload envelope figure of 28 bytes where the neighbouring
figures' own arithmetic gives 26; a test-count of 10 for a suite that had 12; case counts in
`verification/issue-31-vertical-slice/README.md` and `VISION.md` invalidated by this change and not
updated; an archived transcript in that record that the test can no longer produce, in a file this
change was already editing; and "read off decoded bytes **in `BridgeReadoutClientState`**", which is
true of three assertions and not of the rest.

Reviewer B found AC1 clean — it enumerated all nineteen projectors independently and reproduced both
the four-with-callers list and the eight-without list exactly as recorded — found the non-vacuous
tests non-vacuous by naming the mutation each would catch, found no other assertion removed or
relaxed, and found the non-goals honoured.

## What was done about each

| # | Finding | Fix | Re-verified by |
|---|---|---|---|
| 1 | Gate measured from the last send | `BridgeReadoutCoordinator` now keeps a `considered` cursor separate from `delivered`; every pair past the gate writes it | `aSuppressedTickStillClosesTheGate`, confirmed failing against the seeded defect |
| 2 | Refused pair had no cursor | Same fix; a refusal now writes the cursor and waits for the gate | `aRefusedDeliveryWaitsForTheGate`, plus `anUndeliveredPairIsForgottenWhenItLosesEntitlement` for the cursor leak the fix could have introduced; both confirmed failing against the seeded defect |
| 3 | Seat change rate-limited | The cursor carries the observer's scope; a scope change skips the gate | `aSeatChangeSkipsTheGate`, confirmed failing against the seeded defect |
| 4 | "Crew" overclaimed | Comment corrected at the line that sets the relation, stating what `openSession` actually checks and why the channel does not invent a stricter answer than the command surface; recorded in ADR-0045 D3 and in the record's *What was not verified* | Statement, not code: verified by reading `StationProtocol.requireContext` |
| 5 | Relation gate claimed to run | ADR-0045 Context, D3 and Consequences corrected to say three domain rules run and the relation gate does not | — |
| 6 | Wrong harness entry | `CascadeAuthorityTest` removed from ADR-0045's list, with the reason kept | — |
| 7 | Vacuous assertions | Pigeonhole assertion replaced with a silent-tick claim a broken channel would fail; the ceiling cross-check restated as an independent fact about the constant; the observer assertion rewritten so the entitled seats' traffic is the control | `bridgeReadoutsAreChangeOnlyAndRateLimited`, `CascadeClientPresentationTest` |
| 8 | Quiet tail narrowed | Bridge tail bytes and every arrival tick now printed; silent-tick assertion added; decode cost measured and bounded; both omissions named in ADR-0045 D5 and in this record | `bridgeReadoutsAreChangeOnlyAndRateLimited`, `bridgeReadoutDecodeCostIsMeasured` |
| 9 | Documentation | All six corrected: NETWORKING_PLAN numbers, the envelope figure in three places, the suite count, the Issue #31 and VISION case counts, the stale transcript, and the client-store overstatement in three places | `./gradlew checkFormat`; counts re-derived by `grep -c @Test` |

## The seeded-defect runs

Findings 1, 2 and 3 are the ones a regression could silently reintroduce, so each fix was confirmed
to be load-bearing by putting the defect back and watching the right cases fail:

```
# cursor written only on a successful send (findings 1 and 2)
BridgeReadoutCoordinatorTest > a refused delivery is retried at the next interval, not on the next tick FAILED
BridgeReadoutCoordinatorTest > the gate measures from the last consideration, not the last send FAILED
BridgeReadoutCoordinatorTest > a pair that never landed and then loses entitlement is forgotten, not leaked FAILED

# gate ignores the observer's scope (finding 3)
BridgeReadoutCoordinatorTest > moving to a seat with fewer grants is not rate-limited FAILED
```

Each defect was reverted immediately afterwards and the suite returned to green.

## One thing neither reviewer raised, recorded anyway

`CascadeBudgetBenchmarkTest.anIdleSettledShipCostsTheSameTickAfterTick` failed once during this
work with `p50=53202 p99=4038809` against a `p50 * 50 + 1 ms` ceiling, and passed on the next run
and on every run since. It is a timing-tail assertion on an unpinned shared container, and the case
attaches no clients — `CascadeRun.armed()` with no `CascadeClients` — so nothing this change touches
runs inside it. Recorded as an observed flake rather than omitted, because a green transcript that
quietly excludes a red run is the thing this directory exists to prevent.
