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
  `AtmosphereBlockRegistrationTest` and `ClientAssetCompletenessTest`, on every `./gradlew build`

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
`AtmosphereDoorHandler` translates to the transient `StationFaultCode.COMPONENT_UNAVAILABLE`. That is
what makes a console say *why* in the same tick the key was pressed. It is deliberately permissive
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
has single digits of those.

## Decision D6 — Exterior access is a third entitlement on ADR-0018's own table

`StationPermissions` gains `exteriorAccessRoles`, defaulting to `{voidcraft:damage_control}`, and
`StationCommandHandler` gains `authorize(AdmittedCommand, StationPermissions)` — **stage 6's
target-dependent half**, called by `StationCommandBus.dispatch` immediately after the lease check and
before the stage-7 context check, so the stage order ADR-0002 D5 names is unchanged and a permission
answer never arrives after a context answer. It sees the admitted envelope and nothing else, because
target resolution has not run and a permission answer that depended on it would be answering a
different question. The default entitles everything, so every existing kind is untouched.

A cycle toward `INTERIOR` needs the Damage Control domain and no more; a cycle toward `EXTERIOR`, and
**every** manual override whichever door it names, needs the entitlement as well. The asymmetry is
the policy: letting the crew move between a lock and the ship is ordinary door work, and letting the
outside in is the decision a server operator may want to keep narrower.

It is a third set rather than a third domain because it must be **narrower** than the domain it sits
inside. The configuration it exists for is the one the tests use: a server grants a second role
`CommandDomain.DAMAGE_CONTROL` so a fire team can close bulkheads during an emergency, leaves the
entitlement alone, and that role then works bulkheads and is refused at the outer door. Holding the
entitlement grants no domain; a role entitled here with no `DAMAGE_CONTROL` domain is refused one
stage earlier for the ordinary reason.

Every refusal is attributable through ADR-0018's existing audit: which session, which kind, which
sequence, which lease, which fault code.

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

## Consequences

- A door is no longer a hull breach with a handle on it, and a hand-built ship can be boarded from
  vacuum without killing the crew inside.
- Every door on the ship is now interlocked, not only an airlock's two. A pre-existing save whose
  crew were in the habit of opening a door onto a vented compartment will find it refused, with a
  reason.
- `BulkheadOutcome` gained `PRESSURE_INTERLOCK`, appended last because
  `DecompressionStatePacket` writes the enum by ordinal.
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
