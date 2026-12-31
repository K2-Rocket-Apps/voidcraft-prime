# ADR-0042: Authoritative thruster exhaust presentation — what a burn discloses, when it is sent, and what it costs

The coordinate and transport portions below are superseded by
[ADR-0114](0114-explicit-thruster-plume-publication-origin.md): retained explicit publication
origins, a 20-byte versioned header and the separately negotiated `voidcraft:thruster_v2`
channel. [ADR-0119](0119-layered-nozzle-jets-and-deposited-exhaust-wakes.md) replaces the
attached visual style and adds bounded deposited wakes. Authority, cadence and disclosure
policy remain as recorded here.

- **Status:** **Proposed** — the presentation channel Issue #157 specified: the committed
  propulsion solution reaches a client as a bounded set of per-actuator plumes, published on a
  change-driven, coalesced, rate-limited cadence to the clients inside the same 192 m interest
  radius the shield and weapon channels already use; an engine-agnostic client store holds each
  ship's set (its cutoff fade now only for the engine sound, Amendment 1); and `voidcraft-adapter-vs-client` resolves the Valkyrien Skies render transform
  that welds the exhaust to a moving, rotating hull. Proved by model, replication, client,
  geometry, packet, interest, level-of-detail and bandwidth tests on every `./gradlew build`.
- **Decision date:** 2026-09-19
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
  `ThrusterPlumePacketTest`, `ThrusterPlumeBroadcastTest`, `ThrusterPlumeClientStateTest`,
  `ThrusterPlumeLodBoundTest`, `ThrusterPlumeBandwidthTest` and (Amendment 1) `ThrusterPlumeBroadcastHookTest`,
  on every `./gradlew build`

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
against the effective limit would draw the two identically. It is quantised to 255 steps and the
position is snapped to a quarter of a block, both in the model rather than in the packet writer,
so the server's change detector, the client's store and the renderer all compare the same numbers.

The direction is the thrust direction — the force on the ship — because ADR-0014 fixed that
convention for the whole propulsion model. The single negation into an exhaust axis happens in
`ActuatorPlumeSample.exhaustDirection()` and nowhere else.

## Decision D2 — Only light travels: an actuator below the visibility floor is not published to anyone

`ThrusterPlumeProjector` publishes an actuator only when its normalised magnitude is at or above
`ActuatorPlumeSample.MIN_VISIBLE_MAGNITUDE` — five wire steps, a shade under two percent of rated
thrust. An idle actuator, a starved one, a heat-locked one and a destroyed one are all silent on
this channel: the first because it is below the floor, the rest because an excluded actuator never
reaches the allocator's command list and `ActuatorFeasibility.exclusions()` carries no descriptor,
so there is no position for one to leak.

**This is the disclosure answer, and it is deliberately not a per-observer entitlement gate.** A
plume is exterior physics: anyone watching a hull burn can see which nozzles lit and how hard.
Restricting the channel to the firing subset means what leaves the server is that visible subset,
so a nearby observer learns nothing about a ship's thruster layout that they could not learn by
watching it manoeuvre. An enemy who wants the layout has to make the ship fire every actuator.

**What that argument does not cover, stated rather than glossed.** The interest rule is a distance
sphere and nothing more — no occlusion test, no line of sight, no tracking test, exactly as
`ShieldImpactBroadcast` already documents for its own channel. A receiver behind an asteroid,
inside another hull, or otherwise unable to see the ship receives the same ship-local coordinates
as one in the open, and an actuator buried inside a hull with no external vent discloses its
position while it fires. An observer who watches a full manoeuvre from cover can therefore
reconstruct most of a hull's *firing* layout. A tighter gate — per-observer entitlement, or a
line-of-sight test — is recorded here as future work rather than claimed.

Interest is measured from the nozzles themselves, not from the hull's anchor: a capital hull can
be longer than 192 m, and an anchor-centred sphere refused a player standing on their own aft deck
beside a firing engine. Since Amendment 1 a publication is also heard from every nozzle of the
previous set that went out, and from the anchor when one did: whoever stood by an engine is told it
is cut, however long the hull.

## Decision D3 — `ActuatorExclusionReason` never rides this channel; `impaired` is one deliberate bit

Issue #157 asks that a degraded or excluded actuator be visually distinct "where the observer is
entitled to it". The entitlement is resolved by splitting the two halves:

- **Degraded** rides, as one bit. `impaired` is true when health or power is holding an actuator
  below its rating, and the renderer draws that plume with the style's `impairedGlowColorArgb`
  instead of its healthy falloff.
- **Excluded** does not ride at all, and neither does the reason. Whether an actuator is
  heat-locked, power-starved, disabled or destroyed is a diagnosis of a ship's interior state, and
  it stays on the paths that already carry it to the crew who are entitled to it: the Helm
  console's `HELM_IDX_EXCLUDED`/`HELM_IDX_DEGRADED_COUNT` counts, and
  `/voidcraftdev inspect flight`. An excluded actuator is simply dark here, which is what it looks
  like from outside.

**The `impaired` bit is extra information, and calling it anything else would be false.** An
earlier draft of this record justified it as disclosing nothing the magnitude already implies. A
review showed the arithmetic does not support that: the published magnitude is
`health × power × throttle`, so a healthy actuator at half throttle and a half-health actuator at
full throttle publish the same number, and an observer who cannot see the throttle cannot tell
them apart without the bit. `ThrusterPlumeProjectorTest.impairedIsWhatSeparatesEqualMagnitudes`
pins exactly that. The bit is published anyway, as a narrow deliberate disclosure: it is one bit,
it exists only while the actuator is firing, it says that *something* is holding the actuator
below its rating and never what, and Issue #157 requires a degraded actuator to be visually
distinct. A sputtering, discoloured engine is also what a damaged one looks like from outside.

## Decision D4 — Change-driven, coalesced and rate-limited, with a heartbeat and a bounded repeat of a cut

`ThrusterPlumeCadence` holds every timing number both sides read, and `ThrusterPlumeCoordinator`
applies them: never more often than five ticks per ship, except that an engine going out is told on
the tick it goes out (Amendment 1); publish when the set differs materially
from the last one delivered — a plume gained, lost or moved, or a magnitude that moved by at least
three percent of rating; republish a live set every twenty ticks regardless; and repeat the empty
set that announces a cut twice more before going quiet.

Three of those numbers exist because of failures a review measured on the first draft:

- **The heartbeat is one second, not two.** Against a three-second client staleness window, a
  two-second heartbeat left exactly one packet of slack, so two consecutive misses expired a ship
  that was still burning and the client faded a live hull out and popped it back in. Three
  heartbeats now fit inside the window.
- **A cut is repeated.** A burn's end is published once, to whoever is in range at that moment. An
  observer who drifted out of the radius before the cut and back in after it would hold a lit hull
  until the staleness window expired it. Two repeats on the following heartbeats narrow that to
  about a second, for two nine-byte packets; the staleness window remains the backstop.
- **A ship missing from one frame does not reset its cursor.** Forgetting a ship the moment it
  fell out of the active set let a ship whose frame membership flickered publish on *every* tick,
  because each reappearance looked like a first sighting and a first sighting skips the interval
  gate. A cursor now survives a stale window of absence.

The projection itself is **pulled** by the coordinator after the interval gate rather than pushed
into it. The first draft projected every active ship's full solution every tick and discarded four
fifths of the result — about 11% of ADR-0003's whole P10 budget at `tier-l-capital`, spent on
answers nobody was going to send.

Delivery state is per ship rather than per observer: the payload is identical for everyone
entitled to it — the interest radius decides who hears it and D2 decides what may be heard — so
there is one change cursor per ship instead of one per pair. A player arriving mid-burn waits at
most one heartbeat.

## Decision D5 — Both caps are hard, the frame degrades by plume rather than by hull, and the wire cost is measured per observer

`ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP` is 12 — over one hull's live and fading plumes
*together* — and `MAX_PLUMES_TOTAL` is 96. A capital ship may carry far more actuators than 12;
the projector selects the highest-magnitude ones, with `SELECTION_HYSTERESIS` keeping an actuator
that is already being drawn in the set unless a contender beats it by 15% of rating. Without that
hysteresis a review measured six of twelve drawn nozzles changing identity per publication on the
capital fixture: the exhaust did not sit at the ship's thruster positions, it shimmered across
them.

Over the total cap the **dimmest plumes** are dropped, when the frame is assembled. The first
draft evicted whole ships as packets arrived, and a review measured what that looks like with five
burning hulls in view: each hull's entire exhaust blinking out for up to a heartbeat at a time, in
rotation. `MAX_QUADS_PER_FRAME` is derived as `MAX_PLUMES_TOTAL × QUADS_PER_PLUME`, and
`ThrusterPlumeLodBoundTest` asserts it both arithmetically and by driving the real store with a
fleet whose hulls all rotate their banks.

The encoding is lossy on purpose, and one of the losses is a safety property: a position is three
signed shorts at a quarter of a block — four times finer than the metre grid a placement can
express, and a form in which `NaN`, an infinity and `1e30` are not representable at all. The first
draft used floats, and a review pointed out that a hostile or broken server could put a
finite-but-undrawable coordinate straight into a vertex buffer. The renderer keeps a per-plume
drawable-range guard as well, because the level of detail follows a ship's nearest nozzle and the
coordinate that cannot be drawn is the far one.

**Measured per observer, at the tier, with framing.** `ThrusterPlumeBandwidthTest` drives capital
ships carrying four times the per-ship cap in actuators, every one firing, every throttle moving
every tick, for 30 simulated seconds, and counts what the connection carries —
`ThrusterPlumePacket.wireBytes`, which adds Minecraft's own 27-byte custom-payload framing to the
body that `ThrusterPlumePacketTest` pins against the real encoder byte for byte. ADR-0003's
`tier-l-capital` is **six active ships**, budgeted at 24 KiB/s mean and 64 KiB/s p95 per observer,
of which the `high-rate-presentation` stream class is allowed 35% — 8.4 KiB/s.

| Case | Per observer | Share |
|---|---|---|
| Worst packet | 168 B on the wire (141 body + 27 framing) | — |
| One manoeuvring capital ship | 0.66 KiB/s | — |
| Six manoeuvring capital ships (the tier) | **3.94 KiB/s** | 47% of the class share, 16% of the mean budget |
| Six ships holding a steady burn | 0.98 KiB/s | 12% of the class share |
| Peak second, six ships | 3.94 KiB/s | 6% of the p95 budget |

The test gates the tier at half the class share, because shields, weapon beams and projectile
tracks share that class and have no measurement of their own yet. An earlier draft measured one
ship against a per-observer budget and gated at 8% of the mean, which a review correctly called
answering a question nobody asked.

## Decision D6 — Distance collapses a ship's exhaust to a few glows, and the interest radius is where drawing stops

`ThrusterPlumeDetail` selects on the nearest nozzle's range: every plume inside a class's
`lodAggregateMetres` (48 m for a maneuvering thruster, 96 m for a main engine), at most three
aggregate glows past it, and nothing at all at or past 192 m — which is the broadcast interest
radius, so past it a server never told this client about the burn and drawing one would be
inventing it. The model holds its own copy of that radius because it may not name a transport
module, and `ThrusterPlumeLodBoundTest` is where a drift between the two copies fails.

The aggregate glows are seeded by the brightest plumes and joined by nearest neighbour in
ship-local space, so a hull's bow and stern banks stay two glows rather than averaging into one
amidships — asserted, now, rather than described.

## Decision D7 — The coordinate boundary stays one tested pure function, in the module that owns it

`ThrusterPlumeGeometry` in `voidcraft-adapter-vs-client` builds both levels of detail: a point goes
through `transformPosition`, a direction through `transformDirection`, and every coordinate is
measured relative to a caller-supplied viewpoint in `double` before the renderer casts to `float`.
That is the discipline ADR-0023 established for the shield ripple and ADR-0029 kept for the beam,
and it is what makes a plume follow a hull through rotation and translation for free. Valkyrien
Skies stays behind `VsClientShipTransforms`; no VS type appears anywhere else in the feature.

A plume's root sits `ThrusterPlumeStyle.NOZZLE_OFFSET_METRES` out along the exhaust axis rather
than at the actuator's own cell centre. The renderer disables depth *writes*, not the depth
*test*, so geometry anchored at a cell centre is occluded by that cell's own block once #130 gives
thrusters real ones — the nozzle flare in particular would have been drawn entirely inside the
block. `ShieldFieldRenderer.SURFACE_OFFSET_METRES` exists for the same reason.

## Consequences

- A ship under power is finally legible from outside, at the range combat happens at.
- The propulsion simulation gains no new consumer it has to keep stable: the projector reads the
  committed solution and nothing writes back.
- The channel's cost is bounded and measured per observer at the tier the budget names, and both
  bounds fail a test before they can drift.
- Two disclosures are made deliberately and are written down rather than implied: the ship-local
  positions of *firing* actuators reach any receiver inside the radius, with no line-of-sight
  test, and one bit says an actuator is held below its rating.
- What Issue #157 leaves open after this ADR: the screenshot-judged aesthetic criteria, which no
  headless host can take, and the dependency on **#130**'s real thruster blocks — the plumes are
  developed against the existing `/voidcraftdev` fixture rig, and will only look finished once a
  thruster is a block a player can place. The client interpolates nothing between publications, so
  a throttle ramp arrives as steps of at least 3% of rating at 4 Hz; smoothing it is a follow-up,
  not a claim made here.

## Amendment 1 (2026-12-30) — An engine going out is told on its tick, and the picture does not fade

The owner reported that when a ship braked, or her power was cut, her thruster light kept glowing
for up to two seconds, on every hull. Two causes were the client's: the drawn jets and wakes read
the store's fading view, and `EngineFires` kept a cut engine's glow; commit `aac889bcf` drew the
fresh set alone. The rest was the server's, and is decided here.

**A cut is told on its tick.** D4's five-tick interval held every publication, a cut included, so a
burn's end reached the client up to four ticks late. Inside the interval the coordinator now asks a
ship that is burning one narrower question, `PlumeSource.stillBurning`: which of the plumes it last
delivered still burn. When fewer do, it sends those survivors at once, at their current magnitudes;
an engine that lit inside the interval, or one the per-ship cap would give a plume to now, still
waits for the interval. Engines are matched by position and actuator class, the two fields the wire
already carries, so the answer discloses nothing D2 does not. A dark ship is not asked. The
projector's `stillBurning` ignores the cap: a plume the cap hands to a brighter engine is not an
engine gone out, and `ThrusterPlumeBandwidthTest` asserts a steady capital fleet sends no cut.

**The bound.** Every packet, a cut too, costs one interval of a per-ship budget (`paidUntil`), and an
ordinary publication waits until the interval has passed *and* the budget is no more than one
interval ahead. A single cut therefore delays nothing, a ship averages at most one packet an
interval however it trims, and over any `w` ticks a ship sends at most `w / 5 + 2 + n` packets,
where `n` (at most 12) is the set the cuts shrink. Asking costs one pass over a burning ship's
feasible actuators a tick inside its interval, and no allocation beyond the at most twelve matched
plumes. Measured by `ThrusterPlumeBandwidthTest` at ADR-0003's six-ship tier over 30 s, per
observer:

| Case | Mean | Peak second | Publications |
|---|---|---|---|
| Six ships holding a steady burn | 1.03 KiB/s | — | 180, no cuts |
| Six ships manoeuvring every tick (D5's worst case) | 4.10 KiB/s | — | 720 |
| Six ships trimming half their engines on and off every tick | 2.86 KiB/s | 4.22 KiB/s | 732 |
| Six ships cutting one more main engine every tick, then relighting | 1.66 KiB/s | 8.30 KiB/s | 732 |

The arithmetic worst case is unchanged, six ships times one full packet four times a second
(4.10 KiB/s); the test gates the mean of both cutting fixtures at that plus the cut burst, and the
count at the `w / 5 + 2 + n` ceiling.

**Every way a burn ends reaches the wire.** Helm brakes and released thrust, a power cut and a
thruster broken or removed all change the same tick's propulsion solution (P5 writes the power
fraction before P6 solves), so each is told on that tick, where each was up to four ticks late. Two
paths sent no cut at all, and the client burned until `CLIENT_STALE_TICKS` (three seconds) expired
the ship:

- A failed solve (the physics view unavailable) left the previous solution in place, and the
  heartbeat republished it for as long as the failure lasted, with no thrust behind it.
  `ThrusterPlumeBroadcastHook` now projects only a solution of this ship and this tick.
- A ship leaving the active set (quiescing, reconciling, missing), retired, or seen under another
  incarnation or engine identity was forgotten without a word. The hook now releases her: the
  coordinator sends the empty set to her last address and dimension when she was burning.

A cut is also heard from every nozzle of the set it ends, not only the survivors and the anchor: on a
long hull a player beside the stern, more than 192 m from the anchor, otherwise never heard her stern
engines go out.

**The picture does not fade.** `ThrusterPlumeEffects.exhaust` keeps its `CLIENT_DECAY_TICKS` fade, but
only the engine sound reads it; what is drawn is `freshExhaust`, the set the server last said burns
(`ThrusterPlumeClientState.drawn`, `ThrusterPlumeClientStateTest`). A ship holding station on hover
or weight support after her pilot leaves really burns, and still shows it.
