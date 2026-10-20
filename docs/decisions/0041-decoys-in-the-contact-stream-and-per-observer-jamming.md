# ADR-0041 — Decoys in the contact stream, and jamming that knows who is looking

- Status: Accepted
- Decision date: 2026-09-17
- Owner: Issue #36 follow-up (with #144 and #145)
- Supersedes in part: [ADR-0040](0040-target-locks-guidance-quality-ewar-and-bounded-spoofing.md) D3
  and D5
- Amends: [ADR-0031](0031-per-observer-sensor-knowledge-and-disclosure.md) D15, narrowly

## Context

ADR-0040 shipped electronic warfare with three things written down as undone, and this record closes
them. The honest summary it left was that a decoy "is created, bounded, counter-detected, stored,
expired and inspectable server-side, and it moves nobody's belief"; that barrage degradation "does
not fall off with range or respect the emitter's arc"; and that "no Minecraft block is registered
for either emitter type".

Two of those three rested on a claim that was false, and this record says so before deciding
anything. D5 justified shipping no block by asserting that no gameplay component type in the
repository had one. `voidcraft:power_conduit` and `voidcraft:emergency_cable` do, and placing one
authors a real power component through the production discovery catalog. ADR-0010 D1 had already
assigned this work — "a later gameplay issue registers its block rule together with the real type it
implements" — so the deferral to the #127–#133 epic was deferring something that decision had
already given to whichever issue owned the type.

## Decision D1 — A decoy is a contact, wearing a ship key that is not a ship

A decoy travels the ordinary contact path. `DecoyContactMerge` observes each live projection into
the victim's `KnowledgeLedger` through `observe`, the same ingress a real sensor return uses. The
ledger mints its token from the same per-observer counter, ages it under the same decay policy,
evicts it with the same value comparator, and both projectors narrow it through the same disclosure
matrix. There is no branch downstream that could be found and read the wrong way, because there is
no branch: to every consumer it is a contact.

It has to be this way round. A decoy cannot travel as a section of its own, because a section naming
the decoys tells the observer which of their contacts are fake, which is the answer the subsystem
exists to withhold. The merge therefore happens at the ingress and nowhere further down.

**A decoy carries a signal, not a tier and not a confidence.** Its depth and the confidence a crew
is shown come from `ScanProgression.tierFor` against the observer's own suite and how long they have
held it — the same function every real return goes through. An earlier revision pinned the
confidence to a tuning constant, and an adversarial review separated every decoy in a plot from
every real contact with one integer comparison on a field already on the wire, because no honest
contact can report that number. The same review found the matching tell in scan progress: a decoy
re-observed at a fixed tier sat at "scan complete, still a bare detection" forever, which no real
contact does. Deriving both from the progression closes both, and `ContactRecord.spoofed` is now set
so ADR-0031 D16's audited inspector reports a decoy as the deception it is rather than as an honest
return.

The signal is tuned above the classification floor and below the analysis floor. Above, because a
decoy fire control can never lock is a decoy nobody has to answer: at `BETTER` a decoy solves to a
quality of 700 against an acquire threshold of 420, so it can be locked and shot at, which is the
point. Below, because an analysis reads subsystems and a projection has none to report.

**A decoy wears a real `ShipKey`, from `ShipKey.FIRST_RESERVED_VALUE`'s band.** Every store, index
and comparator in the sensor stack is keyed on one, and a contact carried some other way would be a
contact with a different shape: different code path, different fields, different bugs, and
eventually a client that can tell which of its tracks came down the unusual road. `DecoyIdentity`
hands keys out from one counter in launch order; a key derived from the observer or the tick is a
key somebody can predict, and a decoy whose identity can be recomputed is one that can be
recognised. `ShipIdentityRegistry` refuses to mint into the band, so the two allocations cannot
meet.

**The safety property is spatial, and it is not the one ADR-0040 D3 claimed.** That record argued a
decoy could never be a missile's target because a `TargetRef` names a `ShipKey` and a projection had
none. That was a real guarantee, and it also made a decoy something no crew could see, designate or
waste a round on — which is to say, not a decoy. A decoy now *can* be locked and fired at, because
that is the entire point of one. What makes it safe is that a round damages whatever hull occupies
the space it reaches, never whatever it was aimed at: a round following a decoy arrives at empty
space, finds no claimant, and flies on until it runs out of range. There is no hit validation to
bypass, because the validation was never keyed on the target. `SpoofProjection`'s constructor
refuses a projection wearing a real hull's key outright, so the unsafe object cannot be built.

**What a seat holds is bounded, not only what the store holds.** The store's caps bound live
projections. They did not bound the tracks, because a decoy contact outlives its projection by
design and every launch mints a fresh key, so the two numbers diverge. A review measured four enemy
hulls filling a patrol seat's entire twenty-contact budget with sixteen decoys against a
per-observer projection cap of six, collapsing that seat's real-contact capacity to four — and a
merged decoy at the shallowest tier refuses eviction by a new detection at the same tier, so the
budget stayed full. The merge now drops the oldest decoy tracks beyond the same cap. Those are the
ones already decaying with nothing to renew them, so what is removed is a track on its way out.

**Expiry is the absence of a merge.** Nothing deletes a decoy contact. When a projection stops being
active it stops being re-observed, and the contact goes stale, then lost, then dropped, on exactly
the clock a real contact follows when its hull moves out of range. A decoy that vanished the instant
it expired would be a decoy you could recognise by how it left.

**A decoy is not persisted.** `KnowledgePersister.capture` drops it. The projection behind it is
server-side and is not saved, so a restored decoy would be a track nothing could ever renew, and its
reserved key is one the store hands out again after a restart — which would refresh the old record
instead of acquiring, reusing its token and its accumulated hold time. What the crew sees is
unchanged: a contact that was there before the restart and has since gone stale.

**Sharing is the one place that has to know the difference.** `KnowledgeLedger.shareable` refuses a
decoy. Every bound a decoy has — how many one emitter may place, how many one seat may hold, whether
this operator was good enough to discriminate it — is per observer, and handing one to the rest of
the bridge would spread the deception to seats that were never targeted, past caps never checked and
a discrimination test they never had to pass. One emitter would fool a whole crew for the price of
fooling its worst operator. Refusing is invisible: a seat that does not receive a contact cannot
tell a withheld decoy from a hull nobody else can see.

## Decision D2 — A jamming effect names both ends

`SpoofOverlay` is keyed by the pair, the observing hull and the hull being observed, rather than by
the target alone. `SensorSweep` passes the observing ship it already has in hand, so the sweep needed
no new parameter.

Jamming is a relationship, not a property of a hull. It falls off with range and respects the
emitter's arc. Keyed by the target alone, the overlay had no observer to measure against and so used
the emitter's source strength — which degraded a distant observer's scans exactly as hard as an
adjacent one's, while the interference field the same emitter fed applied both falloffs correctly.
One emitter told a suite it was barely affected and then halved the depth of everything that suite
read. ADR-0031 D15's original justification, that raising your own noise floor is a property of your
hull rather than of whoever is looking, was wrong on its own terms for exactly this reason.

**Both halves now come from one measurement.** `EwarSystem.measure` runs once per tick and both the
interference field and the overlay read its landed values, so they cannot drift apart again through
two call sites falling out of step. It also keeps the candidate query at one per emitting hull
however many consumers ask, which is the bounded-work property `theCandidateQueryIsBounded` pins.

**Which pairs get an effect is per emitter; how hard it bites is the observer's aggregate suite
band.** That split is the whole confidentiality argument, and an adversarial review is why it exists.

The first attempt derived the cap from the individual emitter's landed permille and banded it, on
the reasoning that four buckets disclose nothing finer than a band. That reasoning is wrong, and the
review demonstrated it. Banding coarsens a *single* measurement and does nothing against a repeated
one: the separation at which a victim's cap steps from one band to the next is a strictly monotone
function of that emitter's health, so a victim who edges in and out and bisects the boundary
recovers `SUBSYSTEM_HEALTH` — a `DEEP`, role-gated field — at `BASIC`, with no grant and no scan,
along with the range to the emitter. Seven healths produced seven distinct boundary ranges about
thirty metres apart. ADR-0040 D7 forbids exactly this, in terms.

So the effect's strength is `EwarField.bandAgainstSuite` for the observing hull: the aggregate their
own suite already reports on their `ScienceProjection` every tick. The overlay now discloses
something the observer already had and nothing further, and the two halves of an emitter's effect
agree by construction rather than by two pieces of arithmetic that happen to match.

An observer still learns *which* of their contacts are jamming them, because the pairs that get an
effect are the ones an emitter actually reaches. That is unchanged from before this work — the
overlay was always keyed by the jamming hull — and it is the intended gameplay: a jammer is
something you can tell is jamming.

## Decision D3 — Both emitters are blocks, with the rule that makes them components

`EwarRegistrations` registers a jammer array and a decoy launcher; `EwarDiscoveryRules` registers
the rule that turns a placed one into a component. Both halves ship together, because either alone
is worse than neither: a block with no rule is a decorative cube, and a rule with no block is a
dangling entry the repository already has four of.

Plain blocks rather than block entities, matching Issue #33's conduits. Mode, heat and cooldown
already live in the component registry and the emitter runtime, and a block entity would be a second
home for state that has one, and the first thing to disagree with it.

**Barrage is omnidirectional.** A placed block has no facing state and the discovery rule gives it
an upward boresight, so with the jammer array's 180 degree cone a hull at the emitter's own altitude
sat exactly on the arc edge and anything below it was outside the cone entirely. A player who built
one and fought level with somebody jammed nobody. `BARRAGE`'s arc multiplier now takes any base cone
to a full sphere, which is also what that mode's own description always claimed — it "is wide... and
cares nothing about who is looking", and a noise floor confined to the hemisphere an emitter happened
to be bolted facing is not that. `TARGETED` keeps its beam, because a beam is meant to be aimed, and
aiming one is the blocks epic's to make possible.

Both start in `EwarMode.STANDBY`, the same choice the fixture rig made and for the reason
`AtmosphereDiscoveryRules` gives for a closed door: the safe default is the one whose failure mode is
visible. An emitter that began radiating on placement would jam every scan on the ship that built
it, and the crew's first evidence would be their own sensors quietly getting worse.

Three strings must agree for a placed emitter to work — the Minecraft id, the `BlockTypeId` the
catalog matches, and the asset paths. A typo in any of them compiles, registers, places, and yields
a cube nothing can see. `ClientAssetCompletenessTest` covers the third and both new classes are
added to its arrays, without which it passes green while the blocks render as missing-model
checkerboards. `EwarBlockRegistrationTest` covers the first two, which nothing did.

## Consequences

- A decoy costs the victim a contact slot. It is low confidence and shallow, so `ContactValue` ranks
  it least valuable and it is evicted before real contacts are — which is the right way round, and
  is also why a decoy cannot be used to push a real track out of a full plot.
- Jamming is now worth positioning around. Backing off increases the band a crew reads through, and
  an emitter's arc is something an attacker can work outside of.
- Emitters are buildable, so the subsystem is reachable without developer commands for the first
  time.
- The reserved key band is a new invariant with two holders: `DecoyIdentity` mints into it and
  `ShipIdentityRegistry` refuses to. Anything that mints a `ShipKey` in future has to know.

## Rejected options

**Re-keying `ObserverKnowledge.contacts` by `ContactToken`.** Structurally the most honest answer —
a contact is a track, and a crew may hold two tracks it believes are different ships. It also
rewrites the ledger, the projectors, the delta protocol, the lock registry and the targeting join,
for an issue whose scope is a decoy. The reserved band gets the same behaviour with a diff a
reviewer can hold in their head.

**A separate decoy section on the wire.** Rejected as the disclosure the whole subsystem exists to
prevent.

**Making the overlay recompute geometry per seat.** `SensorSweep`'s own contract is that geometry is
computed once per candidate and turned into a tier once per seat. Having `EwarSystem` do the
geometry and hand the overlay a finished per-pair effect keeps that property intact.

**Regenerating `gradle/verification-metadata.xml` wholesale for #144.** No version changed, so the
resolved graph and lock state are identical and only checksums moved. A full rewrite would churn 271
components and risk dropping the four `trusted-artifacts` rules for locally generated archives.

**Replacing each stale checksum rather than trusting both.** Tried first, and CI went red on the
same forty artifacts — the mirror of the original failure, because the shared runner's cache holds
the original files while upstream serves the republished ones. Both are authentic; neither alone is
right. Each entry now carries the republished value with the original as an `<also-trust>`. That is
defensible only because the two files were shown to be the same code, class for class; without that
evidence an `also-trust` is just a way of making a red build green.

**A distinct refusal reason for a replayed inspection tick (#145).** `KnowledgeRefusal` is in
`voidcraft-contract`'s `ContactQueryResponse`, so a new constant widens a network contract to
describe something only a server-side operator console can reach, and cuts against that enum's rule
that every reason is uninformative. `RATE_LIMITED` is in any case exactly what a replayed tick is.

## Amendment (2026-10-14): a decoy wears its launcher's shape

[ADR-0134](0134-hull-silhouette-knowledge-field.md) D5:
- `DecoyContactMerge.imitate` gives a decoy the `HULL_SILHOUETTE` field every hull carries.
- The silhouette replication sends the shell of the decoy's launcher, read server-side from the observer's own
  projections.
- A decoy's shell is therefore its launcher's, byte for byte, and adds no tell of its own. A classified decoy still
  lacks the component, shield and combat-status fields a classified hull carries (#220); ADR-0134 D5 says so.
