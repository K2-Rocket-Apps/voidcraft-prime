# ADR-0031: Per-observer sensor knowledge, scan depth, decay, and disclosure

- **Status:** Accepted
- **Decision date:** 2026-08-22
- **Owner:** Issue #34
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0008](0008-ship-identity-persistence-and-migration.md), and
  [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md)
- **Verification:** `DisclosureMatrixTest`, `ContactLifecycleTest`,
  `DecayPolicyTest`, `KnowledgeBudgetTest`, `DisclosedValueTest`,
  `ContactProjectionTest`, `ContactPayloadCodecTest`, `TruthReductionTest`,
  `SensorSweepTest` (Issue #174's reduction guarantees, under D3),
  `KnowledgeLedgerTest`, `SpoofOverlayTest`, `ContactProjectorTest`,
  `KnowledgeLeakTest`, `KnowledgeScaleTest`, `KnowledgeBudgetCostTest`,
  `KnowledgePersistenceTest`, `SensorQueryGateTest`,
  `PermissionedKnowledgeInspectorTest`,
  [`verification/issue-34-sensor-knowledge`](../../verification/issue-34-sensor-knowledge/README.md),
  and
  [`verification/issue-174-sensor-reduction-bias`](../../verification/issue-174-sensor-reduction-bias/README.md)
  (Issue #174's measurements of the reduction under D3)

## Context

ADR-0002 declared that serialisation consumes a per-observer projection and that
a field an observer has not earned cannot reach a payload. ADR-0003 gave sensor
knowledge its own replication class, declared its entitlement source to be "the
per-observer projection" rather than membership or proximity, and reserved it 5%
of the per-observer byte budget. Neither said what a contact *is*, what a scan
tier discloses, how knowledge decays, or what the projection type looks like — so
the strongest statement the repository could make about opponent secrecy was a
paragraph in the networking plan and a comment in
`dev.voidcraft.contract.component.ObserverRelation` deferring the real model to
this issue.

Every sensor, targeting, and electronic-warfare issue that follows has to agree
on that vocabulary before it can be written. Worse, the confidentiality property
is the kind that is easy to satisfy on the day and lose six issues later: one
projector that forgets a check, one "the UI hides it anyway" convenience, and an
opponent's exact shield frequency is on the wire.

This record fixes the knowledge model, the disclosure matrix, and the
serialisation boundary. It does not implement sensors: nothing here decides
whether a target is visible, at what depth, or with what error.

## Decision

### D1 — The disclosure matrix is the confidentiality boundary, in code

`DisclosureMatrix` holds one `FieldDisclosure` row for every constant of
`KnowledgeField`, and its construction fails if a constant has no row. A row
states, for each of the four `ScanTier` values, the `DisclosurePrecision` that
tier grants; the `CommandDomain` an observer's station role must additionally
hold; and how many entries of that field one contact may carry.

Three invariants are enforced at construction rather than reviewed. A row may
not disclose anything at `NONE`. A row's precision may not narrow as the tier
deepens. A row that no tier ever discloses is a table error, not a policy.

The approved table has twenty-seven fields in three groups. Detection —
presence, bearing, range band, size band, motion state — is what `BASIC` earns.
Classification — estimated position and velocity, believed allegiance, hull and
shield bands, which major systems exist, weapon class, drive output — is what
`BETTER` adds. Analysis — exact shield frequency, per-region charge, subsystem
inventory, health and cells, exact reactor output, power topology, cargo, crew,
structural weakness, internal layout — is `DEEP`-only **and** role-gated, so a
deep scan read by a role without the domain still discloses none of it.

The two gates are independent by construction, and the split of the analysis
group across two domains is deliberate: `SENSORS` (Science) earns the
intelligence picture, `WEAPONS` (Tactical) earns mount cells and structural
weakness. The grants come from ADR-0018's `StationPermissions`, not from a
second table that would drift from it.

The issue's explicit non-goal — no exact internal component coordinate at basic
scan — is expressed as four rows that are `ABSENT` at every tier below `DEEP`,
and is asserted directly rather than left to inspection.

### D2 — Precision is a wire shape, not a rendering hint

`DisclosedValue` is a sealed interface with four shapes: `Existence`, a `Bucket`
index out of a stated bucket count, an `Exact` number, and a `Vector` quantised
to a stated resolution. `DisclosureMatrix.requireCompatible` binds each shape to
the precisions that may carry it, so an exact value cannot travel under a banded
field and a full-resolution vector cannot travel under a banded one.

Two constructor rules do real work. `Existence` may only be `true` — absence is
disclosed by omitting the field, because "this contact has no shields" is itself
knowledge. And a `Vector`'s components must be multiples of the quantum it
claims, so a projector that rounds to a 16 m grid and ships the unrounded value
is refused rather than trusted.

### D3 — Truth is reduced once, at observation time

`ShipTruth` is the server's exact per-field truth. `TruthReduction` is the only
function that turns it into belief, and it is one-way: every output value is
constructed at the precision the matrix grants, so an exact number simply does
not exist downstream unless the tier granted it. The ledger stores the reduced
values, never the truth, so even the server's own per-observer store holds
nothing the observer has not earned — a stronger property than "the payload is
clean", and the one that survives a careless future consumer.

Observer-relative facts that a target's own truth cannot supply — range,
bearing, whether it is under way — arrive as an `ObservationGeometry` beside the
truth. Keeping them out of `ShipTruth` is what stops the truth object becoming a
per-observer object, which is the shape that ends with one observer's view
reaching another.

**What the reduction guarantees, amended by Issue #174.** The reduction runs
twice on a believed position and velocity: `SensorSweep.estimateOf` snaps them
onto a grid derived from the range and the tier's confidence, and
`TruthReduction.quantised` snaps that result again onto the grid the disclosure
matrix declares for the precision — sixteen metres at `BANDED`, one centimetre
at `EXACT`. Both snapped to the grid line *below* the value until Issue #174, and
flooring is not a reduction; it is a translation. Every coordinate moved down and
none moved up, so the belief was displaced by half a quantum on average in a
direction fixed in the world, on all three axes at once. Two observers on
opposite sides of a hull were displaced the same way and could each have added
half a quantum to get closer to the truth than the tier intended, which is the
one thing a reduction must not permit; and a guided round steered by such a
belief led short of its target, which Issue #31's cascade measured costing a
warhead a cell.

Both quantisers now take the nearest grid line, `Math.rint`, ties to even. The
guarantees are:

- **Bounded.** Half a quantum per axis, rather than a whole one.
- **Signless.** `rint` is odd about zero, so the reduction of a coordinate and
  the reduction of its negation are the same number with opposite signs — the
  sign of a zero included, which is why nothing normalises the negative zero a
  coordinate just short of the origin produces. The sign of the error is a
  function of where the target sits *within* its quantum cell and of nothing
  else — not of which side of the world origin it is on, not of the bearing from
  any observer, not of anything a client could learn and correct for. Mirror an
  entire engagement through the world origin and the belief mirrors with it
  exactly, on an axis plane as anywhere else.
- **Zero-mean.** Over a set of positions spread across the grid, the signed error
  averages to zero per axis rather than to minus half a quantum.
- **Deterministic, unchanged.** `Math.rint` is exactly specified, so the
  reduction is still reproducible across a restart, still identical for two
  observers who earned the same tier, and still free of the frame-to-frame
  jitter a per-tick random offset would put on a client's plot. Nothing here
  consults a clock, a seed, or the observer, so nothing here can be averaged away
  by watching a stationary contact.

Ties resolve to even rather than away from zero for the same reason the change
was made at all: `Math.round` breaks a tie upward on both sides of zero, which is
a bias in a fixed world direction again, smaller but of the same kind.
`TruthReductionTest.tiesResolveToEven` holds that to be a decision rather than an
accident.

**The disclosure grid rounds once, not twice, and the first attempt did not.**
`TruthReduction.snap` converted metres to centimetres with `Math.round` and then
reduced onto the declared grid with `rint`. Two independent reviews of Issue #174
found the same thing, with different counterexamples: `Math.round` is
`floor(x + 0.5)`, so it breaks a tie *upward on both sides of zero* — the very
bias the paragraph above rejects, reintroduced beneath the fix by the conversion.
It cost both of the guarantees above. `±791.995` m disclosed as `-78 400` cm and
`+80 000` cm, a mirror image plotted a whole sixteen-metre grid step away from
the mirror of its plot; and `+23.995` m disclosed as `3 200` cm, where
pre-rounding `2 399.5` to `2 400` manufactures a tie at `2400 / 1600` and
ties-to-even then picks the *second* nearest grid line — 800.5 cm out, past the
half-grid bound. Scaling into grid units and rounding once is odd by
construction, because negating the input negates the product and the quotient
exactly and `rint` is odd. `TruthReductionTest.theDisclosureIsOddAboutZero`
asserts both counterexamples.

### D4 — A believed value carries its precision, and decay drops what it cannot keep

`BelievedField` stamps each stored value with the precision that earned it, not
with the tier. When depth decays, a value survives only where the surviving tier
grants the *same* precision, and is dropped otherwise.

The tier stamp was tried first and is wrong in both directions. A sixteen-band
bearing relabelled as a four-band field is still a sixteen-band reading, so
keeping it would leak; and an existence flag is an existence flag at every tier,
so dropping it would discard perfectly good knowledge for nothing. The precision
stamp is exactly the distinction that matters, and `ContactRecord.shedTo` drops
the values rather than only the label.

### D5 — Contacts have a state machine, and every change has a cause

`ContactLifecycle` is a total, deterministic table over `ContactState` and
`ContactCause`. A cause that is not legal from a state returns empty rather than
being applied leniently, so a dropped contact cannot be resurrected and a stale
one cannot be promoted back to a track without the observation that earns it.

Two shapes are deliberate. A return after a lapse is a `REACQUISITION` rather
than a `REFRESH`, which keeps "the track never lapsed" distinguishable from "the
track lapsed and came back". And a stale contact reacquires into `ACQUIRING`
rather than `TRACKED`: depth that decayed away is re-earned, not restored by one
return.

`UNDETECTED` and `DROPPED` are never disclosed. A target that unloads or is
destroyed becomes `LOST` for the observers that held it and for nobody else — an
observer who never detected the ship learns nothing, which is the difference
between a sensor model and a global event feed. The removal side of a delta
carries no reason, so an observer cannot tell destruction from a permission
change.

### D6 — Depth decays before the track does

`DecayPolicy` is deterministic and expressed in ticks, so a contact restored
from disk ages exactly as it would have aged in memory. The approved default
degrades a track after 2 s, makes it stale after 6 s, loses it after 15 s, and
forgets it 60 s later, shedding one scan tier every 5 s and 8 permille of
confidence a tick.

The ordering is the point: a contact sheds analysis, then classification, then
detection while the track itself is still healthy. That is what makes a
shield-frequency reading a perishable advantage rather than a permanent one, and
it is asserted as an invariant rather than left as a consequence of the numbers.

Confidence is derived at projection time from the record's age rather than
written every tick, so ageing costs nothing when nobody is looking.

### D7 — Ageing is indexed, not swept

`ObserverKnowledge` keeps a deadline index: each contact knows the earliest tick
at which something about it changes — its next lifecycle threshold or its next
shed tier — and `KnowledgeLedger.tick` touches only the contacts due at the
current tick. A sweep over every contact of every observer every tick is the
whole-set-per-tick work the architecture rules forbid, and at the fleet tier it is
six thousand records a tick to discover that almost none of them changed.

A contact whose deadline arrived but which shed nothing is rescheduled without
advancing the observer's version, so a quiet tick does not make every observer
look dirty.

### D8 — Sharing is a bounded second step, and never re-shares

An observation updates exactly one observer. `KnowledgeLedger.share` then copies
what `SharePolicy` permits to crewmates and, under `ALLIANCE`, to allied crews,
capped at a caller-supplied contribution budget and indexed by ship and alliance
rather than by scanning every pair.

Three things are re-decided for the receiver rather than copied, and each was a
real defect before it was a rule. The tier goes through the same deep-contact cap
an acquisition would, so an ally cannot fill a crewmate's deep budget — and
therefore their ADR-0003 byte share — by sharing. The believed values are
filtered against the *receiver's* role grants, because a Science officer's
analysis is not a Tactical officer's to hold; the projector would refuse to
disclose it anyway, but D3's property is that the store itself holds nothing
unearned, and a store quietly accumulating other people's intelligence is one
careless consumer away from a leak. And the observer-relative fields — bearing
and range band, computed from where the sharer was standing — are dropped when
the receiver is on another hull, because they are simply wrong from anywhere
else; a contact plotted on the wrong bearing is a bug before it is a disclosure
question.

A shared contact is never deeper than the sharer's own, is marked `CREW_SHARED`
or `ALLY_SHARED`, and is stored `PRIVATE` on arrival: only first-hand knowledge
is shared onward. Without that rule an alliance of three ships passes the same
contact round forever, each hop resetting its provenance and none of them adding
information. Alliance zero means "no alliance" and never matches, including
itself, so a default-valued field cannot make two unrelated ships allies.

### D9 — A token is a per-observer sequence number and nothing else

`ContactToken` is minted per observer on first acquisition. It is not derived
from the target's `ShipKey`, and it carries no cross-observer meaning: two
observers holding the same hull may end up with the same value or different
ones, according only to the order each acquired things. Comparing tokens between
clients therefore discloses nothing, and a token resolves only against the
observer that minted it — `KnowledgeLedger.resolve` scopes every lookup by
observer, so a borrowed token behaves exactly like an invented one.

The token lives in `voidcraft-model` rather than beside the projection in
`voidcraft-contract` because the ledger mints it and ADR-0002 gives
`voidcraft-domain` an edge to `voidcraft-model` only. Minting at the replication
layer instead would force a re-mint after every reconnect, which is the
correlation a stable opaque token exists to prevent.

### D10 — The serialisation boundary is a classpath fact

`ContactProjection` lives in `voidcraft-contract` and validates itself against
the matrix: a field the tier does not disclose, a value finer than the tier's
precision, a field whose role gate the observer's grants do not satisfy, or more
entries than the matrix caps are all refused in the constructor. A projector
cannot ship a leak by forgetting a check, because there is no path that skips
this one.

`ContactPayloadCodec` — the wire format — takes a projection and nothing else,
and it lives in the same module. ADR-0002's module graph gives
`voidcraft-contract` an edge to `voidcraft-model` only, so the serialiser
**cannot name a domain type**: not "must not", cannot; `ShipTruth` and
`ContactRecord` are not on its compile classpath. "Serialisers consume an
observer knowledge projection, never raw enemy truth" is therefore enforced by
the build for the one class that writes the bytes.

The client modules are a weaker guarantee and it is worth stating exactly how
weak. `voidcraft-client`, `voidcraft-adapter-fabric-client`, and
`voidcraft-adapter-vs-client` are not Gradle subprojects — they are source sets
of the root Loom project, whose `implementation` configuration carries the whole
Voidcraft bundle, `voidcraft-domain` included. So a client class *could* name
`ShipTruth` and compile. What stops it is `checkArchitectureSources` and
`checkArchitectureBytecode` enforcing ADR-0002's declared edges over both source
and compiled classes on every build. That is a gate rather than an impossibility,
and calling it a classpath fact would be an over-claim: the six platform modules
are held by automated review, and only the inward modules are held by the
compiler.

Decoding is strict before it is trusting: counts are bounded before allocation,
enum ordinals are range-checked, trailing bytes are refused, and the decoder
rebuilds through `ContactProjection`, so a crafted payload claiming an exact
value under a banded field fails the matrix rather than reaching a consumer.

The grants travel with the projection. An observer already knows what station
they are sitting at, so it discloses nothing, and carrying it makes the
projection self-describing: the entitlement it was built under is checkable
against the fields it carries.

### D11 — Budgets are measured against the real format, not asserted

`KnowledgeBudget` states, per ADR-0003 scale tier, how many contacts an observer
may hold, how many of those may be `DEEP`, the worst-case wire cost of each, the
5% sensor-knowledge share, and the window a full refresh may take. The
constructor refuses a budget that cannot refresh its own contact set inside its
own window.

That check earned its place immediately. The first draft's per-contact costs were
guesses — 24 B for a contact and 128 B for a deep one — and every tier passed the
constructor because the guesses were self-consistent. Encoding a saturated
contact through the real format measured 227 B for a classification and 1,517 B
for a Science analysis, and with honest costs the same constructor refused the
tiers outright. `KnowledgeBudgetCostTest` is what
keeps that from recurring: it encodes a maximally populated contact and fails if
it exceeds the declared cost, so widening a matrix entry cap or adding a field
fails the budget until someone revisits it rather than silently overrunning the
share.

The approved tiers are 20/3 contacts at S, 56/7 at L, 80/10 at M, and 96/12 at
Fleet, at 240 B per contact and 1,536 B per deep contact, over an eight-second
refresh window. The window is eight seconds rather than one tick because sensor
knowledge coalesces: an observer is owed the current value of each contact, not
every intermediate one. A late join is a baseline transfer under ADR-0003's
separate snapshot budget, not a refresh.

Deep contacts are capped separately from contacts because a deep analysis costs
roughly six times a track to replicate. A return that would exceed the deep cap
is admitted one tier shallower rather than refused: losing the analysis is
better than losing the contact.

A full contact set evicts its least valuable member — furthest through its
lifecycle, then shallowest, then least confident, then oldest — rather than
refusing the newest, so an observer whose set is full of stale memories still
sees the frigate that just decloaked. When nothing held is cheaper than the new
return, the acquisition is refused as `CONTACT_BUDGET_FULL` rather than churning.

### D12 — A delta is driven by record change, not by projection equality

`ContactProjector.delta` includes a contact when the version at which its
authoritative record last changed is newer than the observer's acknowledged
version. Comparing projections field by field marks every contact changed on
every tick, because age and confidence are derived from the current tick — which
turns a coalescing stream into a full snapshot twenty times a second. The cost of
this choice is that a client's displayed age can lag by up to one refresh window,
which is what the window is for.

### D13 — Persistence ages a reconnect rather than restoring it

`KnowledgeSnapshot` stores each contact's age relative to the save rather than an
absolute tick, because a restart resets the tick counter and a snapshot of
absolute stamps restores contacts that appear to have been observed in the
future. `KnowledgeCodec` frames the save with a CRC-32 over a versioned body and
verifies it before interpreting a byte, on the pattern ADR-0008 established.

`KnowledgePersister.restore` ages every contact by its saved age plus the gap the
caller measured, drops anything that would already have been forgotten, sheds the
tiers the elapsed time costs, and never returns a contact healthier than it was
saved. What survives is then held to the *live* tier's contact and deep-contact
caps, best contacts first, because a snapshot taken at a larger tier must not be
able to hand an observer a set the current tier cannot afford to replicate.

The snapshot records the seat, not just the observer and the ship: the granted
domains and the alliance the knowledge was earned under. A reconnect into a
different seat restores nothing, which is exactly what a reseat does within a
session — a role or alliance change is a `PERMISSION_CHANGE`, a ship change is an
`OBSERVER_TRANSFER`, and both drop the set. Without the recorded seat there is a
route around that: park a Science officer's analysis in a save, disconnect, and
collect it from the Helm chair. Restoring onto a different observer or ship is
refused outright rather than emptied, because that is a transfer rather than a
reconnect and a caller asking for it has a bug.

The restored set continues the saved version rather than restarting at zero, and
so does a reseat's replacement set. A version that goes backwards silently breaks
the delta channel D12 describes: a client that acknowledged version six would be
told nothing until the counter climbed past it again, and would go on drawing
contacts the server had already dropped. Tokens survive too, so a client's own
references still resolve after a reconnect.

Ages are relative for a reason and the restore honours it: if the current tick is
smaller than a contact's saved age — the tick counter reset, which is the case
relative ages exist for — the restore is refused rather than clamped, because
clamping would hand the contact back its youth and restart its decay clock.

### D14 — Query is a request/response channel with its own gate

ADR-0003 keeps query and response out of the six stream classes.
`SensorQueryGate` is that channel's server half and follows ADR-0002's stage
order: the observer is resolved from the authenticated session, the rate window
is checked, and only then is authoritative state read — so a rate-limited caller
learns nothing, because nothing was looked up, including whether their own
observer is registered.

The payload-shape stage is discharged before the gate is entered rather than
inside it. `ContactQuery`'s constructor refuses an empty field set, an over-long
one, a non-positive token, and a negative version, so a malformed query cannot be
built at all. A stage enforced by a type is stronger than a stage enforced by a
check, but it is worth saying where it happens rather than implying the gate does
it.

Replay needs no window here, and the reason is worth recording rather than
leaving as an omission. ADR-0002's replay defence protects the *command* surface,
where a resubmitted message would re-run an outcome; this channel submits no
outcome. A replayed query is idempotent — it is answered from current state with
the projection the observer is entitled to at that moment — so replaying it
discloses nothing a fresh query would not, and its cost is bounded by the same
rate window. The `acknowledgedVersion` check exists for staleness detection, not
replay: it refuses a claim *ahead* of the observer's own version, which is a
corrupted or forged client rather than a replayed one.

`ContactQuery` carries no observer. ADR-0002 D5 is explicit that identity is
never taken from a wire envelope, and a query that named one would be offering
somewhere to put a forged claim. Rate state is allocated only after the observer
resolves, so an unauthenticated flood cannot fill the bounded map.

An admitted query is answered with the observer's whole projection of that
contact rather than only the fields it named. Trimming the answer to the request
discloses by omission — asking for six fields and receiving four names the two
you have not earned, and repeating that maps the matrix. A query none of whose
fields are disclosed is refused as `NOT_DISCLOSED`, a fact about the observer's
own knowledge rather than about the target. Every refusal that could distinguish
"no such contact" from "not yours" is merged into `CONTACT_UNAVAILABLE`.

### D15 — Electronic warfare rewrites an observation, never the truth

`SpoofOverlay` sits between a sensor implementation and the ledger, and its
entire surface takes an `Observation` and returns an `Observation`. A `SpoofEffect`
can cap the tier a return earns, replace the estimate with a decoy, cap the
confidence, and suppress named fields. It cannot change shields, position, or
components, because `ShipTruth` is not an input and no jamming implementation,
however careless, can reach it.

Effects are keyed by target and replace rather than stack, because stacked caps
and decoys compose into behaviour nobody can predict from any one effect.

**Amended by [ADR-0041](0041-decoys-in-the-contact-stream-and-per-observer-jamming.md)
D2 (Issue #36 follow-up), narrowly: the key gains the observer.** An effect is
keyed by the pair — who is reading, and what they are reading — rather than by
the target alone. Everything else above is unchanged and still tested: the
surface is still `Observation` to `Observation`, `ShipTruth` is still not an
input, effects still replace rather than stack within a key, and the deception
still has no wire representation. Only the key changed, because jamming is a
relationship rather than a property of a hull: it falls off with range and
respects the emitter's arc, and an effect keyed by the target alone had to use
source strength, which degraded a distant observer's scans exactly as hard as an
adjacent observer's while the interference field the same emitter fed applied
both falloffs. The two halves of one emitter's effect disagreed.

The deception is recorded server-side on `ContactRecord.spoofed` and has no wire
representation at all. `Provenance` deliberately has no "spoofed" constant: a
decoy reports the provenance it imitates. Handing the client a flag for
"this contact is fake" would disclose the answer the whole subsystem exists to
withhold.

### D16 — The one view that names the target is permissioned and audited

`PermissionedKnowledgeInspector` is the only reader that bypasses a projection.
It names the target ship and says whether the values are a deception, so it is
deliberately awkward: it needs an operator the server granted the capability to,
it is rate-limited per operator and bounded in how many operators may hold rate
state, and every admitted read costs an audit entry.

Permission is checked before any rate state is allocated and before any observer
is looked up, so an unauthorised caller can neither fill the bounded map nor
learn from the refusal whether the observer they named exists. The audit ring is
bounded and drops oldest: a trail that can be grown without limit by calling the
thing it audits is a memory-exhaustion path, and one that blocks when full turns
observability into an availability risk.

## Threat model and evidence

The property to defend is that a client receives exactly what its observer
earned, under every combination of tier, role, contact state, decay, sharing,
reconnect, and electronic warfare.

`KnowledgeLeakTest` is the sweep. Every hidden number in the fixture is a
distinctive 64-bit sentinel; the test encodes the real wire payload and scans the
bytes for each sentinel at every alignment. The method is deliberately crude,
because a subtle check is a check that can be fooled — a leaked field would have
to be re-encoded in some other representation entirely to escape it. The sweep
covers six station roles across three tiers and compares the secrets found
against a list derived from the roles rather than from the matrix, so it is an
independent statement of the same policy rather than a restatement of it.

It also covers the cases that are easy to get right once and lose later: the
target's `ShipKey` never appears in any payload at any tier or role; a decayed
deep contact stops carrying what its depth no longer grants; a role change
empties the payload rather than laundering the old intelligence; a crewmate
receiving a shared contact receives only what their own role holds; an observer
who never detected the target receives nothing for it; and a destroyed target's
fate is not disclosed, only the loss of the track.

`ContactPayloadCodecTest` covers the other direction — crafted payloads. A
truncated frame, a padded one, a wrong version, an impossible count, an unknown
ordinal, an exact value claimed under a banded field, and a deep field claimed at
a shallow tier are all refused, and the refusal names the structural problem
rather than the value that failed to parse.

## Scale evidence

`KnowledgeScaleTest` fills an observer's set to each tier's declared cap with
fully populated targets, encodes the real payload, and compares the measured
bytes with the budget the tier claims — so "the budget is feasible" is a number
this build produced rather than a number the specification asserted about itself.
The measured saturated snapshots are 4,056 B at S, 11,132 B at L, 15,896 B at M,
and 19,072 B at Fleet, against declared worst cases of 8,688, 22,512, 32,160, and
38,592 B and refresh allowances of 9,824, 26,208, 39,320, and 52,424 B. The
declared worst case is the number the budget is built from and the measurement is
roughly half of it, because the declared per-contact cost is the cost of a hull
that carries every field the matrix allows to its entry cap. A one-contact delta
is under a quarter of a thirty-two-contact snapshot, and ageing a saturated fleet
observer touches the contacts whose deadline arrived rather than the whole set.

These are structural measurements of payload size and work counts, not timings.
No performance improvement is claimed, and ADR-0003's `ref-server` remains
unregistered, so no absolute production budget is asserted.

## Consequences

- Later sensor work implements `ObservationInput` → `Observation` and calls
  `KnowledgeLedger.observe`. It inherits the disclosure rules rather than
  restating them, and it cannot introduce a leak in the projector or the codec
  because neither can reach a truth object.
- `SensorCapability` and `ObservationInput` declare the geometry, range,
  occlusion, environment, and revisit inputs a scanner must answer in, without
  computing any of them. `ObservationInput.withinEnvelope` is the only geometry
  decision this issue makes: inside range, inside arc, not occluded.
- Issue #35's discovered subsystem and frequency targeting, and Issue #36's
  locks, guidance quality, and EWAR degradation, have their extension points:
  the matrix rows, `SpoofOverlay`, and `SpoofEffect`.
- Nothing is wired into the live bootstrap. There is no sensor to drive the
  ledger yet, and registering an unfed ledger in production would be the
  placeholder scaffolding the working agreement forbids.
- `dev.voidcraft.contract.component.ObserverRelation` keeps its coarse
  owner/allied/unauthorized split for component replication. Issue #9's
  disclosure question is "may this observer see their own ship's components",
  which is not a contact question; merging the two would give component
  replication a per-observer contact set it has no use for.
- No `VISION.md` milestone is claimed. This is the Phase 11 architecture record
  that Issue #35 implements against, and the roadmap box for #34 is checked
  because its stated outcome — an accepted knowledge/disclosure contract with
  payload threat tests — is what this record and its suites are.

## Amendment (2026-10-14): `HULL_SILHOUETTE`

[ADR-0134](0134-hull-silhouette-knowledge-field.md) appends one row: `HULL_SILHOUETTE`, an existence flag from
`BETTER` up, with no role gate and one entry. It gates a separate channel that carries a contact's exterior-only
voxel shell. The shell itself is never a contact field, because it would not fit D11's per-contact budget.

The flag itself is two bytes in a contact (the field id and the existence tag). With it, a saturated `BETTER` Tactical
contact encodes at 242 bytes, so `KnowledgeBudgetCostTest` failed against the 240 above, as it is meant to. The
per-contact cost below `DEEP` is now 248 bytes (`KnowledgeBudget.CONTACT_BYTES`). Every tier still refreshes its whole
contact set in its eight-second window: the tightest, S, needs `17 x 248 + 3 x 1536 = 8824` bytes of its 9,824.

## Tactical amendment

WEAPONS receives Science fields at the earned depth. This grants no reverse access or command authority.
See [ADR-0191](0191-tactical-analysis-and-aim.md) for the wire contract and tests.
