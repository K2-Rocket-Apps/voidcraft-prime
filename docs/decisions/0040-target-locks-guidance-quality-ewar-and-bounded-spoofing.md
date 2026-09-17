# ADR-0040: Target locks, guidance quality, electronic-warfare degradation, and bounded spoofing

- **Status:** Proposed
- **Decision date:** 2026-09-17
- **Owner:** [Issue #36](https://github.com/CrazyMan28/voidcraft-prime/issues/36)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md),
  [ADR-0031](0031-per-observer-sensor-knowledge-and-disclosure.md),
  [ADR-0036](0036-guided-weapons-lock-contract-and-point-defense.md), and
  [ADR-0039](0039-physical-sensors-scan-progression-and-subsystem-targeting.md)
- **Verification:** `LockLifecycleTest`, `LockProgressionTest`, `LockTuningTest`, `EwarMathTest`,
  `LockRegistryTest`, `LockSystemTest`, `LockScaleTest`, `EwarTypesTest`, `EwarExtensionCodecTest`,
  `EwarFieldTest`, `EwarEmitterRuntimeTest`, `EwarSystemTest`, `SpoofProjectionStoreTest`,
  `DecoyLauncherTest`, `KnowledgeLockQualityProviderTest`, `ProjectileMotionMathTest`,
  `ProjectileSystemTest`, `PointDefenseSystemTest`, `EwarStationHandlersTest`, `LockProjectionTest`,
  `LockProjectorTest`, `ScienceProjectionCodecTest`, `ScienceReplicationHookTest`,
  `ScienceHudPresentationTest`, `ScienceReportPacketTest`, `LockPayloadSecrecyTest`,
  `LockInspectionTest`, and `LockEwarBootstrapWiringTest` on every `./gradlew build`, plus
  [`verification/issue-36-locks-ewar`](../../verification/issue-36-locks-ewar/README.md)

## Context

ADR-0036 built guided weapons around an explicit `LockQualityProvider` port and said plainly that
what fed it was out of scope. ADR-0039 fed it, replacing a range falloff with real knowledge, so a
ship stopped being able to lock a hull nobody had detected. Both records named this issue as what
comes next, and between them they left three specific things undone.

**A lock was not state.** `TargetSolutionService.solve` computed a quality on demand, so a target
became lockable and unlockable in the same tick its confidence crossed a threshold. Acquiring a lock
cost nothing but having looked, and losing one cost nothing to regain.

**Guidance read quality as a boolean.** `ProjectileSystem` carried a 0..1000 number on every guided
round and the only thing that ever read it was `LockQuality.isLost()`. A lock at one permille flew
the same perfect intercept as a lock at a thousand. Electronic warfare therefore had no lever short
of severing guidance outright, which is a switch rather than a countermeasure.

**Guidance steered by truth.** `leadPredictedPoint` took the target's real world anchor and real
velocity from `ShipStatePort`. The sensor layer decided whether a round could steer and had no say
at all in where it steered — so the believed position ADR-0039 was careful to snap onto an
uncertainty grid was computed, disclosed to Science, and then ignored by the one consumer whose
behaviour it should have changed.

And `SpoofOverlay`, which ADR-0031 Decision D15 built as the mechanism by which electronic warfare
rewrites an observation without touching truth, was wired into `SensorSweep` and inert: nothing in
the live bootstrap ever installed an effect.

## Decision

### D1 — A lock is server state with a published state machine

`LockState` × `LockCause` through `LockLifecycle`, a total deterministic table on the
`ContactLifecycle` pattern: a cause that is not legal from a state returns empty rather than being
applied leniently.

`LOCKED` is reachable only from `ACQUIRING` via `ACQUIRED`, so a lock cannot be held without first
being acquired. "A lock takes time" is therefore a property of the table rather than of whichever
caller remembered to check a timer, and no future caller can shortcut it without editing the table
in a diff that says what it is doing.

`LockProgression` is the pure arithmetic beside it, and the division of labour is deliberate: the
arithmetic picks the *cause* and the table picks the *destination*. A cause the arithmetic derives
that the table refuses throws rather than silently producing a state the published machine says is
impossible, so the two cannot drift.

Hysteresis is a constructor invariant rather than a convention:
`acquireThreshold >= holdThreshold >= breakThreshold`. Without it a target sitting on a single
threshold locks and unlocks on alternate ticks, which is unplayable and is also a free timing oracle
on the target's own manoeuvring.

The shipped acquisition threshold is 420 permille, above the 400 that `TargetSolutionTuning`'s basic
ceiling allows a bare detection to produce. **A contact nobody has classified therefore cannot be
locked at any range or confidence.** That is ADR-0039's claim moved up one level: scanning buys the
lock, not merely the accuracy.

### D2 — Interference degrades and stalls; only time severs

`INTERFERENCE` leads to `DEGRADED` from a held lock and back to `ACQUIRING` from an acquisition. It
never leads to `BROKEN`. Sustained jamming still loses the lock, through the grace clock and
`GRACE_EXPIRED`, and that ordering is the difference between a countermeasure and an off switch.

A signal that genuinely collapses is a different cause. `SIGNAL_LOST` does break a lock immediately,
because there is nothing left to hold — and `LockProgression` emits it even while jamming is running
whenever the raw quality was itself below the break threshold, so interference cannot launder a real
loss into something the crew will wait out.

Attribution is one comparison: the fall is attributed to interference when the raw quality would
have cleared the threshold and the interfered quality does not. **A jammer that is not changing the
outcome is reported as the reason for nothing.** That matters because the cause is the diagnostic,
and a cause that fires whenever an emitter is merely switched on would tell a crew they are being
jammed every time anybody anywhere runs a jammer.

### D3 — Guidance steers by belief, and degrades proportionally

`LockQualityView` carries the believed aim point and velocity taken from the lock's own
`TargetSolution`, and `ProjectileSystem` steers by that instead of by `ShipStatePort.kinematicsOf`.

This is what makes a stale or displaced estimate cost accuracy rather than only quality, and it is
the seam a decoy will eventually steer a round through: `SpoofOverlay.falseEstimate` moves where a
target *appears* to be, and a round steering by belief follows whatever that says, with no new noise
model anywhere. Nothing installs a false estimate today — see the note at the end of this decision.

The proximity fuse deliberately keeps reading truth. A fuse senses the hull it is passing, not the
crew's opinion of where that hull is, and routing it through belief would let a decoy detonate a
warhead in empty space — which is a way of making spoofing damage a real ship, exactly the thing the
issue's non-goals rule out.

`ProjectileMotionMath.integrate` scales the round's turn budget by its current quality while a
guidance point is present. A degraded lock is now a round that cannot hold a turn rather than one
that steers perfectly right up until it stops steering at all. The binary cliff at zero survives
underneath: `hasLostGuidance` still coasts.

**Safety falls out of the types rather than out of a check.** A `TargetRef` names a `ShipKey`; a
spoof projection has none and no way to produce one, so it can never become a `TargetSolution`,
therefore never a lock, therefore never a missile's target. Detonation continues to resolve against
real ship volumes through `ShipBlockPort.sample`.

**What a decoy does not yet do, stated plainly.** An earlier revision of this record said "a round
now follows the deception" and "a decoy can be seen, plotted and designated". Neither is true of
what shipped, and an independent review proved it: nothing reads `SpoofProjectionStore` outside its
own bounds and expiry, and `SpoofEffect.falseEstimate` is empty at the only production call site. A
decoy is therefore created, bounded, counter-detected, stored, expired and inspectable server-side,
and it moves nobody's belief. Making it move one means merging projections into the observer's
ordinary contact stream — they cannot travel as a section of their own, because a section that
names the decoys is a section that tells the observer which contacts are fake — and that is
follow-up work rather than a line this issue can honestly claim.

**Superseded by [ADR-0041](0041-decoys-in-the-contact-stream-and-per-observer-jamming.md) D1: the
follow-up work is done, and a decoy now moves exactly one belief.** Projections are merged into the
observer's ordinary contact stream, by the route this paragraph names. The paragraph is kept as the
record of what shipped first rather than edited away.

The safety argument above changes shape rather than going away. It said a decoy could never become a
missile's target because a `TargetRef` names a `ShipKey` and a projection had none. A decoy now
wears one, from a reserved band no adapter mints, precisely so it *can* be plotted, designated,
locked and fired at — which is what a decoy is for and what makes an emitter worth its power and
heat. What keeps that safe is that a round damages whatever hull occupies the space it reaches
rather than whatever it was aimed at, so a round following a decoy arrives at empty space and finds
no claimant. The proximity fuse still reads truth, and still resolves nothing for a reserved key.

### D4 — Point defense gets the argument it always had

`PointDefenseEngagementMath.resolveIntercept` has taken a `LockQuality` since Issue #26 and has been
handed `LockQuality.FULL` unconditionally. ADR-0036 Decision 2 recorded that as deliberate and gave
a reason that still holds: a direct engagement against a visible incoming round is not a guided
munition tracking a designated target over many ticks, so the lock contract had nothing to gate.

What no longer holds is "and nothing degrades it", now that something can. A mount still has to see
the round it is shooting at, and a hull whose sensors are being jammed sees it worse. So this issue
supplies the **defending hull's own suite quality** — its clean-signal fraction — rather than a
per-contact lock, which keeps ADR-0036 Decision 2's asymmetry intact while closing the gap. On a
ship nobody is jamming the value is full and every pre-existing engagement is unchanged, which is
asserted rather than assumed.

### D5 — Two emitter types, and modes rather than more types

`voidcraft:ewar/jammer_array` and `voidcraft:ewar/decoy_launcher`, each with its own capability on
`LauncherTypes`' two-capability pattern, because the power allocator and the station handler treat
them differently.

`EwarMode` trades within whichever emitter is installed — `STANDBY`, `BARRAGE`, `TARGETED` — as a
table of permille multipliers over strength, range, arc and heat, exactly as `SensorMode` does for
sensor arrays. Retuning is a table edit rather than a code edit, which is what keeps balance a server
setting. The two working modes cannot be combined in one emitter: barrage is wide noise against
anybody scanning this hull, targeted is a narrow beam against one contact's locks, and an emitter
that did both at once would make fitting a second one pointless.

Cooling is tuned against the **hottest** mode rather than the nominal one, and the duty cycle is
asserted to close for every mode of every shipped type. `SensorTypes` records the same rule and the
reason: an emitter whose duty cycle does not close switches itself off permanently the first time a
crew uses it properly, and that reads as a balance choice rather than as the tuning defect it is.

The commanded mode persists in the component extension because an operator decided it. Live heat and
duty counters do not: they change every tick, and persisting them would mean a component mutation —
and therefore a revision bump and a dirty ship — twenty times a second for every emitter on every
hull.

**No Minecraft block is registered.** No gameplay component type in this repository has one, and
blocks are the open #127–#133 epic; adding them here would be that epic's scope arriving in a
sensor-warfare issue. The install path is instead the `/voidcraftdev` fixture rig, and **both
emitter types are registered into it**, in `STANDBY` so a fixture install does not silently jam
every scan on a test server.

An earlier revision of this record justified shipping no block by saying sensor arrays reach a live
server through that rig. They do not — Issue #35 registered the types and never added them to the
rig, so there is no way to install one today either. That is a pre-existing gap in #35 rather than
this issue's to close, and it is named here because this record previously relied on it being
untrue.

**Superseded in part by [ADR-0041](0041-decoys-in-the-contact-stream-and-per-observer-jamming.md)
D3 (Issue #36 follow-up): both emitters now have blocks.** The paragraph above rests on a claim that
is false. `voidcraft:power_conduit` and `voidcraft:emergency_cable` are registered Minecraft blocks
whose placement authors real power components through the production discovery catalog, so at least
one gameplay component type did have a block when this was written. ADR-0010 D1 also anticipates
this case in terms — "a later gameplay issue registers its block rule together with the real type it
implements" — so deferring to the #127–#133 epic was deferring something that decision had already
assigned. The rest of D5 stands: two types rather than more, modes rather than a type per behaviour,
commanded mode persisted and live heat not, and both emitters still installable through the rig.

### D6 — Sources diminish rather than add

`EwarMath.combine` reduces what is left of a clean signal rather than adding to a total, so a hull
surrounded by six jammers is heavily interfered with and never more than completely interfered with.
Addition with a clamp was the alternative and is worse: it makes the sixth jammer free and the fourth
one the last that mattered, which is a balance cliff rather than a physical one.

An emitter is silent for four independent reasons, each a state the rest of the simulation can
already put it in — standby, unpowered, damaged past its tuned floor, or saturated with heat — and
each returns zero rather than a small number, because "barely jamming" and "not jamming" should not
be the same observable.

### D7 — What a jammed crew may know

Degradation shows up as shallower contacts, worse confidence and failing locks. It never shows up as
a named countermeasure, a bearing, a source count, or a strength in absolute terms.

The one honest self-observation a crew gets is an `InterferenceBand` — `NONE`, `LIGHT`, `MODERATE`,
`SEVERE` — derived from their own suite's measured shortfall, plus the `INTERFERENCE` lock cause on
Tactical's display. A real electronic-warfare suite knows its noise floor has risen; what it must not
learn is by whom, from where, and how hard.

The bands are coarse on purpose. A permille number would carry the rest by inference: interference
falls off with range, so a metre-accurate strength is a range-finder on the emitter, which is
precisely what `RANGE_BAND` exists to withhold arriving through the back door. This is the same
reasoning ADR-0039 Decision D11 applied to the scan-progress uncertainty band, and the same mistake
it was correcting.

### D8 — The unlocked path is degraded by the same field as the locked one

A ship with no lock can still fire at a contact it holds, and fires badly: the knowledge-derived
quality is capped at an unlocked ceiling. Refusing outright was the alternative and reads as a bug —
a crew with the target plotted on every display cannot launch until a fire-control channel finishes
converging. Capping makes a lock an upgrade a crew chooses to spend time on.

The unlocked path is reduced by the same interference the locked one is, and that took two goes to
get right. It was missing entirely for one commit. Then it read only the *suite* measurement, which
barrage jamming fills and targeted jamming does not — so a beam aimed at the very shot it was meant
to spoil left an unlocked shot completely undisturbed, and declining to lock dodged it outright. It
now reads both, and the test that was supposed to cover this hand-wrote a field answering the same
number to both questions, which no single emitter can ever produce. That is why it passed.

One more consequence of the same review: fire control takes the better of the locked and unlocked
paths. A degraded lock delivers a tuned fraction of a quality already below the hold threshold, so
without that a crew under heavy jamming was measurably better off releasing their designation —
the same inversion by a second route.

### D9 — Scheduling by active relationship

A lock exists only where a seat holds a standing designation, so per-tick lock work is bounded by
seats rather than by ships, contacts, or the product of the two. A server with a hundred hulls and
four crew does four locks' worth of work.

A designation moved away does not release its lock — it stops feeding it. Nothing is illuminating the
channel any more, so it breaks as a lost signal and is retained for its reacquisition window. That is
both what a fire-control channel physically does and what makes re-designating a target you just let
go cheaper than acquiring one you never had.

Every per-observer store added here gets a retirement hook, for the reason ADR-0039 Decision D10
gives: a store that outlives its observer is server state a player grows without bound by sitting
down and standing up.

## Consequences

- `VoidcraftBootstrap.startTick`/`endTick` now also run, in order: `ewar().declareDemand` in the P3
  demand loop; `ewar().solve` and `decoyLaunchers().launch` in the P6 per-ship loop after the power
  solve; then, at the head of P7 and **before** `sensorDriver().tick`,
  `interference().publish(ewar().buildField(...))` and `ewar().installSpoofEffects(...)`; then,
  **after** the sweep and before `launchers().resolveLaunches` and `projectiles().tick`,
  `locks().tick(...)` and `spoofProjections().expire(...)`. `LockEwarBootstrapWiringTest` pins every
  call and every one of those orderings, because this repository's most-repeated review finding is a
  system wired into tests and not into the composition root — and this issue produced three of them
  before review caught them.
- `PowerAllocationSystem.attachedLoads`/`isLoad`/`defaultPriority` gained a sixth hand-written
  capability branch, for emitters, in the same `NORMAL` band as sensor arrays. A crew whose reactor
  is struggling loses its jamming and its scanning together rather than discovering that one of the
  two quietly outranked the guns. Without this branch `EwarPowerPort.ofAllocation` answers zero for
  every emitter and nothing radiates on a live server, however green the tests are.
- Two new `StationCommandKind`s: `voidcraft:ewar.set_mode` on `SENSORS` and
  `voidcraft:targeting.release_target` on `WEAPONS`, both desired state. The second closes a gap
  Issue #35 left: a seat could designate and re-designate and never stop.
- `SubsystemClass` gained `EWAR`, appended, because the ordinal is a wire format. That moves the
  quantisation denominator for subsystem-class disclosures from nine to ten.
- `ScienceProjectionCodec`'s version goes to 2 and a version-1 payload is refused outright rather
  than read short — reading one as a version-2 report with two missing sections would render on a
  console as a crew who had let go of their target.
- ADR-0036 Decision 2 is superseded in one respect only: point defense now reads a quality. Its
  reasoning survives as the reason that quality is the defending hull's suite rather than a
  per-contact lock.
- The `/voidcraftdev` fixture rig installs both emitter types, in `STANDBY`, and
  `/voidcraftdev inspect lock <ship>` reports every lock a hull's crew holds through a permissioned
  reader. See `docs/dev-commands.md`.
- Scale is asserted as work counts and stored sizes, never as timings: ADR-0003's `ref-server`
  remains unregistered, so no absolute production budget is claimed and no performance improvement
  is asserted.
