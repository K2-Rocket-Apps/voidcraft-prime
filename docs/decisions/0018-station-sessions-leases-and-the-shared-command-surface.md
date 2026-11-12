# ADR-0018: Station sessions, control leases, and the shared command surface

- **Status:** **Proposed** — an extensible station/role registry bound to
  ship-local cells; sessions and control leases scoped to one
  `(session, incarnation)` with acquire, deny, share, transfer, entitled
  takeover, timeout, death, disconnect, reconnect, station removal, and the
  lifecycle fence; ADR-0002 Decision D5's ten validation stages in order with
  nothing allocated under an unauthenticated claim; Helm and Engineering
  migrated onto that one path; role-scoped projections and incremental
  interest; and a bounded audit that links accepted commands to outcomes.
  Proved by value, protocol, pipeline, integration, replication, inspector,
  driver, and fake-adapter tests on every `./gradlew build`. Live
  dedicated-server two-client station contention is a documented absence, and
  so is a complete independent review: one reviewer context returned a
  verified finding and the other returned nothing, which is weaker than the
  bar this repository's earlier issues met. See
  [`verification/issue-18-station-protocol/review/`](../../verification/issue-18-station-protocol/review/README.md)
  for exactly what was and was not examined.
- **Amended by:** [ADR-0123](0123-match-sides-crew-gated-consoles-and-side-claims.md) D3 (Issue #314): stage 7's
  context check also asks for membership. A match ship's stations admit only her crew and `SERVER` seats, refused
  as the added `StationFaultCode.NOT_CREW` on open, acquire, takeover, transfer and every command. Outside a match
  it admits everyone, as before.
- **Decision date:** 2026-08-15
- **Owner:** [Issue #18](https://github.com/CrazyMan28/voidcraft-prime/issues/18)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0006](0006-ship-api-coordinate-lifecycle-and-error-model.md),
  [ADR-0015](0015-server-authoritative-helm-assists-and-replication.md),
  [ADR-0016](0016-power-generation-storage-allocation.md)
- **Verification harness:** `StationValueTest`, `StationProtocolTest`,
  `StationCommandBusTest`, `StationIntegrationTest`, `StationReplicationTest`,
  `StationInspectorTest`, `StationTickDriverTest`, and
  `StationAuthorityIntegrationTest` on every `./gradlew build`

## Context

ADR-0015 shipped Helm behind a control token it minted itself and called, in
its own text, "an explicit placeholder for Issue #18". ADR-0016 shipped an
engineering surface behind a `PowerSwitchAuthority` predicate whose javadoc
said "Issue #18 owns the real crew/station model; until then the composition
root supplies this predicate." Two subsystems had therefore each invented
their own answer to "may this actor ask for this?", and neither answer knew
anything about a station, a seat, or another subsystem.

This record replaces both with one protocol: who is seated where, who holds
which controls, and the single validated path every human, automation routine,
NPC, and enemy uses to request an action. ADR-0002 Decision D5 already fixed
the envelope, the ten validation stages, the rejection taxonomy, and the
coalescing rule; this issue implements them and reports the two places
implementation forced a decision the record had not made.

Physical consoles and panels, Captain order gameplay, Tactical and Science
systems, NPC behaviour, and remote automation policy are explicit non-goals.
Client packet ingress and the per-observer dispatcher remain Issue #49's.

## Decision D1 — Roles are namespaced values, not an enum

`StationRole` is a `namespace:path` pair. `StationRoles` names the six the
issue lists — captain, helm, tactical, engineering, science, damage_control —
as ordinary constants that the protocol never special-cases. An add-on mints
`shipyard:cargo_master` and gets a station that seats, leases, and validates
identically.

The acceptance criterion is extensible layouts "without hard-coded ship
rooms", and an enum would have made the six roles this issue happens to name
the only roles that can ever exist. `StationPermissions` extends the same way:
an unlisted role grants no domain at all, so an add-on that mints a role and
forgets to grant it anything gets a station that can hold a lease and request
nothing, rather than one that can request everything.

## Decision D2 — A station is a ship-local cell, and nothing else

`StationRegistry` indexes `StationDescriptor` by station id, by ship, and by
`(ship, cell)`. There is no bridge, no deck, and no room. A builder who welds
a second engineering console onto a hull plate gets a second engineering
station without any Voidcraft code learning what a plate is, and every lookup
the protocol performs is a map read rather than a scan.

The cell is ship-local (`CoordinateSpace.BLOCK`). Proximity is never computed
against it here — see D5.

## Decision D3 — A lease belongs to a session incarnation and grants only the right to ask

`ControlLease` is scoped to `(ship, station)` and owned by the exact
`(session, incarnation)` that acquired it, as ADR-0002 D5 requires. Opening a
later incarnation of the same transport session closes the earlier one and
revokes what it held, which is the defect that record names: revision 4 left a
closed session's lease held against every live client. Closing one of an
actor's two sessions leaves the other's lease alone.

An exclusive station **denies** a second acquire rather than switching
silently. Takeover is a separate entitlement, and it is checked against the
roles the requesting *actor* holds open sessions for on that same ship, not
against the role of the station being taken: a captain seated in the captain's
chair may preempt a rogue pilot at the helm, and a second pilot walking up to
the same console may not. Takeover grants no domain — permission and
preemption are two tables on purpose, because "Captain outranks Engineering"
is a different claim from "Captain may do Engineering's job", and the bridge
needs only the first.

Death suspends the seat and releases the stick. A corpse does not fly the
ship, and a respawning operator does not have to walk back to a console they
never left. A lifecycle fence does the same for the whole crew; retirement
removes them.

**A handover that cannot complete is a no-op.** Transfer validates everything
that can refuse the successor — live incarnation, lifecycle state, station
still bound, stage-7 context — before it ends the incumbent's lease. An
earlier revision ended first and acquired afterwards, which left a ship in
flight with an empty helm whenever the successor had walked away in between;
the review record carries it as S1.

The lease id **is** the Helm control-token id (D7), so the flight surface and
the protocol cannot hold different opinions about who is flying. **A lease is
scoped to `(ship, station)` and that token is scoped to `(ship)`**, and those
are different scopes: a ship may carry two flight-role consoles, or one shared
one. `HelmLeaseBridge` therefore records which lease owns control per ship, and
a later flight lease is admitted without displacing the incumbent. Binding
every granted flight lease straight onto the token let a second, uncontested
acquire steal control with no takeover and no entitlement check, and let
releasing that second lease strip the token from a ship whose first lease was
still live. The review record carries it as R2. What a lease
still does not do is reserve power, promise a thruster answers, or make the
allocator meet the demanded acceleration. Issue #18's invariant is exact: a
lease grants permission to request actions, not authority over outcomes.

## Decision D4 — The pipeline is ADR-0002 D5's stages, in order, with nothing allocated early

`StationCommandBus.submit` runs stages 0 to 3 and reads no authoritative ship
state. Stages 0 and 3 are one watermark check rather than two: the record calls
stage 3 "defence in depth behind stage 0", and a second comparison against the
same monotonic watermark in the same method would be a copy, not a defence.
`drain` performs no replay check either, because envelopes leave the queues in
sequence order and the watermark only moves forward. The per-session queue and its counters are created **after** the
claimed session resolves to a live one — a reviewer of ADR-0002 revision 4
produced a thousand rate-map entries from a thousand forged session ids
against a declared maximum of sixty-four, and allocating after authentication
is what prevents it. Membership and the claimed seat are session facts, so a
non-member is refused identically whether or not the named ship exists.

The replay watermark advances only when an envelope is actually queued, so an
envelope refused by a full action queue may be resubmitted unchanged while a
delayed lower sequence can never reach a coalescing slot and rewind newer
queued work.

`drain` runs stages 5 to 10 and then the handler. Envelopes drain in one
per-session sequence order **across both queues**, and sequences from
different sessions are never compared. A kind exists only with its handler:
`start()` refuses to run with a declared kind that has none, so no command can
be acknowledged `APPLIED` by a pipeline that never applied it. Three kinds are
registered — `helm.set_intent`, `power.set_priority`, `power.request_breaker`
— because three have handlers. `CommandDomain` declares the shields, weapons,
sensors, navigation, and damage-control extension points, and a domain with no
registered kind grants nothing to anyone.

Stage 8 is absent, not skipped: ADR-0002 deferred control-version freshness to
the client contract, and `CommandEnvelope` therefore carries no
`observedStateVersion` field to validate against a server-internal value.
Stage 9 merges existence with entitlement, and the power handlers collapse
"no such component" and "that is not a breaker" into one `TARGET_UNAVAILABLE`
for the same reason.

**Submission-stage refusals are not journaled.** The ship in the envelope is
still a claim at that point, and appending under it would let an
unauthenticated submitter write entries into another ship's bounded journal.

## Decision D5 — Stage 7 asks the Ship API a question, never for a position

`ShipProximityPort` already existed for exactly this: ADR-0002 required Issue
#6 to define it so command validation would not need a Minecraft position, and
its own text records that returning "the actor is at (x, y, z)" would let any
caller with a proximity check locate every crew member aboard. `StationProtocol`
consults that port with a `ProximityQuery` and admits only `WITHIN`.

Every other verdict — out of range, on another ship, not embodied — collapses
to one `WRONG_CONTEXT`, so a refusal does not report where a crew member went
either. The check is re-evaluated per command rather than cached at acquire,
because walking away from the console is the case the stage exists to catch.

Physical versus remote is server policy and never an actor property.
`StationPolicy.remoteRoles` names the roles an operator has authorised to be
held over a link; a role absent from it must be reached physically. Automation
is not remote by nature and a player is not physical by nature — the
`StationIntegrationTest` autopilot and a human pilot differ only in which
context their session declared.

**An earlier revision of this change got this wrong.** It defined an
`OperatorLocator` port returning the operator's ship-local cell, which is the
leak `ShipProximityPort` was written to prevent. It was deleted rather than
kept alongside; a second port answering the same question more permissively is
the shape of defect ADR-0007 calls out.

## Decision D6 — Coalescing is keyed on (kind, target)

ADR-0002 D5 says coalescing is per kind, and its examples — throttle, heading
— name no target, so kind alone identified the desired state. A targeted
desired-state command does not work that way: "consumer A is high priority"
and "consumer B is low priority" are two states, not one state set twice.
Keying on kind alone silently discarded the first consumer's band, which is
what the Engineering integration test caught.

The key is therefore `(kind, target)`. It still coalesces only within a kind,
still acknowledges the superseded envelope `SUPERSEDED` in the same tick, and
still never lets an action coalesce at all — a breaker throw is not a
throttle setting. The bounded supersession record is the acknowledgement
surface; overflow becomes one per-session diagnostic count, which this record
does not claim is a client acknowledgement or a wire payload.

## Decision D7 — Helm and Engineering are migrated, not wrapped

`HelmSystem` no longer mints control. `HelmLeaseBridge` listens for lease
events and binds the Helm control token to the lease, so acquiring the lease
at a helm station is what grants flight control and losing it — released,
transferred, taken over, timed out, disconnected, died, fenced, or the console
mined — is what takes it away. `HelmCommands` still refuses a CLIENT origin on
grant and revoke, so nothing but a lease event can put a ship under control.
The bridge takes its role as a constructor argument, so a server that names
its flight station something else still gets flight control wired to it.

**`HelmSystem` also clears control on its own lifecycle fence, and that is a
deliberate safety net rather than a second way to grant control.** An earlier
revision of this record claimed "there is no second path" while that handler
existed, and the claim hid a real defect: the protocol advanced the ship handle
before releasing the crew's leases, so the bridge's revoke was refused
`EPOCH_SUPERSEDED` and only Helm's own handler cleared the token. The fence now
releases leases before the handle advances, both paths agree, and the bridge
counts any refused grant or revoke rather than discarding it. The review record
carries it as R1.

`StationSwitchAuthority` replaces the `PowerSwitchAuthority` placeholder with
real crew state: an actor may switch breakers when they hold an open session
on that ship, in a role granted `POWER`, with a live lease at that station.

Handlers pass `SERVER` origin downstream. That is a statement about the path —
the request has already come through the authoritative pipeline — and not
about the operator; the same path carries an automation actor's intent.
Passing `CLIENT` would have re-run identity, rate, and sequence checks in a
**different sequence space**: the subsystem gates are keyed per actor, the
station pipeline per session incarnation, and a reconnect restarting session
sequences at 1 would have been refused as stale forever by a per-actor
watermark that had already advanced.

## Decision D8 — Seats are crew information; subsystem topics are role information

`StationProjector` splits the two. Every `OWNER` or `ALLIED` observer may see
who is seated where and whether a station is held, because a bridge that cannot
see who is flying is not a bridge — and knowing it teaches nothing about
another station's internals. Subsystem interest is derived from the same
permission table that decides what a role may request, so a science officer's
subscription cannot quietly contain Engineering's power detail and the two
tables cannot drift apart.

Projections carry no `ActorKey`, no `SessionKey`, and no lease id. The lease id
is the admission key the server checks; replicating it to every crew member
would make possession of a wire value into authority. An unentitled observer
receives an omitted projection, never a redacted one, on ADR-0015 D5's rule: a
row with the fields blanked still tells an enemy that a station exists and is
crewed.

`SubscriptionDelta` makes a role change a delta and only a late join —
gaining crew visibility from nothing — a versioned resubscribe.

## Decision D9 — Fake-adapter evidence; live VS two-client contention is a documented absence

`StationAuthorityIntegrationTest` drives two clients against a real
fake-adapter ship: envelope → ten stages → Helm session → the Issue #12
allocator → published wrench → the fake world's integrator → observed
velocity. The denied client's command leaves that velocity at zero; the lease
holder's moves it; a captain takeover moves the stick and refuses the old
pilot; disconnect drops it and a reconnected incarnation must acquire again;
walking away from the console ends control. A stubbed handler could not prove
any of those.

**No live Valkyrien Skies dedicated-server two-client station run happened in
this change.** This is the same documented-absence shape ADR-0015 D7 used. It
does not make a live run optional and it is not a skipped checkbox relabelled
as done.

## Rejected options

- **An enum of roles.** Fails the extensibility criterion outright.
- **A room, deck, or compartment model.** Not needed to bind a station and
  would have made an arbitrary player-built layout the special case.
- **Keying leases on the actor.** ADR-0002 D5 names the defect: a reconnect
  would inherit the lease its dead socket still nominally held.
- **A rank hierarchy instead of a permission table.** "Captain outranks
  Engineering" would have meant "Captain may do Engineering's job", which no
  station in the issue needs and which quietly widens every future role.
- **An `OperatorLocator` returning a position.** Written, then deleted: see
  D5. `ShipProximityPort` exists precisely so this stage cannot leak crew
  positions.
- **Declaring the shields, weapons, sensors, and navigation command kinds
  now.** ADR-0002 D5 deleted a revision that declared twelve kinds,
  implemented one, and acknowledged the other eleven `APPLIED`. The domains
  are declared; the kinds arrive with their handlers.
- **A client packet codec, authenticated transport, or per-observer queue.**
  Issue #49's. This slice admits already-authenticated submissions at P3.
- **Persisting sessions and leases across a restart.** A lease is control of a
  live station; there is no live station across a restart to control. Seats
  are re-taken on reconnect through the same acquire path.

## Verification

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests "dev.voidcraft.model.station.*"
./gradlew :voidcraft-domain:test --tests "dev.voidcraft.domain.station.*"
./gradlew :voidcraft-domain:test --tests "dev.voidcraft.domain.helm.*"
./gradlew :voidcraft-replication:test --tests "dev.voidcraft.replication.station.*"
./gradlew :voidcraft-diagnostics:test --tests "dev.voidcraft.diagnostics.station.*"
./gradlew :voidcraft-application:test --tests "dev.voidcraft.application.station.*"
./gradlew :voidcraft-adapter-fake:test --tests "dev.voidcraft.adapter.fake.StationAuthorityIntegrationTest"
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode
./gradlew build
```

Live two-client station contention on a dedicated server is a documented
absence, not a skipped checkbox relabelled as done.
