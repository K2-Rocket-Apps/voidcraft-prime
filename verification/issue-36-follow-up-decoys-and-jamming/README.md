# Issue #36 follow-up — the three things ADR-0040 wrote down as undone

Evidence for the remainder of [Issue #36](https://github.com/CrazyMan28/voidcraft-prime/issues/36),
accepted as
[ADR-0041](../../docs/decisions/0041-decoys-in-the-contact-stream-and-per-observer-jamming.md).
Also closes [#144](https://github.com/CrazyMan28/voidcraft-prime/issues/144) and
[#145](https://github.com/CrazyMan28/voidcraft-prime/issues/145).

## What was outstanding, and what closed it

ADR-0040 shipped and named three things it had not done. All three are done.

| Left undone | Closed by |
|---|---|
| "A decoy is created, bounded, counter-detected, stored, expired and inspectable server-side, **and it moves nobody's belief**" | `DecoyContactMerge` merges live projections into the fooled seat's ordinary contact stream |
| "Barrage degradation does not fall off with range or respect the emitter's arc" | `SpoofOverlay` keyed by `(observer, target)`, strength taken from the landed permille |
| "No Minecraft block is registered for either emitter type" | `EwarRegistrations` plus `EwarDiscoveryRules`, so a placed block becomes a component |

Two of the three rested on a claim that was false, which is recorded in ADR-0041's context rather
than quietly worked around: D5 justified shipping no block by saying no gameplay component type in
the repository had one, and `voidcraft:power_conduit` and `voidcraft:emergency_cable` both do.

## The acceptance criterion this finally meets

> Spoof hooks create clearly modeled observer projections with bounded lifetime/confidence and
> cannot mutate truth or bypass hit validation.

| Half | Evidence |
|---|---|
| Created, bounded, counter-detected | `SpoofProjectionStoreTest`, `DecoyLauncherTest` (unchanged from #36) |
| **Believed by the seat it was aimed at** | `DecoyContactMergeTest.theDecoyBecomesAContact`, and `withoutTheMergeNobodyBelievesAnything`, which pins the gap that used to exist |
| Indistinguishable from a real contact | `itLooksLikeARealShallowTrack`, `itCarriesTheFieldsItsTierGrants`, `theTokenIsDrawnFromTheOrdinarySequence` |
| Bounded lifetime, and leaves like a real track | `anExpiredDecoyDecaysRatherThanVanishing` |
| Cannot reach a seat that was never fooled | `aDecoyIsNeverShared`, which also asserts the real contact *was* shared so the test is not vacuous |
| Cannot mutate truth | `theKeyIsReserved`, `theKeyIsNeverTheEmitters`, `aProjectionCannotWearARealHullsKey` |
| **Cannot bypass hit validation** | `ProjectileSystemTest.aRoundFollowsADecoyAndHitsNothing` — the round steers at the decoy and authors no damage |

The safety argument changed shape and the record says so. ADR-0040 D3 argued a decoy could never be
a missile's target because a `TargetRef` names a `ShipKey` and a projection had none. That was a
real guarantee and it also made a decoy something nobody could see or waste a round on. A decoy now
wears a reserved key so it *can* be locked and fired at, and what makes that safe is that a round
damages whatever hull occupies the space it reaches rather than whatever it was aimed at.

## Commands run, and what they reported

Every command below ran from the repository root **with dependency verification on and no override
flag**, which had not been possible in this container for two issues.

| Command | Result |
|---|---|
| `./gradlew build` | **BUILD SUCCESSFUL** |
| `./gradlew checkFormat` | **BUILD SUCCESSFUL** — `findings: 0` |
| `./gradlew checkArchitectureSources` | **BUILD SUCCESSFUL** — `violations: 0` |
| `./gradlew checkArchitectureBytecode` | **BUILD SUCCESSFUL** — `violations: 0` |
| `./gradlew verifySelectedPins` | **BUILD SUCCESSFUL** |
| `./gradlew verifyClientOnlyPackaging` | **BUILD SUCCESSFUL** |
| `./gradlew checkLifecycleEvidence` | **BUILD SUCCESSFUL** |
| `./gradlew checkForceEvidence` | **BUILD SUCCESSFUL** |

The JDK is Temurin 17, matching the `actions/setup-java` pin in `ci.yml`. This container had to
reinstall it, so every command carries
`-Porg.gradle.java.installations.paths=/opt/jdk17`; nothing else about the invocation differs.

**Not run, and why.** `scripts/dedicated-server-smoke.sh` and `scripts/client-smoke.sh` boot a real
Minecraft server and client, which this container cannot do. They run on CI, and the client smoke is
the only gate that catches a missing texture, so the two new PNGs are verified there rather than
here. `scripts/gate-failure-experiments.sh` is broken on `main` for an unrelated reason recorded as
Issue #142.

## Tests proven to be able to fail

A test that cannot fail is worse than no test, because it reads like coverage. Each headline claim
was checked by seeding the defect it is supposed to catch.

| Claim | Seeded defect | Result |
|---|---|---|
| The inspector refuses a replayed tick | Restored `if (window.tick != now.tick())` | **Exactly 5 tests fail**, and nothing else |
| The asset gate covers the new blocks | Deleted `blockstates/jammer_array.json` | Gate fails naming that exact file |
| Barrage falls off with range | Would need source strength back; the test compares caps at 100 m and 2000 m and they differ, which under the old code they could not |
| The cap discloses only the band | Sweep widened to 70 healths x 5 separations, with an added assertion that over 100 combinations produced an effect | Bound holds and is not vacuous |

## Issue #144 — the one that was quietly breaking releases

Detailed separately in [`../issue-144-fabric-pins/README.md`](../issue-144-fabric-pins/README.md).
In short: 55 `net.fabricmc.fabric-api` artifacts no longer matched their pinned sha256, Release had
been failing on `main` on every merge since 2026-09-16, and CI stayed green because it runs on a
runner whose Gradle cache predated the drift. It was treated as a supply-chain event first: no
version changed, 517 of 572 artifacts still matched, every POM matched, and 39 of the 40 drifted
runtime jars are **byte-identical, class for class**, to the copies bundled inside the umbrella
`fabric-api` jar that still verifies against its original pin. A benign upstream republish. Only the
checksums moved.

## Issue #145 — a rate limit that held only for polite callers

`PermissionedKnowledgeInspector` reset its per-principal read budget on *any* tick change rather
than only a later one, so a caller choosing its own `TickStamp` reopened an exhausted window by
naming an earlier tick. Forty alternating reads against a budget of one per tick were all admitted.
Five sibling inspectors already refused a replay; this was the sixth, and it is the one reader that
bypasses a projection and names the target ship.

Two deviations from what the issue asked for, both recorded rather than silently taken:

- **No distinct refusal reason.** `KnowledgeRefusal` is in `voidcraft-contract`'s
  `ContactQueryResponse`, so a new constant would widen a network contract to describe a condition
  only a server console can reach, and would cut against that enum's rule that every reason is
  uninformative. `RATE_LIMITED` is in any case exactly what a replayed tick is.
- **No audit entry for a refused replay.** Both audit records document that an entry is what
  actually left the server, and their counts describe a disclosure. An entry for a refusal would
  claim one that never happened.

`PermissionedInspectorRateWindowTest` reads every `Permissioned*Inspector` in the module and requires
the comparison, so a seventh written from the wrong sibling fails rather than becoming the new hole.

## What two independent reviews found

Two reviewers ran with deliberately different briefs, confidentiality and abuse against correctness
and integration. Between them they found sixteen defects, two of which broke the headline claim
outright. All are fixed, each with a regression test named for the defect it closes.

| Finding | Fix |
|---|---|
| A decoy's confidence was pinned to a tuning constant of 350, a value no honest contact can report at any tier or age, so one integer comparison on the wire found every decoy in a plot | A decoy carries a signal; its tier and confidence come from `ScanProgression`, the same function every real return uses |
| A decoy re-observed at a fixed tier reported "scan complete, still a bare detection" forever, which no real contact does — visible on the stock console with no modified client | It classifies like a faint real contact, and the tuned signal sits below the analysis floor so it can never be analysed |
| At 350 confidence a decoy could never clear the 420 acquire threshold, so "a round follows a decoy" was reachable only through a hand-supplied stub | At the classified tier a decoy solves to 700 and is genuinely lockable, asserted through the real `TargetSolutionService` |
| Per-emitter banded jamming caps stepped at a separation that is a monotone function of the jammer's health, so bisecting the boundary recovered a `DEEP` role-gated field at `BASIC`; seven healths gave seven boundaries thirty metres apart | The cap carries the aggregate suite band the observer's own projection already reports |
| Decoy **contacts** were bounded by nothing: four hulls filled a patrol seat's whole twenty-contact budget with sixteen decoys against a projection cap of six | The merge caps decoy tracks at the same per-observer bound, dropping the oldest |
| A placed jammer array could not jam anything at its own altitude, because the rule's upward boresight put a level hull on the edge of a 180 degree cone | Barrage takes any base cone to a full sphere, which is what that mode always claimed to be |
| A destroyed jammer kept having its decoys re-merged for fifteen seconds, and a merge refreshes a track rather than ageing it, so a dead ship held a live plotted contact | `SpoofProjectionStore.forgetEmitter`, wired into the same lifecycle listener that already released locks |
| A decoy was filed with `Observation.genuine`, so ADR-0031 D16's audited inspector called the strongest deception the system makes an honest return | The observation records the deception |
| A decoy was persisted while its projection was not, so after a restart the store reissued the same reserved key and refreshed the stale record instead of acquiring | Decoys are not saved |
| The expiry guard in the merge had no test: the test emptied the store first, so deleting the guard broke nothing | The test leaves the projection in the store, as production does |
| No gate caught a missing block texture, and `client-smoke.sh` is in no CI workflow | The asset gate resolves every `voidcraft:` texture a model names |
| Deleting one of two `registerBlock` calls left every test green and one block unplaceable | The registration body is asserted |
| The field and the overlay still diverged with two jammers; the test that pinned agreement installed one | Reading the aggregate fixes it, and a two-jammer test pins it |
| A `solve` after a `measure` in the same tick was silently invisible to both consumers | A solve invalidates the measurement |
| The repinned checksums claimed "bytecode verified unchanged" on fifteen sources jars, which carry none | The two attestations are distinct |
| `KnowledgeLedger.reseat` drops a contact set so intelligence cannot be laundered into a role that never earned it, but leaves the projections behind it | **Not fixed.** `reseat` has no production caller; the live path is `SensorObserverSync.retire`, which does release projections. Recorded here rather than closed, because fixing it means giving the ledger a dependency on the spoof store |

One reviewer's claim that the overlay only degrades a victim's reading of the jamming hull, while the
field says the whole suite is noisy, is correct and is **not** closed here. The scope mismatch
predates this work — the overlay was always keyed by the target — and narrowing or widening it is a
gameplay decision rather than a defect fix.

## What this deliberately did not do

- **Contacts are still keyed by `ShipKey`, not by `ContactToken`.** Re-keying is the structurally
  honest answer — a contact is a track, and a crew may hold two tracks it believes are different
  ships — and it rewrites the ledger, both projectors, the delta protocol, the lock registry and the
  targeting join. The reserved band gets the same behaviour from a diff a reviewer can hold in their
  head. Recorded in ADR-0041's rejected options rather than left implicit.
- **Emitter blocks have no facing.** Both are plain cubes discovered pointing up, like every other
  discovery rule here. It matters more for an emitter than for a conduit, because an arc is measured
  off the boresight, and it is the blocks epic's to give them.
- **Textures are placeholders.** 16x16 flat-colour PNGs at 104 and 113 bytes, matching what Issue
  #126 committed for the repair blocks. They are not art.
- **Balance is still not final.** Every threshold and multiplier remains a tuning record with an
  asserted invariant.
