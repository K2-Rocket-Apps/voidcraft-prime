# Issue #18 independent review

Two review rounds happened. The first was incomplete and said so; the second
covered exactly what the first had left unexamined and found real defects in
it. Both are recorded here, including the round that produced nothing.

Cross-model review did not happen. AGENTS.md records that cross-model review is
not required unless the repository owner asks for it.

## Round 1 — before the merge of PR #77

Two independent same-model-family reviewer contexts were started against commit
`383613e` with deliberately different briefs. **Neither returned a complete
report.**

| Context | Brief | Outcome |
|---|---|---|
| Reviewer A | Server authority, stage order, session/lease state machine, replay and rate defects, Helm-token/lease desynchronisation | Ran past its budget without reaching a report. Stopped, re-scoped, stopped again. **Returned no findings**; nothing below is attributed to it |
| Reviewer B | Boundedness, resource discipline, test honesty by mutation, documentation accuracy | Reached a mutation pass and reported one verified finding before it too ran past budget | 
| Authoring self-review | A second read of the bus, protocol, and driver after the reviewers were stopped | Two findings |

| # | Severity | Finding | Resolution |
|---|---|---|---|
| B1 | MAJOR | `refusalIsAudited` was insensitive to audit volume. `BoundedCausalJournal` enforces its own retention, so "the journal stayed inside its bound" cannot fail whatever the bus writes; a mutation appending **twenty** entries per rejection still passed | A first fix — asserting the audit sequence advances once per decision — was **equally insensitive**, because a burst can share one sequence. `oneDecisionAppendsOneEntry` now counts `journal.currentTickEntries()`. Re-verified: the mutation fails it `expected: <1> but was: <20>` |
| S1 | MAJOR | `StationProtocol.transfer` ended the incumbent's lease **before** validating the successor, so a successor who had walked away left the station held by nobody — a ship in flight with an empty helm | Every refusal for the successor now runs first; a failed handover is a no-op. `failedTransferDoesNotStripTheIncumbent` fails against the old ordering |
| S2 | MINOR | `StationCommandBus.journalSequence` grew with every ship the server had ever loaded rather than with live crew | `releaseShip` called from the tick driver on `RETIRED`. `retirementReleasesAuditState` fails without it |
| S3 | NIT | The per-tick submission budget is spent before the replay watermark is consulted — deliberate, but undocumented | Comment added at the branch |

## Round 2 — after the merge, against `13b587e`

One reviewer, no time limit, assigned **exactly the five areas round 1 left
unexamined**. It applied 22 production mutations and 8 throwaway tests, and
restored the tree (verified clean). It found that three of those five areas
contained real defects.

| # | Severity | Finding | Resolution |
|---|---|---|---|
| R1 | MAJOR | **A lifecycle fence did not revoke the Helm control token.** `onLifecycleTransition` advanced `liveHandles` to the successor *before* releasing the crew's leases, so `end` handed listeners the post-transition handle. `HelmSystem` had not yet seen the transition, so its `requireLive` refused the bridge's revoke `EPOCH_SUPERSEDED`, the bridge discarded the result, and the token survived — cleared only by `HelmSystem`'s own fence handler, i.e. the "second path" ADR-0018 D7 denied existed | The fence now releases leases **before** the handle advances. `HelmLeaseBridgeTest.fenced` drives the protocol with `HelmSystem` deliberately *not* registered as a lifecycle listener, so Helm's safety net cannot mask the bridge, and asserts `refusedBindings() == 0`. Fails against the old ordering. ADR-0018 D7's "no second path" claim is corrected rather than kept |
| R2 | MAJOR | **A second flight console silently stole the token, and releasing it stranded the ship.** Leases are scoped to `(ship, station)`; the token is scoped to `(ship)`. Nothing stops two `HELM`-role stations or one shared one. An uncontested acquire at the second console took control from the incumbent with no takeover and no entitlement check; releasing that second lease then left a live lease with **no** token — a helm nobody could fly | `HelmLeaseBridge` now records which lease owns control per ship; a later flight lease is admitted without displacing the incumbent, and only the controlling lease's end revokes. Three tests — exclusive second console, its release, and a shared station — all fail against the old binding |
| R3 | MAJOR | **Stage 5 of the D5 pipeline had zero coverage.** Deleting the entire `requireLive` block from `dispatch` passed every test in the repository. `submit` compares only the `ShipKey`, never the client-supplied `ShipEpoch`, so stage 5 is live reachable code and the next handler added would have applied a command against a fenced or superseded ship | `supersededIncarnationIsRefusedAtStageFive` and `fencedShipIsRefusedAtStageFive` added; deleting stage 5 now fails both |
| R4 | MAJOR | **The bridge's token-identity guard and four of eight lease-end reasons were untested.** Making the revoke unconditional passed; so did removing the revoke entirely for `TIMED_OUT`, `OPERATOR_DIED`, `SHIP_FENCED` and `STATION_REMOVED` — half the reasons ADR-0018 D7 enumerates | `HelmLeaseBridgeTest` covers all six reachable end reasons plus the late-superseded-lease case |
| R5 | MAJOR | **`SubscriptionDelta` could not express losing crew visibility.** For an owner who is aboard but *unseated* — `(crewVisible, {})` — dropping to unauthorized produced `added={}, removed={}, resubscribeAll=false`, and `empty()` returned **true**. A dispatcher applying only the delta would keep streaming seats, holder names, and lease countdowns to an observer no longer entitled to the ship | `unsubscribeAll` added, set when visibility is lost, counted by `empty()`, and refused in combination with `resubscribeAll`. `unseatedOwnerLosingEntitlementIsNotEmpty` pins it |
| R6 | MINOR | Both bridge calls discarded their `HelmResult`, so any lease/token disagreement was silent | `refusedBindings()` counts them and the fence test asserts it stays zero |
| R7 | MINOR | `StationProtocol.expire`'s javadoc justified the sweep order by a `DISCONNECTED`-vs-`TIMED_OUT` distinction that does not exist — both loops pass `TIMED_OUT` | Rationale corrected to the property the order actually decides |
| R8 | MINOR | `ControlLeaseProjection` documented `remainingTicks` as "deliberately coarse"; the projector emits an exact tick countdown, and an `ALLIED` observer can time a takeover against it | The record was wrong, not the code, and is corrected. **Coarsening it for `ALLIED` remains open** — see below |

### Round 2 findings accepted and NOT fixed

These are recorded rather than resolved, and should be taken by a follow-up
issue. None is a silently reduced acceptance criterion; each is a property the
issue did not state.

- **R8 residual.** An `ALLIED` observer — another ship's crew — receives an
  exact lease countdown. Coarsening it changes a projection contract and a
  pinned test, which belongs with the console work that consumes it.
- **R9.** Incarnation monotonicity resets on close: after `closeSession`,
  `openSession` will admit a *lower* incarnation for the same transport
  session. Incarnations are server-minted today and ingress is Issue #49's, so
  it is not reachable from a wire, but it is a watermark that silently resets.
- **R10.** Takeover entitlement is reachable by proximity alone: any actor who
  can stand at the captain's chair may open a session there and thereby preempt
  every exclusive station. This matches ADR-0018 D3's literal text, so it is a
  design question — whether seating should itself be permissioned — rather than
  a deviation.
- **R11.** `StationProjector.projectSeat` / `projectControl` take an
  `ObserverRelation` that is not bound to the projected ship, so a caller can
  pair ship A's relation with ship B's seat. Only Issue #49's dispatcher can
  currently detect that; the projector should take the ship it projects for.
  Related: `projectControl` reports only the first holder, so co-holders of a
  `SHARED` station are invisible.
- **R12.** `sessionsByActor` and `liveIncarnation` cleanup in `closeSession` is
  correct but unasserted — both deletions survive the suite. Same class as S2.
- **R14.** `drain` does not re-check `SessionState.OPEN`, so a session
  suspended between submit and drain reaches stage 5 before failing at the
  lease check, reporting a stage-6 reason for a stage-1 condition.
- **R15.** `requireLoaded` maps `DISCOVERED` to `SHIP_NOT_LOADED` where the
  lifecycle model declares `LIFECYCLE_BUSY`, and `MISSING`/`RETIRED` to a
  `TRANSIENT` code where the model declares `SHIP_QUARANTINED` — though the D5
  taxonomy genuinely has no quarantine reason, so that half is forced.
- **R16.** ADR-0018 D8 said "crew" where the code grants full seat visibility
  to `OWNER` **or** `ALLIED`. The wording is corrected; whether an ally should
  see a bridge roster is left open.

### Areas round 2 found clean

- **Stage ordering in `submit`/`dispatch`** matches ADR-0002 D5's table, with
  each ordering property pinned by a mutation that kills a named test. No stage
  reads authoritative state earlier than the record allows, and **no
  rejection-reason existence oracle was found**.
- **Index cleanup** across disconnect, death, expire, fence, retirement and
  station unbind is complete for all nine indexes; a refused `openSession` is a
  no-op.
- **Projection entitlement**: all three entry points return `omitted()` for an
  unauthorized observer, and deltas cannot duplicate a topic.
- **Documentation names**: all 57 test methods named in ADR-0018 and the
  verification README exist.

Every fix above was re-verified by execution, and each new regression test was
confirmed to fail without its fix. `./gradlew build checkFormat
checkArchitectureSources checkArchitectureBytecode` passes.
