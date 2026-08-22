# Issue #34 — Per-observer contacts, confidence, scan depth, decay, and disclosure

Evidence for [Issue #34](https://github.com/CrazyMan28/voidcraft-prime/issues/34).
The governing decision record is
[ADR-0030](../../docs/decisions/0030-per-observer-sensor-knowledge-and-disclosure.md).

This is an architecture issue: the deliverable is the accepted knowledge and
disclosure contract that Issues #35 and #36 implement against, plus the payload
threat tests that make the confidentiality claim checkable rather than reviewed.
No sensor is implemented, nothing is wired into the live bootstrap, and no
`VISION.md` milestone is claimed beyond the Phase 11 architecture box.

## What runs, and when

Every suite below runs on **every** `./gradlew build`.

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test       --tests 'dev.voidcraft.model.sensor.*'
./gradlew :voidcraft-contract:test    --tests 'dev.voidcraft.contract.sensor.*'
./gradlew :voidcraft-domain:test      --tests 'dev.voidcraft.domain.sensor.*'
./gradlew :voidcraft-replication:test --tests 'dev.voidcraft.replication.sensor.*'
./gradlew :voidcraft-persistence:test --tests 'dev.voidcraft.persistence.sensor.*'
./gradlew :voidcraft-application:test --tests 'dev.voidcraft.application.sensor.*'
./gradlew :voidcraft-diagnostics:test --tests 'dev.voidcraft.diagnostics.sensor.*'
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode verifySelectedPins
./gradlew checkLifecycleEvidence checkForceEvidence
./gradlew build
```

| Suite | Module | What it holds |
|---|---|---|
| `DisclosureMatrixTest` | model | the field-level matrix: totality, tier and role gates, the no-internal-coordinates non-goal, precision-to-shape binding |
| `ContactLifecycleTest` | model | the whole state machine, including the transitions that must *not* exist |
| `DecayPolicyTest` | model | threshold ordering, state and tier boundaries, depth decaying before the track |
| `KnowledgeBudgetTest` | model | ADR-0003's 5% share, refresh feasibility, interest-set fit, the scale model |
| `DisclosedValueTest` | model | wire-shape invariants: no false existence, bucket bounds, quantum enforcement |
| `SensorCapabilityTest` | model | the declared sensor contract: attainable depth, and the range/arc/occlusion envelope |
| `ContactProjectionTest` | contract | the projection refuses every leak shape the matrix forbids |
| `ContactPayloadCodecTest` | contract | round trip, strict framing, bounded counts, crafted-payload refusal |
| `TruthReductionTest` | domain | no exact secret survives a reduction below the tier that grants it |
| `KnowledgeLedgerTest` | domain | acquisition, tier progression, decay, loss, reacquisition, eviction, sharing, reseat, tokens |
| `SpoofOverlayTest` | domain | electronic warfare changes belief and leaves truth untouched |
| `ContactProjectorTest` | replication | per-tier and per-role disclosure, shed-tier behaviour, deltas |
| `KnowledgeLeakTest` | replication | **the payload threat sweep** |
| `KnowledgeScaleTest` | replication | measured snapshot and delta sizes against the tier budgets |
| `KnowledgeBudgetCostTest` | replication | the declared per-contact cost measured against the real format |
| `KnowledgePersistenceTest` | persistence | codec framing, reconnect ageing, scoped restore, corruption refusal |
| `SensorQueryGateTest` | application | stage order, rate limits, indistinguishable refusals, malformed queries |
| `PermissionedKnowledgeInspectorTest` | diagnostics | permission, rate, audit, and refusals that disclose nothing |

160 cases in total on this branch: 43 model, 15 contract, 46 domain, 28
replication, 15 persistence, 8 application, 5 diagnostics.

## The threat model, and how it is checked

The property to defend is that a client receives exactly what its observer
earned, under every combination of tier, role, contact state, decay, sharing,
reconnect, and electronic warfare.

Three independent mechanisms hold it, and the tests check all three:

1. **The compile classpath.** `ContactPayloadCodec` — the wire format — lives in
   `voidcraft-contract`, whose only ADR-0002 dependency edge is
   `voidcraft-model`. `ShipTruth` and `ContactRecord` live in
   `voidcraft-domain`. The serialiser cannot name a truth type because the build
   does not put one on its classpath, and `checkArchitectureSources` and
   `checkArchitectureBytecode` are what keep that edge from being added.
2. **The projection's own constructor.** `ContactProjection` validates every
   field against `DisclosureMatrix`: wrong tier, wrong precision, missing role
   grant, or too many entries are all refused. A projector cannot ship a leak by
   forgetting a check.
3. **The payload sweep.** `KnowledgeLeakTest` gives every hidden number in the
   fixture a distinctive 64-bit sentinel, encodes the real payload, and scans the
   bytes for each sentinel at every alignment. It sweeps six station roles across
   three tiers and compares what it finds against a list derived from the roles
   rather than from the matrix, so it is an independent statement of the same
   policy. It also covers the target's `ShipKey` never reaching the wire, decay,
   role change, sharing, an observer who never detected the target, and a
   destroyed target's fate.

## Measured numbers

Saturated per-observer snapshots, encoded through the real payload format on this
branch:

| Tier | Contacts | Deep | Measured snapshot | Declared worst case | Refresh allowance |
|---|---:|---:|---:|---:|---:|
| S — Patrol | 20 | 3 | 4,056 B | 8,688 B | 9,824 B |
| L — Capital | 56 | 7 | 11,132 B | 22,512 B | 26,208 B |
| M — Mega | 80 | 10 | 15,896 B | 32,160 B | 39,320 B |
| Fleet | 96 | 12 | 19,072 B | 38,592 B | 52,424 B |

The declared worst case is what the budget is built from — the cost of a hull
carrying every field the matrix allows, to its entry cap — and the measurement is
roughly half of it. `KnowledgeBudgetCostTest` measures a maximally populated
contact directly. For a Science observer that is 81 B at `BASIC`, 227 B at
`BETTER`, and 1,517 B at `DEEP` — 99 disclosed field entries — against declared
costs of 240 B and 1,536 B. Tactical's saturated deep contact is 588 B and
Helm's is 228 B, because the two role gates give them different slices of the
analysis group.

Widening a matrix entry cap or adding a field fails that test before it
overruns the share: raising one row from 16 entries to 18 was tried and does
fail it.

These are structural measurements of payload size and work counts, not timings.
No performance improvement is claimed, and ADR-0003's `ref-server` is still
unregistered, so no absolute production budget is asserted.

## What the tests found that the design did not

Three defects were found by execution while the work was being written:

1. **A shed tier relabelled values instead of dropping them.** A bearing earned
   as one of sixteen bands stayed in the record when the contact fell back to a
   four-band tier. `BelievedField` now carries the precision it was earned at,
   and a value survives only where that precision is still granted;
   `ContactRecord.shedTo` drops the rest.
2. **The per-contact byte costs were fiction.** The first budgets declared 24 B
   per contact and 128 B per deep contact. Encoding a saturated contact through
   the real format measured 227 B for a classification and 1,517 B for a Science
   analysis, so every tier's contact cap was recalibrated and
   `KnowledgeBudgetCostTest` now measures the claim instead of restating it.
3. **A delta marked every contact changed on every tick.** Age and confidence
   are derived from the current tick, so comparing projections field by field
   turned a coalescing stream into a full snapshot twenty times a second. Deltas
   are now driven by the version at which a record actually changed.

## What the independent reviews found

Two reviewers with deliberately different briefs — adversarial disclosure, and
correctness and claim accuracy — found thirty-five further items between them,
including three real leaks the suites above did not catch. The full records and
their disposition are in [`review/`](review/); the headline three:

- **A reconnect could launder disclosure.** `restore` checked observer and ship
  but not the seat, so a Science officer's analysis could be parked in a save and
  collected from the Helm chair. The snapshot now records the granted domains and
  the alliance, and a reconnect into a different seat restores nothing — the same
  outcome a reseat produces.
- **Sharing skipped the receiver's role filter.** The wire stayed clean because
  the projector re-checks, but the *store* accumulated other roles' intelligence,
  which is the property ADR-0030 D3 claims and the precondition the first leak
  needed.
- **The electronic-warfare decoy was inert.** `ESTIMATED_POSITION` was reduced
  from `ShipTruth` rather than from the observer's estimate, so a decoy hid
  nothing while the true position shipped at 1 cm resolution.

Two claims in the first draft of the record were also over-stated and are
corrected rather than defended: the classpath argument holds for the module that
writes the bytes and not for the client modules, which are held by the
architecture gates; and the query gate's payload-shape stage happens in
`ContactQuery`'s constructor, not in the gate.

## Known limits

- **Nothing is wired into the live bootstrap.** There is no sensor to drive the
  ledger, and registering an unfed ledger in production would be placeholder
  scaffolding.
- **Sharing is a per-call step with a caller-supplied contribution budget.** The
  tick cadence that calls it belongs to the sensor issue, which is what will know
  how often it is worth doing.
- **The reconnect gap is supplied by the caller.** This issue defines what a gap
  costs; measuring elapsed time across a disconnect is the session layer's.
- **Review.** See [`review/`](review/) for the independent review record. Per
  `AGENTS.md`, cross-model review is not required unless the repository owner
  asks for it, including on an issue labelled `review:cross-model`; this work was
  reviewed by a separate same-family agent context and that is what the record
  says.

## Environment note for this branch

The build environment that produced these results has no Minecraft client
runtime available: `./gradlew build` fails in `:remapJar` and the root
`:test` task with `Could not resolve org.lwjgl:lwjgl:3.3.1` from
`:minecraftRuntimeLibraries`. That failure reproduces on the unmodified base
commit `93545dd` in this environment and is unrelated to this change — every
module this issue touches is one of the eight inward modules, which compile and
test without a Minecraft runtime. CI, which has the runtime, is the authoritative
result for `:remapJar` and the platform test source set.
