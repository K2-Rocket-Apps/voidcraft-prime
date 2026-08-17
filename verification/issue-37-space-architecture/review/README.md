# Issue #37 — independent review record

AGENTS.md sets the bar: *"Independent review by a separate agent context is the
review bar, and it is met by the same model family. It counts when the reviewer
actually found issues and those issues were fixed and re-verified by execution —
a review that ran and found nothing is not evidence, and neither is a fix nobody
re-ran. Give concurrent reviewers deliberately different briefs."*

## What happened

Two reviewers ran concurrently in separate agent contexts, on the same commit
(`817c931`), with deliberately disjoint briefs:

| Reviewer | Brief |
|---|---|
| **A — correctness** | Hunt for defects. Overflow, truncation, sign errors, boundary conditions, state-machine and bookkeeping bugs in the transition pipeline and sector activity, the registry load loop, codec decoding. Explicitly told *not* to review documentation, naming, or test organisation, and to reproduce each finding by execution before reporting it. |
| **B — architecture and claims** | Judge whether the work satisfies the issue and the repository's invariants, and **whether its claims are true**. Cross-check every number and every "this test proves X" against the test that supposedly backs it. Explicitly told *not* to hunt arithmetic bugs. |

Both are the same model family as the author. **Cross-model review did not
happen.** AGENTS.md records that it is not required unless the repository owner
asks for it, including on an issue labelled `review:cross-model`, and this issue
carries that label. Saying so is the requirement; relabelling a same-family
review as cross-model to close a checklist item is what AGENTS.md forbids.

The split worked the way Issue #6's did: the two reviewers found **disjoint**
defect sets. Reviewer A found no false claims; reviewer B found no arithmetic
bugs. Neither found what the other found.

## Findings, and what was done

### Reviewer A — correctness

| # | Finding | Disposition |
|---|---|---|
| 1 | `SpaceTransitionPipeline.restore` reserved unconditionally, so a retried load took two reservations and recovery gave one back — the destination stayed non-empty, therefore active, therefore ticketed, for the life of the process | **Fixed.** `restore` is now idempotent via `putIfAbsent`. `SpaceTransitionPipelineTest.Recovery.restoreTwice` asserts one reservation and that the sector deactivates |
| 2 | The unsettled index was keyed by `ShipKey`, so a second in-flight transition for one hull silently overwrote the first — unreachable from `recover()` and `unsettled()`, reservation leaked, next save omitted a live record. Reachable from a persisted file, which the codec does not validate | **Fixed.** Keyed by `TransitionId`; `prepare`'s in-progress check scans it. `restoreTwoForOneShip` asserts both survive restore and recovery |
| 3 | `commit` never re-checked that the hull was still loaded, so a hull destroyed between prepare and commit was relocated and re-inserted into the activity record, pinning its destination active with nothing left to remove it | **Fixed.** `commit` refuses with `SHIP_NOT_LOADED` and leaves the transition prepared. `commitAfterUnload` asserts the port was never called and that recovery frees the reservation |
| 4 | `SkyProjector` coalesced on `(revision, bucket)` only, so an observer that crossed five sectors mid-bucket kept the old sky for up to a full refresh interval, and a narrowed radius got silence | **Fixed.** The key now includes the observer's sector and the radius. `movingObserverIsNotStale` and `radiusChangeIsNotStale` |
| 5 | `roundHalfAwayFromZero` was `(long) (value + copySign(0.5, value))` — the defect `Math.round` was fixed for in Java 7. `0.49999999999999994` rounded to 1, reachable through `celestialPointOf` at scale 1 | **Fixed.** Rounds the magnitude with `Math.round` and restores the sign; refuses non-finite input. `roundingDoesNotAddAHalf`, `roundingRefusesNonFinite`, `inverseDoesNotAddAHalf` |
| 6 | `RegistryLoadReport` never mentioned a refused *system*, so a system over the cap vanished with its bodies and the next save wrote neither | **Fixed.** `refusedSystems` added and populated. `refusedSystemIsReported` |
| 7 | `validate` checked `REGISTRY_FULL` before the parent reference, so a dangling reference was quarantined as a capacity problem and raising the cap would not have fixed it | **Fixed.** Reference checks run first. `referenceBeatsCapacity` |
| 8 | The server-wide active-sector cap was enforced only in `reserve` — reachable only from a transition, which cannot commit on the qualified engine — and a breach was reported nowhere | **Fixed.** `SectorTickResult.overSectorBudget`. `serverBudgetOverrunIsVisible` |
| 9 | `SpaceSnapshot`'s two layout fields were written, read back, and compared to nothing | **Fixed.** `requireLayout` refuses a mismatch; called on every load path in the tests. `layoutMismatchRefused` |
| 10 | `SectorLayout`'s envelope check could be bypassed by `long` overflow, admitting a layout that hands out sector centres near −9.2e18 | **Fixed.** `Math.multiplyExact`/`addExact`. `overflowingEnvelopeRefused` |
| 11a | `SectorActivity.tick` reports a sector in `deactivated` that was never reported in `activated`, when both happen inside one window | **Accepted, not fixed.** Real, and only observable with a zero grace period; the pairing a consumer would do is not something any consumer does yet. Recorded here rather than fixed speculatively |
| 11b | `SpaceCodec.readCount`'s 1,000,000 cap allowed an 8 MB allocation from a 28-byte file | **Fixed.** Cap is 65,536. `lengthCapIsTight` |
| 11c | `SystemDescriptor`'s "the quantum is `metresPerWorldMetre` metres" overstates the resolution at large scale factors, where it is `metresPerWorldMetre × ulp(worldCoord)` | **Accepted, not fixed.** True. The javadoc's claim is right at the scales the standard system uses and wrong at the extreme; left as a known imprecision rather than adding a second number nothing consumes |
| 11d | `decode`'s `catch (IllegalArgumentException)` would re-wrap a specific `CorruptSpaceDataException` message if that class ever gained an `IllegalArgumentException` supertype | **Noted.** Latent, not current |

Reviewer A additionally verified and reported *no* defect in: the half-open
sector boundaries on both signs and at both envelope edges, `reserve` at exactly
the cap, dormancy at exactly the grace tick, the per-tick memo across negative
ticks and mid-tick mutation, `boundsRefusal`'s deep-chain walk, and
`encodeVersionOne`'s truncation.

### Reviewer B — architecture and claims

| # | Finding | Disposition |
|---|---|---|
| A1 | The published `meanMicros=43` interest figure did not reproduce — four runs of the harness gave 89–210 µs — so the "140 µs before the index, 43 µs after" story could not be drawn from it. No warmup, one un-repeated mean, no percentiles, no assertion, and all 200 bulk systems piled into one sector so the index removed 200 misses on a single key rather than a realistic scan | **Fixed.** The harness warms up, samples per call, and reports min/p50/p95/max; the bulk systems are spread across many sectors. The before/after number is gone from ADR-0025 and the README, replaced by the current distribution and an explicit statement that nothing asserts it |
| A2 | The README cited `review/README.md` as evidence for the required independent review. The directory did not exist | **Fixed.** This file |
| A3 | `VISION.md` ticked #37 complete while ADR-0025 was `Proposed` and a criterion was admittedly unmet | **Fixed.** Unticked, and the ADR now states in its status line that it is not accepted and why |
| A4 | `SpaceFaultCode.UNKNOWN_OBSERVER` and `SpaceLod.SIMULATED` had no producer anywhere — the exact placeholder the ADR spends a paragraph forbidding. `SpaceFaultCode`'s javadoc claimed a test pinned the set; the test pinned only that each code had a fault class. `OUTSIDE_ENVELOPE`'s javadoc named a producer, `originOf`, that does not exist | **Fixed.** Both values deleted. The set is now pinned by name in `codeSetIsPinned`, `SpaceLod`'s in `noLevelMeansLoaded`. The `originOf` reference is corrected |
| A5 | "`ShipRelocationPort.unsupported()` is the live implementation … a real production implementation with a real producer" was asserted in three places; its only callers are two tests, and nothing outside these packages constructs any of this code | **Fixed.** Corrected in ADR-0025 D7, in `RELOCATION_UNSUPPORTED`'s javadoc, and in `VISION.md`. "Nothing is wired" is now an honest gap |
| A6 | `transitionAcrossSectorsAndRecovery`'s "the server dies here" comment was fiction — same live pipeline, no codec, no restore. And no test anywhere joined save to restore to recover | **Fixed.** Comment corrected. `SpacePersistenceTest.Restart.interruptedTransferRecovers` is a real chain: prepare, save through `FileSpaceStore`, load, `requireLayout`, restore into a fresh `SectorActivity` and pipeline, recover |
| A7 | The required experiment "unloaded destination" was mapped to a test that unloads the hull's *own* sector | **Fixed.** `transitionIntoADormantDestination` covers the actual case, and the README's mapping is corrected |
| A8 | Criterion 6 materially reduced: five `reposition` calls are not a flight, two `ActorKey`s are not two clients, and the prototype never touches `SkyProjector`, so "network behaviour" is untouched. The README's explicit "render and network behaviour are not measured" was credited as the honest half | **Fixed.** The test is renamed, its javadoc says what it is not, and ADR-0025 and VISION.md both record criterion 6 as partly met |
| A9 | "exactly half of `Long.MAX_VALUE` rounded down" — half is 4.611e18, not 4e18 | **Fixed.** "under half of `Long.MAX_VALUE` (4.611e18)" |
| A10 | "`noRegistryCoordinates` proves structurally that no registry position can reach a client" overstated a test that reflects over direct record components only | **Fixed.** The test now pins the exact component list, and the claim is scoped to what it checks |
| B1 | (Same root cause as A8 above; see reviewer A #8) | Fixed there |
| B2 | Quarantine held only a key and a fault, not the body — so the first save after a quarantining load deleted the body the design promises to keep | **Fixed.** `QuarantinedBody` holds the record; `quarantinedBodies()` exposes it; `quarantineHoldsTheBody` and `quarantinedBodiesRoundTrip` |
| B3 | (Same as reviewer A #9) | Fixed there |
| C1–C8 | Dead surface: `lodPolicy()`, `policy()`, `systemKeys()`, `interestSize()`, `CelestialOffset.ZERO`, `lengthSquaredMetres()`, `sectorCount()`, `SpaceResult.map`, an unreachable `placeShip` guard in `commit`, an unreachable `outcome == null` branch in `load`, a test-only `encodeVersionOne` in `src/main`, a test asserting two divisions of literals, a stale 7.5e6 javadoc, and refusals journalling empty sectors they knew | **Fixed.** All deleted or moved; `encodeVersionOne` moved into the test; refusals now carry the sectors they know |
| D1 | `CelestialProjection` carried a unit direction *and* a distance, and a client knows its own position — so the projection was a complete position list in polar form, making D6's "not enough to navigate by fiat" false | **Fixed.** The field is gone. `noRegistryCoordinates` pins the component list so it cannot come back unnoticed |
| D2 | `prepare` has no destination-authorisation seam; ADR D8's guarantee rested on a caller that does not exist | **Fixed as documentation.** D7 now names the seam and says who owns it; there is nothing to enforce until something calls `prepare` |
| D3 | `SpaceCodec` re-implements the CRC-32 and version framing for the fifth time | **Accepted, not fixed.** Sharing it is a refactor across five subsystems' file formats. Recorded as an honest gap |

## Re-verification

Every fix was re-verified by execution, not by inspection. After the fixes:

```
./gradlew build          # BUILD SUCCESSFUL — all suites, checkFormat,
                         # checkArchitectureSources, checkArchitectureBytecode,
                         # verifySelectedPins, checkLifecycleEvidence,
                         # checkForceEvidence
scripts/dedicated-server-smoke.sh    # PASS
scripts/client-smoke.sh              # PASS
scripts/gate-failure-experiments.sh  # PASS
```

The suites grew from 167 cases to 184 across the fixes, and 17 of the new cases
exist specifically because a reviewer found the defect they pin. Where a finding
was accepted but not fixed, the row above says so and why; nothing was quietly
dropped.
