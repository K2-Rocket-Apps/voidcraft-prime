# ADR-0044: The bridge readout channel — giving the alert and station projectors a path that runs

- **Status:** **Proposed** — the resolution Issue #110 asked for: `BridgeAlertProjector`,
  `HelmStationProjector`, `EngineeringStationProjector` and `StationProjector` are composed into one
  per-seat readout and published on a Voidcraft channel of their own, change-only, rate-limited and
  bounded, by a composition-root hook that runs every tick. The physical console's vanilla
  `ContainerData` path is unchanged and keeps its own job. Proved by contract, entitlement,
  coordinator, codec, client-store and cascade tests on every `./gradlew build`. **Not yet proved:**
  anything on a live client — see *What was not verified*.
- **Decision date:** 2026-09-21
- **Owner:** [Issue #110](https://github.com/CrazyMan28/voidcraft-prime/issues/110)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md),
  [ADR-0019](0019-bridge-stations-alerts-and-external-view.md),
  [ADR-0035](0035-decompression-effects-and-powered-automatic-bulkheads.md),
  [ADR-0037](0037-end-to-end-cascade-vertical-slice.md)
- **Verification harness:** `BridgeReadoutCoordinatorTest`, `BridgeReadoutEntitlementsTest`,
  `BridgeReadoutPacketTest`, `BridgeProjectorsTest`, `CascadeClientPresentationTest` and
  `CascadeNetworkBudgetTest`, on every `./gradlew build`. `CascadeAuthorityTest` is deliberately
  *not* in this list: an independent review caught it here in the first draft, and it names no
  bridge class and could not fail on a regression in any of this.

## Context

Issue #19 built the bridge: two console blocks, the alert model, and four projectors that decide
what one seat may see. Issue #31 then tried to prove the whole cascade at a client and found that
two of its surfaces had no Voidcraft wire at all, which ADR-0037 D7 records. The sharper half of
that finding is the one this record answers:

> `BridgeAlertProjector` has no production caller anywhere in the repository.

`HelmStationProjector`, `EngineeringStationProjector` and `StationProjector` were in the same
position. Three role-scoping rules — Engineering power alerts requiring `POWER`, atmosphere alerts
requiring `DAMAGE_CONTROL`, actuator identities requiring `FLIGHT` — existed, were unit-tested, and
never ran, and a fourth surface, the crew roster, was projected by nothing. A projector nothing
calls is a disclosure rule that looks implemented and is not, and the console path that *did* run
had a different scope entirely: "you are standing at this block."

Three rather than four, and the distinction is worth keeping: the projectors' *relation* gate
(owner or ally, else omit) is not one of the rules this change brings into production. D3 says why.

## Decision D1 — A channel, not the console path

Issue #110 names two defensible answers and forbids only the third: leaving a projector with no
caller. The console path cannot absorb these, for three reasons that are properties of the transport
rather than opinions about design:

- **`ContainerData` is a fixed-width array of `int`.** The alert list is a variable-length list of
  records naming a reactor node, a network, a shield region, a pressure path or a ship-local hazard
  cell. Engineering's detail is up to 64 reactor rows and 64 network rows. Neither has an encoding
  in eleven integers, and widening the array until they did would be inventing a second, worse
  codec inside a vanilla sync mechanism.
- **`ContainerData` is scoped by the open menu, not by the seat.** A menu is opened by standing at a
  block. That is a real gate and Issue #110 says so, but it is not the role gate the projectors
  describe, and it cannot become one: the array is filled per block entity, and a block entity does
  not know which of the players watching it holds which station session.
- **A console is not the only consumer.** Issue #135's Captain console is a read-only consumer of
  exactly this projection, and VISION's bridge feature map describes the Captain as receiving
  "operational overview, alerts, orders, and tactical context without bypassing station authority".
  A channel serves that without a fifth block entity re-deriving the same state.

So: `voidcraft:bridge_readout`, built on the shape `DecompressionStatePacket` and
`DecompressionReplicationCoordinator` established, and **the console path is left exactly as it
was**. The two are not a duplicated answer. The console array is the interactive surface a player
stands at and presses buttons on; the readout is the role-scoped disclosure the projectors describe.
Issue #110's non-goals forbid changing what `BridgeStatusSourceImpl` computes, and nothing here
does.

Nothing is deleted, because after this change no station or alert projector in
`voidcraft-replication` is without a production caller. The residual — `AtmosphereProjector`,
`ComponentProjector`, `DamageProjector`, `PowerProjector`, `ReactorProjector`,
`ShieldPowerProjector`, `ShieldProjector`, `SkyProjector` — are neither station nor alert
projectors and belong to other subsystems' issues. They are named here rather than left unsaid, so
the next reader inherits the list instead of rediscovering it.

## Decision D2 — Four projections travel as one readout

`BridgeReadoutProjection` carries the alert projection, Helm's station detail, Engineering's station
detail, the crew roster and the observer's own station's control state, under one transport version.

Four channels would have been the alternative, and it is worse for one reason: they are four answers
to a single question — "what does this seat show" — derived from the same tick's committed state for
the same observer. Split across four cursors they arrive interleaved, and a console would draw an
alert list from one tick beside a power reading from another. A bridge crew reads that as a
malfunction, not as a network detail.

`BridgeReadoutProjector` composes them and adds no rule of its own. Each member keeps the disclosure
decision its own projector already makes, including one that reads oddly and is deliberately
unchanged: `BridgeAlertProjector` gates every non-atmosphere source — `POWER`, `THERMAL`,
`NETWORK_OVERLOAD`, `SHIELDS` and `HAZARD` — on `powerPermitted`, so a Damage Control seat is not
named the hazard entries it arguably should be. That is Issue #19's rule, Issue #110's scope is to
*wire* the role scoping the projectors already implement, and changing it here would have been the
kind of adjacent improvement `AGENTS.md` forbids. It is recorded as a follow-up rather than made.

## Decision D3 — Holding a seat is the outer gate; domains decide what is filled in

`BridgeReadoutEntitlements` admits a seat on three conditions — the session is `OPEN`, the actor is
online, and the seat is on the ship being published — and attaches the `FLIGHT`, `POWER` and
`DAMAGE_CONTROL` grants the server's own `StationPermissions` table gives that role.

This is deliberately one condition weaker than `DecompressionEntitlements`, which requires
`DAMAGE_CONTROL` to receive anything at all. A bridge readout's ambient alert level and crew roster
are crew information every station shares — the level is what drives lighting and klaxon, and the
roster is who is flying — so requiring a domain to receive the envelope would have disclosed less
than Issue #19 already intends. What each grant decides is which *members* arrive filled in. A seat
granted nothing relevant, such as Science under the standard table, receives the ambient level and
the roster and nothing else, which is what a role with no permitted surface should see.

**What refuses a non-crew observer is this rule, not the projectors' relation gate.** An observer
with no seat is never in the frame, so `BridgeAlertProjector`'s owner-or-ally check — and with it
`BridgeReadoutProjector`'s `omitted()` branch — is unreachable on the production path, because
`BridgeReadoutEntitlements` is the only production constructor of an `Observer` and it always says
`OWNER`. The branch is kept rather than deleted because it is the contract every projection in this
module follows (an omitted projection, never a redacted one) and because a second caller would need
it; but this record does not claim that gate now runs, and an independent review was right to catch
the first draft claiming it.

**And "crew" here means "holds an open station session", which is less than the word suggests.**
`StationProtocol.openSession` checks replay, ship-loaded, descriptor-belongs-to-ship, and then
proximity — or, for remote access, the policy. It checks no ownership and no allegiance, so a
boarder who reaches a console is crew for this channel's purposes and is queued the roster, the
player names on it, the lease holder and the lease countdown.

That is deliberate rather than overlooked, on one argument: the same session the protocol grants on
the same terms can already *scram this ship's reactor*. A channel that disclosed less than the
command surface it accompanies would be inventing a second, stricter answer to a question Issue #18
has already answered, and the two would drift. Tightening station admission itself is Issue #18's to
reopen; this record names the property rather than leaving it to be rediscovered, and
`BridgeReadoutEntitlements` says the same thing at the line that sets the relation.

One consequence worth recording because it removes an input a later issue expects: with every
seated observer labelled `OWNER`, this channel has no `ALLIED` observer, so
`ControlLeaseProjection`'s recorded Issue #18 follow-up — coarsening `remainingTicks` for an ally
who could otherwise time a takeover against it — has nothing here to act on, and the countdown this
channel carries is exact.

## Decision D4 — Two gates, because change-only alone is not enough here

Issue #110's performance note is the sharpest constraint in it: *a velocity readout changes most
ticks*, so a change-only channel with no cadence of its own is a per-tick stream wearing a
change-only label, and this is the surface most likely to cost more per client than the whole
decompression channel.

`BridgeReadoutCoordinator` therefore applies two rules, in this order:

1. **The interval gate.** `BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS` is four — five updates a
   second, faster than a reader can follow a changing number. It is consulted *before* anything is
   projected, for the reason `ThrusterPlumeCoordinator` records: projecting an answer the
   coordinator is going to discard is work spent on a packet nobody receives.
2. **The display comparison.** Whether the readout has changed is decided at the precision a console
   draws — centimetres per second, whole newtons of residual, whole seconds of lease — rather than
   at the precision the simulation carries. The quanta are the ones `BridgeStatusSourceImpl` already
   encodes into the vanilla arrays, so the two paths cannot disagree about whether something moved.

Pose, kinematics sequence and tick ride along on the next publication rather than causing one.
Nothing on a bridge readout displays them, and a hull's pose already reaches a client through the
engine's own transform replication; making them a republish trigger would have made every moving
ship a per-interval stream for the benefit of fields no screen reads.

The cursor is per observer *and* ship, as the decompression coordinator's is, because the payload
genuinely differs per seat. A pair missing from the frame is actively cleared, so standing up from a
console cannot leave another station's power detail on a client. A disconnect forgets the cursor, so
a reconnect is a full current-state delivery at version one — which is why the client store resets
on both connect and disconnect.

## Decision D5 — What the channel costs one observer, measured against ADR-0003

`BridgeReadoutPacket.MAX_ENCODED_BYTES` is 12 KiB, below the smallest hard per-observer tick ceiling
any ADR-0003 tier names. The ceiling is an arithmetic consequence of the contract's row caps rather
than a hope: the widest readout the contract can legally hold — 32 alerts at the 64-character
cause-key cap, 64 reactor rows, 64 network rows, 64 degraded actuators, eight crew rows at
`StationRole`'s own 129-character identifier maximum and Minecraft's own 16-character name limit —
encodes to **8 309 bytes**, measured by `BridgeReadoutPacketTest` and printed on every build.

The caps bound every legal input rather than every current one, which is the point of two of them
being as generous as they are. The role cap is `StationRole`'s own maximum, so a role an add-on
registers through `StationPermissions.with` is never refused replication by this codec; the
cause-key cap is twenty-three characters clear of the longest key `BridgeAlertSystem` can build, so
a new connection kind or alarm cause does not silently reach it.

`write` still refuses anything over the ceiling rather than trusting that arithmetic, and the
refusal is a dropped delivery rather than a dead tick: `BridgeReadoutSend` logs it and returns
false, which is already what the `Sink` contract means by "the channel could not queue this", so the
coordinator leaves its cursor alone and tries again at the next interval.

What a real cascade costs is measured rather than modelled: `CascadeNetworkBudgetTest` counts each
seat's readouts and per-tick percentiles across a full scripted shot, asserts no two arrivals to one
seat are closer than the interval gate, asserts an entitled seat is silent on the overwhelming
majority of ticks, asserts an unseated observer is queued none at all, and measures what decoding
one readout costs a client.

**One of Issue #31's measurements is not carried over, and it is named rather than quietly
dropped.** The decompression channel asserts *zero* bytes in the last forty ticks of the run. This
channel cannot: the ship-wide alert level legitimately moves twenty ticks before the end of this
fixture, which is a real change rather than churn, and asserting zero would be asserting that the
scenario is shorter than it is. The tail figure and the arrival ticks are printed instead, so a
reader can check that claim rather than take it, and the silent-tick assertion is what a channel
that had stopped being change-only would fail.

These are payload bytes; a real `ServerPlayNetworking.send` adds 26 more: the channel name's
twenty-four characters plus two. As ADR-0003 D6 still reserves absolute network budgets for a
registered `ref-server`, and none is registered, this is a contract claim and not a budget
verdict.

## Decision D6 — The composition root wires it and decides nothing

`BridgeReadoutReplicationHook` mirrors `DecompressionReplicationHook`: it builds the entitlement
frame from authoritative station sessions, hands it to the coordinator, and owns only the two things
that genuinely need a running server — which actor ids are online, and which Valkyrien Skies id a
client holds for a ship. ADR-0002 forbids `voidcraft-bootstrap` the `net.minecraft.network` package,
so the codec lives in `voidcraft-adapter-fabric` beside the decompression one and the root only
names `BridgeReadoutSend`.

`CrewNames` is satisfied by the connected player's profile name. An actor with no name — automation,
NPC crew — projects as an empty label, which is what that port says it should.

## What was not verified

- **No live Minecraft client process.** Entitlement, projection, cadence, encoding, decoding and the
  client store are the shipped ones and are exercised in one JVM. What that leaves unproven is the
  same list ADR-0037 D7 names: Fabric's channel registration and its `canSend` refusal, the real
  `ClientPlayConnectionEvents` firing order, and the custom-payload envelope the byte counts exclude.
- **No screen draws this yet.** `BridgeReadoutClientState` is a store, and Issue #110's non-goals
  forbid a console UI redesign. The shipped Helm and Engineering screens still read their integers
  from vanilla `ContainerData`. Issue #135 is where a screen consumes the readout.
- **No `ref-server`, so no absolute budget verdict.** See D5.
- **The alert role table is unchanged, including where it reads oddly.** See D2.

## Consequences

- Four projectors that had no production caller now have one, and the three domain rules among them
  — `FLIGHT`, `POWER`, `DAMAGE_CONTROL` — run in production and are asserted at a client's decoded
  bytes rather than at a projector's return value. Their relation gate does not run; D3 says why.
- A fourth Voidcraft play channel exists, with the same change-only, bounded, cursor-per-observer
  contract as the third.
- Issue #31's cascade rig carries it, so a regression in bridge role scoping now fails
  `CascadeClientPresentationTest` rather than passing quietly.
- ADR-0037 D7's second bullet is discharged and says so.

## Alternatives considered

- **Widen `ContainerData` until the console can carry the alert list.** Rejected in D1: it is a
  fixed-width integer array scoped by an open menu, and neither property can be made to carry a
  variable-length role-scoped list.
- **Four narrow channels, one per projector.** Rejected in D2: four cursors over one tick's state
  arrive interleaved and let a console draw two ticks at once.
- **Delete the projectors and keep only the console path.** Defensible under the issue's own
  wording, and rejected because it would have deleted the only implementation of the role scoping
  ADR-0018 D-026 and ADR-0019 D3 describe, in service of a gate — "you are standing at the block" —
  that those records explicitly do not consider sufficient.
- **Publish every tick and rely on change-only alone.** Rejected in D4 with the issue's own
  reasoning: a velocity readout changes most ticks, so change-only alone bounds nothing here.
