# ADR-0042: Authoritative thruster exhaust presentation — what a burn discloses, when it is sent, and what it costs

- **Status:** **Proposed** — the presentation channel Issue #157 specified: the committed
  propulsion solution reaches a client as a bounded set of per-actuator plumes, published on a
  change-driven, coalesced, rate-limited cadence to the clients inside the same 192 m interest
  radius the shield and weapon channels already use; an engine-agnostic client store times each
  plume's cutoff; and `voidcraft-adapter-vs-client` resolves the Valkyrien Skies render transform
  that welds the exhaust to a moving, rotating hull. Proved by model, replication, client,
  geometry, packet, level-of-detail and bandwidth tests on every `./gradlew build`.
- **Decision date:** 2026-09-18
- **Owner:** [Issue #157](https://github.com/CrazyMan28/voidcraft-prime/issues/157)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0014](0014-placement-aware-propulsion-and-control-allocation.md),
  [ADR-0015](0015-server-authoritative-helm-assists-and-replication.md),
  [ADR-0023](0023-client-shield-impact-presentation.md),
  [ADR-0029](0029-beam-fire-presentation-and-combat-verification-harness.md)
- **Verification harness:** `ActuatorPlumeSampleTest`, `ThrusterPlumeStyleTest`,
  `ThrusterPlumeDetailTest`, `ThrusterPlumeCadenceTest`, `ThrusterPlumeProjectorTest`,
  `ThrusterPlumeCoordinatorTest`, `ThrusterPlumeEffectsTest`, `ThrusterPlumeGeometryTest`,
  `ThrusterPlumePacketTest`, `ThrusterPlumeLodBoundTest` and `ThrusterPlumeBandwidthTest`, on
  every `./gradlew build`

## Context

ADR-0014 landed placement-aware propulsion: every actuator has a ship-local application point, a
unit thrust direction, a rated maximum, and a per-tick command carrying the force actually applied
to the hull. ADR-0015 landed server-authoritative Helm and its replication. Neither produced a
single visible photon. The only propulsion data that reached a client was three aggregate integers
on the Helm console — feasible, excluded, degraded — so a Voidcraft ship at full burn was, from
outside, indistinguishable from a parked one.

This ADR closes that gap and changes no simulation: no allocation, no force, no torque, no flight
behaviour, and no balance number. Every value it draws is read from an already-committed
`PropulsionSolution`.

It also answers the question Issue #157 raised and refused to let be answered by omission: a
ship's actuator layout is interior structural information, so what may a nearby observer be told
about it?

## Decision D1 — The presentation contract is five fields, and the magnitude is normalised against the *rated* maximum

`ActuatorPlumeSample` carries a ship-local position, the unit thrust direction, the
`ActuatorClass`, a normalised applied-thrust magnitude, and one `impaired` bit. It carries no
component key, no newtons, no health or power fraction, no alignment cone, and no
`ActuatorExclusionReason`. This is a presentation channel, not a propulsion mirror.

The magnitude is `|applied force| / maxThrustNewtons` — the rating, not the effective limit the
allocator was working under. That is what a viewer's eye reads: a half-powered engine commanded to
full throttle burns visibly weaker than a healthy one at the same throttle, and normalising
against the effective limit would draw the two identically. It is quantised to 255 steps in the
model, not in the packet writer, so the server's change detector, the client's store and the
renderer all compare the same numbers.

The direction is the thrust direction — the force on the ship — because ADR-0014 fixed that
convention for the whole propulsion model. The single negation into an exhaust axis happens in
`ActuatorPlumeSample.exhaustDirection()` and nowhere else.

## Decision D2 — Only light travels: an actuator below the visibility floor is not published to anyone

`ThrusterPlumeProjector` publishes an actuator only when its normalised magnitude is at or above
`ActuatorPlumeSample.MIN_VISIBLE_MAGNITUDE` — five wire steps, a shade under two percent of rated
thrust. An idle actuator, a starved one, a heat-locked one and a destroyed one are all silent on
this channel, because none of them is emitting light.

**This is the disclosure answer, and it is deliberately not a per-observer entitlement gate.** A
plume is exterior physics: anyone watching a hull burn can already see which nozzles lit and how
hard. Restricting the channel to the firing subset means what leaves the server is exactly that
visible subset, so a nearby observer learns nothing about a ship's thruster layout that they could
not learn by watching it manoeuvre. An enemy who wants the layout still has to make the ship fire
every actuator in front of them.

Two consequences are stated rather than hidden. A viewer does learn the ship-local position of an
actuator that is *currently* firing, which is more precise than "there is light over there" — that
precision is the point of the feature, since a plume anchored anywhere else would not be anchored
to the hull. And an actuator that goes dark while its neighbours burn is visible as a gap, which
is also true of a real engine that has stopped.

## Decision D3 — `ActuatorExclusionReason` never rides this channel; `impaired` is one bit and is derived from what the plume already shows

Issue #157 asks that a degraded or excluded actuator be visually distinct "where the observer is
entitled to it". The entitlement is resolved by splitting the two halves:

- **Degraded** rides, as one bit. `impaired` is true when health or power is holding an actuator
  below its rating, and the renderer draws that plume with the style's `impairedGlowColorArgb`
  instead of its healthy falloff. The bit discloses nothing the magnitude beside it does not: a
  degraded actuator already reports a smaller normalised magnitude, by D1.
- **Excluded** does not ride at all, and neither does the reason. Whether an actuator is
  heat-locked, power-starved, disabled or destroyed is a diagnosis of a ship's interior state, and
  it stays on the paths that already carry it to the crew who are entitled to it: the Helm
  console's `HELM_IDX_EXCLUDED`/`HELM_IDX_DEGRADED_COUNT` counts, and
  `/voidcraftdev inspect flight`. An excluded actuator is simply dark here, which is what it looks
  like from outside.

The alternative — a second, entitlement-gated payload carrying dark actuators and their reasons to
a ship's own crew — was rejected for this issue. It would mean per-observer delivery state on a
channel whose whole payload is otherwise identical for everyone, to tell a crew something their
own console already tells them in a form they can read while flying.

## Decision D4 — Change-driven, coalesced and rate-limited, with a heartbeat; never per-tick-per-actuator

`ThrusterPlumeCadence` holds every timing number both sides read, and
`ThrusterPlumeCoordinator` applies three rules in order: never more often than four ticks per ship;
publish when the set differs materially from the last one delivered — a plume gained, lost or
moved, or a magnitude that moved by at least three percent of rating; and republish a live set
every forty ticks regardless, so a dropped packet heals itself instead of leaving a ship burning
forever on one client.

Delivery state is per ship, not per observer. The payload is identical for everyone entitled to it
— the interest radius decides who hears it and D2 decides what may be heard — so there is one
change cursor per ship rather than one per pair. The cost is that a player arriving mid-burn waits
up to one heartbeat for the ship to light up; that is two seconds, on an effect no gameplay
decision depends on.

The client's staleness window is three seconds, comfortably past the heartbeat, so ordinary jitter
never trips it and a ship whose publisher has gone quiet — unloaded, out of range, disconnected —
stops burning rather than hanging in the dark.

## Decision D5 — Both caps are hard, and both the wire and the frame cost are derived from them

`ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP` is 16 and `MAX_PLUMES_TOTAL` is 96. A capital ship may
carry far more actuators than 16; the projector selects the highest-magnitude ones, so the
hardest-burning engines are the ones drawn. `MAX_QUADS_PER_FRAME` is derived as
`MAX_PLUMES_TOTAL × QUADS_PER_PLUME` rather than tuned beside it, so the numbers cannot drift
apart, and `ThrusterPlumePacket.MAX_ENCODED_BYTES` is derived from the per-ship cap for the same
reason. Per-frame cost is therefore a function of the caps and never of a hull's block or thruster
count.

The client enforces the per-ship cap again on arrival rather than trusting the wire, and evicts
the least recently updated ship when the total cap is exceeded — the stalest burn is the one whose
picture is least current.

The encoding is lossy on purpose: a position is a `float`, a direction is three signed bytes
(better than half a degree on a unit vector), and the magnitude is the one byte D1 already
quantises to. Doubles would triple the per-actuator cost of the only channel in this feature that
repeats.

**Measured, not estimated.** `ThrusterPlumeBandwidthTest` drives a capital ship carrying three
times the per-ship cap in actuators, every one firing, every throttle moving every tick, for 30
simulated seconds, and counts the bytes the real encoder would produce — the packet's own
`encodedBytes`, pinned against the encoder byte-for-byte by `ThrusterPlumePacketTest`. The worst
case is one 281-byte packet every four ticks: **1.37 KiB/s per observer per manoeuvring capital
ship**, against ADR-0003's `tier-l-capital` per-observer budgets of 24 KiB/s mean and 64 KiB/s
p95. The test gates the channel at eight percent of the mean budget, which is the room it is
allowed to take beside shields, weapons, projectiles, sensors and consoles.

## Decision D6 — Distance collapses a ship's exhaust to a few glows, and the interest radius is where drawing stops

`ThrusterPlumeDetail` selects on the nearest nozzle's range: every plume inside a class's
`lodAggregateMetres` (48 m for a maneuvering thruster, 96 m for a main engine), at most three
aggregate glows past it, and nothing at all at or past 192 m — which is the broadcast interest
radius, so past it a server never told this client about the burn and drawing one would be
inventing it. The model holds its own copy of that radius because it may not name a transport
module, and `ThrusterPlumeLodBoundTest` is where a drift between the two copies fails.

The aggregate glows are seeded by the brightest plumes and joined by nearest neighbour in
ship-local space, so a hull's bow and stern banks stay two glows rather than averaging into one
amidships.

## Decision D7 — The coordinate boundary stays one tested pure function, in the module that owns it

`ThrusterPlumeGeometry` in `voidcraft-adapter-vs-client` builds both levels of detail: a point goes
through `transformPosition`, a direction through `transformDirection`, and every coordinate is
measured relative to a caller-supplied viewpoint in `double` before the renderer casts to `float`.
That is the discipline ADR-0023 established for the shield ripple and ADR-0029 kept for the beam,
and it is what makes a plume follow a hull through rotation and translation for free. Valkyrien
Skies stays behind `VsClientShipTransforms`; no VS type appears anywhere else in the feature.

## Consequences

- A ship under power is finally legible from outside, at the range combat happens at.
- The propulsion simulation gains no new consumer it has to keep stable: the projector reads the
  committed solution and nothing writes back.
- The channel's cost is bounded and measured, and both bounds fail a test before they can drift.
- What Issue #157 leaves open after this ADR: the screenshot-judged aesthetic criteria, which no
  headless host can take, and the dependency on **#130**'s real thruster blocks — the plumes are
  developed against the existing `/voidcraftdev` fixture rig, and will only look finished once a
  thruster is a block a player can place.
