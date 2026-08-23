# Issue #27 — review disposition

Every finding from
[`independent-review-opus.md`](independent-review-opus.md), its disposition, and how
the fix was re-verified by execution. The amended suites run on every
`./gradlew build`; the post-remediation instrument run in
[`../evidence/harness-host-a.json`](../evidence/harness-host-a.json) and the corrected
figures in ADR-0032, the verification README, and VISION.md supersede the reviewed
commit's numbers.

| Finding | Disposition | Re-verified by |
|---|---|---|
| B1 — phantom vacuum compartment after the box shrinks past an implicit region | **Fixed.** `RegionGraphEngine.purgeOutOfBoundsImplicit` drops out-of-box implicit assignments every partition pump, retires their ids through the commit path, and invalidates the connections beside them | Both reviewer reproducers added as committed tests (`CompartmentOracleEquivalenceTest.batchBoundsShrinkPastImplicitRegion`, `CompartmentSchedulerTest.batchBoundsShrinkPublishesNoPhantom`); disabling the purge fails 4 tests; suite green with it |
| M1 — `pump` unbounded at attach (16.9x tier-S overshoot) | **Fixed.** The connector scan is a resumable per-region cursor checked against the budget between regions; cluster absorb starts only under remaining budget; D4 restates the unit set (one 512-cell region unit, one connector-repair batch, one frontier repair) | `CompartmentEngineBehaviourTest.pumpHonoursBudgetAtAttach` pins `pump(1) <= 512` and `pump(600) <= 1,112` on a mega grid at attach, both engines |
| M2 — whole-ship republication, uncounted | **Fixed.** Publication is incremental and charged to the visit counter: per-cluster connection records, per-compartment figures, breach-source counts, and frozen lookup tables persist; a commit re-derives only clusters whose regions or adjacent cells changed and compartments whose figures moved. The door-cycle headline is corrected to the measured p99 = 5 visits including republication | The differential storms (which immediately caught two republication-staleness defects the refactor introduced — a stale endpoint after a different-kind connector replaced exterior air, and a full rebuild that kept connections beside dissolved rooms — both fixed); benchmark lines `door-cycle engine=*` |
| M3 — aggregates outside the correctness gate | **Fixed.** `CompartmentChecksum` now encodes boundary faces and breach state with every compartment's members, so every differential test gates the full Issue #29 contract | The reviewer's two aggregate mutations now fail 10 and 5 tests respectively; suite green unmutated |
| M4 — ids not stable across async publication | **Fixed.** Workers are continuity-seeded: jobs carry the last published view and the live engine's mint watermark; both engines vote rebuilt compartments toward their previous ids and mint above the watermark | `CompartmentSchedulerTest.asyncPublicationKeepsIds` pins the id-to-volume mapping across an async publish and the live republication after it, with a minted id deliberately out of anchor order |
| M5 — empty `review/` directory | **Fixed.** This directory now holds the full review and this disposition; the VISION box stays checked because every blocker was fixed and re-verified before merge, which is the box's stated bar | This file |
| N1 — estimates presented as measured | **Fixed.** ADR D6, the README, and the evidence notes say "estimated from the live structures"; per-edit allocation is now actually measured (thread-allocated bytes) per tier | `tier-edit` evidence lines |
| N2 — idle benchmark pumped nothing | **Fixed.** The guard is gone; 10,000 unconditional pumps, both engines | `idle-mega engine=*` lines, 0 visits |
| N3 — wall time labelled CPU | **Fixed.** Labelled wall | README |
| N4 — dead `QUEUE_OVERLOAD` fault | **Fixed.** Constant deleted | compile + suite |
| N5 — reload test restored the mirror | **Fixed.** The reload test replays authored non-air cells through the ordinary write path into a fresh grid | `reloadRemintsIdsOverTheSameTopology` |
| N6 — real pool rejection untested | **Fixed.** A held worker plus a full queue proves the third submit refuses | `CompartmentAsyncJobTest.realPoolRefusesPastItsQueue` |
| N7 — "implicit regions" storm had none | **Fixed.** The sparse storm hull is 24 cells per axis with an asserted unstored interior region, and its writes move the box | `sparseStormsMatchTheOracle` |
| N8 — per-write view reconstruction | **Fixed.** The dirty flag flips once per batch | code; damage-burst timings |
| N9 — stale completion clobbers newer in-flight tracking | **Fixed.** `clearInFlight` only clears the tracked job | code |
| N10 — a throwing job stuck for ever | **Fixed.** try/finally completes the job either way | code |
| N11 — null-deref surface in the frontier engine | **Fixed.** Guards in `dissolve`, `relabel`, `splitAfterRemoval`, `largest` | suite |
| N12 — asymmetric defensive copy in `buildLookup` | **Fixed by the M2 redesign.** Frozen tables are cloned at commit; a publish copies references only | suite |
| N13 — dirty-ship starvation | **Fixed.** `pumpP4` examines ships in rotating order from a cursor | code; documented in D4 |
| N14 — stale votes could revive a retired id | **Hardened as suggested.** An EXTERIOR-assigned node contributes no votes | suite; the reviewer could not falsify the original either |
| N15 — union of a non-root | **Hardened as suggested.** `claim` re-roots both sides before unioning | suite |
| Audit gap — pathological shapes never benchmarked; door/idle single-engine; no per-tier percentiles or allocation | **Fixed.** Checkerboard toggle storms and nested-shell edits benchmarked on both engines against the oracle; door-cycle and idle run both engines; per-tier localized-edit visit/ns/allocation percentiles added — including the honest result that the frontier engine wins small-room single-cell edits, now recorded in D3 | `pathologicalShapeCosts`, `tierEditPercentiles`, updated evidence and D3 |
