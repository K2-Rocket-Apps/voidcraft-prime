# Independent review A — ADR-0006 and the Ship API

| Field | Value |
|---|---|
| Reviewer | Claude Opus 5, separate context, no access to the implementing session's history |
| Revision reviewed | commit `0c4d60c` on `issue-6-ship-api`, base `ff27b5f` |
| Brief | Adversarial: acceptance-criteria audit, minimality, engine leakage, thread and phase claims, coordinate correctness, test quality, evidence honesty |
| Verdict | **BLOCKERS** — 5 blocking, 8 major, 11 minor |
| Disposition | [`review-disposition.md`](review-disposition.md) |

This review demonstrated two of its five blockers by mutation rather than by
argument, and reported which mutations survived. Both now fail; the re-runs are
recorded in ADR-0006's verification section.

It is an **independent** review, not the cross-model review ADR-0002 Decision D8
requires for a `priority:critical` `type:architecture` issue. That one is still
outstanding — see the disposition file.

The report is reproduced verbatim below.

---

```markdown
# Independent architecture review — Issue #6 / ADR-0006 (commit `0c4d60c`)

**Verdict: BLOCKERS** — 5 blocking, 8 major, 11 minor.

Review is finished; nothing outstanding. The engineering is much better than
ADR-0002's early revisions: the lifecycle table is a faithful transcription of
D4, the quaternion maths is correct, the anchored-transform argument is real and
measured, and **every test count in the record is exactly right** (I checked all
nine against the JUnit XML). The blockers are not that the design is wrong. They
are three claims the artifact does not support, one capability a named consumer
cannot get, and one surface test with a hole big enough to drive the thing it
exists to catch through.

## Blocking findings

### B1. `ARCHITECTURE_PLAN.md` says the record is accepted; the record says it is not

`docs/ARCHITECTURE_PLAN.md:73` — "Issue #6 **accepted** [ADR-0006] … Where this
section and ADR-0006 differ, **ADR-0006 is authoritative**."

`docs/decisions/0006-…md:3` — "**Status:** Proposed", and its own Review section
(`:794-797`): "**This record must not be marked Accepted until both are
archived**, which is the rule an earlier ADR-0002 revision broke and a reviewer
correctly refused."

`VISION.md` D-017 gets it right ("Proposed by Issue #6, pending independent and
cross-model review"), so the repository contradicts itself and the document a
contributor reads first is the wrong one. This is the identical mistake ADR-0002
revision 2 made. It also means Definition-of-Done item 1 is not met.

**Fix:** change `ARCHITECTURE_PLAN.md:73` to "Issue #6 proposed ADR-0006";
re-word to Accepted in the commit that archives the two reviews.

### B2. No consumer can obtain a ship's block extent, so #9/#10/#28's index build cannot be expressed

This is what AC7 asks for, and the record's own matrix names the victims:

- `0006-…md:583` — "Observe lifecycle transitions | `ShipLifecyclePort` +
  listener | … **#9 index build**, #28 compartments …"
- `0006-…md:589` — "Sample a bounded region | `ShipBlockPort.sampleRegion` |
  **#10 incremental discovery**, #28 compartments, #15 conduits"

Sample *which* region? Nothing in the API reports a ship's ship-local extent:

- `ShipStatePort.frameOf` → `ShipFrame(dimension, modelAnchor, worldAnchor,
  rotation, scale)` — placement, no extent (`ShipFrame.java:35-40`)
- `ShipKinematics` — mass and centre of mass only (`ShipKinematics.java:32-38`)
- `ShipBlockPort` — `sample`, `sampleRegion`, `commit`, `addStructureListener`,
  `maxSampleRegionCells` (`ShipBlockPort.java:47-90`); the caller must already
  know the `BlockRegion`
- `ShipLocatorPort` — returns handles, never extents (`ShipLocatorPort.java:39-60`)
- `ShipLifecycleTransition` — handles, states, reason, tick only

ADR-0002 D4 gates `DISCOVERED → ACTIVE` on "an index build actually publishes",
and ADR-0005 O4 established a ship is loaded at server start with no player and
no events to accumulate from. A rehydrated ship must be read from scratch and the
API gives no starting point. ADR-0006's own VS inventory (`:640`) records the
adapter consuming `Ship … chunk claim, dimension, **AABBs**` — the engine
supplies exactly this and the record drops it without listing it under
"Intentionally absent APIs".

The scenarios avoid the gap rather than exposing it:
`ConsumerScenarioTest.consoleLookup` (`:204-212`) samples a hard-coded cell;
`rebuildIsRegionBounded` (`:233-248`) samples the region it was just handed.
There is no "a ship just became DISCOVERED; build its index" scenario.

**Fix:** add `ShipResult<BlockRegion> extentOf(ShipHandle)` (or a chunk-claim
enumeration) to `ShipBlockPort` with a scenario walking a newly-discovered ship
in `maxSampleRegionCells()`-sized chunks — or, if the extent is genuinely
unavailable behind the adapter, say so in "Intentionally absent APIs", name the
owning issue, and remove "#9 index build" / "#10 incremental discovery" from the
matrix.

### B3. `ShipKinematics` carries no Voidcraft stamp, contradicting the record's own inventory row and stranding `SNAPSHOT_STALE`

`0006-…md:643` — "`Ship.velocity`, `Ship.angularVelocity` | **Stamp with a
version the engine does not supply** | `ShipKinematics`".

`ShipKinematics.java:32-38` carries `(ShipHandle, ShipFrame, MassProperties,
WorldVector, WorldVector, long physTickIndex)`. `physTickIndex` is *the backend's
own counter* — the file says so at `:21` and `:30`, and ADR-0002 R4/R5 treat it as
backend-supplied. The one thing the inventory row promises the adapter adds is
absent. No `TickStamp`, no `StateVersion`, on `ShipKinematics` or `ShipFrame`.

Consequences: (1) a consumer holding a snapshot cannot tell which server tick it
belongs to — AC2's "timestamp/version rules … explicit"; (2)
`FaultCode.SNAPSHOT_STALE` — "the caller's snapshot is older than the tick's
fixed view" (`0006-…md:445`, `FaultCode.java:33`) — is unreachable by
construction. `StateVersion` (`StateVersion.java`) has **zero** references
anywhere in the repo (verified by grep) except one contrastive mention at
`0006-…md:501`.

**Fix:** add `TickStamp tick` to `ShipKinematics`, assert it in
`ShipIdentityTest`, and either give `SNAPSHOT_STALE` a producing operation or
delete it.

### B4. `ShipApiSurfaceTest`'s signature closure never walks generic type arguments — D2's claim is false and the check has a hole

`0006-…md:188-190` — "`ShipApiSurfaceTest` **walks every type reachable from a
port signature**, instantiates each spatial value, and asserts none of them
reports a client-only space."

`ShipApiSurfaceTest.java:99-120` uses `Method.getReturnType()`,
`getParameterTypes()` and `RecordComponent.getType()` — all **erased**. Nearly
every port method returns `ShipResult<T>`, `Optional<T>` or `List<T>`, so payload
types are invisible.

I re-implemented the closure against the compiled classes: 42 entries, **missing**

    dev.voidcraft.model.block.BlockSample      (payload of sample/sampleRegion)
    dev.voidcraft.model.block.BlockMutation
    dev.voidcraft.model.block.BlockTypeId
    dev.voidcraft.model.block.CommittedPlan
    dev.voidcraft.model.fault.ShipFault        (payload of every failing call)
    dev.voidcraft.model.fault.FaultCode
    dev.voidcraft.model.space.BodyOffset       (the BODY-space value type)

I then flipped `CoordinateSpace.BODY(false)` → `BODY(true)`
(`CoordinateSpace.java:9`) in a disposable copy and ran `:voidcraft-model:test
:voidcraft-domain:test`: **BUILD SUCCESSFUL**. Declaring the ship's own body
space client-only breaks nothing — `noClientOnlySpacesInSignatures` (`:244-255`)
never sees `BodyOffset`, and `renderSpaceHasNoValueType` (`:259-270`) only asserts
WORLD/MODEL/BLOCK.

By the same erasure, `ShipResult<org.valkyrienskies.…ServerShip> rawShip()` would
pass both `noEngineTypesInSignatures` (`:220-227`) and
`signaturesReachNothingUnexpected` (`:231-240`). ADR-0002's source scan would
still catch that particular case — but the record presents *this* test as the
guard, and it is not one.

**Fix:** walk `getGenericReturnType()` / `getGenericParameterTypes()` /
`RecordComponent.getGenericType()`, recursing into
`ParameterizedType.getActualTypeArguments()`, wildcard and type-variable bounds.
Then the `BODY(true)` mutation should fail.

### B5. The committed evidence does not contain the experiments the record cites

`verification/issue-6-ship-api/evidence/gate-failure-experiments.txt` at
`0c4d60c` is 13 lines and ends at

    ==> 6/12 Ship API: a domain port naming a Valkyrien Skies package

— the header of the first of the three experiments this issue added, with no
result line for it or for 7, 8, or 9–12. `verification/issue-6-ship-api/README.md:22`
calls that file "**The full console transcript** … including the three
dependency-direction experiments this issue added", and lists
`evidence/module-test-report.txt` and `evidence/environment.txt` under "**What is
committed here**" — neither is in the commit (`git ls-tree -r 0c4d60c
verification/issue-6-ship-api/` returns two files). `0006-…md:676-688` then
presents experiments 6/7/8 as established.

In fairness: **I seeded experiments 6 and 7 myself** and
`checkArchitectureSources` reported

    …/SeededRawShipAccess.java:7: VS_IN_PUBLIC_SIGNATURE module=voidcraft-adapter-vs ref=org.valkyrienskies.core.api.ships.ServerShip origin=PUBLIC_SIGNATURE
    …/SeededLeakingPort.java:3:   VS_OUTSIDE_ADAPTER     module=voidcraft-domain     ref=org.valkyrienskies.core.api.ships.ServerShip origin=IMPORT
    violations: 2 / BUILD FAILED

The mechanism is real. The blocker is that the record's evidence does not show
it, against AGENTS.md's "Report the exact build, test, benchmark, and manual
verification commands used."

**Fix:** commit a complete transcript with `EXIT=0` and the three `ok shipapi-*`
lines, plus the two files the README already advertises.

## Major findings

**M1. "The scaling arithmetic is … golden-tested" is false for three of four
scale-bearing conversions.** `0006-…md:225-227`. Only
`ShipFrame.toWorld(ModelPoint)` is exercised at non-unit scale
(`CoordinateGoldenTest.scaleAppliesToOffsetsOnly:119-126`).
`toModel(WorldPoint)` (`ShipFrame.java:79-82`), `toBody` (`:113-116`) and
`fromBody` (`:124-127`) are only tested at scale 1.0. I deleted the scale factor
from all three in a disposable copy and **all 119 tests passed**. Separately, D2's
"a vector transforms by rotation alone" is right for a force and wrong for a
*velocity* under scale, so "the maths already exists" for scaled ships is wrong
twice. *Fix: parameterise the golden frames over scale ∈ {1.0, 2.0, 0.5}; narrow
the sentence to points and body offsets and flag velocity-under-scale as open.*

**M2. Speculative surface, against AGENTS.md line 22.** `StateVersion` — zero
references outside its own file and a README row. `DIMENSION_MISMATCH` and
`SNAPSHOT_STALE` (`FaultCode.java:33,45`) — no operation can produce either
(`frameOf`/`kinematicsOf` take no dimension; nothing takes a snapshot).
`CAPABILITY_UNAVAILABLE`, `IDENTITY_COLLISION`, `ADAPTER_CONTRACT_BROKEN`,
`REGION_NOT_RESIDENT` — declared, never produced, no scenario.
`PhysicsResultRejection` — referenced only by its own test. `ControlVersion` — no
port exposes one and the type carries no ship, despite `0006-…md:476` calling it
"a monotonic **per-ship** counter". *Fix: delete `StateVersion` and the
unreachable codes, or give each a producing operation and a scenario.*

**M3. There is a nullable return in the Ship API.** `0006-…md:418-420` — "There
are no nullable returns in the Ship API"; rejected-options row `:718`.
`ShipLifecycleState.java:30` declares `ACTIVE(JobPolicy.SCHEDULED, null)` and
`:124-126` returns it; `ShipLifecycleStateTest.activeHasNoRefusal` (`:176-179`)
asserts the null. Reachable from `ShipDirectory.stateOf`, on the exact path a
caller takes to answer "why can I not talk to this ship?". *Fix:
`Optional<FaultCode> commandRefusal()`.*

**M4. D9's wrong-thread / wrong-phase contract is unimplemented and
undemonstrated.** `0006-…md:422-427` says committing outside P8 or reading from
the wrong thread throws `ShipApiContractViolation`. Nothing checks thread or
phase — `@CalledOn`/`@CalledIn` are runtime-retained documentation, and
`ScenarioShipApi.commit`/`drainResults` do no phase check
(`ScenarioShipApi.java:375,438`). The only demonstrated case is the frame
version, thrown by the test double (`:429-431`);
`ShipFaultModelTest.contractViolationIsAnException` (`:115-120`) throws and
catches its own exception. *Fix: state that enforcement is Issue #7's (a decorator
reading the annotations against a phase clock), or add the decorator here with a
scenario.*

**M5. Several tests assert only that code compiles or that an enum equals
itself.** `LifecycleSequenceTest.staleFaultsAreTransient` (`:256-262`) restates
three `FaultCode` declarations. `ShipFaultModelTest.retryability` (`:55-61`)
restates `FaultClass`. `everyCodeDeclaresAClass` (`:25-31`) can only fail on a
`null` constant. `contractViolationIsAnException` (`:113-120`) as above.
`droppedFramesAreCounted` (`LifecycleSequenceTest.java:243-254`) asserts the
counter the test itself incremented — nothing in the fixture models a bounded
ring. `ConsumerScenarioTest.identitySurvivesTheTransfer` (`:302-309`) uses
`assertSame` on `ShipKey`, passing only because `ScenarioShipApi` reuses one
object (`:67`); a correct implementation returning an equal-but-distinct key
would fail. `ShipApiSurfaceTest.returnedCollectionsAreUnmodifiable` (`:272-284`)
tests the double, not the interface. *Fix: delete the tautologies; move the
unmodifiability rule into a reusable contract test both Issue #7 adapters must
pass.*

**M6. The "reconnect" lifecycle sequence required by issue §8 is not exercised.**
`LifecycleSequenceTest.java:112-140` — the nested class named "reconnect and
player proximity" contains a `String.contains` lint over `LifecycleReason` names
and an idle-ship assertion. Neither simulates a session ending and restarting,
and the API has no session concept for one to act on. The ADR's suite table
(`0006-…md:667`) lists "reconnect" as established. *Fix: add a sequence where an
actor disappears and returns (`NOT_PRESENT` → `WITHIN`) with the handle
unchanged, or say plainly that session reconnect is #18's.*

**M7. `SHIP_NOT_LOADED` is `TRANSIENT` and covers `MISSING` and `RETIRED`.**
`0006-…md:440` maps it to "suspended, quiescing, **missing, or retired**";
`FaultClass.TRANSIENT.isRetryable()` is `true`; `ShipLifecycleState.java:33,36,37`
returns it for `MISSING` and `RETIRED`. ADR-0002 D4 defines `MISSING` as where
`FATAL_FOR_SHIP` errors put a ship and `RETIRED` as a tombstone, so a caller
following the taxonomy retries a quarantined ship and a pruned one. Mitigated by
`stateOf`, but misleading at the moment the caller decides. *Fix: split out
`SHIP_QUARANTINED`/`SHIP_RETIRED`, or document in D9 that a caller must consult
`stateOf` before retrying.*

**M8. The `Wrench` → engine mapping rests on an unmeasured assumption the
reviewed commit does not record.** `0006-…md:646` maps one wrench onto
"`applyModelForce` at the centre of mass plus `applyModelTorque`". That
decomposition is only correct if the backend takes a force's torque contribution
about the **centre of mass** rather than the body origin; if it uses the body
origin, applying F at the CoM adds an unintended `r_com × F`. ADR-0001
(`0001-…md:210`) is explicit that its probe "proves signatures, not units,
cadence, force accumulation, wake behavior, or **torque semantics**", and
ADR-0005 D5 leaves torque correctness open. *(An uncommitted working-tree edit to
ADR-0006 D7 and to `Wrench.java` already adds exactly this caveat and assigns it
to Issue #11 — good, but not in `0c4d60c`.)*

## Minor findings

1. `0006-…md:309` — "Each event names a **region**, never a ship" is contradicted
   by `ShipStructureChange(ShipHandle ship, BlockRegion region, …)`. Intent clear;
   sentence false in a record whose names "*are* the names in the code".
2. `0006-…md:660` — the `CoordinateGoldenTest` row claims "**composition**". No
   composition test exists (grep for `compos` in both test trees returns nothing),
   and D3 deliberately removes `Rotation.compose`.
3. `0006-…md:664` — "every bridge payload is a record with **no collection**".
   `PhysicsBridgeValueTest.wrenchHoldsNoCollection` (`:130-137`) checks only
   `Wrench`; `bridgePayloadsAreRecords` (`:120-128`) checks a hard-coded list for
   `isRecord()` and nothing about components.
4. `BlockMutationPlan`'s duplicate-cell refusal is claimed in D5 (`:290`) and
   implemented but never tested — a regression would be silent.
5. `ModelPoint.java:61-66` — `containingCell` throws a bare `ArithmeticException`
   via `Math.toIntExact` for out-of-`int` coordinates, outside D9's taxonomy.
   Negative/near-zero flooring is correct and tested.
6. `ShipLifecycleTransition.java:26-31` requires an epoch bump on **every**
   transition, including `DISCOVERED → ACTIVE` and `QUIESCING → SUSPENDED`.
   Stricter than ADR-0002, but it means `ShipEpoch` is not the "incarnation
   counter" D1 calls it — the epoch advances twice per ordinary load cycle.
7. `ShipApiSurfaceTest.java:69` filters names containing `$`, so a port declared
   as a nested interface silently escapes every surface invariant in the file.
8. `ShipDirectory`, `ShipStatePort`, `ShipLocatorPort` carry no `@CalledIn`, so
   they are legal in P0 and P9/P10; `ShipStatePort`'s javadoc (`:13-15`) claims
   both answers come from the P1 view, which is untrue in P0.
9. `VISION.md:9` moves the project to "**Phase 2**" and marks Phase 1 complete on
   a record that is Proposed, unreviewed and unmerged; AGENTS.md restricts
   VISION.md to *merged* work.
10. `ARCHITECTURE_PLAN.md` mapping table has an empty Note cell on the
    `ShipSpatialIndex` row.
11. ADR-0006 quotes ADR-0005 O4 in Context (`:34-35`) but never carries the
    consequence into the lifecycle text: on qualified 2.4.11 there is no observed
    trigger for `ABSENT_FROM_LOADED_SET`, so `ACTIVE → QUIESCING → SUSPENDED` is
    currently unreachable in production. ADR-0002 accepted that containment;
    ADR-0006 should repeat it.

## The four judgement calls you asked for

**D10 (stage 8) — sound.** ADR-0002 offered two options; ADR-0006 takes a third
and says so (`:474`). The reasoning is right: the semantics were what ADR-0002 got
wrong three times, they are settled and executable here, and carriage belongs to
the carriage issues. `ControlVersion.acceptsEcho` correctly refuses a future echo
and tolerates the window. Caveat is M2: the token is unreachable from any port and
carries no ship.

**D11 (command kinds) — genuinely forced, not a rationalisation.** ADR-0002 D5
(`0002-…md:852`) states "A command kind exists only together with its application
logic" and deleted eleven kinds for violating it; the handlers for heading,
shields and warp *are* gameplay systems; Issue #6's non-goal 4.1 forbids
implementing gameplay components. The three options at `0006-…md:515-517` are
exhaustive and the chosen one is the only honest one. The capability table
(`:524-534`) is the right substitute. One note: ADR-0002 still says the surface
"is Issue #6's Ship API contract" (`:862`) and nothing redirects a reader;
ADR-0006 should state that it partially supersedes that bullet, per D8.

**Coordinate maths — correct.** I hand-checked `Rotation.rotate` against
`v + 2w(u×v) + 2u×(u×v)` and `unrotate` against the same with the conjugate; both
right (`Rotation.java:94-124`). `ofAxisAngle` builds `(sin(θ/2)·â, cos(θ/2))` and
the golden case (+X → −Z for +90° about +Y) matches the right-handed matrix.
`(east, up, south)` really is right-handed (`Ê × Û = −N̂ = south`), so D2's
"right-handed" and `WorldPoint`'s "z metres south" are consistent — I checked
because it looks wrong at a glance. `ShipFrame` matches
`world = worldAnchor + R·(s·(model − modelAnchor))`, and the anchoring claim is
measured, not asserted (`CoordinateGoldenTest.anchoringBoundsTheError:188-205`
asserts the near-origin case is the tighter one). The point-versus-vector rule is
applied consistently. The defects are M1 and B3.

**`external * org.junit` — justified; approve it.** The classpath argument
(`0006-…md:700-706`) is correct: JUnit is `testImplementation`
(`build.gradle:121-123`), so an inward module's main source set cannot see it and
the declaration cannot weaken production code. Keeping `modules/**/src/test` in
the boundary scan is right — a fixture dragging VS into `voidcraft-domain` is
exactly the leak these rules exist to catch. Only available tightening is
per-module scoping or teaching the engine about test source roots; not worth the
churn. Calling it out rather than letting a reviewer find it is correct
behaviour.

## Acceptance-criteria table

| # | Criterion (issue §7) | Verdict | Evidence |
|---|---|---|---|
| 1 | Covers every required Phase 2–11 consumer without importing VS types | **Not met** | No VS type: confirmed — `checkArchitectureSources` clean; `voidcraft-domain` depends only on `voidcraft-model` (`build.gradle:152-153`). Coverage: **B2** |
| 2 | Coordinate spaces, units, timestamp/version rules, precision limits, transform composition explicit | **Partially met** | Spaces `CoordinateSpace.java`; units `0006-…md:155-168`; tolerances measured (`CoordinateGoldenTest.LargeCoordinates:170-211`). Timestamp/version: **B3**. Composition: deliberately absent (D3) but claimed at `:660` (minor #2) |
| 3 | Lifecycle state machine and errors cover load/unload, disappearance, stale results, split/merge, dimension transfer | **Met** | `ShipLifecycleState.java:57-70` matches ADR-0002 D4's diagram edge for edge (I compared each); `ShipLifecycleStateTest` 10 tests; `LifecycleSequenceTest` 15. Caveat minor #11 |
| 4 | Thread ownership and immutable snapshot rules match #2 and observed VS behaviour | **Partially met** | `@CalledOn`/`@CalledIn` on every port; `everyPortDeclaresItsThread`, `nothingIsCallableFromPhysics`, `phaseScopedOperationsArePinned` are real discovery-based tests that fail on a new undeclared port. But ADR-0002's immutability gate is spot-checked (minor #3) and phase is unenforced (**M4**) |
| 5 | Capability-to-consumer matrix demonstrates minimality and flags deferred extensions | **Partially met** | Matrix `:553-570` and "Intentionally absent APIs" `:583-598` are good work; minimality contradicted by **M2**, and by **B2** in the other direction |
| 6 | Public/beta/internal VS inventory maps only to adapter responsibilities | **Met** | `:607-641` checked row by row against `0001-…md:180-240`; no row reaches a non-adapter module, prohibited packages unchanged. Caveat **M8** on the force row |
| 7 | Independent review finds no gameplay dependency that must bypass the API | **Not met** | **B2** (ship extent) and **B3** (snapshot stamp) both force a named consumer to bypass or guess |

| # | Definition of done (issue §13) | Verdict | Evidence |
|---|---|---|---|
| 1 | ADR accepted and linked from `ARCHITECTURE_PLAN.md` | **Not met** | Linked; not accepted — **B1** |
| 2 | All criteria and tests pass with exact commands and evidence reported | **Partially met** | `./gradlew build` exits 0, 119/119 pass, counts exact; evidence archive incomplete — **B5** |
| 3 | Architecture/technology documents updated | **Met** | `ARCHITECTURE_PLAN.md`, both module READMEs, `CONTRIBUTING.md` accurate apart from B1 |
| 4 | No placeholder, dynamic dependency, or silently reduced criterion | **Partially met** | D10/D11 narrowings declared, argued and flagged — exemplary. Silently reduced: "reconnect" (**M6**), "composition" (minor #2). Placeholder-shaped: `StateVersion` (**M2**) |
| 5 | Independently reviewed; cross-model review completed when labelled | **In progress** | `0006-…md:788-791` lists both pending; this is review A |
| 6 | `VISION.md` updated only if merged work changes status | **Partially met** | D-017 row honest; phase change is ahead of the merge (minor #9) |

## Verified by running, versus judged by reading

**By running:**

- `JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 ./gradlew build` on the
  checked-out tree → exit 0.
- Parsed every `build/subprojects/*/test-results/test/TEST-*.xml`:
  `voidcraft-model` 77, `voidcraft-domain` 42 — **119 total, 0 failures, 0 errors,
  0 skipped** — plus `voidcraft-build-tools` 118. Per suite: `CoordinateGoldenTest`
  30, `ShipLifecycleStateTest` 10, `ShipIdentityTest` 7, `ShipFaultModelTest` 11,
  `PhysicsBridgeValueTest` 10, `ControlVersionTest` 9, `ConsumerScenarioTest` 16,
  `LifecycleSequenceTest` 15, `ShipApiSurfaceTest` 11. **Every number in
  `0006-…md:658-672` is correct.**
- Re-implemented `ShipApiSurfaceTest.signatureClosure()` verbatim as a standalone
  program against the compiled classes → 42 types, with the seven omissions in
  **B4**.
- Two mutations in a disposable `/tmp` copy (repo untouched), then
  `:voidcraft-model:test :voidcraft-domain:test`: (a) scale removed from
  `toModel(WorldPoint)`, `toBody`, `fromBody`; (b) `CoordinateSpace.BODY` marked
  client-only. **Both survived — BUILD SUCCESSFUL.**
- Seeded gate experiments 6 and 7 in a second disposable copy, ran
  `checkArchitectureSources` → `violations: 2` citing `VS_OUTSIDE_ADAPTER` and
  `VS_IN_PUBLIC_SIGNATURE` at the seeded lines, BUILD FAILED.

**By reading:**

- Quaternion correctness for `rotate`/`unrotate`/`ofAxisAngle`, and world-frame
  handedness.
- The eight-state transition table against ADR-0002 D4's Mermaid diagram, edge by
  edge.
- Experiment 8's premise (`build.gradle:152-153` — `voidcraft-domain` has only
  `voidcraft-model` on its compile classpath). I did not run that experiment.
- Every ADR-0005 (D4.1, D4.3, D4.4, D4.5, D4.8, O6) and ADR-0001 citation in
  ADR-0006 — all accurate.
- All documentation changes.

**Not run, and why:** I started a full `scripts/gate-failure-experiments.sh`, then
found the implementing agent already had one running into
`verification/issue-6-ship-api/evidence/gate-failure-experiments.txt`. Both write
summaries and per-gate logs into the shared `build/reports/gates/`, so mine would
have corrupted theirs. **I killed my run and left theirs alone**, then verified
experiments 6 and 7 in isolation. So I have not seen a complete 12/12 transcript,
and B5 stands against the commit regardless of what that run produces.

**Two things about the tree:** at review time the working tree had uncommitted
changes not in `0c4d60c` — a javadoc addition to `Wrench.java` and an ADR-0006 D7
paragraph recording the torque-mapping assumption (that is **M8**, already being
fixed) — plus the two evidence files the README advertises. My `./gradlew build`
ran against those; they are javadoc and markdown, so no test count is affected. I
also briefly checked out `0c4d60c` detached and **restored `issue-6-ship-api`
before finishing**, with all uncommitted work intact. I modified no file in the
repository.
```
