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
  `SensorPayloadSecrecyTest`, `SensorScaleTest`, and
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

### D2 — Depth is bought twice, with signal and with time, and neither substitutes for the other

`ScanProgression` turns an `ObservationInput` and a `SensorCapability` into a tier and a confidence.
Signal falls linearly to nothing at the stated range, falls off the boresight to a configured floor
at the arc's edge, is attenuated by the environment, and is *raised* by how loudly the target is
running. `ScanThresholds` states what each tier costs.

A frigate parked alongside is a bright return and still only a detection until the suite has held
it; a faint contact held for an hour never becomes an analysis. That is what makes a deep scan a
commitment rather than a consequence of being close.

Nothing in this function can see the target. `ShipTruth` is not a parameter, and
`ScanProgressionTest` asserts directly that two candidates presenting identical geometry are
indistinguishable to it. A sweep cannot see further because of something about the ship it is
sweeping.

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

The revision is what makes the reference *versioned* rather than merely stable. A component that
has been repaired, moved, or replaced since the scan is a different thing at the same key. Rather
than silently re-aiming at whatever is there now, or refusing outright, the solution reports itself
stale and pays for it in quality. A component that has gone entirely is a refusal, because a
solution aimed at empty space is worse than no solution.

### D7 — Entitlement is checked against what the observer holds, not against their role

A subsystem is selectable only if the observer actually holds a disclosed cell matching it, under a
field their grants allow. This is deliberately *not* a role table: ADR-0031's disclosure matrix
already decides who is told which cells, and `TargetSolutionService` reads the observer's own
contact record — which Decision D3 of that record guarantees holds nothing unearned.

The consequence falls straight out of the matrix rather than being designed on top of it. Tactical
holds `WEAPON_MOUNT_CELLS` and `STRUCTURAL_WEAKNESS`, so Tactical can aim at a mount or at a weak
point. Science holds `SUBSYSTEM_CELLS`, so Science can name any component the analysis resolved.
Helm holds neither and can aim at nothing. Neither table is written twice, so neither can drift —
and `TargetSolutionServiceTest` asserts each of those three outcomes separately, including that
Tactical is refused a sensor array it can see exists but was never given a cell for.

`SUBSYSTEM_NOT_ENTITLED` is a distinct refusal while every contact-side failure collapses into
`CONTACT_UNAVAILABLE`, and the asymmetry is on purpose. Entitlement is a fact about the asker's own
role and their own disclosed knowledge — they can see which cells they hold — so naming it discloses
nothing about the target and saves an operator from silently aiming at the hull when they asked for
an engine. Distinguishing "no such contact" from "not yours" would be a sensor oracle, and is not
offered.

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

`ScanProgressProjection` gives Science its scan progress and an uncertainty *band*, and
deliberately does not give it a metre-valued position sigma. The server's own sigma grows with
range, so a client handed it could invert it and recover the exact distance to the target — which is
precisely what `RANGE_BAND` exists to withhold, arriving through the field meant to express humility
about the estimate. Banding a range-derived sigma narrows that leak rather than closing it, because
the band still moves when range moves. The band is instead a pure function of the tier and
confidence *already disclosed on the contact*, which makes the leak structurally impossible: it
carries no information the observer was not already given, and `ScienceProjectorTest` asserts the
projector introduces no term of its own. Progress and the deepest reachable tier are likewise the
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
- The Science and Tactical consoles render `ScanProgressProjection` and `TargetSolutionProjection`;
  this issue ships the server-authoritative projections and the disclosure rules they follow, and
  the client-side renderer is the follow-up, on the same split Issue #22's shield feedback used.
- Hull size is measured from a ship's shield field where it has one and falls back to a stated
  nominal constant where it does not. A real hull-extent port is the follow-up that removes the
  constant; until then the size band for an unshielded ship is a property of server configuration,
  which is documented at both the source and the bootstrap constant rather than left to be
  discovered.
- No `VISION.md` milestone is claimed beyond checking Phase 11's box for this issue. Phase 11 is not
  complete: Issue #36's electronic warfare is still open, and it is the record that closes the phase.
