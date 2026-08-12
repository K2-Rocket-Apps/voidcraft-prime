# Issue #6 review disposition

Every finding from every archived review, and what happened to it. ADR-0002
Decision D8 requires a record to name its reviewers and the options it rejected;
this file is where a reader checks that a finding was answered rather than
absorbed.

| Review | Reviewer | Revision reviewed | Verdict |
|---|---|---|---|
| [A](independent-review-a.md) | Claude Opus 5, separate context | commit `0c4d60c` | **BLOCKERS** — 5 blocking, 8 major, 11 minor |
| B | GPT-5.6-Sol (Codex), max effort | — | **NOT RUN.** The Codex account was over its usage limit at dispatch and reports a reset date of 2026-08-17. This is the `review:cross-model` review ADR-0002 D8 requires, and it is outstanding. ADR-0006 stays `Proposed` until it is archived here |

Review A demonstrated two of its five blockers by mutation rather than by
argument, and both mutations were re-run after the fix. That is the standard the
rest of this table is judged by.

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
