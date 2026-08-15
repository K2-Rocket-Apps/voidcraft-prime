# Independent review — physics, math, and solver correctness brief

- **Reviewer:** independent Claude Fable 5 agent context (same model family as the
  implementer, separate context, adversarial brief; see the disposition for what
  this is and is not)
- **Reviewed:** branch `claude/issue-12-workflow-v8l1hl` at implementation commit
  `0deb850`, diffed against `main`
- **Brief:** recompute every hand-derived golden number; verify coordinate-descent
  correctness, scaled/unscaled bookkeeping, determinism, the inertia-tensor
  convention chain, the fake integrator, feasibility reduction, and hunt for
  vacuous passes
- **Executed:** the full model and domain propulsion suites (pass), plus manual
  recomputation of all fixtures

## Findings

**MAJOR — `ActuatorFeasibility` — `Map.copyOf` destroys the documented and
determinism-relevant exclusion ordering.** The canonical constructor copied
exclusions into a `LinkedHashMap` and then immediately did
`exclusions = Map.copyOf(copy)`. `Map.copyOf` returns a salted-iteration map
(OpenJDK randomizes `Map.of` iteration per JVM run), so the record's own
`@param` contract ("in key order") was false, and `PropulsionInspector`'s
capped truncation would show *different* exclusions run-to-run. Nothing tested
the ordering, so the false claim was invisible to the suite.

**MINOR — health 0 was not an exclusion; it was an undocumented crash.**
`ActuatorSample` accepted `healthFraction = 0.0` with a live operating state,
and `reduce` then threw `IllegalArgumentException` from `FeasibleActuator`'s
`(0, 1]` check in the middle of feasibility reduction. Safe through the domain
path only because `ComponentRecord.requireConsistent` forbids the combination —
a domain invariant the model API did not state.

**MINOR — saturation classification required `throttle == 1.0` exactly.** With
near-parallel columns a throttle can approach the limit asymptotically and sit
fractionally below 1.0 when the sweep cap fires; the solve then reported
`INFEASIBLE` ("no authority in that direction") when the truth was "out of
authority". Not reachable in the current fixtures; reachable in principle.

**NOTE — outcome vs reported residual bookkeeping.** The outcome is judged on
the incrementally maintained scaled residual; the reported residual is
recomposed unscaled. Divergence is bounded by accumulated rounding
(≤ ~1e-10 scaled even for the 1e9 N fixture) — verified benign. Also: with
`scaledTo`, `residualTolerance` is relative to total ship authority, so
`ACHIEVED` on a mega-ship can carry ~100 N of absolute residual; consumers
needing newtons must read the residual wrench, not the outcome.

**NOTE — cross-ship ordering was salted.** `activeShips()` is a salted set, so
solve/publish/journal interleaving across ships differed per JVM run (per-ship
results unaffected).

## Verified correct

Every hand-derived golden number recomputed and confirmed (`r × F` cross
products, coordinate-descent fixed points including the 2×2 normal-equation
solution for the moved-CoM case, τ = I·α with transposition visibility);
gradient/clamp/residual bookkeeping; `selfDot` non-zero for realistic input;
the adjugate inverse in the fake (all nine cofactors checked); the row-major
tensor chain end-to-end; the fake integrator against ADR-0011's 1/60 s
cadence; the reduction order against the documentation; the `admits()`
epsilon; test bindingness (the integration fixture's CoM ≠ model anchor makes
an arms-from-anchor bug fail; signed ω_y assertions; exact command-fold
equality; the property suite's "never worse than idle" genuinely binds a
torque-column sign flip). No blockers.
