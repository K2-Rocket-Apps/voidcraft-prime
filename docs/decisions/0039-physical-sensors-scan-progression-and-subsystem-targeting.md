# ADR-0039: Physical sensors, scan progression, and entitled subsystem targeting

- **Status:** Accepted
- **Decision date:** 2026-09-13
- **Owner:** Issue #35
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md),
  [ADR-0022](0022-shield-frequency-warfare-and-impact-feedback.md),
  [ADR-0027](0027-authoritative-production-damage-engine.md),
  [ADR-0031](0031-per-observer-sensor-knowledge-and-disclosure.md), and
  [ADR-0036](0036-guided-weapons-lock-contract-and-point-defense.md)
- **Verification:** `SensorSuiteMathTest`, `ScanProgressionTest`, `SensorGeometryTest`,
  `EmissionMathTest`, `SensorSweepTest`, `PhysicalDiscoveryTest`, `DiscoveredSubsystemsTest`,
  `SensorExtensionCodecTest`, `SensorObserverSyncTest`, `SensorStationHandlersTest`,
  `TargetSolutionServiceTest`, `KnowledgeLockQualityProviderTest`, `ScienceProjectorTest`,
  `SensorPayloadSecrecyTest`, `SensorScaleTest`, `ScienceProjectionCodecTest`,
  `ScienceReportPacketTest`, `ScienceReplicationHookTest`, `ScienceHudPresentationTest`, and
  [`verification/issue-35-sensor-targeting`](../../verification/issue-35-sensor-targeting/README.md)

## Context

ADR-0031 built the knowledge model and stopped, deliberately, at the edge of the sensor. It
declared what a contact is, what each tier discloses, how depth decays, and what the projection
and the wire format look like — and it recorded that "nothing is wired into the live bootstrap.
There is no sensor to drive the ledger yet, and registering an unfed ledger in production would be
the placeholder scaffolding the working agreement forbids."

So the repository had a confidentiality boundary with nothing behind it. `KnowledgeLedger.observe`
was an ingress no caller reached; `ObservationInput` and `SensorCapability` were a declared
vocabulary nothing computed; and the one thing that did consume target state in production —
`DefaultLockQualityProvider`, which guided every missile — was a bounded range falloff whose own
javadoc said it was "deliberately not real sensors" and named this issue as its replacement.

The gap that mattered most was not the missing hardware. It was that *nothing connected knowledge
to consequences*. A crew could not learn a shield frequency, so Issue #22's frequency warfare had
no discovery path and only worked between players who told each other numbers out of band. Tactical
could not aim at a component, so Issue #27's per-component damage had no targeting path. And a
guided round could lock any hull inside two kilometres whether or not anybody aboard had ever
looked at it, which made scanning a thing the fiction described rather than a thing the simulation
rewarded.

This record fixes the sensor hardware, the progression from a return to a tier, the mapping from a
disclosed subsystem to a physical component, the two station commands that drive it, and the
server-owned target solution weapons consume instead of raw state.

## Decision

### D1 — Hardware first: a ship sees with components, or it does not see

Two registered component types, `voidcraft:sensor/search_array` and `voidcraft:sensor/survey_array`,
found through one capability so the sweep's cost is proportional to installed arrays rather than to
hull size. Two rather than one because the trade between reach and coverage is a building decision
before it is a mode decision: the search array is wide, short, fast to revisit, and **cannot ever
produce an analysis**; the survey array is narrow, long, slow, hot, and is the only instrument on
the ship that can. A crew that wants intelligence fits the instrument for it.

`SensorMode` then trades within whichever array is installed — `PASSIVE`, `ACTIVE`, `FOCUSED` — as a
table of permille multipliers over range, arc, quality, revisit, analysis time, and heat, plus a
ceiling on the tier the mode can ever earn. Expressing the trade as a table rather than as branches
is what keeps balance a server setting: retuning a mode is editing `SensorMode`, not editing
`SensorSuiteMath`.

`SensorSuiteMath` is pure arithmetic over that table and the array's own damage, power, and heat.
It holds no constant an operator cannot retune. An array is silent for four independent physical
reasons, each a state the rest of the simulation can already put it in: no power, destroyed or
inoperative, damaged past its tuned floor, or saturated with heat.

The suite is the best of its arrays rather than their sum, with one deliberate exception. Range,
arc, and depth are the best single array's, because two mediocre dishes do not see further than one
good one; cadence is the fastest array's, because the ship re-observes as often as any one array
can; and simultaneous targets add up, because each array tracks its own.

### D2 — Depth is bought twice, with signal and with time; the signal never leaves the server

`ScanProgression` turns an `ObservationInput` and a `SensorCapability` into a tier and a confidence.
Signal falls linearly to nothing at the stated range, falls off the boresight to a configured floor
at the arc's edge, is attenuated by the environment, and is *raised* by how loudly the target is
running. `ScanThresholds` states what each tier costs.

A frigate parked alongside is a bright return and still only a detection until the suite has held
it; a faint contact held for an hour never becomes an analysis. That is what makes a deep scan a
commitment rather than a consequence of being close.

**The disclosed confidence is a function of the earned tier and nothing else**, and that is a
confidentiality decision rather than a modelling one. The obvious implementation — disclose the
signal that earned the tier — shipped first and was a leak twice over. The signal is
`suiteQuality × rangeFalloff × (1 − attenuation) × aspectFalloff × emissionGain`, and every term but
range and emission is a fact about the observer's own ship. Confidence is not a `KnowledgeField`, so
it passes `DisclosureMatrix`, `TruthReduction` and `ContactProjection`'s own validator entirely
unchecked. A bare detection therefore carried a metre-accurate range where `RANGE_BAND` grants a
one-kilometre bucket, and a live read-out of whether the target had raised shields, spun its reactor
up, or started moving — three things the matrix gates behind a classification and an analysis. An
independent adversarial review demonstrated both against the real wire payload.

Deriving confidence from the tier makes both impossible rather than merely harder, because the tier
is already disclosed: the observer learns nothing from confidence they were not already told. What
is lost is distinguishing a strong return from a marginal one within a tier, and that is the right
thing to lose — ADR-0031 defines confidence as "how far the observer's believed values may have
drifted", which is a statement about staleness, and the projector's ageing is what supplies it. The
exact signal is still computed, still decides the tier, and lives on `ScanReturn.signalPermille`,
which no projection carries and no codec can encode.

Nothing in this function can see the target. `ShipTruth` is not a parameter — the property is
enforced by the signature rather than by a test, which is worth saying plainly because an earlier
draft of this record claimed a test asserted it and the test could not have failed.

### D3 — The ship sweeps; the crew observes

Arrays belong to a hull, so `SensorSweep` computes the geometry and the signal once per candidate
and then turns it into a tier once per seat. A Science officer and a Helm officer on the same bridge
get the same return and different disclosures, which is the shape ADR-0031's role gating assumes.
Computing per seat instead would multiply the geometry by the crew and let two officers' contacts
drift apart for no reason a player could see.

Which array earns the tier is decided per array and not by signal alone, and this was a defect
before it was a rule. A wide search dish can have the cleanest look at a hull and still be incapable
of an analysis; the narrow survey array beside it may return a weaker signal and be the only
instrument that can resolve a subsystem. Folding the arrays into one signal first and deciding depth
afterwards attributes one dish's look to another dish's capability — which is exactly the "a better
sensor grants a tier" shortcut `ScanTier` exists to rule out.

### D4 — Depth is spent before it is read

The deepest tier any seat earns decides how much of the target's physical state is read at all. A
fleet nobody has analysed costs no component-registry windows and no shield reads beyond presence
and strength.

This is a work budget and explicitly **not** a second permission check. `DisclosureMatrix` remains
the only thing that decides what reaches whom, and a contributor that ignored the tier entirely
would be slower but equally safe. Saying so in the contributor's own javadoc matters: a reader who
believed the tier parameter was a disclosure gate would eventually "optimise" it into one, and a
confidentiality property that depends on a performance hint is a property waiting to be lost.

An adversarial review confirmed this the hard way: the contributors *do* emit above the budget —
`WEAPON_MOUNT_CELLS` is populated at a bare detection — and nothing escapes, because
`TruthReduction` gates every field on the matrix before constructing it and the record and the
projection both re-check. The budget is a hint, and the hint being wrong is harmless.

### D5 — Physical state is read from the registry and the shield bank, and nothing is invented

`ComponentTruthContributor` and `ShieldTruthContributor` are the only two contributors this issue
ships, and every number they produce is read from a live `ComponentRecord`, its type-owned
extension, or a live `ShieldBankSnapshot`. There is no sensor-only model of a ship that could drift:
a mount that was destroyed stops appearing because the registry says so, not because a cache was
invalidated, and `PhysicalDiscoveryTest` asserts exactly that by removing a component and
re-scanning.

Four fields get no contributor, for three different reasons worth stating rather than leaving to
inference. `CARGO_MANIFEST` has no cargo system to read, so a manifest would be invented.
`HULL_INTEGRITY_BAND` has no per-ship integrity aggregate, and building one inside a sensor issue
would be the unrelated scope the working agreement forbids. `CREW_COUNT` and `INTERNAL_LAYOUT` are
the interesting case: compartment layout is *already* behind
`PermissionedCompartmentInspector`, which ADR-0034 put there precisely because interior layout is
what an enemy must not be able to ask for. Reaching around that gate from the sensor package would
be the widening it exists to prevent, so `INTERNAL_LAYOUT` has to arrive through it rather than
beside it. Per ADR-0031 Decision D3, a field with no contributor discloses nothing at all, which is
the correct answer in all four cases and not a silently reduced criterion.

Two disclosures are worth naming for what they actually mean. `REACTOR_OUTPUT_EXACT` is the
generation the hull's own generators *declare*, not the watts it is drawing this tick, because that
is what a scan of somebody else's hull can resolve: you can see the plant they built, not the load
they are carrying. And `STRUCTURAL_WEAKNESS` is the components that are already hurt, worst first —
which makes it a consequence of damage the target has actually taken rather than a static property
of its design, and is why it is gated to `WEAPONS`: it is an aiming instruction, not an
intelligence datum.

### D6 — A subsystem target is a server-side join, never a client-held component identity

A deep scan discloses parallel lists — subsystem class, health, and ship-local cell — ordered by
component key and capped by the matrix's own entry limits. `DiscoveredSubsystems` records, against
those same indices and **server-side only**, the `ComponentKey` and the `ComponentRevision` each
entry came from. Tactical then designates "subsystem 3 of contact 7" and the server does the join.

A client therefore never holds another ship's component identity, and could not use one if it
forged it: the mapping is per observer and `resolve` is scoped by observer, so a borrowed index
behaves exactly like an invented one — the same property ADR-0031 Decision D9 gave contact tokens.

The revision is what makes the reference *versioned* rather than merely stable — but **freshness is
the age of the analysis, not a comparison against the target's live state.** Comparing the
discovered revision against the component's current one is the obvious way to decide whether a scan
is out of date, and it shipped first. It is a live per-component feed: an observer holding a stale
analysis could poll it, learn the exact moment a named component was repaired or destroyed, and do
so without rescanning and without the reading ever decaying — while `SUBSYSTEM_HEALTH` is
analysis-tier and role-gated precisely so that knowledge is earned and perishable. A review
demonstrated both the destruction and the repair edge.

So `TargetSolutionService` never reads the component registry at all. The solution says how old the
analysis behind it is, which is a fact about the observer's own knowledge, and an analysis past its
freshness window pays for it in quality. A weapon aimed at a component that has since been destroyed
simply misses, which is the correct outcome and tells the shooter nothing in advance.

### D7 — Entitlement is the disclosure that happened, and every refusal looks the same

A subsystem is selectable only if the observer's role earned the field that actually carried it.
`SubsystemIdentity` records, at scan time, whether each component's cell went out under
`WEAPON_MOUNT_CELLS` or `STRUCTURAL_WEAKNESS`, and `TargetSolutionService` decides on that. The
consequence falls straight out of ADR-0031's matrix rather than being designed on top of it:
`SENSORS` earns `SUBSYSTEM_CELLS`, which carries every component the analysis resolved, so Science
may name any of them; `WEAPONS` earns mount cells and weak points, so Tactical may name a mount or a
weak point and nothing else; Helm earns neither and may name nothing.

The first implementation matched the designated subsystem's *cell* against the cells the observer
held, which looks equivalent and is not. The component registry does not enforce one component per
cell, so a generator sharing a cell with a weapon mount was authorised by the mount's disclosure — a
review demonstrated Tactical aiming at, and being told the class of, a reactor it had never been
told existed. Recording which field carried each component removes the coincidence, and removes the
unit question a coordinate comparison also had (a banded cell vector would have been compared
against raw cell coordinates with no check on the quantum).

**Every subsystem failure returns one refusal.** The obvious design distinguishes "you never
analysed this target", "that index is outside your analysis", and "your role does not disclose that
subsystem", and telling an operator which reads as a courtesy. It is a probe: an observer walking
the index space learns how many subsystems the target has and which of them exist but are not
theirs, and `SUBSYSTEM_INVENTORY` is analysis-tier and `SENSORS`-gated, so that count is a quantity
Tactical never earns. It arrived through the refusal channel rather than through the matrix, which
is precisely the shape ADR-0031 Decision D14 merged `CONTACT_UNAVAILABLE` to prevent. The operator
loses the distinction; that is the price, and it is the right way round.

### D8 — Weapons consume a solution, and guidance steers by knowledge

`TargetSolution` is the server-owned contract: the *believed* position and velocity with their
uncertainty, a `LockQuality`, the tier and confidence behind them, and an optional subsystem aim
point. It lives in `voidcraft-domain`, so ADR-0002's module graph is what keeps it off the wire —
the codec that writes bytes cannot name it. What Tactical is shown is a separate
`TargetSolutionProjection` in `voidcraft-contract` carrying the opaque token, the quality, and the
subsystem's own disclosed index and class, and nothing that identifies the target.

Quality is confidence, aged, then capped by tier. The cap is the gameplay claim: no amount of
confidence in a bare detection produces the solution a classification does, so a ship that shoots at
things it has not looked at shoots badly however recently it saw them.

A seat's standing designation is what makes subsystem targeting consequential rather than
decorative, and it is read here: where a seat has designated this target, the quality is the one
that designation solves to, so aiming with an analysis that has gone stale degrades the ship's lock
and re-scanning restores it. Without that read the designation was stored and never looked at, and
selecting a subsystem changed nothing any weapon could observe.

`KnowledgeLockQualityProvider` replaces `DefaultLockQualityProvider` rather than wrapping it, and
the difference is the point. Under the range falloff, every hull inside the envelope was lockable,
so guidance was a property of geometry. Now a target nobody aboard has detected produces
`LockQuality.NONE` at any range: an unscanned ship at point-blank is not a hard shot, it is not a
shot. A range term left underneath would have preserved exactly the behaviour the swap exists to
remove.

The ship's fire control takes the best quality any seat aboard holds, because the whole bridge's
picture is available to it. Keying it to one nominated seat would make guidance depend on which
chair somebody happened to be sitting in.

### D9 — Science and Tactical drive it through the shared command surface

Two new `StationCommandKind`s, each with a real handler, filling the first two of ADR-0018's
declared `SENSORS`-domain and targeting extension points: `voidcraft:sensor.set_mode` on the
`SENSORS` domain, and `voidcraft:targeting.select_target` on `WEAPONS`. Both are desired state — a
mode and a designation are standing settings, and losing one of two in a tick loses an intermediate
value rather than an action.

Mode is commanded per array, because a crew that wants one dish surveying a bearing while another
keeps watch is making exactly the trade D1 exists for. A ship-wide mode would take it away.

A designation is stored only once it has produced a solution, so the standing selection a weapon
reads is always one the crew holds knowledge for, and `SensorStationHandlersTest` asserts that a
refused designation does not become one.

### D10 — Knowledge belongs to a seat, and the seat set is the session set

An observer is resolved **from the session**, not from the actor and ship. Nothing stops one player
holding two open sessions at two consoles within proximity, and resolving by the pair evaluated a
Tactical command against whichever of their seats the ledger iterated first — the wrong seat's
knowledge, the wrong seat's entitlement, and a designation filed under an observer that standing up
from the Tactical console would never retire. ADR-0031's "knowledge belongs to a seat" holds only if
the lookup is by seat.

`SensorObserverSync` reconciles observers against open station sessions every tick rather than
subscribing to session events. A missed event leaves a phantom observer accumulating another crew's
intelligence forever; a reconciliation that runs every tick is self-correcting by construction, and
its cost is bounded by the session count the station policy already caps.

An observer's identity is its session's, which makes ADR-0031 Decision D13's reseat rule fall out of
the identity rather than being enforced on top of it. Standing up ends the session and retires the
observer; sitting down elsewhere opens a new session with a new, empty contact set. There is no
route by which a Science officer's analysis follows them to the Helm chair, because the thing that
held it no longer exists.

Retiring an observer clears every store keyed by it, not only the ledger. A subsystem mapping or a
standing designation that outlived its observer would be a server-side store a player can grow
without bound by repeatedly sitting down and standing up.

### D11 — Sensors are a real power load, and the uncertainty a client sees is not

Two decisions that look unrelated and share a principle: a number is only honest if the thing it
describes is real.

Sensor arrays are registered as continuous attached loads in `PowerAllocationSystem` at their tuned
draw, in the `NORMAL` band — shedding before weapons and after life support. `SensorPowerPort`
reads *served* rather than demanded watts, so "the reactor browned out and we went blind" is an
outcome the simulation produces rather than one the fiction describes. Putting arrays in the same
band as the guns would make a brown-out silently blind a crew at the moment they most need the
picture.

The believed position is also genuinely believed: the sweep snaps it onto a grid as coarse as the
uncertainty it reports. The sigma was computed, carried, and never spent in the first
implementation, so a marginal contact three kilometres out plotted to the centimetre exactly like
one alongside — truth wearing the word "estimate", and at `DEEP` an exact transform. Snapping rather
than perturbing, and no randomness: a deterministic reduction survives a restart, is identical for
two observers who earned the same tier, and cannot be averaged away by watching a stationary contact
long enough, which repeated random error can.

`ScanProgressProjection` gives Science its scan progress and an uncertainty *band*, and
deliberately does not give it a metre-valued position sigma. The server's own sigma grows with
range, so a client handed it could invert it and recover the exact distance to the target — which is
precisely what `RANGE_BAND` exists to withhold, arriving through the field meant to express humility
about the estimate. Banding a range-derived sigma narrows that leak rather than closing it, because
the band still moves when range moves. The band is instead a pure function of the tier and
confidence *already disclosed on the contact* — and now that confidence is itself a function of the
tier (D2), the band carries no range term at any remove. `ScienceProjectorTest` asserts that the
projector introduces no term of its own, and separately that two contacts swept at ranges eight
times apart band identically. Progress and the deepest reachable tier are likewise the
observer's own clock and their own hardware.

### D12 — Every stage is bounded, and the world view is a domain composition

`SensorSweepBudget` caps ships per tick, candidates per ship, occluder checks per line of sight, and
analysed targets per observer. Ships are visited round-robin from a rotating cursor in a stable key
order, so a server with more ships than the budget sweeps them all more slowly rather than sweeping
some of them never — measured degradation rather than a cliff, and `SensorScaleTest` asserts a full
round-robin covers the whole fleet exactly once.

Occlusion tests a bounding sphere rather than marching a ray through a ship's voxels. That is
coarser than the hull's real shape and deliberately so: an exact line of sight would be unbounded
per-contact work every sweep, and the sphere errs towards hiding the contact, which is the safe
direction for a confidentiality boundary.

`ShipDirectorySensorWorldView` is the production `SensorWorldView` and contains no Valkyrien Skies
type and no platform type. Everything a sweep needs about the world is already behind
`ShipDirectory` and `ShipStatePort`, so the sweep's view of the world is a domain composition with
domain tests, and **this issue adds no adapter code at all**. That is the return on ADR-0002's port
boundary, paid in full for the first time.

Live array heat and revisit cadence are held in `SensorArrayRuntime` rather than persisted on the
component. Persisting them would mean a component mutation — and therefore a revision bump and a
dirty ship — twenty times a second for every dish on every hull. A restart starts arrays cold and
ready, which is cheap and physically sensible: a server that was down is a server whose dishes
cooled. The commanded mode does persist, because an operator decided it.

### D13 — The Science publication path: one bundled report, sent only when it changes

The first accepted version of this record shipped `ScienceProjector` and `ContactProjector` fully
unit-tested and called by nothing. The reopened issue's own scope was exact about what was missing:
a production caller, a wire codec for each new projection, a packet, and a console that renders
contact confidence, freshness, scan progress, discovered facts, and uncertainty. Auditing the gap
turned up a second one the reopen text did not name: the pre-existing Issue #34 `ContactProjection`
pipeline — the disclosed confidence, freshness, and fact set the acceptance criterion also names —
had exactly the same problem. Nothing called `ContactProjector` in production either, and no Science
console existed to render any of it. Shipping only the two new projections would have left the
criterion's first three clauses unmet by construction, so `ScienceReplicationHook` publishes all
three together.

`ScienceProjection` bundles `ContactProjector`'s `KnowledgeProjection`, `ScienceProjector`'s
`List<ScanProgressProjection>`, and — only for the observer who actually holds one —
`ScienceProjector`'s `TargetSolutionProjection`. They are bundled rather than sent as three
independent streams because a console reading them apart could disagree with itself about which
tick each part described; a single report cannot.

The knowledge section is not reserialized by the new codec. `ScienceProjectionCodec` embeds
`ContactPayloadCodec`'s own output length-prefixed, so the one place that already enforces
`DisclosureMatrix` over a contact set stays the only place that does, and the new codec adds only the
two fields the matrix does not govern: a scan-progress band, which is a pure function of an
already-disclosed tier and confidence (D11), and a solution summary, validated by
`TargetSolutionProjection`'s own constructor.

Unlike `DecompressionReplicationHook`, this hook needs no per-ship fan-out coordinator. A knowledge
holder is already resolved one-to-one with an observer by `KnowledgeLedger.all()` — Science and
Tactical knowledge is per seat, not per ship shared by several viewers — so the only bandwidth
discipline worth having is not resending a report that has not changed, which the hook does with a
plain equality check against the last one queued for that observer's actor. The solution section is
computed by calling `TargetSolutionService.solve` a third time — after `TargetSelectionHandler` and
`KnowledgeLockQualityProvider` — on the same standing designation, which is consistent with both
existing call sites' own reasoning that a cached solution would be a second source of truth for
something a cheap function already answers.

The console itself is a HUD overlay, not a new console block or screen, on the same split D9's
sibling issue used for shield feedback: `ScienceHudPresentation` is a pure join of a contact with its
own progress entry and a read of the observer's own solution, engine-agnostic and unit-tested the
same way `ShieldImpactPresentation` is, and `ScienceHud` only formats what the client already
received. Nothing here computes a fact; the wire payload already carries everything shown.

Two reviewers ran against this addition with different briefs — one on confidentiality and the
ADR-0002 module boundary, one on correctness, dedup logic, and test/style consistency. The
confidentiality reviewer found no leak and confirmed `checkArchitectureSources`/
`checkArchitectureBytecode` pass with zero violations over the new files. The correctness reviewer
found the dedup and reconnect logic sound (traced through `SensorObserverSync`'s session-tied
retirement rather than assumed) but caught two real, minor issues, both fixed: `ScienceProjectionCodec`
wrote a `ScanProgressProjection`'s uncertainty band and band count via a raw `writeByte` with no upper
bound, which `ScanProgressProjection`'s own constructor does not cap either — a band count above 255
would have silently truncated instead of being refused, latent rather than live since the only
production caller uses the five-band default; it now rejects anything wider than a wire byte before
writing, with a regression test. And `ScienceHud` rendered its two lines with `Component.literal`
rather than `Component.translatable`, inconsistent with `ShieldImpactHud`'s own convention this
section claims to follow; it now uses translatable keys under `voidcraft.science.*`.

A closer re-reading of acceptance criterion 4's own wording after that review round found a third
gap neither reviewer's brief was scoped to catch: "discovered facts" is plural and means the facts
themselves, and the first cut of `ScienceHudPresentation.ContactRow` carried only `fields().size()`
— a count, not a description. `ContactRow` now carries `facts()`, one short string per disclosed
field describing exactly the shape `DisclosedValue` already carries (a bucket index and its bucket
count, an exact value, or a quantised vector) and nothing finer, so the description can never
disclose more than the wire value the client already held.

## What independent review found

Two reviewers ran against the first implementation with deliberately different briefs — one
adversarial on confidentiality, one on correctness, scope, and the honesty of the evidence — on the
ADR-0002 D8 bar this repository applies. Both found real defects, every one of them is fixed above,
and each fix carries a regression test naming the defect it closes. That is the point of recording
them rather than quietly correcting them: several were mistakes a careful reader could make again.

**The confidentiality reviewer found four leaks and two unbounded stores.** Disclosed confidence was
the raw signal, inverting to a metre-accurate range and to the target's shields, reactor and speed
(D2). Subsystem entitlement matched on the cell alone, so a component sharing a cell with a weapon
mount inherited the mount's disclosure (D7). Three distinguishable subsystem refusals let an
observer count a target's subsystems by probing indices (D7). Staleness was computed against the
live registry, which is a free, non-decaying, per-component destruction and repair feed (D6). The
"estimate" was the target's exact transform with an unused sigma beside it (D11). And
`SensorArrayRuntime` grew by one entry every time a dish was destroyed and rebuilt, its own
documented bound being dead code (D12).

**The correctness reviewer found two blockers in the tuning.** Every array was handed the suite's
*fastest* revisit interval, so fitting a search array beside a survey array drove the survey array
at roughly three times its tuned rate until it cooked itself — owning both instruments was strictly
worse than owning one, inverting D1's whole claim. And `SensorMode.FOCUSED` made more heat per sweep
than its own interval could shed, so the mode that exists for fast analysis could not produce one at
any range, which left exactly one configuration in the build able to reach `DEEP`. Both are fixed,
and `SensorSweepTest` now asserts the sustainability invariant for every mode of every shipped type
rather than leaving it to arithmetic nobody re-does.

Both reviewers also found tests that could not fail — a heat test asserting the array *did* sweep, a
band test comparing one function call to an identical one — and overstatements in this record and in
the verification README. Those are corrected rather than defended; where a claim was true only
because a signature made it true, it now says so.

## Threat model and evidence

`SensorPayloadSecrecyTest` is this issue's half of ADR-0031's sweep, and it tests what that issue
could not: that the *scanner* — which reads live shield banks and a live component registry, and
which now holds real component identities per observer — puts none of it on the wire. The method is
the same and deliberately crude: every secret is a distinctive 64-bit value, the real payload is
encoded through the real codec, and the bytes are scanned for it at every alignment.

It covers the target's `ShipKey` at all six roles; every resolved `ComponentKey`, including for the
role that named the component; the exact shield frequency, present for Science and absent for
everyone else; the reactor output, absent for Tactical at a confirmed `DEEP` tier so the assertion is
a role gate rather than a depth one; the cell-bearing fields against the matrix's own role split;
an analysis that decays and stops carrying the frequency it bought; and an observer who never
detected the target receiving nothing at all.

The sentinel method is structurally blind to one class of leak and the suite now asks about it
directly. A secret carried in a *derived* field — confidence is sixteen bits computed from the
signal, not a 64-bit value copied from truth — cannot be found by scanning for needles, which is why
the confidence leak survived the original sweep untouched. Two cases now compare whole payloads that
differ only in the target's range, and only in the target's behaviour, and require them to be
identical in the field that carried both.

One detail is worth recording because it is a trap the method sets for itself. The fixture mints
component keys from a distinctive high value on purpose: a key of 1 is seven zero bytes and a small
one, a sequence that occurs by chance in almost any payload, and a test that searched for it would
fail on encoding noise rather than on a leak.

## Scale evidence

`SensorScaleTest` measures the bound rather than asserting a timing. A sixteen-ship fleet with
sixty-four seats and eight hundred components sweeps the same number of ships per tick as a
four-ship fleet with two seats and eight; candidates considered stay inside
`shipsPerTick × candidatesPerShip`; an analysis of a 514-component hull resolves at most the
matrix's sixteen-entry inventory cap; and the live array runtime holds one entry per installed
array and no more.

The measured figures on the machine that produced this record are in
[`verification/issue-35-sensor-targeting`](../../verification/issue-35-sensor-targeting/README.md).
They are structural work counts and elapsed nanoseconds, not a performance claim: no improvement is
asserted, ADR-0003's `ref-server` remains unregistered, and the suite deliberately asserts on the
work counts rather than on the timings, because a threshold that depends on the runner is a flake
waiting to happen.

## Consequences

- Issue #36's electronic warfare has its seam already built and already exercised: `SpoofOverlay`
  sits between the sweep and the ledger, every return passes through `distort`, and the tick driver
  expires effects before the sweep rather than after so an effect never applies one tick too long.
- `DefaultLockQualityProvider` is no longer wired into production. It is kept, with its own tests,
  because it is the scripted-quality implementation a deterministic guidance test wants; nothing
  composes it into the live server.
- `HULL_INTEGRITY_BAND`, `CARGO_MANIFEST`, `CREW_COUNT`, and `INTERNAL_LAYOUT` remain undisclosed.
  Each needs a contributor, and each contributor needs an authoritative source that either does not
  exist yet or sits behind a permission boundary this issue must not reach around. Adding one is
  adding a `ShipTruthContributor`.
- The Science and Tactical consoles now render `ScanProgressProjection` and
  `TargetSolutionProjection` alongside the pre-existing `ContactProjection` picture: D13 closes the
  publication path with `ScienceReplicationHook`, `ScienceProjectionCodec`, `ScienceReportPacket`,
  and `ScienceHud`.
- Hull size is measured from a ship's shield field where it has one and falls back to a stated
  nominal constant where it does not. A real hull-extent port is the follow-up that removes the
  constant; until then the size band for an unshielded ship is a property of server configuration,
  which is documented at both the source and the bootstrap constant rather than left to be
  discovered.
- No `VISION.md` milestone is claimed beyond checking Phase 11's box for this issue. Phase 11 is not
  complete: Issue #36's electronic warfare is still open, and it is the record that closes the phase.

## Tactical amendment

D7 permits named parts from the receiving observer’s own analysis at DEEP.
See [ADR-0191](0191-tactical-analysis-and-aim.md) for the wire contract and tests.
