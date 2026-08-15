# Issue #18 independent review

Two independent same-model-family reviewer contexts were started against
commit `383613e` with deliberately different briefs, per the AGENTS.md review
bar. **Neither returned a complete report**, and this record says so rather
than implying a coverage that did not happen.

Cross-model review did not happen. AGENTS.md records that cross-model review
is not required unless the repository owner asks for it; this work was
reviewed by one partial independent context plus an authoring self-review,
which is **weaker than the bar Issues #6, #10, #13, #17 and #20 met**. That is
stated here as a known gap in the evidence, not as a satisfied checklist item.

## What actually happened

| Context | Brief | Outcome |
|---|---|---|
| Reviewer A | Server authority, stage order, session/lease state machine, replay and rate defects, Helm-token/lease desynchronisation | Ran long past its budget without reaching a report. Stopped, re-scoped to four files, stopped again. **Returned no findings.** Its coverage of this change is zero and nothing below is attributed to it |
| Reviewer B | Boundedness, resource discipline, test honesty by mutation, documentation accuracy | Reached a mutation-testing pass and reported one verified finding before it too ran past budget and was stopped. **One finding, B1 below** |
| Authoring self-review | A second read of `StationCommandBus`, `StationProtocol`, and `StationTickDriver` after the reviewers were stopped, looking specifically at unbounded state and failure ordering | Two findings, S1 and S2 below |

## Findings and resolutions

| # | Severity | Finding | Resolution |
|---|---|---|---|
| B1 | MAJOR | `StationCommandBusTest.refusalIsAudited` was insensitive to audit volume. `BoundedCausalJournal` enforces its own retention, so asserting "the journal stayed inside its bound" cannot fail whatever the bus writes. Reviewer B mutated the bus to append **twenty** entries per rejection and the suite still passed | The mutation was reproduced, and a first fix — asserting the audit sequence advances once per decision — was found to be **equally insensitive**, because a burst can share one sequence. `oneDecisionAppendsOneEntry` now counts `journal.currentTickEntries()`, the only view that sees what was actually written. Re-verified: the 20-entry mutation fails it with `expected: <1> but was: <20>`, and passes with the mutation reverted |
| S1 | MAJOR | `StationProtocol.transfer` ended the incumbent's lease **before** validating that the successor could take it. A successor who walked away, went stale, or was fenced between being named and the handover running left the station held by nobody — a ship in flight with an empty helm, reachable by any two clients cooperating on a transfer | Every refusal for the successor — live incarnation, lifecycle state, station still bound, stage-7 context — now runs before the incumbent's lease ends, so a failed handover is a no-op. `failedTransferDoesNotStripTheIncumbent` fails against the old ordering and passes against the new |
| S2 | MINOR | `StationCommandBus.journalSequence` was the one map in the change that grew with every ship the server had ever loaded rather than with live crew: `StationProtocol` prunes its counter on retirement and the bus did not | `StationCommandBus.releaseShip` added and called from `StationTickDriver` on `RETIRED`. `retirementReleasesAuditState` fails without the call (`expected: <0> but was: <1>`) and passes with it |
| S3 | NIT | The per-tick submission budget is spent before the replay watermark is consulted, which is a deliberate choice inherited from `PowerCommands` but was undocumented | Comment added at the branch stating the choice and why a legitimately reordered packet is still resubmittable |

Every fix was re-verified by execution: `./gradlew build checkFormat
checkArchitectureSources checkArchitectureBytecode` passes, and each new
regression test above was confirmed to **fail without its fix** before the fix
was applied.

## What was NOT reviewed

Because reviewer A returned nothing and reviewer B stopped after its first
mutation pass, the following had no independent examination and rest on the
author's own tests alone:

- the ADR-0002 D5 stage ordering as implemented in `StationCommandBus.submit`
  and `dispatch`;
- the session/lease state machine beyond the transfer path found in S1 —
  in particular reconnect races, takeover entitlement width, and index
  cleanup on the disconnect and fence paths;
- the Helm control-token binding in `HelmLeaseBridge` under interleaved
  grant/end orderings;
- the role-scoped projections and interest deltas in `voidcraft-replication`;
- documentation accuracy of ADR-0018, this directory's `README.md`, and
  VISION.md's D-026 row against the code.

A reviewer with a fresh context should take these before the work is treated
as having met the repository's usual review bar.
