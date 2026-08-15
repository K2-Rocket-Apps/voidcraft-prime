# Issue #18 — Station commands, permissions, and control leases

Evidence for [Issue #18](https://github.com/CrazyMan28/voidcraft-prime/issues/18).
The governing decision record is
[ADR-0018](../../docs/decisions/0018-station-sessions-leases-and-the-shared-command-surface.md).
It implements ADR-0002 Decision D5 — the envelope, the ten validation stages,
the rejection taxonomy, and the coalescing rule — and retires the two
placeholders the previous phases left behind: Helm's self-minted control token
(ADR-0015 D2) and power's stub `PowerSwitchAuthority` predicate.

## What runs, and when

Every suite below runs on **every** `./gradlew build`. Bound and ordering
assertions are counter-, sequence-, and identity-based, never wall clock,
because ADR-0003 D1 reserves absolute phase budgets for the unregistered
`ref-server`.

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.station.*'
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.station.*'
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.helm.*'
./gradlew :voidcraft-replication:test --tests 'dev.voidcraft.replication.station.*'
./gradlew :voidcraft-diagnostics:test --tests 'dev.voidcraft.diagnostics.station.*'
./gradlew :voidcraft-application:test --tests 'dev.voidcraft.application.station.*'
./gradlew :voidcraft-adapter-fake:test --tests 'dev.voidcraft.adapter.fake.StationAuthorityIntegrationTest'
./gradlew build
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode
```

## Acceptance criteria to evidence

| Criterion | Evidence |
|---|---|
| Station/role registry and physical binding support extensible layouts without hard-coded ship rooms | `StationRegistry` indexes by id, ship, and `(ship, cell)` and models no room, deck, or bridge. `StationValueTest.extensible` mints `shipyard:cargo_master`; `StationProtocolTest.extensibleRole` seats it exactly like a built-in; `StationProtocolTest.indexed` asserts the three indexes |
| Sessions and leases handle acquire, deny, share, transfer, timeout, death, unload, disconnect, and reconnect | `StationProtocolTest` — `exclusiveDenies`, `sharedAdmitsBoth`, `reacquireRenews`, `takeoverNeedsEntitlement`, `captainTakesOver`, `transferToSuccessor`, `failedTransferDoesNotStripTheIncumbent`, `transferNeedsALease`, `reconnectRevokesPredecessor`, `staleIncarnationRefused`, `closingOneSessionKeepsTheOther`, `disconnectClosesAll`, `deathSuspendsAndResumeRestores`, `leaseTimesOutBeforeSession`, `activityRenews`, `fenceReleasesAndSuspends`, `retirementClearsEverything`, `unbindEndsLease`, `staleSessionHoldsNothing` |
| Command envelopes validate actor, ship, station/role, lease, sequence, rate, payload, target/context, and current state | `StationCommandBusTest` — `forgedSessionAllocatesNothing`, `wrongShipIsNotAnOracle`, `replayAndOutOfOrder`, `rateLimited`, `malformedPayload`, `supersededIncarnationIsRefusedAtStageFive`, `fencedShipIsRefusedAtStageFive`, `permissionBeforeLease`, `leaseRequired`, `expiredLeaseStopsAdmitting`, `contextRechecked`, `targetStage`, `resourceStage`, `fenceInvalidatesQueuedWork`, `staleSessionIsInvalidated` |
| Helm and Engineering commands use the shared path with actionable acknowledgments/rejections | `HelmLeaseBridgeTest` covers all six reachable lease-end reasons, a second flight console, a shared flight station, and a late end event for a superseded lease. `StationIntegrationTest` runs the production wiring: `leaseGrantsFlightControl`, `helmCommandAppliesIntent`, `withoutALeaseNothingMoves`, `releaseStopsFlight`, `takeoverMovesControl`, `engineeringPriorityApplies` (the allocator really sheds the low band), `breakerActionApplies` (the breaker really opens), `switchAuthorityFollowsTheLease`. Every refusal names an ADR-0002 taxonomy reason rather than a generic failure |
| Audit/causal metadata links accepted commands to outcomes without unbounded logs | `StationCommandBusTest.appliedCommandIsLinked` asserts the acknowledgement's audit sequence and the journal's `CausalOutcome.StationCommand`; `oneDecisionAppendsOneEntry` counts `currentTickEntries()` so a burst under one sequence cannot hide (the review's B1); `refusalIsAudited` drives 400 refusals and asserts the sequence advances once per decision with `droppedFacts() == 0`; `forgedSubmissionsAreNotAudited` asserts an unauthenticated submitter writes nothing into any ship's journal; `StationTickDriverTest.retirementReleasesAuditState` asserts the bus's per-ship counter is released on retirement rather than growing with every ship ever loaded |
| Late join and role changes update subscriptions without exposing other-role or enemy internals | `StationReplicationTest` — `interestFollowsPermissions` (Tactical's set contains no `POWER`), `enemyEarnsNothing`, `lateJoinAndRoleChangeAreIncremental` (a role change is a delta; only late join resubscribes), `leavingRemovesEverything`, `unseatedOwnerLosingEntitlementIsNotEmpty`, `unauthorizedIsOmitted`, `crewSeeSeatsWithoutServerIdentities` |
| Two-client contention, abuse, and lifecycle tests pass within network budgets | `StationAuthorityIntegrationTest` runs two clients against a real fake-adapter ship and asserts observed velocity, not a mock: `onlyTheLeaseHolderFlies`, `takeoverMovesTheStick`, `disconnectAndReconnect`, `walkingAwayEndsControl`. Abuse is the `StationCommandBusTest` suite above. No new replication stream was added: seats and leases ride ADR-0003's existing `durable-delta` class, and both projections are fixed-size per station |

## Required tests to evidence

| Required test | Where |
|---|---|
| Two-client lease contention, transfer, disconnect/reconnect, timeout, death, unload, stale session | `StationProtocolTest` (unit) and `StationAuthorityIntegrationTest` (observed motion) |
| Replay, out-of-order, oversized, malformed, unauthorized, rate-limited, wrong-ship commands | `StationCommandBusTest.Submission`. "Oversized" is structural rather than a byte count: `CommandPayload` is sealed and each variant range-checks itself at construction, so an out-of-range payload cannot be built to submit. A byte-level size cap belongs with the wire codec in Issue #49 |
| Helm/Engineering successful and rejected command integrations | `StationIntegrationTest` |
| Fake AI actor contract test using the same command surface without AI behaviour | `StationIntegrationTest.automationUsesTheSameSurface` and `automationHasNoExtraPermission` — an automation actor is refused without a lease, applied with one, and refused a domain its seat does not grant. No behaviour, no shortcut, no privileged entry point |
| Interest/subscription and audit retention tests | `StationReplicationTest` and `StationCommandBusTest.Audit` |

## Server authority and disclosure

- Sessions, leases, permissions, validation, ordering, and outcomes live only
  in `StationProtocol` and `StationCommandBus` on the server. The envelope
  carries a session claim and never an actor; identity is resolved from the
  authenticated session, per ADR-0002 D5.
- Stages 0 to 3 read no authoritative ship state and allocate nothing under an
  unauthenticated claim, so a forged session cannot probe for a ship, a
  station, or a component, and cannot consume server memory.
- Stage 7 consults `ShipProximityPort`, which answers a question rather than
  returning a position. Every non-`WITHIN` verdict collapses to one
  `WRONG_CONTEXT`, so a refusal does not report where a crew member went.
- Projections carry no `ActorKey`, no `SessionKey`, and no lease id.
  Unentitled observers receive an omitted projection, not a redacted one.

## Honest gaps

- **No live Valkyrien Skies dedicated-server two-client station run happened.**
  The fake-adapter suite proves the chain against observed motion; a live run
  is queued for the next dedicated-server session, the same posture Issues #12
  and #13 took.
- No station block or item content, and no console UI. A station is bound by
  an API call; the physical console is Issue #19's.
- The protocol is not composed into `VoidcraftBootstrap`. Wiring it there
  without a station block to bind and a packet path to admit would mean
  registering a protocol nothing can reach; the composition step lands with
  Issue #19's console and Issue #49's ingress.
- Sessions and leases are deliberately not persisted. A lease is control of a
  live station, and there is no live station across a restart to control.
- Three command kinds exist because three have handlers. Shields, weapons,
  sensors, navigation, and damage control are declared `CommandDomain`
  extension points and grant nothing until an issue adds a kind and its
  handler.
- Captain order gameplay, NPC behaviour, and remote automation policy are the
  issue's explicit non-goals and are absent.
- Absolute per-phase budgets remain blocked on the unregistered `ref-server`,
  the same posture as Issues #12 to #17.
- **Eight review findings are accepted and open**, not fixed: an exact lease
  countdown visible to allied observers, incarnation monotonicity resetting on
  session close, takeover entitlement reachable by proximity alone, a projector
  API that lets a caller pair one ship's relation with another ship's seat,
  two unasserted index-cleanup paths, `drain` not re-checking session state,
  and a lifecycle-code mapping that disagrees with the lifecycle model. Each is
  described in [`review/`](review/README.md) with why it was left.

## Review

Two rounds. The first was incomplete and says so. The second, run after the
merge of PR #77 against exactly the areas the first left unexamined, found five
MAJOR defects — including a lifecycle fence that did not revoke the Helm
control token and a second flight console that silently stole it. All are
fixed, with mutation evidence. Artifacts live in [`review/`](review/README.md).
