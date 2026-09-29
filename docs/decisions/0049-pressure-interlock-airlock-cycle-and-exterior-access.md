# ADR-0049: The pressure interlock, the airlock cycle, and who may open the hull

- **Status:** **Proposed** — the airlock Issue #129 specifies: a rated pressure interlock in front of
  every door, a four-phase cycle on a placed `voidcraft:airlock_controller` that equalises by a
  conserved pump and drives doors through the one command path that already existed, an
  exterior-access entitlement on ADR-0018's own role table, and a manual override that bypasses the
  interlock and nothing else. Proved by interlock, layout, codec, cycle, authority, and placed-block
  fake-ship tests on every `./gradlew build`.
- **Decision date:** 2026-09-22
- **Owner:** [Issue #129](https://github.com/CrazyMan28/voidcraft-prime/issues/129)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0009](0009-component-registry.md),
  [ADR-0010](0010-incremental-component-discovery-causal-topology.md),
  [ADR-0016](0016-power-generation-storage-allocation.md),
  [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md),
  [ADR-0026](0026-placed-block-ship-ownership.md),
  [ADR-0032](0032-incremental-compartment-topology.md),
  [ADR-0033](0033-production-compartment-topology-wiring.md),
  [ADR-0034](0034-compartment-atmosphere-pressure-oxygen-and-life-support.md),
  [ADR-0035](0035-decompression-effects-and-powered-automatic-bulkheads.md),
  [ADR-0048](0048-shield-emitter-block-placement-and-region-association.md)
- **Verification harness:** `PressureInterlockTest`, `DoorInterlockTest`, `AirlockLayoutTest`,
  `AirlockExtensionCodecTest`, `AirlockSystemTest`, `AirlockStationPathTest`,
  `AirlockFakeShipIntegrationTest`, `AtmosphereDiscoveryRulesTest`,
  `AtmosphereBlockRegistrationTest` and `ClientAssetCompletenessTest`, on every `./gradlew build`;
  D8's `CrewDoorSystemTest`, `DecompressionSystemTest` and `CrewDoorHookTest` there too, and
  `SandboxCoscoIntegrationTest` in `./gradlew capitalScenarioTest`

## Context

Issue #100 owned the station command contract in front of the door path and said plainly what it was
not doing: "No pressure interlock (refusing to open a door onto vacuum) until Issue #29 publishes
pressure." ADR-0034 merged and publishes a pressure per compartment, so the deferral expired.

What was left is the reason a ship in vacuum has doors at all. A crew could open and close them; what
they could not do was come aboard. Opening the one door between a pressurised hull and space vents
the hull, and until something refuses that, every door on the ship is a hull breach with a handle on
it.

This ADR is also, deliberately, the project's first answer to VISION's open design question 6 — what
governs a ship's exterior — because an exterior door is the first thing a stranger touches. It does
not answer the whole question, and [Consequences](#consequences) says exactly which part it leaves
open.

## Decision D1 — The interlock is a rating, and the comparison is strictly greater than

`PressureInterlock.decide(highest, lowest, threshold, override)` refuses when
`highest - lowest > threshold`. The rating is
`DecompressionTuning.pressureInterlockThresholdPascals()`, 5 kPa in the shipped tuning — about five
per cent of an atmosphere, high enough that ordinary interior doors between rooms life support is
still balancing are never refused, and far below the 101 kPa a door onto vacuum would be asked to
hold.

**At exactly the threshold the door opens.** That is a choice and not an operator slip: the threshold
is the largest differential a door is *rated* to open across, and a rule that refused its own rating
would mean the documented number was never the number. It also makes the ordinary successful case of
a cycle — equalise to at or below the rating, then open — land on the boundary rather than one pascal
inside it.

**Both sides in vacuum is zero and opens.** A lock that could not open its own exterior door once it
had finished evacuating would be a lock that never works.

The threshold lives on `DecompressionTuning` rather than on `AirlockTuning`, because every door on
the ship is interlocked and not only the two that belong to a lock — and because a cycle that
equalised to one number while the door was judged on another would be a lock that never opens. The
two systems share one evaluation, `DoorInterlock.evaluate`, rather than two copies of one literal.

## Decision D2 — It is enforced twice, and only the second one decides

The P3 intake (`DecompressionSystem.requestDoor`) evaluates the interlock against the last published
solve and refuses with `DoorRequestFault.PRESSURE_INTERLOCK`, which
`AtmosphereDoorHandler` translates to the transient `StationFaultCode.COMPONENT_UNAVAILABLE`. The
station therefore hears "this door cannot serve that right now, try again", not "interlocked" — the
fault taxonomy is a closed set on purpose and a code per subsystem reason is exactly what it refuses
to become. The reason itself is named in `BulkheadOutcome.PRESSURE_INTERLOCK` and, with the two
pressures that decided it, in `/voidcraftdev inspect airlock`. What the P3 refusal buys is
immediacy: the console says *something* in the same tick the key was pressed rather than a tick
later. It is deliberately permissive
when it cannot price the rooms: a topology that is dirty this instant is the ordinary consequence of
someone breaking a block, and refusing every door on the ship until it settles would make hull repair
a lockout.

P6 retakes the decision and that one is authoritative. By the time `applyDoorDecision` runs,
`DecompressionSystem.solve` has already degraded out of the tick unless the published topology is
clean, ownership is valid, and the gas solve's version matches it — so in the path that actually
moves an aperture the interlock is never "unevaluated". It publishes
`BulkheadOutcome.PRESSURE_INTERLOCK` beside the door's power and obstruction outcomes, which is
where a dev inspector and the Damage Control readout already look.

This is ADR-0035 D3's rule restated: an admitted request is not an agreed outcome.

Closing a door is never interlocked. The interlock exists to stop gas moving, and closing never
moves any.

## Decision D3 — The controller is a placed block, and position decides what a lock is

`voidcraft:airlock_controller` authors one `voidcraft:atmosphere/airlock_controller` component
through `AtmosphereDiscoveryRules`, exactly as the door blocks author theirs. A freshly placed
controller is **parked**: the failure mode of a controller that starts parked is a lock that does
nothing until someone asks it to, which is visible the moment anyone tries; the failure mode of one
that starts cycling is a hull that opens itself to space while the builder is still placing blocks.

ADR-0048 settled the shape of the "what does this placement mean" question for shield emitters: a
`ComponentDiscoveryRule` is a pure function of one `BlockSample` and cannot see ship geometry, so the
system that owns the state derives the answer from live topology instead. `AirlockLayout.resolve` is
the same shape and one step further, because what position decides here is a small graph rather than
a label: **a controller serves the compartment it is bolted to, and that compartment is an airlock
when it has a door to vacuum and a door to somewhere else.** The compartment on the far side of the
inward door is the interior.

Nothing is configured and nothing is paired by hand. A controller in an ordinary corridor reports
`NOT_AN_AIRLOCK` rather than pretending, and **ambiguity is refused rather than resolved**: a room
with two doors to space is not a room whose second door can be picked by id order, it is a room
somebody built wrong, and a cycle that silently chose one of them would open the other one's side of
the hull while the crew watched the first. An aperture wider than
`AirlockTuning.maximumDoorCellsPerAperture` is refused the same way and for a stated reason — a door
that wide is a hangar, and ship-to-ship transfer through one is an explicit non-goal of this issue.

## Decision D4 — The cycle is four phases, and equalisation is a conserved transfer

`IDLE → EQUALISING → UNLOCKED → RESEALING → IDLE`, persisted on the component as
`AirlockExtension(phase, target, ticksInPhase)`.

The set is deliberately small. What a larger machine would express as separate states — pumping down
against pumping up, waiting for a door motor — is already carried by `AirlockSide` and by the door's
own `BulkheadOutcome`, and duplicating it would create two places that can disagree about one fact.
Every extra state is also another thing a restart, a lifecycle fence, or a crew member walking away
mid-cycle has to leave the lock in.

**`UNLOCKED` is left on a timer, not on a crew signal.** The person who opened the lock is exactly
the one who may have disconnected, died, or walked out of the ship; a lock that waits to be told to
close is a lock that stays open forever the first time nobody tells it.

**`RESEALING` puts the ship's own pressure back before the lock parks.** That is not tidiness. An
evacuated lock's outer door has almost no differential across it, so the interlock would permit
anyone with the Damage Control domain to open the hull — and from inside the lock, an inward cycle
is the second half of walking a stranger aboard. Independent review found exactly that path.
Repressurising before the lock is called sealed puts a full atmosphere back behind the outer door,
where the interlock is what refuses it again. A ship too depressurised to spare the gas stalls in
`RESEALING` with `NO_RESERVE` and both doors shut, which is a sealed hull and a reported state.

**Equalisation moves gas, it does not invent it.** `CompartmentAtmosphereSystem.transfer` takes `n`
moles out of one retained compartment at its own composition and puts the same `n` into another. It
is invisible to ADR-0034 D3's conservation identity and that is the point: the identity is
`before + lifeSupportAdded == after + lifeSupportRemoved + vacuumLoss`, and an internal transfer
leaves every term unchanged, so no new ledger line is needed to keep it closed. A cycle that appeared
to create or destroy gas would have to do it through a term an engineer reading the ledger can
already see.

Pumping toward vacuum sends the lock's air **into the ship**, not out of it. What a cycle costs is
the `evacuatedPressurePascals` still left in the lock when the outer door opens — 500 Pa, about 0.4
moles for a two-cell lock — and that loss appears in the ordinary vacuum-loss term.

The amount to move is solved rather than aimed at. Filling a lock "to the neighbour's current
pressure" overshoots, because the lock rises while the room it draws from falls; the two cross, and a
cycle that aimed at the old number stalls one pascal past its own goal with nothing left to pump.
The pump instead solves for the amount at which the two sides are exactly the rating apart, and it
runs **both ways**, so an over-pressurised lock is pushed back into the ship rather than stranded.
An independent placed-block integration test found the first version of this; the record says so
rather than describing the fix as if it had always been there.

## Decision D5 — The pump runs on real watts, and a starved cycle stalls in a named state

The controller reserves `AirlockTuning.pumpWatts()` through `PowerAllocationSystem.reserveTransient`
in P3 — the ADR-0016 D7 transient idiom life support and door motors already use, so a parked lock is
not a load and does not churn generation. In P6 the cycle reads what the allocator actually served,
and `served < demand` leaves the phase where it is and reports `AirlockStall.UNPOWERED`. It never
completes on credit, and it resumes the tick the breaker closes.

`AirlockStall` names each reason separately because three failures that look identical from inside a
lock need three different responses: a pump with no watts, a room with no air to spare
(`NO_RESERVE`, when pressurising would pull the adjoining compartment below
`minimumInteriorPressurePascals`), and a door that is simply not allowed to open yet.

**Work scales with cycles, not with ships.** A parked controller resolves no topology, reads no
pressure and reserves nothing; it costs one map lookup and one status row. The layout resolution, the
interlock and the pump run only for a lock that is actually cycling, and ADR-0003's `ship-capital`
has single digits of those. The one pass over the ship's apertures a layout needs is built **once
per solve** and shared by every lock advanced in it, rather than once per lock — sixteen locks
cycling on a capital hull would otherwise make sixteen passes over three hundred rooms' worth of
doors every tick, which is the whole-ship-per-tick shape the working agreement forbids.

**The per-ship budget counts work, not controllers.** An earlier draft applied it to the roster, so
sixteen parked locks could spend it entirely and the seventeenth was never advanced at all — its
crew's request was accepted and thrown away, its restart recovery never ran, and a lock persisted in
`UNLOCKED` would have stayed open. Independent review found it. Parked locks are now free, the
budget counts only locks with work, and a cursor rotates over them so a deferred lock waits a tick
rather than forever and says `BUDGET_DEFERRED` while it does.

## Decision D6 — Exterior access is a third entitlement on ADR-0018's own table

`StationPermissions` gains `exteriorAccessRoles`, defaulting to `{voidcraft:damage_control}`, and
`StationCommandHandler` gains `authorize(AdmittedCommand, StationPermissions)` — **stage 6's
target-dependent half**, called by `StationCommandBus.dispatch` immediately after the lease check and
before the stage-7 context check, so the stage order ADR-0002 D5 names is unchanged and a permission
answer never arrives after a context answer. It sees the admitted envelope and nothing else, because
target resolution has not run and a permission answer that depended on it would be answering a
different question. The default entitles everything, so every existing kind is untouched.

**Cycling a lock needs it, either way, and so does every manual override whichever door it names.**
Ordinary doors do not: a role with the Damage Control domain and no entitlement still opens, closes
and automates every bulkhead on the ship. What the entitlement gates is the airlock, because an
airlock is the one thing that connects the ship to space.

An earlier draft of this decision entitled the outward half of a cycle alone, on the reasoning that
moving between a lock and the ship is ordinary door work. **Independent review showed that walks
around itself**, and the record keeps the wrong version rather than pretending the right one was
obvious: a lock is a two-step path, and an actor who may run either step unentitled can run both.
Open an evacuated lock's outer door — which the interlock permits precisely because the lock is
empty — let someone in, shut it, cycle inward, open the inner one. Two unentitled moves, one
stranger aboard. The same review is why D4's reseal repressurises: a lock that parked evacuated left
that first step standing open for anyone.

It is a third set rather than a third domain because it must be **narrower** than the domain it sits
inside. The configuration it exists for is the one the tests use: a server grants a second role
`CommandDomain.DAMAGE_CONTROL` so a fire team can close bulkheads during an emergency, leaves the
entitlement alone, and that role then works bulkheads and is refused at the lock. Holding the
entitlement grants no domain; a role entitled here with no `DAMAGE_CONTROL` domain is refused one
stage earlier for the ordinary reason.

**The shipped default is deliberately permissive, and this record says so rather than implying a
narrowing that is not there.** `StationPermissions.standard()` entitles `voidcraft:damage_control`,
which is also the only role holding the `DAMAGE_CONTROL` domain, so out of the box whoever may work
doors may work the lock. Narrowing it is an operator action — `withExteriorAccessRoles` takes any
set, including the empty one — and the separation only bites once a server has granted a second role
the domain. What this ADR settles is *where the answer lives and how it is enforced*, not what every
server's answer should be.

Every refusal is attributable through ADR-0018's existing audit: which kind, which sequence, which
lease, and which fault code — including this one, which carries the lease that was already resolved
when it refused. The audit record does not carry the session or the actor for **any** command kind;
that is a pre-existing limit of `CausalOutcome.StationCommand` rather than something this issue
introduced, and it is named here rather than glossed.

## Decision D7 — The manual override bypasses the interlock and nothing else

`voidcraft:atmosphere.request_override` is a hand crank on one door. It needs **no watts**, because
the ship it exists for is the one whose reactor is out, and a "manual" override that needed the power
bus would be a door that works exactly when nobody needs it to. It is refused by a destroyed door,
because a crank turns a mechanism that is no longer there.

What it cannot bypass: authentication, the per-tick submission budget, the replay watermark, payload
shape, the ship lifecycle, the Damage Control domain, the exterior-access entitlement, the control
lease, the station context, target resolution, the revision-fenced P8 commit, or the audit. What it
costs: the gas that then moves is the ordinary ADR-0034 flow through an aperture that is now open,
accounted in the vacuum-loss term like any other breach. It creates no gas and destroys none.

**What it does not protect against, stated plainly:** an entitled crew member can vent their own ship
with it. That is not an oversight this ADR is hiding — a mechanism test for "is the ship really
dead?" would be both gameable, since anyone holding a Power lease can open a breaker, and wrong,
since the hull a crew most needs to crank open is exactly the one whose instrumentation has stopped
answering. The answer to abuse here is the entitlement and the audit, and that is a policy a server
operator can tighten rather than a mechanism this ADR can invent.

## Decision D8 — Doors for people (Issue #279 amendment, 2026-09-29)

Until this amendment a door moved only when a Damage Control seat pressed its key, a cycle drove it, or
a breach shut it. The owner walked up to the USS Cosco's doors and nothing happened, which is correct by
D1 to D7 and useless to a crew. A door now works for the people aboard, on every ship, through the door
path this ADR already owns.

**A walk-up is a presence, not a policy.** `DecompressionSystem.requestPresence(ship, door, open, tick)` is
a third staging call beside `requestDoor` and `requestOverride`, into the same per-ship queue, decided in
the same P6 and committed through the same revision-fenced P8 write. It moves a door on
`DoorControlMode.AUTOMATIC` and never changes its policy; a request staged for a door that is on a manual
policy by the time P6 decides is dropped, so a hand or a Damage Control key always wins. Every other
stage still applies: the ship's lifecycle, the shared action budget, the interlock in P3 and again in P6
(D2), the motor's watts, and a closing leaf with somebody standing in it. A presence already queued for
the same door and direction is not queued again, so a crew member waiting while the topology republishes
does not fill the queue Damage Control's keys share. `BulkheadOutcome` gained `PRESENCE_OPENED` and
`PRESENCE_CLOSED`, appended after `PRESSURE_INTERLOCK` for the reason that entry gives, and both read as
nominal on the HUD and on Damage Control's page: an automatic door working for the crew is not a door left
open by command.

**`CrewDoorSystem` says who is standing where.** Each P3, after the station drain and the scenario and
hangar steps and before the door motors declare, `CrewDoorHook` finds every online, non-spectator player's
ship with `VsShipAdapter.shipCarrying` and their feet in her own frame from the server's own record of
their eye, and `CrewDoorSystem.observe` does the rest:

- An automatic door that is shut opens for anyone within 2 m of its doorway (horizontally from a door
  cell's centre, with the cell beside their body). A doorway is the face-connected cluster of door cells
  the topology calls one connection, at most 16, so a two-high door opens and closes as one.
- An automatic door that a crew member has come within 2.5 m of shuts 20 ticks after the last of them
  has gone. The wider hold radius stops a door chattering at its edge.
- An automatic door nobody has come near keeps whatever position it has. A bulkhead Damage Control set
  open and automatic, so that it seals itself on a breach, stays exactly that until somebody walks
  through it. This is deliberate. Issue #31's cascade hull, and every save made before this amendment,
  keeps its behaviour on a server with nobody aboard. A door opened for somebody when the server stopped
  comes back open and automatic, and shuts after the next person walks through it.
- A door held open or held shut is left alone by people walking past.

A door that will not open for someone at it tells them why on their action bar, once in every five
seconds: `Door sealed: vacuum beyond (0 kPa)` when its lower side is below 5 kPa,
`Door sealed: 18 kPa across it` otherwise. The walk-up is asked again every 5 ticks while they stand
there, so the door opens as soon as the interlock allows.

**A hand works a door, and its authority is a crew member's.** A right-click with the main hand on a
`voidcraft:pressure_door` or `voidcraft:blast_door` decides nothing in the block. The server queues it and
serves it in the next P3. `ShipLocatorPort.shipOwningPlacedBlock` names the ship and the cell, and
`CrewDoorSystem.use` then applies these rules:

- The player must be within 4.5 m of the door, measured from their chest in her own frame and from the
  server's record of where they stand. Nothing a client says about a door is read.
- A shut door is held open and an open one is held shut. This is `requestDoor(OPEN)` or
  `requestDoor(CLOSE)` on every cell of the doorway, the same call `AtmosphereDoorHandler` makes for
  Damage Control's key. With sneak (and an empty hand, as vanilla requires) it goes back on automatic,
  which only a bulkhead accepts.
- A door whose doorway touches the exterior is refused with `That door opens the hull: cycle an
  airlock`. This holds even with vacuum on both sides, where the interlock has nothing to refuse. D6 is
  why: opening the hull is the airlock's work and needs the exterior-access entitlement, and a hand has
  neither a station nor a lease to hold it. A walk-up never opens one either.

That is less than a Damage Control seat can do, and deliberately no more: D6 already lets any role with
the Damage Control domain open, close and automate every interior bulkhead, and anyone aboard can take
that seat.

**Bounded.** A ship's doors are filed by 4-cell bucket the first time somebody is aboard her, and kept
by component events after that. Each crew member costs the doors in the buckets round their feet, and the
only doors looked at with nobody near them are the ones somebody was near that may still need closing. A
ship nobody is aboard costs one map lookup a tick. `CrewDoorSystemTest.noPerTickScan` holds 10,000 doors
and one crew member to at most 25 door entries a tick, and `SandboxCoscoIntegrationTest` holds the Cosco's
2,000-odd interior doors to 64. Block-state writes follow committed changes only: the door projection
writes `OPEN` when the component's committed position changes, and walking up to a door is such a change.

**The Cosco's doors rest shut.** Her door step now only puts every interior blast door on automatic
through the Damage Control key. It no longer opens them first, so she comes up the way a Starfleet ship
looks: every door shut until somebody walks up to it.

## Consequences

- A door is no longer a hull breach with a handle on it, and a hand-built ship can be boarded from
  vacuum without killing the crew inside.
- Every door on the ship is now interlocked, not only an airlock's two. A pre-existing save whose
  crew were in the habit of opening a door onto a vented compartment will find it refused, with a
  reason.
- **Opening a door onto a vented compartment now needs the override, and so the entitlement.** A
  breached room is at vacuum, so a door into it carries a full atmosphere of differential and the
  interlock refuses it. Damage Control holds the entitlement in the shipped table, so the crew who
  need it have it; a server that narrows the entitlement narrows this too, and should know that.
- `BulkheadOutcome` gained `PRESSURE_INTERLOCK`, appended last because
  `DecompressionStatePacket` writes the enum by ordinal. Nothing persists this enum, so the exposure
  is a version-skewed client rather than a save file; `bulkheadOutcomeOrderIsAppendOnly` pins the
  order, and the client maps the new value to a caution rather than letting it read as nominal.
- A refused P8 commit retries once against a freshly read revision, and a row whose write still did
  not land is republished with `AirlockStall.COMMIT_CONFLICT` rather than reporting the phase the
  cycle wanted. Both came out of independent review: the cycle's clock advances only through that
  write, so a controller taking damage on successive ticks would otherwise have held its door open
  for as long as the damage lasted — during a firefight, which is when a lock most needs to shut.
- `StationPermissions` gained a third component and `StationCommandHandler` a defaulted method.
  Both are source-compatible for every existing caller in the repository.
- **VISION open design question 6 is partly answered and explicitly not closed.** What this settles:
  who may open a ship's exterior — a station role the server configures, enforced inside ADR-0018's
  pipeline, audited per refusal, on top of ADR-0026's rule about who may bind a station on that hull
  at all. What it does not settle: block-damage policy, salvage, rollback, recovery, or any
  protection against a crew member who is already entitled. Boarding as gameplay remains a VISION
  non-goal; this is doors that work.
- The cycle's numbers are a first balance pass, not a measurement. `AirlockTuning.defaults()` empties
  a two-cell lock in a little under two seconds at 2 mol·tick⁻¹ and 48 W; ADR-0003's registered
  `ref-server` is still unregistered, so no absolute tick-budget claim is made here either.

## Alternatives considered

- **Interlock the airlock's doors only.** Rejected: the differential is a fact about an aperture, not
  about which block is bolted next to it, and a door the crew opened onto a vented compartment would
  still vent the corridor.
- **Refuse at or above the threshold.** Rejected: see D1. It would make the documented rating a
  number the door never actually honours, and the cycle would have to equalise to a second, unstated
  one.
- **Vent the lock to space instead of pumping it into the ship.** Simpler, and it would have made
  every cycle cost a room's worth of air. The conserved transfer costs the lock's residual pressure
  instead, and keeps the ledger closed without a new term.
- **A new `CommandDomain` for exterior access.** Rejected: a domain is a property of a *kind*, and
  the authority here depends on the *payload* — the same kind, at the same station, under the same
  lease, is routine one way and hull-opening the other.
- **Gate the override on a measurable "dead ship".** Rejected in D7, with the reasons.
- **A `use` handler on the controller block.** Rejected: a block that cycled its own lock when
  right-clicked would be a second command path into the one decision this whole issue exists to keep
  in one place.
