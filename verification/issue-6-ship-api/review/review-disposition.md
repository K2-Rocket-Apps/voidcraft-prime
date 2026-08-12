# Issue #6 review disposition

Every finding from every archived review, and what happened to it. ADR-0002
Decision D8 requires a record to name its reviewers and the options it rejected;
this file is where a reader checks that a finding was answered rather than
absorbed.

| Review | Reviewer | Revision reviewed | Verdict |
|---|---|---|---|
| [A](independent-review-a.md) | Claude Opus 5, separate context | commit `0c4d60c` | **BLOCKERS** — 5 blocking, 8 major, 11 minor |
| [B](independent-review-b.md) | Claude Fable 5, separate context | commit `0c4d60c` | **APPROVED WITH FINDINGS** — 1 blocking, 4 major, 7 minor |
| C | GPT-5.6-Sol (Codex), max effort | — | **NOT RUN, AND NOT REQUIRED.** Dispatched, but the Codex account was over its usage limit. The owner's standing bar, set 2026-08-12, is that independent review by a separate context is sufficient — same model family included — when it finds real issues that are fixed and re-verified by execution. Cross-model review happens on request |

Between them, A and B ran eleven mutations and reported which survived. Every
survivor became a finding, and every fix was re-run against the mutation that
found it. That is the standard the rest of this table is judged by.

**Review B is recorded as a second independent review, not as the cross-model
one.** It is a different Claude model in a separate context. Under the owner's
standing bar that is sufficient; it is simply not the thing ADR-0002 D8's text
calls cross-model, and the two are kept distinct in the record because relabelling
costs nothing to avoid.

B found the blocker A missed, and A found four blockers B did not look for. Their
briefs were deliberately different, and the overlap they did have — the scale
coverage gap — both found independently. That two same-family reviewers with
different briefs found disjoint sets of real defects is the evidence the standing
bar rests on.

## Blocking findings

| # | Finding | Disposition |
|---|---|---|
| B1 | `ARCHITECTURE_PLAN.md` said Issue #6 "accepted" ADR-0006 while the record itself says `Proposed` — the same mistake ADR-0002 revision 2 made | **Fixed.** The plan now says "proposed" and carries a paragraph naming the outstanding cross-model review. `VISION.md` already said Proposed and now also names it |
| B2 | No consumer could obtain a ship's block extent, so the index build ADR-0002 gates `DISCOVERED -> ACTIVE` on could not be expressed — and ADR-0005 O4 shows a rehydrated ship has no events to accumulate from | **Fixed.** `ShipBlockPort.extentOf` added, with a scenario that walks the extent in `maxSampleRegionCells()`-sized pieces, one that shows it survives a save and restart, and one that shows it is refused for a superseded handle. Added to the capability matrix and to D5 |
| B3 | `ShipKinematics` carried only the backend's `physTickIndex`, so a snapshot could not be placed on the server's timeline; the record's own inventory row promised a stamp the engine does not supply; `SNAPSHOT_STALE` was unreachable and `StateVersion` had zero references | **Fixed.** `TickStamp sourceTick` added to `ShipKinematics` and documented as the tick whose committed state produced the actuator frame the observation was integrated under. `SNAPSHOT_STALE` deleted. `StateVersion` deleted; D10's contrast is now made in prose against the journal versions ADR-0002 D6 will define |
| B4 | `ShipApiSurfaceTest`'s signature closure walked erased types, so it never saw `BodyOffset` or any `ShipResult<T>` payload. Declaring `CoordinateSpace.BODY` client-only broke nothing, and `ShipResult<SomeEngineType>` would have passed the engine-leak check | **Fixed and verified by mutation.** The closure now walks generic type arguments, wildcard and type-variable bounds, sealed permitted subtypes, and the methods of Voidcraft types, deduplicating on `Type`. The reviewer's own mutation now fails. Fixing it surfaced two further defects in the closure itself — non-termination on `E extends Enum<E>`, and enum `values()` arrays reported as foreign packages — both fixed |
| B5 | The committed evidence file was a truncated run that stopped at the header of experiment 6, and two files the README advertised were not in the commit | **Fixed.** The truncation was self-inflicted: a concurrent `./gradlew clean` deleted the script's own report directory mid-run. Re-run in isolation, all twelve experiments pass with `EXIT=0`, and `environment.txt` and `module-test-report.txt` are committed |

## Major findings

| # | Finding | Disposition |
|---|---|---|
| M1 | "The scaling arithmetic is golden-tested" was false for three of the four scale-bearing conversions; deleting the scale factor from `toModel`, `toBody`, and `fromBody` left the whole suite passing | **Fixed and verified by mutation.** All four are now tested at scales 1.0, 2.0, 0.5, and 8.0, against absolute expected values rather than only round trips. Twelve cases fail under the reviewer's mutation. D3's sentence is narrowed, and the open question the reviewer raised — whether a velocity would need scaling under a non-unit scale — is now recorded as open rather than implied settled |
| M2 | Speculative surface: `StateVersion`, `SNAPSHOT_STALE`, `DIMENSION_MISMATCH`, `CAPABILITY_UNAVAILABLE` had no producing operation; `ControlVersion` was called per-ship but carried no ship | **Mostly accepted.** All four deleted. Every remaining code now names its producing operations in both the enum and D9, and the whole taxonomy is pinned by a test, so adding an unproducible code is a deliberate edit. `ControlVersion`'s wording is corrected, and its lack of a ship is now stated as a decision: it must survive an epoch bump and a restart, so binding it to a handle would kill it with the incarnation. **Partially rejected:** `PhysicsResultRejection` stays. It is ADR-0002 D3's R1–R7 verbatim, the record maps each rule id, and the consumer is the tick driver's P1 — an issue away, not absent |
| M3 | `ShipLifecycleState.commandRefusal()` returned null, contradicting "there are no nullable returns in the Ship API", on the path a caller takes to ask why a ship is unreachable | **Fixed.** Returns `Optional<FaultCode>`; a test asserts every state except `ACTIVE` names a reason |
| M4 | D9 claimed wrong-thread and wrong-phase calls throw, but nothing checks either | **Fixed by narrowing the claim.** D9 now states plainly which part is enforced (the frame version, demonstrated) and which is declaration only, and names Issue #7 as the owner of a decorator that would enforce it |
| M5 | Several tests restated declarations, threw and caught their own exception, or asserted a counter the test itself had set | **Fixed.** `staleFaultsAreTransient`, `retryability`, `everyCodeDeclaresAClass`, and `contractViolationIsAnException` are replaced by the pinned taxonomy, a retryability sweep over every code, and a structural check. The result ring in the fixture is now genuinely bounded, so the drop count is produced by capacity and the test asserts *which* frame was dropped. `assertSame` on `ShipKey` is now `assertEquals`, so an implementation rebuilding an equal key from persistence passes |
| M6 | The "reconnect" sequence the issue asks for was a string lint over enum names and an idle-ship assertion | **Fixed by doing both halves honestly.** The nested class is renamed to what it actually covers, and a real sequence was added: an actor leaves and returns, moving the proximity verdict `NOT_PRESENT -> WITHIN -> NOT_PRESENT -> WITHIN` with no lifecycle transition and no change of handle. Session reconnect is stated as Issues #18 and #49's, because the Ship API has no session concept and inventing one would be inventing what D11 delegates |
| M7 | `SHIP_NOT_LOADED` was `TRANSIENT` and covered `MISSING` and `RETIRED`, so a caller following the taxonomy would retry a quarantined ship forever | **Fixed.** `SHIP_QUARANTINED` added as `DEGRADED` and returned for both states, with the reasoning recorded in D9 and in the enum |
| M8 | The `Wrench`-to-engine mapping rests on the backend computing torque about the centre of mass, which ADR-0001 explicitly did not measure | **Already fixed in the working tree at review time, now committed.** D7 and `Wrench`'s javadoc state the assumption, say what a wrong answer looks like — a ship that yaws when asked to translate — and assign confirming it to Issue #11 |

## Minor findings

| # | Finding | Disposition |
|---|---|---|
| 1 | "Each event names a region, never a ship" was false of `ShipStructureChange` | **Fixed.** Reworded to say what is true and why the region is the point |
| 2 | The suite table claimed composition testing that did not exist | **Fixed by adding the tests.** Block-to-model-to-world-to-model-to-block, across every cell of a plate, plus a case proving a corner is not a centre |
| 3 | "Every bridge payload is a record with no collection" checked one record | **Fixed.** The whole cross-thread payload graph is walked and asserted to contain no collection, map, iterable, or array |
| 4 | `BlockMutationPlan`'s duplicate-cell refusal was implemented but untested | **Fixed.** Tested, along with `affectedRegion` being the tight bounding box |
| 5 | `containingCell` threw a bare `ArithmeticException` outside D9's taxonomy | **Fixed.** Throws `IllegalArgumentException` naming the axis and the value; extremes of the index range are tested, as is `BlockCell.offset` overflow |
| 6 | `ShipEpoch` was called an incarnation counter but advances on every transition | **Fixed by correcting the name and the prose**, in D1 and in the type's own javadoc. What the contract needs is monotonicity, not incarnation counting |
| 7 | `ShipApiSurfaceTest` filtered out any class name containing `$`, so a nested port would escape every invariant | **Fixed.** Nested types are discovered |
| 8 | `ShipStatePort` carried no `@CalledIn`, so it was legal in P0 while its javadoc claimed the P1 view | **Fixed.** Annotated P2 through P10, with the reason stated: P0 runs before ingest and P1 is the phase that fixes the view |
| 9 | `VISION.md` moved the project to Phase 2 on an unreviewed record | **Partially fixed.** The phase move stands because it lands with the merge, but the row now says ADR-0006 is Proposed with the cross-model review outstanding, and the next milestone names completing it |
| 10 | Empty Note cell in the `ARCHITECTURE_PLAN.md` mapping table | **Fixed** |
| 11 | ADR-0005 O4's consequence — no observed server-side unload trigger on 2.4.11 — was quoted in Context but never carried into the lifecycle text | **Fixed.** D9's lifecycle section now states that `ACTIVE -> QUIESCING -> SUSPENDED` is specified and testable but not expected to fire on the qualified release, and that the disappearance ADR-0005 did observe was client-side and belongs to Issue #49 |
| — | ADR-0002 D5 still says the operator surface "is Issue #6's Ship API contract" with nothing redirecting a reader | **Fixed.** D11 now states which half of that bullet it supersedes and which half stands |

## Review B — blocking

| # | Finding | Disposition |
|---|---|---|
| B-B1 | D3's scale refusal was enforced in `frameOf` alone, so `kinematicsOf(ship).frame()` handed back the identical frame it refused — and deleting the refusal outright left all 119 tests green. The rule that exists to prevent invisible wrong hit mapping was itself invisible | **Fixed structurally and verified by mutation.** `ShipKinematics` now refuses a non-unit-scale frame at construction, so the physics view cannot carry one; `kinematicsOf` refuses with the same code as `frameOf`; and the `FATAL_FOR_SHIP` class quarantines the ship as `MISSING`, which is what contains it in `ShipLocatorPort`, whose methods have no fault channel. A scenario drives a scale-2 ship through every state-reading port, quarantines it, and watches it leave the locator. B's mutation now fails |

## Review B — major

| # | Finding | Disposition |
|---|---|---|
| B-M-A | The anchored-transform claim was asserted rather than tested, and its stated magnitude was wrong by about five orders — micrometre-versus-millimetre against a measured 1.8e-9 versus 4.8e-9 m. The golden test cited for it used a zero model anchor, which makes the two formulations bit-identical and so incapable of distinguishing them | **Fixed, using B's measurements.** D3 and `ShipFrame`'s javadoc carry the measured table and the corrected magnitude, and say the advantage comes from a large *model* anchor rather than a large world one. Two new golden tests: one comparing against an explicit stored-translation reference at a large model anchor, and one pinning the bit-identical case so the reason the old test proved nothing stays visible. `ModelPoint`'s "model coordinates are small" claim is corrected — what is small is the difference from the anchor |
| B-M-B | `toModel` and `toBody` survived scale mutations | **Already fixed** in response to review A's M1, and independently confirmed here. Both mutations now fail |
| B-M-C | The fixture's centre of mass equalled its model anchor, so the COM-versus-anchor distinction D2 is proudest of was untestable in the scenarios meant to demonstrate it | **Fixed.** The centre of mass moves to (8, 6.5, 8) against an anchor of (8, 8, 8) — offset on an axis *not* parallel to the thrust the scenarios apply, since a parallel offset crosses to the same torque and would have been just as untestable. A new test asserts an arm taken from the anchor understates the pitching moment, and asserts the two points do not coincide so the test cannot silently stop proving anything |
| B-M-D | Two wrench semantics were unnamed: a world-fixed force rotates with the ship across the zero-order hold, and the delivered torque is about a centre of mass that lags the engine's by a bridge round trip after a P8 mass change | **Fixed.** Both are named in D7 with their error terms, assigned to Issues #11, #12, and #13, and framed as consequences of holding one wrench for a tick rather than as defects |

## Review B — minor

| # | Finding | Disposition |
|---|---|---|
| B-1 | `Rotation.ofAxisAngle` silently returned the identity for an axis whose length overflows to infinity — a quiet wrong answer where everything else in the API throws | **Fixed.** Refuses a non-finite axis length with a message naming the components; the zero-length message now names them too |
| B-2 | `containingCell` and `BlockCell.offset` threw bare `ArithmeticException` | **Fixed.** Both throw `IllegalArgumentException` with a message, matching the rest of the API |
| B-3 | `ShipFrame` accepts `scale = Double.MIN_VALUE` and then explodes confusingly inside `toModel` | **Contained rather than separately fixed.** B-B1's containment refuses any non-unit scale before a conversion runs. A denormal scale is refused by the same rule that refuses 2.0 |
| B-4 | `BodyOffset` reaches no port signature, and its javadoc overstates how long an offset stays meaningful | **Fixed as documentation.** Kept, because BODY is the space Valkyrien Skies' own transform is anchored in and the adapter needs a name for it; both D2 and the type now say plainly that no port takes or returns one and that an offset is only meaningful relative to the frame that produced it — B's point about a release re-anchoring `positionInModel` is exactly right |
| B-5 | `vectorRoundTrip` used a pure +Y vector under a +Y rotation, a fixed point of that rotation, and walked past B's broken-`unrotate` mutation | **Fixed.** Off-axis vector, all three components asserted, plus a test that the rotation moves the vector at all so the round trip means something |
| B-6 | A result frame for an incarnation that has never had an actuator frame published cannot be represented; free-fall before the first P10 needed a stated convention | **Fixed by stating it.** `kinematicsOf` documents that it reports `PHYSICS_VIEW_UNAVAILABLE` until phase P10 has run once for the incarnation, because a result frame echoes a frame version and there is nothing yet to echo |
| B-7 | "MODEL and BODY share axes; **only** their origins differ" is untrue at non-unit scale, where they also differ in unit length | **Fixed.** The heading and the text drop "only" and name the scale difference, pointing at the refusal that contains it |

## Review B — delta verification at `c669f14`

Review B was asked to verify only the two deltas it named, by execution, and did.
Its verdict on the coordinate and physics scope moved to **APPROVED**.

| Delta | B's verdict |
|---|---|
| B-B1 closed? | **Closed at the value level.** B audited every path a `ShipFrame` can leave the domain surface: it escapes only through `frameOf`, which refuses, and inside `ShipKinematics`, whose constructor refuses structurally and whose port refuses with the fault before construction. No other port or event type carries a frame |
| M8 pinned? | **Confirmed twice, independently.** Deleting all three checks fails two tests; deleting only the two port checks while keeping the constructor still fails one. Neither test rides on the other's check |
| M-C real? | **Verified by hand and by mutation.** τ about the centre of mass is (−40000, 10000, 0) against (−10000, 10000, 0) from the anchor — a 30 kN·m difference — and taking the arm from the anchor now fails the test |

It raised two residuals in the process, both acted on:

| Residual | Disposition |
|---|---|
| Pre-quarantine, `shipManagingChunkAt` still answers for a scaled `ACTIVE` ship: the locator converts internally and has no fault channel. No frame value escapes and the follow-up refuses, but the window is real | **Recorded as a protocol obligation.** D3 now states that Issue #7's adapter must report the scale fault during phase P0's reconciliation, so the quarantine lands before any phase queries the locator — a ship must not be observed `ACTIVE` at scale for a whole tick. Added to Issue #7's inherited obligations |
| `thrusterPlacementBecomesAWrench` asserted only `torque.length() > 0`, which passes for an arm taken from the body anchor — so the scenario demonstrating wrench composition could not catch the bug in the composition it demonstrates | **Fixed.** The scenario pins the exact torque components |

## Findings the reviewer raised and this record does not change

- **`PhysicsResultRejection` referenced only by its own test** (part of M2). Kept.
  It is ADR-0002 Decision D3's seven rejection rules with their rule ids carried
  on the constants, so a metric, a trace, and the decision record can be read
  against one another. Its consumer is the tick driver's phase P1, which is Issue
  #7's. Deleting a contract because the issue that consumes it has not landed yet
  would invert the point of specifying an API ahead of its adapters.
- **`IDENTITY_COLLISION`, `ADAPTER_CONTRACT_BROKEN`, `REGION_NOT_RESIDENT`, and
  `CAPABILITY_UNAVAILABLE` are declared but not produced by the test double** (also
  M2). Three are kept and one is deleted. The three kept are raised by an adapter
  and now name the operations that raise them; a specification's fault codes are
  the contract an adapter must implement, and requiring the in-test double to
  produce each would require the specification to implement itself.
  `CAPABILITY_UNAVAILABLE` had no such operation and is deleted.
