# ADR-0056: Ship alerts — typed, aggregated before replication, routed by station, drawn on the HUD

- **Status:** **Proposed** — Issue #161's alert system: a typed vocabulary, one server-side book per
  ship that aggregates and expires occurrences, a projector that routes them through the station
  permission table, the `voidcraft:ship_alerts` channel, and a combat HUD plus a console alert strip
  drawn from one engine-agnostic presentation. Proved by unit, contract, codec, saturation and
  bandwidth tests on every `./gradlew build`; the look is recorded in
  [`verification/issue-161-ship-alerts/`](../../verification/issue-161-ship-alerts/README.md). **Not
  yet proved:** a live in-world run with alerts arriving from a real fight — see *What was not
  verified*.
- **Decision date:** 2026-09-26
- **Owner:** [Issue #161](https://github.com/CrazyMan28/voidcraft-prime/issues/161)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md),
  [ADR-0019](0019-bridge-stations-alerts-and-external-view.md),
  [ADR-0031](0031-per-observer-sensor-knowledge-and-disclosure.md),
  [ADR-0045](0045-bridge-readout-channel-and-role-scoped-console-disclosure.md)
- **Verification harness:** `ShipAlertBookTest` (model), `ShipAlertFeedTest`,
  `ShipAlertConditionsTest`, `ShipAlertSystemTest` (domain), `ShipAlertProjectorTest`,
  `ShipAlertCoordinatorTest`, `ShipAlertEntitlementsTest` (replication), `ShipAlertPacketTest`
  (transport), `ShipAlertPolicyTest`, `ShipAlertPresentationTest`, `AlertCueTrackerTest`
  (`voidcraft-client`, no game running), `ShipAlertBandwidthTest` (saturation and ADR-0003 budgets),
  and the updated `LockEwarBootstrapWiringTest` / `PointDefenseFireWiringTest`.

## Context

Before this change the ship could tell its crew that something was wrong in one way only: Issue
#19's `BridgeAlertSystem` derives a bounded list of *conditions* — a reactor in a heat alarm, an
overloaded network, a tripped shield region, a pressure path to vacuum, a fire — and ADR-0045 put it
on the `voidcraft:bridge_readout` channel for seated crew. Everything that *happens* rather than *is*
had no message at all: a shield hit, a hull breach, a torpedo launched at the ship, point defense
firing, a lock breaking. There was no ordering beyond severity, no aggregation, no expiry, no
routing beyond Issue #19's `powerPermitted` gate, and nothing for a crew member standing on the deck
rather than at a console. The combat audio page recorded the per-severity cue as blocked on exactly
this.

## Decision D1 — Issue #110 is already closed; this consumes its production path rather than adding a third

Issue #161 asked that `BridgeAlertProjector` be given a production caller "coordinating with #110
and #135 rather than building a third one", and that the relationship be decided and recorded.

By the time this work started, **Issue #110 was closed by ADR-0045**: `BridgeAlertProjector` is
reached from production through `BridgeReadoutProjector` ← `BridgeReadoutCoordinator` ←
`BridgeReadoutReplicationHook` ← `VoidcraftBootstrap`, and #135's Captain console draws from that
readout. So this issue neither closes #110 nor duplicates it. It consumes the same derivation:
`ShipAlertConditions.fromBridge` reads `BridgeAlertSystem.view` — the exact view
`BridgeAlertProjector` projects — and renames each entry into the typed vocabulary, so there is one
answer to "is this reactor in alarm" and it is still Issue #19's.

The new alerts travel on a channel of their own, `voidcraft:ship_alerts`, rather than as another
member of the bridge readout, for one reason that is a property of the readout rather than a
preference: the readout's outer gate is *holding a station session* (ADR-0045 D3), and Issue #161's
central surface is a HUD for a player who is **not** at a console. Widening the readout's gate to
unseated players would have handed them the crew roster and the control-lease state, which is not
alert information. The bridge readout, its alert list and its console arrays are unchanged.

## Decision D2 — A typed vocabulary, never text

`ShipAlertKind` names sixteen alerts: the eleven the issue lists (SHIELDS HIT, SHIELDS COLLAPSED,
TORPEDO INCOMING, HULL BREACH, DECOMPRESSION, REACTOR WARNING, PROPULSION OFFLINE, WEAPON OVERHEATED,
TARGET LOCK LOST, POINT DEFENSE ENGAGING, JAMMING DETECTED) and the five further conditions Issue #19
already derives and the issue's own examples imply (COOLANT LOW, FIRE, POWER OVERLOAD, SHIELD FAULT,
REACTOR OFFLINE). Each entry declares a default and maximum severity, the command domains it is
relevant to, what kind of subject it may name, and an event lifetime. The wire carries the kind's
ordinal; the client translates `voidcraft.ship_alert.<kind>`. No server can put a sentence on the
channel, and `ShipAlertPolicyTest.everyAlertIsTranslatable` fails for a kind with no lang key.

Every alert derives from a committed outcome:

| Kind | Raised by | Nature |
|---|---|---|
| SHIELDS HIT | `ShieldFailureEffectHook.onShieldImpact`, severity ≠ `NONE` | event, 3 s |
| SHIELDS COLLAPSED | impact with `collapsed`, `ShieldFailureEvent.COLLAPSE`, and the held collapse condition | event 5 s + condition |
| HULL BREACH | `DamageCommitObserver` for a plan that removed a block | event, 10 s |
| TORPEDO INCOMING | `ProjectileEffectHook.onLaunch` whose committed projectile state targets this hull, **and** a seat aboard it holds a projectable contact on the shooter | event, 10 s |
| POINT DEFENSE ENGAGING | `PointDefenseFireHook.onVolley` | event, 2 s |
| TARGET LOCK LOST | `LockEventHook`, `LOCKED`/`DEGRADED` → `BROKEN`, on the lock holder's ship | event, 5 s |
| REACTOR WARNING, COOLANT LOW, REACTOR OFFLINE, POWER OVERLOAD, SHIELD FAULT, DECOMPRESSION, FIRE | `BridgeAlertSystem.view` | condition |
| PROPULSION OFFLINE | the committed `PropulsionSolution`'s `DESTROYED`/`INOPERATIVE`/`HEAT_LOCKED`/`POWER_STARVED` exclusions; critical when nothing is left | condition |
| WEAPON OVERHEATED | a weapon mount's committed `WeaponState` at `CRITICAL`/`DAMAGING` heat | condition |
| JAMMING DETECTED | the EWAR field's band against this hull's own suite | condition |

A fully bypassed shield hit raises nothing — neither the hit nor a collapse it reports — for the
reason `ShieldImpactBroadcastHook.broadcasts` gives: its existence alone says "that frequency
matched". A launch warning is a sensor answer: `ShipAlertFeed.detectedTargets` raises TORPEDO INCOMING
only when some seat aboard the target holds a projectable contact on the ship that fired, which is
the question `ContactProjector` asks before disclosing a contact at all (ADR-0031). A hull nobody
aboard has detected can still fire; its target is not told it is the target until someone has it on
a scope. The shield, projectile, point-defense and
lock systems each hold a single hook slot that was already filled; `HookFanout` hands each one a
fan-out that calls the existing consumer first and the alert feed second, so no domain system's
contract changed and no existing consumer sees anything different. Each consumer is isolated: all run
even if one throws, and the first failure is rethrown with the rest suppressed, which is
`DamageEngine`'s rule for its commit observers.

## Decision D3 — Aggregate by kind, on the server, before anything is projected

`ShipAlertBook` folds every occurrence of a kind into that kind's one entry. Twelve shield hits in
three seconds are one SHIELDS HIT with a count of twelve; hits on two different regions are still one
entry, whose subject becomes empty ("several"). The fold happens in the domain's book, before the
projector runs, so the wire never carries twelve shield-hit alerts — the issue's "aggregation before
replication".

The caps, stated:

| Cap | Value | Where |
|---|---|---|
| Live alerts per ship | **16** — one per kind, structurally | `ShipAlertBook.MAX_LIVE_ALERTS` |
| Distinct condition subjects tracked per kind | **32**; the rest are counted, not kept | `ShipAlertBook.MAX_HELD_SUBJECTS` |
| Count per alert | **9 999**, saturating | `ShipAlert.MAX_COUNT` |
| Alerts per observer on the wire | **8**; the rest are sent as a roll-up count | `ShipAlertProjection.MAX_ENTRIES` |
| Rows on the combat HUD | **4** + "+n more" | `ShipAlertBoard.HUD_DISPLAY_CAP` |
| Rows on a console alert strip | **3** + "+n more" | `ShipAlertBoard.CONSOLE_DISPLAY_CAP` |
| Bytes per delivery | **512** body ceiling; widest legal encoding measured at **186** | `ShipAlertPacket.MAX_ENCODED_BYTES` |

Measured under a saturating burst (`ShipAlertBookTest.saturationHoldsTheLiveCap`): 12 000 event
occurrences plus 807 condition subjects per tick for 200 ticks peak at **16 live alerts** against a cap
of 16, with 108 800 subject-ticks counted past the per-kind cap rather than kept. In the channel-level
run (`ShipAlertBandwidthTest`), 64 800 raised occurrences over 60 s became 14 430 delivered entries
across eight observers; the worst roll-up any observer was sent was 8, and counts reached their 9 999
ceiling.

**Ordering** is `ShipAlert.PRIORITY`: worst level first, then the vocabulary's declaration order,
then most recent. The declaration order is the priority among equal severities, and the severity
ranges make "a hull breach outranks a weapon overheat, always" structural: a breach can never be
recorded below `CRITICAL`, an overheat never above `WARNING`.

## Decision D4 — Every alert expires; a condition lives exactly as long as it is true

An event occurrence keeps its entry live for its kind's lifetime after the *most recent* one. A
condition is handed in as the complete set true now (`replaceConditions`); one missing from the set
is released at once. An entry that is both — SHIELDS COLLAPSED raised by the impact and held by the
collapsed region — stays while the region is down and goes when it recovers and the event has
lapsed. Nothing is sticky: `ShipAlertBookTest.conditionsAreNotSticky` and `eventsExpire`.

The client counts an event entry's remaining lifetime down from the value it was sent, on its own
tick clock (`ShipAlertBoard.display`), so a late or lost delivery can shorten an alert but never make
one stick. A held entry stays until the server says it cleared.

## Decision D5 — Relevance is `StationPermissions`, read, not restated; visibility is what the deck shows

`ShipAlertProjector` routes each alert to a seat when the kind's declared domains intersect the
domains the server's own `StationPermissions` grants the seat's role. There is no second routing
table: an add-on role granted `POWER` receives exactly what Engineering does
(`ShipAlertProjectorTest.relevanceFollowsTheTableNotTheRoleName`). With the standard table,
Engineering does not receive TARGET LOCK LOST and Tactical does not receive COOLANT LOW, with a
negative case asserted for every standard role.

Beyond relevance, each kind declares a `Visibility`, decided by what someone standing on the deck can
already perceive without a seat:

| Visibility | Kinds | Who else receives it |
|---|---|---|
| `ANNOUNCED` | SHIELDS HIT, SHIELDS COLLAPSED, HULL BREACH, POINT DEFENSE ENGAGING | every seat and every player aboard, **without** a subject — a shield flash, missing hull and tracers are visible from the deck |
| `LIGHTS` | REACTOR WARNING, COOLANT LOW, REACTOR OFFLINE, POWER OVERLOAD, SHIELD FAULT, DECOMPRESSION, FIRE | nobody unseated receives the alert, but its **level** counts towards the ship level a player aboard is shown — Issue #19's console alert lights already show exactly that level |
| `SEATED` | TORPEDO INCOMING, TARGET LOCK LOST, JAMMING DETECTED, WEAPON OVERHEATED, PROPULSION OFFLINE | only a relevant seat, or the Captain's overview |

A seat therefore always receives the announced kinds too — without a subject when it is not
relevant — so a seated operator is never shown less than a passenger. The `LIGHTS` kinds' severity
ranges start at `CAUTION` so the level a passenger's HUD reads is Issue #19's level unclamped: a
thermal alarm that lights the bridge `CAUTION` reads `CAUTION` on the HUD.

A seat granted `COMMAND` — the Captain — receives every alert, the subject only where it is also
relevant. That is not a second routing model: `COMMAND` is a domain in the same table, and the rule
is the table's own answer to VISION's "operational overview … without bypassing station authority".
The Captain learns that a reactor is in alarm, not which one; which one is Engineering's.

The ship level a seat is shown is the worst live alert, which is crew information exactly as
`BridgeAlertProjector` treats Issue #19's level; it can therefore read higher than the console lights,
because the lights show Issue #19's conditions and the alert level adds events — a torpedo inbound, a
lock lost. A passenger's level is only what the lights and the deck show, so the two never disagree
for someone who cannot see the reason.

## Decision D6 — Disclosure: what an alert cannot say, and who may hear the rest

- **Structural.** `ShipAlertSubject` can only name the alerting ship's own region, component, cell,
  reactor node, network or pressure path. No other ship's key, no contact token, no attacker and no
  target is representable. TORPEDO INCOMING, TARGET LOCK LOST and JAMMING DETECTED name nothing at
  all: the defending crew learns something is inbound, not who fired it; a crew that lost a lock
  learns it lost one, not which target — which is ADR-0031's per-observer token and stays there.
- **Per seat.** A subject reaches a seat only when the alert is relevant to it.
- **Aboard, not seated.** A player on the hull receives the HUD scope of D5: the announced kinds with
  counts, never a subject, and the level the lights show. "On the hull" is
  `VsShipAdapter.shipCarrying`: candidates from the same three questions the client's own
  `VsClientShipTransforms.shipCarrying` asks (mounted, managed by, inside the world volume), each
  confirmed by the rule the station proximity check already applies — the player, in that ship's own
  model space, within its voxel bound plus the 3 m aboard margin. A loose world-space box is not
  enough on the server: a small craft inside a larger hull's box would otherwise be "aboard" the
  wrong ship. "Aboard" is still proximity, not allegiance — the repository models no crew roster or
  owner, the limit ADR-0045 D3 records for station sessions — and the HUD scope is sized to that.
  Tightening it needs a crew model and is Issue #18's to reopen.

## Decision D7 — One presentation, accessibility honoured once

`voidcraft-client` holds the whole display policy with no Minecraft type in it: `ShipAlertBoard`
(stale-version rejection, local expiry, ordering, display cap and roll-up) and
`ShipAlertPresentation` — the one place `AccessibilityConfig` is read for alerts: `AlertPalette` for
colour (colour-safe ramp included), a critical header that pulses unless `flashReduced` (then steady
at full strength), a new row that slides in unless `motionReduced`, and the severity spelled as a
word on every row when `textAlternatives` is on (the header always carries it). Shake is deliberately
not an alert effect: `ShieldImpactHud` already shakes for the hit itself.

Two surfaces draw the same frame through `ShipAlertDrawing`: `ShipAlertHud`, a top-right overlay for
the ship the viewer is aboard, modelled on `ShieldImpactHud`; and `ConsoleAlertStrip`, drawn under the
panel of every station console — Helm, Engineering, Tactical, Science, Captain and Damage Control —
so no station's audited layout had to move.

## Decision D8 — An audio cue per severity, defined for the combat audio pass

`AlertCue` names `CAUTION_CHIME`, `WARNING_TONE` and `CRITICAL_KLAXON`, each with the `voidcraft:`
event path the audio pass will register and a base volume. `AlertCueTracker` raises one on the edge
— an alert appearing or its level rising, only the worst edge per update, each severity at most once
per two seconds — through an `AlertCueSink`, exactly as Issue #163 raises `LockCue`. No sound event is
registered and the default sink plays nothing: a registered cue needs a real, captioned Ogg and the
asset gate fails without one, and sound assets are outside this issue. The sink the audio pass
installs must play through `AccessibilityConfig.scaleVolume`, the single volume path.

## Decision D9 — Cost, measured against ADR-0003

Events are recorded the tick they commit. Conditions and the aboard lookup are refreshed once per
`BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS` (4) rather than every tick: each is a read of
bounded, already-committed state — at most 32 bridge alerts, one propulsion solution, a ship's weapon
mounts through the capability index, one interference value, and one Valkyrien Skies lookup per online
player. Nothing scans blocks or components.

`ShipAlertCoordinator` delivers change-only, at most once per interval per observer and ship, with a
seat change skipping the gate so no seat keeps another scope's detail. A falling remaining lifetime
alone is never a packet. `ShipAlertBandwidthTest` drives a saturating burst from every system for
60 s at one seat per standard role plus two unseated crew, encoding every delivery through the real
codec and counting 27 bytes of vanilla framing per delivery:

| Observer | Scope | Deliveries (max/s) | Mean B/s | p95 B/s | Largest delivery |
|---|---|---|---|---|---|
| Captain | OVERVIEW | 300 (5) | 462 | 465 | 93 B |
| Helm | STATION | 300 (5) | 412 | 417 | 85 B |
| Tactical | STATION | 300 (5) | 472 | 478 | 97 B |
| Engineering | STATION | 300 (5) | 458 | 465 | 94 B |
| Science | STATION | 282 (5) | 354 | 380 | 76 B |
| Damage Control | STATION | 300 (5) | 409 | 422 | 94 B |
| Aboard ×2 | HUD | 279 (5) each | 323 | 350 | 70 B |

The worst observer spends **472 B/s mean and 478 B/s p95** — about 2% of `L-Capital`'s 24 KiB/s mean
and 64 KiB/s p95, and about 6% of the strictest tier's mean — and the worst single tick is **97 B**
against the 16 KiB tick ceiling. With nothing changing, an observer receives nothing after its first
delivery (400 ticks of silence, asserted).

## Independent review

Two reviewers in separate contexts with deliberately different briefs — one on correctness,
authority and cost, one adversarially on disclosure and the acceptance criteria — read the first
draft. Both found real defects. Each fix below was re-verified by execution; the first two were also
seeded back into the code to watch the new tests fail, and the seeds reverted.

1. **A re-armed alert was not re-sent** (correctness review, high). The coordinator ignored an event
   alert's remaining lifetime entirely, so an alert re-raised on the tick it expired — count back to
   one, the value already delivered — or one whose count had saturated at 9 999 was never re-sent,
   and the client dropped an alert the server still held. `sameDisplay` now compares the absolute
   expiry. `ShipAlertCoordinatorTest.rearmedAlertIsResentEvenAtTheSameCount` and
   `saturatedCountStillRearms` fail with the old comparison seeded back. The client's alert clock now
   also stops while a singleplayer game is paused, as the server's does.
2. **The HUD scope was the Captain's overview for anyone aboard** (disclosure review, high). It
   carried every kind — reactor alarms, jamming strength, propulsion loss, launch warnings — to a
   player merely standing on the hull, and its level could read `CRITICAL` while every console light
   read nominal. D5's `Visibility` replaced it. `unseatedCrewSeeTheHudScope`,
   `hudLevelFollowsTheBridgeLights` and `noAlertDisclosesUnearnedInformation` fail with the HUD opened
   back up.
3. **"Aboard" was a world-space box on the server** (correctness review, medium). Now confirmed in
   ship space, as D6 says.
4. **TORPEDO INCOMING was an all-seeing launch warning** (disclosure review, medium). Now gated on the
   crew's own contact (D2); `LaunchWarningKnowledgeTest`.
5. **Hook failures were coupled** (correctness review, low-medium): a throwing broadcast hook would
   have swallowed the alert. `HookFanoutTest`.
6. **A refused clear stranded its cursor** once the ship left the active set, because the engine id
   it needed was dropped at once; it is now kept while any client still holds the ship.
7. **An actor with two sessions kept only the first seat's domains**; it now gets their union.
   `ShipAlertEntitlementsTest.twoSeatsAreTheUnion`.
8. **Tests that could not fail.** The disclosure test's no-subject check for target-free kinds could
   not fail (the book rejects such a subject anyway), and the client policy test restated the
   projector and then asserted its own restatement. The disclosure test now asserts, per scope, which
   kinds may arrive and exactly when a subject is present; the client test's fixture no longer claims
   to test routing, which `ShipAlertProjectorTest` does.

The capture harness in `verification/issue-161-ship-alerts/` then measured the drawing with the
client's own font and found three more, all fixed and re-captured:

9. **A console strip covered its console** on a 640×360 GUI (no room below, so it was clamped to the
   top of the screen, 12 px over Tactical's title and 54 px over Engineering). `ConsoleAlertStrip.place`
   now puts the strip on whichever side has more room and shows only the rows that fit there;
   `ConsoleAlertStripTest` checks every station panel at four GUI sizes.
10. **An ellipsis cut the count**: "POINT DEFENSE ENGAGING ×3" was 192 px in a 184 px HUD row, and the
    `×3` — the whole point of aggregating — was what went. Rows now shed the subject first, then the
    alert's name; the severity word and the count are never cut. The HUD is 220 px wide.
11. **A 216 px station could not show which reactor.** The strip is at least 280 px wide where the
    screen allows; it sits outside the panel, so widening it covers nothing.

Declined: the review's note that each console screen builds its own presentation, so the row
slide-in replays when a console opens — that is the intended entrance for a newly opened surface.

## What was not verified

- **No live in-world run with a real fight.** Every piece is exercised by tests and the drawing by
  the harness in `verification/issue-161-ship-alerts/`, whose inputs are synthetic but pass through
  the real book, projector and codec. No one has yet watched a torpedo launched at a real hull raise
  TORPEDO INCOMING on a second client's HUD on a dedicated server.
- **The aboard lookup's server-side Valkyrien Skies calls** mirror the client's and compile against
  the pinned API; the dedicated-server smoke boots with them wired, but no smoke asserts which ship a
  real player standing on a real hull resolves to.
- **No alert sample exists**, by the issue's scope; the cues are defined and edge-tested, and silent.

## Consequences

- A system that wants to tell the crew something adds a `ShipAlertKind` and raises it from a
  committed hook or hands it in as a condition; it does not build its own HUD.
- The HUD scope's "aboard" rule inherits ADR-0045 D3's proximity limit; a crew/allegiance model
  would tighten both at once.
- `BridgeAlertProjector`'s own odd gate (every non-atmosphere source behind `powerPermitted`),
  recorded as a follow-up by ADR-0045, is unchanged; the typed alerts route by the table instead.

## Alternatives considered

- **Another member of the bridge readout.** Rejected by D1: its gate is a seat, and the HUD is for
  players without one.
- **One entry per (kind, subject).** Twelve hits on six regions would be six alerts, and the live cap
  would depend on the hull's size. Folding by kind bounds it by the vocabulary and still keeps the
  subject whenever there is only one.
- **Client-side aggregation.** Forbidden by the issue: the wire must not carry twelve shield hits.
