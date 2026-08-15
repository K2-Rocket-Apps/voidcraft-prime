# Issue #17 independent review

Two independent same-model-family reviewer contexts examined commit
`231b7dc` with deliberately different briefs, per the AGENTS.md review bar.
Cross-model review did not happen: the `review:cross-model` label is on the
issue, but AGENTS.md records that cross-model review is not required unless
the repository owner asks for it, and this work was reviewed by two
independent same-family contexts instead.

## Brief A — server authority, tick phases, lifecycle, integration

Verdict: 0 blockers, 1 major, 4 minors, 2 nits.

| # | Severity | Finding | Resolution |
|---|---|---|---|
| A1 | MAJOR | `ReactorThermalSystem.setTarget` threw `IllegalArgumentException` for watts below AUTO, so an authorized client payload could throw through the `ReactorCommands` gate onto the server thread | Refuses with new `PowerFaultCode.INVALID_TARGET`; proved by `malformedTargetIsRefusedNotThrown` at both the gate and the system surface |
| A2 | MINOR | ADR-0017 verification harness named three test classes that do not exist | Harness list corrected to the nine real classes |
| A3 | MINOR | Breaker stress integrated without a cap: int overflow crash in `stepStress`, and residual stress re-tripped a reclosed breaker long after the overload was fixed | Stress saturates at twice the trip threshold; proved by `stressSaturatesInsteadOfOverflowing` |
| A4 | MINOR | `lastJournaled` per-node entries leaked across component removals for the life of the ship | Pruned in `onComponentEvent(Removed)` |
| A5 | MINOR | Component removal did not mark the ship dirty, so a removed reactor's state resurrected from the store after restart and a rebuilt generator could inherit it | Removal now dirties the ship when reactor or stress state was dropped |
| A6 | NIT | An admitted coolant flush was silently discarded when the node was momentarily absent from the published view | Flushes are consumed per node and stay pending until the node is stepped |
| A7 | NIT | Sequence validation ran after the origin branch, diverging from the Issue #15/#16 gates | Sequence is validated for all origins first |

## Brief B — numeric conservation, overload semantics, persistence, test honesty

Verdict: 0 blockers, 4 majors, 2 minors, 3 nits.

| # | Severity | Finding | Resolution |
|---|---|---|---|
| B1 | MAJOR | Unchecked int multiplications in `ReactorMath` (heat-in, banked decay, removal scaling) could silently wrap; a huge scrammed reactor banked zero decay heat | Long products with `Math.toIntExact`, matching the `addExact` posture; shared `bankedDecayHeat` helper |
| B2 | MAJOR | `OverloadMath.stepStress` threw `ArithmeticException` on huge load/rating ratios, crashing P5 in exactly the state overload exists to handle | Same saturation fix as A3 |
| B3 | MAJOR | Dirty-flag discipline: stress decay-to-zero removal, component removal, and dead-network counter pruning never set `persistDirty`, so stale durable state resurrected after restart | All removal paths dirty the ship; stress re-puts only on change |
| B4 | MAJOR | ADR named `ReactorCascadeTest`, `ReactorCodecTest`, `FileReactorStoreTest` — none exist | Same fix as A2 |
| B5 | MINOR | Truncation dead zone just above a >1000 W rating: sustained overload never tripped, and the unchanged re-put dirtied persistence every tick | Stress step adds at least 1 per overloaded tick (`noTruncationDeadZoneJustAboveRating`); change-only dirty |
| B6 | MINOR | `longRunConservesAndStaysBounded` had a breakerless fixture and a load pinned at zero heat, making the queue-bound and drift assertions vacuous | Fixture now carries a breaker and a load at the exact cooling balance point; drift asserts equality, trunk stress asserted zero |
| B7 | NIT | `Map.copyOf` randomized codec byte order run-to-run | `ReactorPersistState` keeps insertion order |
| B8 | NIT | A failed `setBreaker` consumed a cascade budget slot | Budget counts committed trips only |
| B9 | NIT | `ReactorMode` ordinals persisted without an append-only warning; projector per-mille math could overflow | Both documented/fixed |

Every fix was re-verified by executing the full suite (`./gradlew build`,
architecture and format gates, both smoke scripts) after the changes; the
new regression tests named above fail without their fixes.
