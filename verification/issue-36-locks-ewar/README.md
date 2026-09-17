# Issue #36 — Target locks, guidance quality, EWAR degradation, and bounded spoofing

Evidence for [Issue #36](https://github.com/CrazyMan28/voidcraft-prime/issues/36), accepted as
[ADR-0040](../../docs/decisions/0040-target-locks-guidance-quality-ewar-and-bounded-spoofing.md).

## What was built

ADR-0036 built guided weapons around a `LockQualityProvider` port and said what fed it was out of
scope. ADR-0039 fed it with real knowledge. Both named this issue as what comes next, and between
them they left three things undone that this issue closes.

| Piece | Where |
|---|---|
| Lock state machine, causes, tuning, pure progression math | `voidcraft-model/.../lock` |
| Lock records, registry, system, causal events | `voidcraft-domain/.../lock` |
| Electronic-warfare vocabulary, emitter maths, interference bands, spoof bounds | `voidcraft-model/.../ewar` |
| Emitter component types, codec, runtime heat, field, spoof projections | `voidcraft-domain/.../ewar` |
| Guidance by belief, and proportional turn degradation | `ProjectileMotionMath`, `ProjectileSystem` |
| Point defense reading a real track quality | `PointDefenseSystem` |
| Guidance quality from a lock, with a capped unlocked fallback | `KnowledgeLockQualityProvider` |
| Science's emitter control and Tactical's release | `EwarModeHandler`, `TargetReleaseHandler` |
| Lock and interference projection, codec, projector, console | `voidcraft-contract`, `voidcraft-replication`, `voidcraft-client` |
| Permissioned lock inspection | `voidcraft-diagnostics/.../lock` |

## Commands run, and what they reported

Every command below was run from the repository root on the branch this evidence was produced on,
with `--dependency-verification=off` for the reason given in the next section.

| Command | Result |
|---|---|
| `./gradlew build` | **BUILD SUCCESSFUL** — 3,171 tests, 0 failures, 0 errors across all ten source sets |
| `./gradlew checkFormat` | **BUILD SUCCESSFUL** — `findings: 0` |
| `./gradlew checkArchitectureSources` | **BUILD SUCCESSFUL** — `violations: 0` |
| `./gradlew checkArchitectureBytecode` | **BUILD SUCCESSFUL** — `violations: 0` |
| `./gradlew verifySelectedPins` | **BUILD SUCCESSFUL** |
| `./gradlew verifyClientOnlyPackaging` | **BUILD SUCCESSFUL** |
| `./gradlew checkLifecycleEvidence` | **BUILD SUCCESSFUL** |
| `./gradlew checkForceEvidence` | **BUILD SUCCESSFUL** |

Per-source-set counts from `build/.../test-results`: model 786, domain 1,189, contract 33,
application 65, persistence 171, replication 139, diagnostics 53, adapter-fake 185, build-tools 240,
root platform 310 — 3,171 total, 0 failures.

**Not run, and why.** `scripts/dedicated-server-smoke.sh`, `scripts/client-smoke.sh` and
`scripts/gate-failure-experiments.sh` were not run here. The first two boot a real Minecraft server
and client and need the pinned Fabric API artifacts this container cannot verify (below); the third
is currently broken on `main` for an unrelated reason recorded as Issue #142. They have to pass on
CI or the real runner, and nothing in this record claims otherwise.

## One environmental caveat, stated plainly

Every Gradle command in this record was run with `--dependency-verification=off`, because forty
`net.fabricmc.fabric-api` artifacts no longer match the sha256 pinned in
`gradle/verification-metadata.xml`. **An unmodified `origin/main` checkout fails identically in this
container**, which was confirmed before any change was made on this branch, so the drift is
pre-existing and is not something this branch introduced.

The pins were *not* rewritten. `AGENTS.md` forbids `--write-verification-metadata` outside the
deliberate update flow, and doing it inside an electronic-warfare issue would be exactly the
unrelated change the working agreement prohibits. The consequence is that **the artifact-checksum
half of dependency verification is unverified locally and has to pass on CI or the real runner**.

Issue #35's own evidence recorded this same drift and said it needs its own issue; it still has no
issue, which is noted here rather than quietly fixed.

## The acceptance criteria, and what proves each

| Criterion | Evidence |
|---|---|
| Lock acquisition, maintenance and loss are deterministic and configurable from authoritative knowledge and sensor/target conditions | `LockLifecycleTest` (10 cases over a total table), `LockProgressionTest` (acquisition, hold, grace, retention, reacquisition, interference, refusals), `LockTuningTest` (the hysteresis invariant), `LockSystemTest` (17 cases end to end against a real sweep) |
| Missile guidance and point defense respond to real lock quality and disruption | `ProjectileMotionMathTest` (turn budget scales with quality; a marginal lock buys under a hundredth of a full one), `ProjectileSystemTest.guidanceFollowsBeliefRatherThanTruth` (**verified by seeding the reviewer's own defect: reverting belief-steering fails exactly this test**), `PointDefenseSystemTest.jammingCostsAnIntercept` and `anUnjammedShipIsUnchanged` |
| EWAR actions validate station, component, power, heat, range/geometry, rate, and target knowledge | `EwarStationHandlersTest` (station, component, ownership, refusal symmetry), `EwarMathTest` (the four independent reasons an emitter is silent; range and aspect falloff), `EwarSystemTest` (power, heat, the thermal trip, bounded candidate queries) |
| Degradation affects confidence, update and lock quality without leaking countermeasure state | `EwarSystemTest.theConfidenceCapCarriesNoStrength` (seventy jammer healths collapse to at most one cap per band), `LockProjectorTest.deliveredQualityCannotBeInvertedToAStrength` (at most eleven distinguishable qualities across the whole jamming range, for every solution quality) |
| Spoof hooks create clearly modeled observer projections with bounded lifetime and confidence, and cannot mutate truth or bypass hit validation | `SpoofProjectionStoreTest` (per-emitter and per-observer caps, expiry, counter-detection, and a reflective assertion that a projection names no target ship), `DecoyLauncherTest` (11 cases including `aDeepAnalysisIsNotFooled` and `adiscriminatedLaunchMintsNoToken`). **Partially met — see "What this issue deliberately did not do".** |
| Science and Tactical diagnostics explain known lock and EWAR factors without revealing hidden truth | `LockProjectorTest`, `ScienceProjectionCodecTest`, `ScienceHudPresentationTest`, `ScienceReplicationHookTest`, `LockInspectionTest` (11 cases on the permissioned server-side reader) |
| Multi-observer secrecy, combat-density performance, and network tests pass | `LockPayloadSecrecyTest` (sentinel sweep at every byte alignment over six roles and three sweep depths), `LockScaleTest` (per-tick work tracks seats rather than contacts; a seat cannot grow the registry), `LockEwarBootstrapWiringTest` (the composition root actually runs all of it) |

## What two independent reviews found, and what changed

Two reviewers ran against the implementation with deliberately different briefs, on the ADR-0002 D8
bar. Both found real defects; all are fixed, each with a regression test named for the defect it
closes.

| Finding | Fix |
|---|---|
| A lock's delivered quality was published at full precision beside the pre-interference quality of the solution that fed it, so one division recovered the jamming strength exactly | Quality is disclosed in hundredths, a step chosen so the recovered resolution can never beat the narrowest band |
| Barrage jamming capped a return's confidence at `1000 − sourceStrength`, and the overlay pins confidence to the cap, so anybody scanning the hull divided out the jammer's exact health | The cap is a function of the band and takes three values |
| Targeted jamming contributed nothing to the suite measurement the unlocked path read, so declining to lock dodged it entirely — and a degraded lock delivered less than no lock, making release the correct response to being jammed | The unlocked path reads both kinds of interference, and fire control takes the better of the two paths |
| A decoy nobody believed still minted a contact token, and the token counter is on the wire, so the victim could count the decoys fired at them | The store answers whether it would accept before anything is built |
| Retaining a broken lock was worse than dropping it: reacquisition restarted at zero and needed the harder acquire threshold while holding a seat's slot | Reacquisition converts at the hold threshold and keeps tuned progress |
| `EwarEmitterTuning` state per hull outlived the hull | Reclaimed by the retirement listener that already released locks |
| A lock evicted from a full seat left the registry with no transition and no causal event | Eviction ends through the table with a cause, like every other ending |
| The causal event reported last tick's interference band, so the first jammed tick said cause `INTERFERENCE` beside band `NONE` | The band is the one measured for the tick that caused the change |
| Belief-steering — this issue's headline guidance claim — had no test at all; a reviewer reverted it and the whole suite still passed | `ProjectileSystemTest.guidanceFollowsBeliefRatherThanTruth`, verified by re-seeding the same defect |
| Neither emitter type was installed by anything, so the whole subsystem was unreachable on a live server | Both registered into the `/voidcraftdev` fixture rig |
| The lock causal-event hook had no production consumer | `LockChangeDiagnostics`, on the `StationCommandDiagnostics` pattern |
| None of the new composition-root wiring was guarded by a test | `LockEwarBootstrapWiringTest`, which asserts every call, its tick-phase ordering, every retirement hook and every consumer of the field |

## What this issue deliberately did not do

Stated here rather than left to be discovered, because each is something an incautious reading
would call a silently reduced criterion.

- **No Minecraft block is registered for either emitter type.** No gameplay component type in this
  repository has one: weapons, launchers, point defense, shields, thrusters and sensor arrays are
  all installed through the `/voidcraftdev` fixture rig, and blocks are the open #127–#133 epic.
  Registering them here would be that epic's scope arriving inside a sensor-warfare issue, and
  `ClientAssetCompletenessTest` only governs blocks and items that are actually registered.
- **The proximity fuse still reads truth.** A fuse senses the hull it is passing, not the crew's
  opinion of where that hull is. Routing it through belief would let a decoy detonate a warhead in
  empty space, which is a way of making spoofing damage a real ship — exactly what the issue's own
  non-goals rule out.
- **A decoy is never distinguishable on the wire.** There is no "this contact is spoofed" flag at
  any tier or role, because that is the answer the whole subsystem exists to withhold.
  Counter-detection is a policy on who stops being fooled, not a disclosure to whoever is.
- **A decoy is stored and believed by nobody.** This is the one criterion only partly met, and it
  is stated here rather than left to be found. A decoy launcher draws power, makes heat, spends its
  cooldown, is subject to counter-detection, and stores a bounded, short-lived, low-confidence
  projection per fooled seat — and nothing reads that store, so no crew sees a decoy and no round
  follows one. It cannot be shipped as a section of its own on the wire, because a section naming
  the decoys tells the observer which of their contacts are fake, which is the answer the whole
  subsystem exists to withhold; it has to be merged into the ordinary contact stream, and that is
  follow-up work. An earlier draft of ADR-0040 claimed rounds already followed decoys. They do not.
- **Barrage degradation does not fall off with range or respect the emitter's arc.**
  `SpoofOverlay` keys an effect by the target hull alone, so one effect covers every observer of
  that hull. The field the same emitter contributes to applies both falloffs correctly, so the two
  halves of one emitter's effect disagree. Fixing it means per-observer overlay effects, which is a
  change to ADR-0031's committed mechanism.
- **Balance is not final.** Every threshold, clock and multiplier is a tuning record with an
  explicit invariant, so retuning is a table edit; none of the shipped numbers is claimed to be
  correct, only to be internally consistent and to satisfy the invariants asserted about them.
