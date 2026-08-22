# Independent review B — correctness, scope, and claim accuracy

**Brief.** Deliberately different from reviewer A's. Correctness of the state
machine and the deadline index, ledger edge cases, budget arithmetic, the
accuracy of every factual claim in the record and the evidence, dead code, and
whether the tests would actually catch the behaviour they name. Adversarial
disclosure was explicitly out of scope.

**Context.** Separate agent context, same model family. Reviewed
`claude/issue-34-s0pspp` at `44f738f`. The reviewer mutated production code to
test whether the suites would catch each break, and restored the tree afterwards.

## Findings and disposition

| # | Severity | Finding | Disposition |
|---|---|---|---|
| 1 | bug | `reseat` and `restore` replaced the observer's knowledge with a set whose version restarted at 0, and `ContactProjector.delta` short-circuits when the current version is no newer than the acknowledged one. Demonstrated: after a reseat the delta was empty, so a client was never told to drop a contact set it had already been shown. | **Fixed.** Both paths carry the version forward. `KnowledgeLedgerTest.reseatAdvancesTheVersion`, `KnowledgePersistenceTest.restoreCarriesTheVersion`. |
| 2 | bug | `restore` took a `KnowledgeBudget` and never enforced it: a Fleet snapshot restored into Patrol as 96 contacts against a cap of 20, and 12 deep against a cap of 3. | **Fixed.** The restore evicts by value to the live caps and sheds excess deep contacts to `BETTER`. `KnowledgePersistenceTest.restoreRespectsTheLiveBudget`. |
| 3 | bug | `rebased` clamped `lastObserved` at zero, so in the exact scenario relative ages exist for — a restart with a small tick counter — a 100-tick-old contact came back reporting an age of 3 and 976 permille confidence. | **Fixed.** A restore the current tick cannot express is refused rather than clamped. `KnowledgePersistenceTest.restoreAtAResetClockRefused`. |
| 4 | bug | `restore` permitted the role change `reseat` refuses, and never compared alliance. | **Fixed.** Same fix as reviewer A's finding 1. |
| 5 | bug (latent) | `unschedule` recomputed the deadline key instead of remembering it, so a contact written while its old deadline was already past orphaned an index entry and could come due twice. | **Fixed.** `ObserverKnowledge` remembers the key each contact was filed under. `KnowledgeLedgerTest.reobservationDoesNotOrphanAnIndexEntry`. |
| 6 | wrong claim | The evidence README said the re-measurement was "227 B and 337 B"; the real figures are 227 B at `BETTER` and 1,517 B at `DEEP`. | **Fixed** in the README. |
| 7 | wrong claim | The README cited a review record in an empty, untracked directory. | **Fixed.** This file and `independent-review-a.md` are that record. |
| 8 | wrong claim | `KnowledgePersister`'s javadoc claimed forgetting old contacts was what kept the restored set inside the tier cap. It did not. | **Fixed** — and the cap is now actually applied (finding 2). |
| 9 | wrong claim | `ObserverKnowledge`'s javadoc said "16,000 records a tick" at fleet scale; it is 6,144. | **Fixed.** |
| 10 | wrong claim | Both codecs' `MAXIMUM_CONTACTS` javadocs misstated their own arithmetic. | **Fixed** — both now describe the constant as format headroom, which is what it is, with the test that bounds it named. |
| 11 | wrong claim | `DecayPolicy` documented `forgetAfterTicks` as retention from loss rather than from the last observation, and claimed the confidence floor sat between stale and lost "by construction" when nothing enforced it. | **Fixed.** The wording is corrected, and the constructor now enforces the claim. `DecayPolicyTest.confidenceFloorIsEnforced`. |
| 12 | wrong claim | `SpoofOverlay.distort`'s javadoc said the return is marked spoofed "when anything changed"; it marks whenever an effect is in force. | **Fixed** — the javadoc now says why that is the right behaviour for a diagnostic. |
| 13 | test gap | Replacing `ObserverKnowledge.due` with a full sweep — the work `AGENTS.md` forbids — broke no test. Both tests that claimed to cover indexed ageing asserted on contacts *changed*, not contacts *examined*. | **Fixed.** `ObserverKnowledge.scheduledContacts()` and `due()` are asserted directly in `KnowledgeLedgerTest.ageingIsIndexedNotSwept`. |
| 14 | test gap | `assertEquals(List.of(), List.of())` — a no-op assertion. | **Fixed.** Deleted and replaced with an index-consistency assertion. |
| 15 | test gap | `DecayPolicyTest` used `\|\|` where it meant `&&`, so the assertion passed for almost any policy. | **Fixed**, and the property is now enforced by the constructor too. |
| 16 | test gap | `ContactLifecycleTest.tableIsClosed` asserted a value that can never be null. | **Fixed.** It now asserts that no transition lands in `UNDETECTED` or a dead end, and that `DROPPED` is the only terminal state. |
| 17 | test gap | The persistence tests did not exercise the paths where restore broke. | **Fixed** by the new cases for findings 1, 2, 3, and 4. |
| 18 | dead code | `KnowledgeRefusal.MALFORMED` and `Provenance.EMISSION_INFERRED` had no producer; `ContactCause.EVICTED` was named in the design but eviction bypassed the lifecycle. | **Fixed.** The two constants are removed, and eviction now goes through `ContactLifecycle`. `OCCLUSION` and `RANGE_LOSS` are kept — they are the declared state machine Issue #35 drives — and are now tested. |
| 19 | dead code | Twelve public methods with no caller and no test. | **Fixed.** `Confidence.raisedTo`, `ScanTier.deeper`, `FieldDisclosure.repeatable`, `ContactRecord.held`, `ContactEstimate.coasted`, `SharePolicy.atLeast`, `KnowledgeProjection.with`/`without`, `KnowledgeDelta.isEmpty`, and `ContactProjector.disclosedFields` are deleted. `SensorCapability.attainableTier` and `ObservationInput.withinEnvelope` are kept — they are the sensor contract this issue exists to declare — and now have `SensorCapabilityTest`. |
| 20 | dead code | Two unreachable refusal branches and one unreachable filter. | **Fixed.** The two lifecycle branches now throw `IllegalStateException` with a message naming the drift that would cause them; the persister's unreachable filter is gone. |
| 21 | dead code | `ContactProjector.discloses`' precision clause is unreachable for any constructible record, but the javadoc called it "the filter that is easy to miss". | **Fixed.** The javadoc now says it is a redundant second line and why it is kept; `KnowledgeLedgerTest.recordInvariantsAreEnforced` tests the record invariant that actually bites. |
| 22 | claim | ADR-0030 D14 described a payload-shape stage the gate does not perform. | **Fixed** — D14 now says the stage is discharged by `ContactQuery`'s constructor. |
| 23 | scope | Issue #34 §8 requires a replay experiment; nothing addressed it. | **Fixed in the record.** D14 now argues why a read-only, idempotent, rate-bounded channel needs no replay window, and what `acknowledgedVersion` is actually for. |
| 24 | nits | `heldTicks` truncated rather than saturating; the codecs bounded counts on decode but not encode; `reseat` reported an unknown observer before validating the identity; a `NONE` spoof cap was silently promoted to `BASIC`; `@CalledOn` was missing from two mutable game-thread classes; `MOTION_STATE` emitted a 2-bucket value under a 4-bucket constant. | **All fixed.** The `NONE` cap is now refused outright, and the motion scale is declared per row rather than assumed. |

## Acceptance-criteria verdicts at review time

The reviewer marked persistence/reconnect **not met** (findings 1–4), scheduling
and resync **partially met** (findings 1, 13), the threat model **partially met**
(the delta path after a permission change), and the independent-review experiment
**not evidenced** (finding 7). All four are addressed above; the criteria table in
the parent README reflects the post-fix state.

## What the reviewer checked and found clean

All four budget tiers satisfy their own constructor invariant, and the 5% shares,
observer counts, and interest-set maxima match ADR-0003 exactly. Every measured
number in the record reproduces except finding 6. Mutating `shedTo` to relabel
instead of drop fails `KnowledgeLedgerTest.tierProgressionAndDecay`; widening a
matrix row from 16 to 18 entries fails `KnowledgeBudgetCostTest.deepContactCost`.
Ledger edge cases are sound by construction: eviction cannot target the contact
being observed, a target cannot be held twice, `tick` is idempotent and safe far
in the future or backwards. `version` and `nextToken` use `Math.addExact`. The
diff touches only `sensor` packages, the record, the evidence, three plan
paragraphs, and one format-scan path.
