# ADR-0043: Point-defense engagement presentation — what a firing mount announces, what it costs, and what it may not evict

- **Status:** **Accepted** — the presentation Issue #156 specified: a committed point-defense
  engagement reaches clients as one aggregated volley per ship per tick, on a channel of its own, to
  the clients inside the same 192 m interest radius every other combat effect uses; the client draws
  it as fast thin tracer streaks in a store separate from the beams', marks a committed interception
  with a compact kill flash, and a Tactical seat is shown how its array is set. Domain, model,
  packet, interest, client-store, geometry, renderer, wiring and bandwidth tests run on every
  build; [`verification/issue-156-point-defense-presentation/`](../../verification/issue-156-point-defense-presentation/README.md)
  adds the real-client capture that was previously missing.
- **Decision date:** 2026-09-19
- **Owner:** [Issue #156](https://github.com/CrazyMan28/voidcraft-prime/issues/156)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0023](0023-client-shield-impact-presentation.md),
  [ADR-0029](0029-beam-fire-presentation-and-combat-verification-harness.md),
  [ADR-0036](0036-guided-weapons-lock-contract-and-point-defense.md),
  [ADR-0042](0042-thruster-exhaust-presentation.md)
- **Verification harness:** `PointDefenseModeCountsTest`, `PointDefenseSystemTest`,
  `PointDefenseVolleyEventTest`, `PointDefenseTracerStyleTest`, `PointDefenseTracerEffectsTest`,
  `InterceptFlashEffectsTest`, `PointDefenseFirePacketTest`, `PointDefenseFireBroadcastTest`,
  `PointDefenseFireBroadcastHookTest`, `PointDefenseFireWiringTest`, `PointDefenseGeometryTest`,
  `PointDefenseClientStateTest`, `ProjectileClientStateInterceptFlashTest`, `PointDefenseRendererTest`,
  `PointDefenseClientWiringTest`, `PointDefenseFireBandwidthTest`, `PointDefenseProjectionTest`,
  `ScienceProjectionCodecTest`, `ScienceReplicationHookTest`, `ScienceReportPacketTest`,
  `ScienceHudPresentationTest` and `PointDefenseLangKeysTest`, on every `./gradlew build`

## Context

Issue #26 landed point defense as simulation: engagement, `InterceptOutcome`, `PointDefenseMode`,
heat, cooldown and power. Its interception already reached clients as `ProjectileEventKind.INTERCEPT`
with the committed position. **Firing did not.** A mount that engaged a round emitted no
client-visible event at all, so a torpedo simply vanished with no visible cause — and a mount that
*missed* was invisible in every sense, because a miss changes nothing else a client is told.

This ADR closes that gap and changes no simulation: no targeting, no engagement, no interception
behaviour, no balance number. Every value it draws was already committed by `PointDefenseSystem`.

## Decision D1 — A committed engagement is announced once per ship per tick, from the system that committed it

`PointDefenseSystem.engage` already decides, per `AUTO` mount, whether it fired: a mount that found a
target *and* was off cooldown, cool, and delivered enough power spends heat, cooldown and power and
draws a `HIT` or `MISS`. It now tells a `PointDefenseFireHook` about every mount that did, in one
`PointDefenseVolleyEvent` per ship per tick, after every mount on the ship has engaged.

A shot carries the mount's firing point, where the engaged round was when it fired (converted into
ship-local space through the frame, so a client can weld the tracer to the hull as it does a beam's),
and the outcome. It carries no component key, no target identity and no heat. Nothing is announced
for a mount that found no target, lacked power, was cooling or was overheated, because none of those
fired — "the array fired" is exactly what a crew watching should see.

Aggregating at the source rather than buffering downstream is deliberate: the cost of a packet is
mostly its header (D8), and the domain already knows which mounts fired together. The event is capped
at `PointDefenseTracerStyle.MAX_SHOTS_PER_VOLLEY` (64), which the wire and the client take from the
same constant; a hull with more mounts fires them all and the excess is simply not drawn, a
presentation loss that a test proves cannot touch the simulation. A hook that throws is swallowed
and counted, exactly as the intercept hook is.

The kill itself stays on `INTERCEPT`, unchanged: the two announcements are independent because a miss
is the first without the second.

## Decision D2 — The shapes do not fit `WeaponFirePacket`, so this is one narrow channel of its own

Issue #156 asks that the existing weapon-fire path be extended if the shapes fit, and one narrow
channel added — with the reason — if they genuinely do not. They do not, for three reasons.

1. **Its kind byte indexes the weapon-mount families.** `WeaponFirePacket` carries a `WeaponKind`
   ordinal, and a point-defense mount is not one; adding a member would ripple through `WeaponSystem`,
   `WeaponTuning` and `WeaponTracerStyle` for a mount none of them describe.
2. **Its `hit` flag means "the ray found a solid cell".** On the client that flag drives hull-impact
   sparks, a hull-impact sound and an impact flash. A point-defense `HIT` means a round was stopped in
   space and **nothing was hulled**, so reusing the flag would draw a hull strike where there is none —
   the exact confusion the kill flash (D6) is defined to avoid.
3. **It carries one shot per packet, by design.** A point-defense array's mounts fire in step, and
   every packet pays a 9-byte header and 30 bytes of Minecraft framing however few shots it holds.
   Measured (D8): the same shots sent as one `WeaponFirePacket` each cost **23.8 KiB/s at the tier —
   99% of an observer's entire 24 KiB/s mean** — against 9.1 KiB/s for the aggregated channel.

The channel is `voidcraft:point_defense_fire`. It reuses `WeaponFireBroadcast.INTEREST_RADIUS_METRES`
as its own constant rather than restating the number, so the radius discipline is one number and not
two that agree today.

## Decision D3 — The wire is built for a hull far from the origin, and discloses only what firing already shows

A shot is 19 bytes: the mount's model-space cell as three ints (12), the target as an offset from the
cell centre in three signed shorts at a quarter of a metre (6), and the outcome's ordinal as one
unsigned byte (1). A packet is a 9-byte header — the Valkyrien Skies ship id and a count — plus its
shots.

**Model space is not small.** Valkyrien Skies places shipyard blocks at coordinates like
`-28,669,955`, so a mount's cell cannot be packed into shorts the way an offset can. The *target* is
what compresses: it is within a mount's engagement range of the mount, so it rides as an offset. The
offset is quantised to a quarter of a metre and a value the wire cannot represent — non-finite, or
past ±8,191 m — cannot be constructed at all, so a corrupt or hostile value cannot reach a vertex
buffer. The decoder never throws on the network thread: a short buffer, a count past the cap and a
truncated shot are each dropped and the rest drained. An outcome ordinal a newer server minted
round-trips verbatim for the client, which owns the enum, to drop.

**Disclosure.** A receiver learns the ship-local cell of every mount *that fires*, and where the
engaged round was. It learns nothing about a mount that does not fire: no idle mount, no destroyed
one, no heat, no power, no lock quality, no target identity, and no `ShipKey`. That is the same
argument ADR-0042 D2 makes for exhaust, and it carries the same stated limit: the interest rule is a
distance sphere with no occlusion test, so a receiver behind cover is told the same as one in the
open, and a mount buried inside a hull discloses its cell while it fires. An observer who watches a
full engagement from cover can reconstruct most of the *firing* mounts' layout. The round positions
disclose nothing new: they are already broadcast on the projectile snapshot channel.

Interest is measured from the mounts that fired, not from the hull's anchor, for the reason
`ThrusterPlumeBroadcast` gives: a capital hull can be longer than the radius.

## Decision D4 — The client draws committed values and nothing else

The receiver decodes a volley into bursts on the client thread. The outcome is drawn **as committed**:
a `HIT`'s streaks converge on the round and stop there; a `MISS`'s are aimed visibly off it — at least
half of `MISS_SPREAD_METRES` — and fly on past it. Nothing here decides whether a shot stopped a round
and nothing predicts which mount engaged what. A shot the client cannot draw — an outcome it does not
recognise, or a target no mount could reach — is dropped alone and never takes the rest of its volley
with it.

Each streak's aim and start time are fixed once, when the shot is accepted, from a seed that is a
pure function of the shot and of the client tick it arrived on, so a renderer sampling many times a
tick sees no shimmer. Two clients told the same thing draw the same *kind* of thing but not the same
jitter, because each seeds from its own private clock; that variation is presentation only and nothing
the simulation reads.

A streak is four to twelve centimetres wide, so its ribbon is turned to face the viewer about its own
axis. A ribbon widened against a fixed direction is exactly edge-on when seen from the same height as a
level streak, which is not a small defect at that width but an invisible one. This originally read
"rather than widened against world-up as a beam's is": Issue #149's screenshots then found the same
defect in the beam, at the same width and for the same reason this record predicted, and
`WeaponTracerGeometry.unitPerpendicular` now faces the viewer too. The two paths agree; the contrast
this paragraph once drew no longer exists. Looking straight down a streak there is no facing to be had and the ribbon
falls back to world-up, then world-east, so it is never degenerate.

## Decision D5 — A point-defense tracer cannot evict a beam, by construction and by test

Issue #156 requires that a busy array cannot evict every beam from `WeaponTracerEffects`. Rather than
a per-class quota inside one shared store, point defense has **its own store**
(`PointDefenseTracerEffects`), so a burst is only ever held there and the only thing it can evict is
another burst. The budget is hard-capped at `MAX_ACTIVE_BURSTS` = 32, and its worst case is stated in
quads and derived from the cap:

| | Live cap | Quads each | Worst case per frame |
|---|---:|---:|---:|
| Beams (`WeaponTracerStyle`; [ADR-0060](0060-shield-balance-impact-localization-and-combat-presentation.md) D6 raised it from 4 quads each, 48) | 12 | 7 | 84 |
| Point-defense bursts | 32 | 9 (4 streaks × 2, one muzzle flash) | 288 |
| Kill flashes | 16 | 4 | 64 |

It is sized against load, not picked: once hot a mount is heat-limited to about 1.3 engagements a
second, and to about 1.8 from cold where only its cooldown limits it (the bandwidth fixture below
measures 1.56 over a cold-start thirty seconds); a burst is on screen for five to eight ticks, a
quarter to a third of a second; so a sixteen-mount array keeps roughly five to eight bursts alive at
once and 32 is several times that. The literals in this table are pinned by a test, so raising a cap is
a decision that has to update this record and not an edit. A streak is a dash a few centimetres wide and three metres long,
so the fill it costs is small next to a long beam's; it is the vertex count, not the fill, that the
cap bounds. Past 96 m a streak degrades to one ribbon and past the interest radius nothing is drawn.

The test that proves the requirement fills the **real shared** beam store, floods the real
point-defense store with ten times its cap, and asserts *which* beams are still present, by identity.
The first version of that test asserted only the beam count, and a mutation that fed point defense
into the beam store passed it: a store that evicts every beam and refills with point-defense entries is
still full. That is recorded here because the count-only version looks correct and is not.

## Decision D6 — A kill flash marks a committed interception, is compact, and never accompanies a hull strike

The flash is drawn at the committed `INTERCEPT` position, from the moment a client accepts that event,
and from no other moment. It is four camera-facing quads — a soft outer square, a bright inner one and
two thin spikes crossed at a right angle — inside a **1.5 m half-size bound and an 8-tick lifetime**
that a test holds it to, a white-green rather than the orange a warhead would be. Nothing was hulled:
a round shot down in space has no armour to burn and no debris to throw, and a flash sized or coloured
like a detonation on a hull would tell a crew the wrong thing about what had just happened.

**One round, one flash, never both.** Issue #156 lists as a dependency that the interception flash and
the impact explosion "must not both fire for one round". The server commits exactly one terminal moment
per round, and `ProjectileClientState.acceptEvent` is the single place a client decides what a moment
means: an interception, and nothing else, is routed to the flash store, and that store refuses a second
flash for a round it has already shown — for longer than a flash lives, so a late duplicate is dropped
too. **There is no hull-impact explosion effect to conflict with yet**; whatever adds one inherits the
rule that it is drawn for `IMPACT` only. Audio already keeps the same separation
(`ProjectileEventAudio` plays no impact sound for an interception).

**A known limit.** The flash appears the tick the interception is heard, while a streak takes up to
about 1.6 ticks to cross a 64 m gap and a burst's four streaks leave half a tick apart, so the flash
can lead the first streak's arrival by up to roughly 80 ms and the last by up to about three ticks,
roughly 155 ms. The client does not know which streak killed the round and does not guess: correcting
the timing would mean predicting the outcome.

## Decision D7 — Tactical is shown how its array is set, as a count per mode, gated on `WEAPONS`

A hull carries any number of mounts and each holds its own mode, so "the active mode" is not one
value. `PointDefenseSystem.modeCounts` tallies a ship's operational mounts by `OFF`, `AUTO` and
`MANUAL` straight from committed component state, and the Science report a seat already receives
carries it as an optional section: a presence flag and, when present, three unsigned bytes. The Tactical
readout line shows a headline — the one mode every mount holds, or `MIXED` — the mount total, and the
three counts.

**Disclosure.** The section is published only to a seat whose grants include `CommandDomain.WEAPONS`,
the domain `pointdefense.set_mode` itself requires, so what a seat may read is what it may ask for. The
source is not even read for a seat without it, the count is keyed by that observer's own ship, and it
names no mount. A destroyed mount is not counted, and neither is an array with none. A **Captain** seat
holds only `COMMAND` and so sees no point-defense line; that follows the permission table as it stands.

**A known limit, inherited and made more visible.** `ScienceClientState` holds the last report it was
sent and never expires it, and the server sends nothing when a seat's observer is retired. A player who
stands up from Tactical keeps seeing their last readout — contacts, locks, solution and now the array
line — until they disconnect or sit again, so a mode changed after they left is not reflected. This
predates the change and every Science row shares it; fixing it means the server sending a final empty
report on retirement, or the client expiring a report by age, which changes the Science channel's
semantics and is left to that channel's owner.

**Cost.** One byte when absent and four when present, added to a report that is re-sent only when it
changes, so a mode change costs one report and steady state costs nothing. Codec version 3 refuses a
version-2 payload, because a report that silently lost the section would read on a console as an array
with nothing armed — the one thing a crew under fire must not be told by omission.

## Decision D8 — What the channel costs one observer, measured against ADR-0003

`PointDefenseFireBandwidthTest` drives the **real** `PointDefenseSystem` through its P3-to-P7 sequence
for arrays of real mounts on real generators, against a stream of rounds replenished every tick so a
ready mount always has a target. What limits the fire rate is therefore what limits it in the game —
cooldown, heat and delivered power — and the test chooses none of them. Bytes are
`PointDefenseFirePacket.wireBytes`: the body plus 30 bytes of custom-payload framing. The body is pinned
against the real encoder byte for byte by `PointDefenseFirePacketTest`. The framing is pinned only in
part: that test encodes the channel name with the real string writer and takes the packet id as one
`VarInt` byte, and — like ADR-0042's figure — it excludes Minecraft's outer frame-length prefix, which
is one or two more bytes a packet and is not counted anywhere. `voidcraft-bootstrap` may not name
`net.minecraft.network`, so the bandwidth test cannot encode a packet itself. ADR-0003's `tier-l-capital` is six active ships,
budgeted at 24 KiB/s mean and 64 KiB/s p95 per observer, of which `high-rate-presentation` is allowed
35% — 8.4 KiB/s. Exhaust already takes 3.94 KiB/s of that at the tier (ADR-0042).

The fixture is a deliberate **upper bound**, not a forecast: every ship carries a thirty-two-mount
array for thirty seconds, with six incoming rounds replenished every tick — far more than any launcher
fleet could supply. A realistic salvo is a few rounds a second and costs a small fraction of these
figures. What it does and does not leave to the game: cooldown and heat set each mount's rate, but
**power never binds** — about a hundred generators of 10 kW against a demand of 12.8 kW — so a
power-starved array would cost less, and the fixture is not testing that. The **in step** row starts
in step and does not stay there: with only six rounds to shoot at, the mounts spread across ticks
after the first (about seven shots a packet), so "every mount engages whenever it is ready" holds for
the staggered rows and not for it.

| Case (30 s, every mount engaging when ready) | Mean | p95 second | Packets | Shots |
|---|---:|---:|---:|---:|
| One ship, 32 mounts, in step | 1.19 KiB/s | 1.57 KiB/s | 206 | 1,504 |
| One ship, 32 mounts, staggered across the cooldown | 1.52 KiB/s | 1.95 KiB/s | 469 | 1,502 |
| **The tier: six ships, staggered** | **9.15 KiB/s** | **11.7 KiB/s** | 2,814 | 9,012 |
| The tier's shots as one `WeaponFirePacket` each (rejected, D2) | 23.8 KiB/s | — | — | — |

| The tier, staggered, against | Share |
|---|---:|
| ADR-0003's 24 KiB/s per-observer mean | **38%** |
| ADR-0003's 64 KiB/s per-observer p95 | **18%** |
| The `high-rate-presentation` class's 8.4 KiB/s share, on its own | **109%** |

An array whose mounts fire in step pays fewer headers than one spread across the cooldown, and the
spread array is the one measured at the tier. Headers and framing are **39%** of the staggered bytes
(39 bytes a packet against 19 a shot at about three shots a packet).

### An open risk, stated rather than gated away

**The saturated tier is inside ADR-0003's whole-observer budgets and outside this class's share.** The
test gates a regression fence of this change's own choosing — no single channel above half of an
observer's mean or p95, and no single second above the p95. **Half is not an allocation ADR-0003
makes**: it stops a widened payload or a quickened cadence starving every other channel, and with the
tier at 9.15 against a 12 KiB/s fence only about a third more payload trips it. The class-share figure
is *reported*, because gating it at a number chosen to pass would hide it. Stacked with exhaust, a saturated tier would spend about 13 KiB/s of a class
budgeted at 8.4. Three facts bound the concern and two mitigations are sized, neither built:

- The figure is a bound that **grows with the number of mounts a hull carries**, which the model does
  not cap: the cost is the shots, at 19 bytes each, plus headers, and the shots are limited by each
  mount's own cooldown and heat, not by the 64-shot cap on one volley. Only the thirty-two-mount array
  was measured.
- At saturation the tier sends about 300 shots a second, and a client can show 32 bursts that live a
  quarter of a second: **roughly half of what the wire carries at saturation is evicted before it is
  seen.** A per-ship shot governor would recover most of that at the price of not announcing shots a
  viewer could not have told apart; it drops committed shots, so it needs an owner's decision.
- **Cross-tick cadence batching** — one packet per ship per few ticks, each shot carrying its age so
  the client back-dates it — would remove about a quarter of the bytes (the headers), at the cost of
  per-ship state, a flush call in the tick and one byte a shot.

ADR-0003 D6 also gives this class `DROP_OLDEST`, and says outright that a constrained client may see
presentation-class traffic dropped during a sustained burst; this channel is the kind of traffic that
policy exists for. It rides Fabric's play channels like every other combat effect, so that per-observer
queue is not yet what governs it.

## Decision D9 — Audio is not part of this change

Issue #168 recorded that its point-defense burst cue has no client-side call site yet. This change
gives it one — `PointDefenseClientNetworking.apply` is where a committed volley reaches the client —
and deliberately plays nothing there: the cue is #168's, needs a synthesised, registered and
gate-checked sound, and is not among #156's acceptance criteria. A round shot down in space already
plays the existing detonation sound.

## What was not verified

Everything above is proved by tests that run with no game: stores, geometry, packet, interest, wiring,
the per-frame quad decision, the bandwidth, the readout's projection and line format. **No live client
was run for this change.** Specifically not done, and each is an acceptance item or verification step
of #156:

- **A side-by-side screenshot** of a beam mount and a point-defense burst. The colour distance from
  either beam and the thinner width are pinned by numbers, and the motion (a travelling dash rather than
  a fading line) is the other half; whether it reads at a glance is unconfirmed.
- **A clip of a torpedo salvo engaged and partially intercepted.**
- **The `ScienceHud` draw call and the world-render buffer passes**, which need a running client. The
  decisions made before each — which quads, what colour, which line of text — are tested.
- The `ClientPlayNetworking` registration is asserted from source text, not exercised.
- **The server send path.** `PointDefenseFireBroadcastHook.onVolley` (the engine-id, handle and frame
  lookups) and `PointDefenseFireBroadcast.broadcast` (the dimension filter, the interest loop and
  `ServerPlayNetworking.canSend`) need a running `MinecraftServer` and were never executed. What they
  decide is factored into two pure functions that are tested, and the hook's installation is asserted
  from source text.
- The dedicated-server and client smoke scripts were run and pass (the mod boots with the hook installed
  and the receiver and renderer registered, with no class-loading failure and no render-thread
  exception), but both stop at the title screen: no world is loaded, so no volley is sent and no
  world-render pass runs.

## Consequences

- A firing mount is visible from outside the ship, hit or miss, and a stopped round has a visible cause
  at the position the server committed.
- Point defense is drawn from its own bounded store and cannot evict a beam; the worst case is a number
  a test holds to, derived from the caps.
- The cost is measured, aggregated at the source, and reported against ADR-0003 with its overshoot of
  the class share stated. It is bounded by construction per ship, but not per observer, and not by any
  cap on how many mounts a hull carries.
- Two disclosures are made deliberately: the ship-local cells of *firing* mounts reach any receiver in
  the radius with no line-of-sight test, and a Tactical seat is told how many of its own mounts are in
  each mode.
- The Science report's wire format is now version 3. A build that reads it must be the same build.

## Alternatives considered

| Alternative | Why not |
|---|---|
| Extend `WeaponFirePacket` with a point-defense kind | Its kind byte and `hit` flag mean things a point-defense mount does not (D2), and it carries one shot per packet: 99% of the mean budget at the tier |
| One packet per mount | The same header cost as above; an array's mounts fire in step |
| The client infers the target from the nearest tracked round | Predicts which mount engaged what, which the architecture forbids, and would draw a hit or miss the server did not commit |
| A per-ship mount table sent once, then a byte per shot | Stateful: table sync, reconnect and join-in-progress, versioning. Saves about a third of a shot's bytes for a large increase in what can go wrong |
| A per-ship shot governor now | Drops committed shots and wants an owner's decision on what to lose (D8) |
| Gate the class share at a figure the measurement passes | Would hide the one number that says this channel does not fit its class alone |
| Draw the kill flash a fixed delay after the interception | The client does not know how far the killing streak had to fly; a fixed delay is a guess (D6) |
