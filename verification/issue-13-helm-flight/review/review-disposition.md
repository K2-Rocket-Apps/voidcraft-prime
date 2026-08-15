# Review disposition — Issue #13

Independent review: [GPT-5.6 Sol](independent-review-sol.md) against commit
`13b463d`, with a brief that asked it to hunt vacuous tests, silent contract
changes, and production-path gaps. That is the repository owner's standing
review bar (AGENTS.md: independent review by a separate context, met by the
same model family). The review found real blockers. Those in scope were
fixed and re-verified by execution. The issue carries no requirement that
this slice invent Issues #18 or #49.

Cross-model review did not happen. AGENTS.md says it is not required unless
the owner asks, and this record names what the work *was* reviewed by rather
than relabeling it.

## Disposition

| # | Finding | Disposition |
|---|---|---|
| B1 | No runnable client-to-Helm or Helm-to-client wire slice | **Out of scope / documented**: authenticated ingress, packet codec, and bounded streams are Issues #18 and #49. This slice admits already-authenticated P3 commands and projects values. ADR-0015 D2/D5/Rejected and the verification README name the absence. |
| B2 | Token id not on the authority projection; tests read `grant`'s return | **Out of scope / documented**: holder-only issuance is Issue #18. The projection now documents that it carries `tokenHeld`, not the id. Direct domain grant remains the test seam, as Issue #12's `requestAcceleration` is. |
| B3 | Transfer kept executing the previous holder's intent | **Fixed**: `grant` calls `clearControl` before minting; sequence, heading lock, and stick reset. Pinned by `transferClearsPriorIntent`. |
| B4 | Unload-before-use granted; reload never restored IDLE | **Fixed**: lifecycle is tracked independently of session state; fence always writes `UNLOADED`; `DISCOVERED→ACTIVE` restores `IDLE`. Pinned by `unloadBeforeUseAndReload`. |
| B5 | R6 advanced in `samplesOf` (P6), too late for P1 | **Fixed**: generation advances at the feasibility-changing event, coalesced once per dirty period. The R6 test no longer solves after damage. Pinned by `staleGenerationIsR6` and `setChangesAdvanceGeneration`. |
| B6 | Bind re-queried live kinematics after P1 | **Fixed**: `FlightTickDriver.PinnedKinematics` prefers `ingest.lastAccepted`. Pinned by `bindPinsAcceptedKinematics`. |
| B7 | Live path does not meter R7; spatial types refuse NaN | **Documented**: R7 is applied by construction of Ship API spatial types. The ingestor still has a `nonFinite` meter for a future bypass. Live VS NaN metering is a documented absence, same class as Issue #12's live motion absence. |
| B8 | Rotation stick documented as `(roll, yaw, pitch)` on `(x, y, z)` | **Fixed**: stick `(x, y, z)` is pitch/yaw/roll about ship axes. Pinned by `pitchStickIsAboutX`. |
| B9 | Unbounded `velocityTarget` could overflow P6 | **Fixed**: `MAX_VELOCITY_METRES_PER_SECOND = 500`; controller output clamped to `50` m/s² and `8` rad/s². Pinned by `intentValidation`. |
| B10 | Projector cleared dirty, so the first observer ate the update | **Fixed**: `HelmProjector` no longer clears flags; `mark*Projected` is the dispatcher's job (Issue #49). Pinned by `twoClientsSharePoseNotAuthority`. |
| B11 | A failed solve could republish a prior `ACHIEVED` snapshot | **Fixed**: `snapshotOf` ignores solutions that are not this tick/handle and uses `lastSolveFault`. Pinned by `failedSolveDoesNotKeepStaleSuccess`. |
| B12 | Same-tick later packets were `RATE_LIMITED` instead of coalesced | **Fixed**: later sequence wins; eight packets is the abuse cap. Pinned by `sameTickLaterPacketWins` and `sequenceAndLeaseRefusals`. |
| B13 | Idle fleets still run the allocator every tick | **Documented / inherited from Issue #12**: `solve` walks the active set. A dirty working set is a measured follow-up, not a silent ADR-0003 shrink. |
| B14 | Production Helm journal is empty; some transitions omitted | **Documented / inherited**: bootstrap constructs Helm with `Optional.empty()`, matching propulsion. The journal key now includes token id and assists so grant/transfer/assist/status transitions append; stick packets still do not. |
| B15 | No live dedicated-server two-client matrix | **Documented absence**, same honesty as Issue #12. Fake-adapter motion, asymmetric yaw sign, and unit/domain evidence run on every `./gradlew build`. The absence is not relabelled as a pass. |
| M1 | Omitted projection could carry hidden authority | **Fixed**: omitted requires idle/empty/zero/none. Pinned in `twoClientsSharePoseNotAuthority`. |
| M2 | Exact wrench equality dirtied authority every tick | **Fixed**: residual class is `1 N` / `1 N·m`. Pinned by the unchanged-class dirty assertion in `stickFeedsAllocator`. |
| M3 | Reconciliation ignored orientation and velocity | **Fixed**: snaps at `~0.5 rad` and `8 m/s`. Pinned in `reconcileSnapsFarError`. |
| M4 | Heading hold damped roll | **Fixed**: derivative projects out `+Z`. Pinned by `headingHoldIgnoresRollRate`. |
| M5 | P1 metrics kept only the last ship | **Fixed**: `PhysicsIngestSummary.plus`. Pinned by `ingestAggregatesShips` and `ingestSummaryPlus`. |
| M6 | Fence cleared authority without a tombstone | **Fixed**: fence writes an `UNLOADED` snapshot and sets dirty. Pinned by `fenceClearsToken`. |
| M7 | R4/R5 tests did not pin literals | **Fixed**: asserts `4096` and `1L << 40`, plus 4096/4097 and ceiling-minus-one/ceiling. |
| Minor 1 | `KinematicsSample` said DROP_OLDEST coalesces | **Fixed** |
| Minor 2 | Projection javadoc claimed a holder token id | **Fixed** |
| Minor 3 | Interpolation lives in `voidcraft-model` | **Accepted**: no `Rotation.compose`; presentation nlerp is not a Ship API operator. Moving it to `voidcraft-client` is a follow-up, not a blocker. |
| Minor 4 | `delivered` vs projected count | **Fixed** in the record javadoc: accepted frames this drain. |
| Vacuous 1–4 | hold(sample)==hold(sample); hardcoded 128==128; projector ignored dirty | **Fixed**: distinct sample-pair interpolation, serialized payload size, dirty preserved across two projections. |
| Vacuous 8–9 | No assist saturation; asymmetric yaw unsigned | **Fixed**: `headingHoldSaturatesVisibly`; integration asserts `+Y` yaw after destroying starboard. |

## Re-verification

Every in-scope fix re-run by execution. Exact commands are in
[ADR-0015](../../../docs/decisions/0015-server-authoritative-helm-assists-and-replication.md)
and this directory's [README](../README.md).
