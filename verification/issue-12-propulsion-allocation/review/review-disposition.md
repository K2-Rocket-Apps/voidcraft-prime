# Review disposition — Issue #12

Two independent reviews with deliberately different briefs, the split Issue #6
showed is where the value comes from:

- [Physics/solver brief](independent-review-solver.md) — golden arithmetic,
  coordinate descent, tensor conventions, vacuous-pass hunting.
- [Architecture/lifecycle brief](independent-review-architecture.md) — tick
  semantics, generation/R6, lifecycle, boundaries, documentation honesty.

**What this review is and is not.** Both reviewers are separate Claude Fable 5
agent contexts — the same model family as the implementer. That meets the
repository owner's standing review bar (AGENTS.md: independent review by a
separate context, which "is met by the same model family"), and both reviews
found real blockers that were fixed and re-verified by execution, which is the
bar's other half. The issue carries the `review:cross-model` label;
**cross-model review did not happen**, AGENTS.md says it is not required
unless the owner asks, and this record names what the work *was* reviewed by
rather than relabeling it.

## Disposition

| # | Finding | Disposition |
|---|---|---|
| Solver MAJOR | `Map.copyOf` destroyed the documented exclusion key order | **Fixed**: insertion-ordered unmodifiable map; ordering pinned by `exclusionsIterateInKeyOrder` |
| Solver MINOR | zero-health live sample crashed mid-reduction | **Fixed**: `ActuatorSample` restates `ComponentRecord.requireConsistent` at construction; refusal pinned by `zeroHealthNeedsATerminalState` |
| Solver MINOR | saturation required exact `throttle == 1.0` | **Fixed**: shared `SATURATION_TOLERANCE` between `ActuatorCommand.saturated` and the outcome classification |
| Solver NOTE | outcome/residual bookkeeping divergence | **Verified benign by the reviewer**; relative meaning of the tolerance now documented on `AllocationSettings` |
| Solver NOTE | cross-ship salted ordering | **Fixed**: `solve`/`publish` iterate the active set in key order |
| Arch M1 | "P1-fixed view" claimed but read late and unpinned | **Fixed**: `bindActiveShips` captures `kinematicsOf` at tick start (the shield pattern); `solve` reads only the bound view; bootstrap, javadoc, ADR-0014 D6, and every test updated to bind-then-solve |
| Arch M2 | README claimed review records that did not exist | **Fixed**: this directory is those records, committed together with the claim |
| Arch M3 | ADR-0002 R6 rejection implied but unimplemented | **Fixed in prose, deliberately not in code**: `PropulsionSystem` javadoc and ADR-0014 D6 now state that nothing consumes the generation label yet and name Issue #13's ingestion driver as the consumer; implementing R3–R6 ingestion here would be unrelated scope |
| Arch m1 | demands accepted for non-ACTIVE incarnations | **Accepted, documented** on `requestAcceleration`: the fence clears stored demands, inactive ships are never solved, and refusal-by-lifecycle-state belongs to Issue #13's command-admission surface |
| Arch m2 | `solve()` bypassed the epoch-monotonic handle guard | **Fixed**: one `observeHandle` guard shared by both paths |
| Arch m3 | maneuvering-ship persistence churn unrecorded | **Fixed in ADR-0014 D6**: steady-state per-ship-file rewrite rate named, capture budget bound named, per-record dirty granularity recorded as the escalation path |
| Arch m4 | fake more permissive on the first-frame kinematics gate | **Accepted as a pre-existing Issue #7 fake gap, mitigated**: the integration test now mirrors the live ordering (zero-wrench publish and physics tick before the first solve); changing the fake's gate belongs to the adapter-conformance suite, not this issue |
| Arch m5 | lifecycle fence/retirement untested | **Fixed**: `fenceDropsPerIncarnationState` and `retirementForgetsTheShip` drive real transitions and pin version monotonicity across a fence |
| Arch m6 | excluded actuators kept stale persisted demand | **Fixed**: `commitDemands` zeroes excluded actuators' demand through the same thresholded path; pinned by `excludedActuatorDemandIsZeroed` |
| Arch m7 | wrapped ADR headings rendered as body text | **Fixed**: single-line headings |
| Arch NOTE | CLIENT-refusal assertions weak | **Fixed**: `UNAUTHORIZED_ORIGIN` code asserted for `setControlState`, `setPowerFraction` exercised |
| Arch NOTE | "dirty-driven, never a scan" oversold the per-tick solve | **Fixed**: javadoc now separates the dirty-driven cache from the measured per-ship solve cost |

## Re-verification

Every fix re-run by execution: `./gradlew build checkFormat
checkArchitectureSources checkArchitectureBytecode verifySelectedPins
checkLifecycleEvidence checkForceEvidence` (BUILD SUCCESSFUL),
`scripts/dedicated-server-smoke.sh` (PASS), `scripts/client-smoke.sh` (PASS),
`scripts/gate-failure-experiments.sh` (PASS, 16/16 seeded defects caught).
