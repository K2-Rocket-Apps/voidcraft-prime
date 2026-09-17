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
- **Verification:** see the suite list at the end of this record, and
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

This is what makes a decoy something other than decoration: `SpoofOverlay.falseEstimate` already
moves where a target *appears* to be, so a round now follows the deception with no new noise model
anywhere. It is also what makes a stale solution cost accuracy rather than only quality.

The proximity fuse deliberately keeps reading truth. A fuse senses the hull it is passing, not the
crew's opinion of where that hull is, and routing it through belief would let a decoy detonate a
warhead in empty space — which is a way of making spoofing damage a real ship, exactly the thing the
issue's non-goals rule out.

`ProjectileMotionMath.integrate` scales the round's turn budget by its current quality while a
guidance point is present. A degraded lock is now a round that cannot hold a turn rather than one
that steers perfectly right up until it stops steering at all. The binary cliff at zero survives
underneath: `hasLostGuidance` still coasts.

**Safety falls out of the types rather than out of a check.** A `TargetRef` names a `ShipKey`; a
spoof projection has none and no way to produce one. A decoy can be seen, plotted and designated,
and it can never become a `TargetSolution`, therefore never a lock, therefore never a missile's
target. Detonation continues to resolve against real ship volumes through `ShipBlockPort.sample`, so
a round steered at a decoy simply misses.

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

**No Minecraft block is registered.** No gameplay component type in this repository has one: weapons,
launchers, point defense, shields, thrusters and sensor arrays are all installed through the
`/voidcraftdev` fixture rig, and blocks are the open #127–#133 epic. Adding them here would be that
epic's scope arriving in a sensor-warfare issue.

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

The unlocked path is reduced by the suite interference too, and that is not symmetry for its own
sake. It was missing for one commit during implementation, and the hole it left was exact: a crew
could have shrugged off jamming by declining to lock, and firing without a lock would have become
the correct response to being jammed.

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

*(Completed at merge: tick-phase ordering, the composition root's new wiring, the station command
kinds registered, the suites added, and the measured scale figures.)*
