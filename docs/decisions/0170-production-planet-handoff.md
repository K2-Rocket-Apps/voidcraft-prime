# ADR-0170: Production planet handoff (orbit, atmosphere, surface and back)

- Status: Accepted for Issue #41. Amendment 1 (2026-11-22, the owner's request for the three Endeavours) accepted.
- Date: 2026-11-21.
- Owning issue: [#41](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/41).
- Builds on [ADR-0163](0163-planet-orbit-and-surface-transitions.md) (#39's staged transfer contract) and
  [ADR-0168](0168-planet-category-visuals-lod-and-diagnostics.md) (#40's planet visuals). Keeps the Ship API boundary
  (ADR-0002 D1): nothing here names a Valkyrien Skies type outside the adapter.

## Context

ADR-0163 built and proved a recoverable transfer between `voidcraft:space` and a planet's surface world: one
journalled native move at capture and one at release, a census and digests that prove which world owns the hull, crew
placed by UUID, a scoped save, recovery at every durable stage and quarantine when ownership cannot be proved. It left
the production handoff to #41: admission was developer-only, a hull reached the planet only by a fixture teleport
(Earth moves about 7.8 km/s through the space dimension), non-player passengers were refused, a destination inside a
build band was refused rather than walked, nothing told the crew what was happening, and no system was asked whether
its state could cross. This record decides those, and keeps every ADR-0163 invariant: one owner per transfer, one
native move, observe before deciding, never a blind retry, quarantine on doubt.

## Decision

### D1. One validated request, through the Helm

A crossing is asked for, not triggered by position alone. `voidcraft:nav.planet_transition` (NAVIGATION, an action)
carries an intent (`ENTER_ORBIT`, `LEAVE_ORBIT`, `CANCEL`), a body by its stable `CelestialKey` and, for an entry, an
optional chart target `(face, u, v)`. No coordinate or dimension is ever supplied by a client. It is submitted like
every other station command: a seated pilot types `/helm orbit enter [<face> <u> <v>]`, `/helm orbit leave` or
`/helm orbit cancel` at a Helm console whose lease they hold, and automation, AI crew and the later navigation and warp
systems (#42, #43) submit the same envelope from a server seat (`/voidcraftdev planet request` does exactly that), so
human and AI operators use one command and one set of checks. The station pipeline decides identity, crew, role,
lease, replay and lifecycle; `PlanetTransitionHandler` hands the request to the runtime's `PlanetTransitionRequests`
port, and `PlanetTransitionValidator` (pure) decides, in order: runtime usable, requests enabled, body known and bound,
ship ACTIVE, the request's epoch is the ship's current epoch (`STALE_EPOCH` otherwise), nothing already in hand for
her (`BUSY`), not destroyed (ADR-0121), no policy hold (a match ship), the route stage (D2), the crew and passengers
aboard (D4), state compatibility (D6) and backpressure (D3). Every refusal has a name (`PlanetTransition.Refusal`)
that reaches the crew and the log; the handler also folds it onto the station fault vocabulary so the press is never
acknowledged `APPLIED`. A press is identified by its session and sequence; the same press seen again is answered as a
duplicate, never queued twice.

### D2. Route stages and orbital insertion

> **Superseded in part by [ADR-0181](0181-physical-planetary-approach.md) (2026-12-23):** the insertion below no
> longer exists. An accepted `ENTER_ORBIT` flies an interception on the INTERCEPT autopilot, and the transfer is
> made only when the body's capture line reaches her, at her own pose. `LEAVE_ORBIT`, the surface leg and the
> developer approach are unchanged.

`ENTER_ORBIT` is valid from the body's space dimension within its **rendezvous range**: Chebyshev height above the
face at most `max(100 km, 2R)` (290 km for Earth). A hull cannot match a body moving at orbital speed, so it is
**inserted**: `PlanetInsertion.insert` takes ADR-0163's capture projection of her own motion at the move's tick and
places her at 44 km above the point beneath her (or the requested target), inside upper orbit and 2.4 km under the
capture line, with ADR-0163 D4's assistance policy unchanged: her own velocity rotated into the chart, none of the
body's orbital or spin carry, and her attitude to the local vertical kept. `LEAVE_ORBIT` is valid from the surface
world in upper orbit (chart height at least 23,200 m) and releases her at the body's pose at the release tick.
ADR-0163's band capture remains the developer approach (`planet approach`). On the surface leg the hull flies
ordinary physics; touchdown is terrain contact, never a threshold; automated landing is a non-goal.

### D3. Every ship on a surface world is classified; one transfer at a time, a bounded queue behind it

Every active ship on a bound surface world is classified by chart height into upper orbit, low orbit, atmosphere and
surface (ADR-0163 D3's bands and hysteresis), 64 ships a tick, and a change of region is told to her crew. Climbing
past the release height (46,528 m) asks for her release through the same request path a press uses (requester
`release-height`); a refused automatic release is not asked again for 200 ticks. ADR-0163's coordinator stays
single-flight: accepted requests wait in `PlanetTransitionDesk`, one a ship and eight in all, each re-validated from
current state when its turn comes. Queued crews are told their place once a second (visible backpressure). The queue
is not durable: a request that has not begun a transfer is withdrawn by a restart; a transfer that has begun is in
the journal and recovers exactly as ADR-0163 D5 says.

### D4. Non-player passengers cross exactly once

The roster now carries every entity aboard, not only players: in the world within the hull's envelope (`MOB`, `ITEM`)
and in her shipyard cells (`SHIPYARD`: an item frame, an armour stand, a command seat's seat entity), by UUID and
ship-local position, at most 16 players and 64 passengers in all. `SHIPYARD` is appended to the journal's
append-only `PassengerKind` ordinals, so schema 1 still reads ADR-0163's journals. A seated player is stood up for the
crossing (a seat's STAND is a lifecycle request nothing refuses) and her seat entity crosses beside her. A
non-player entity riding or carrying another refuses the crossing by name; an entity type Minecraft never saves is
left and named in the log. After ownership is proved at the destination, placement moves each non-player passenger
by Minecraft's own cross-dimension teleport, which keeps the UUID and removes the old entity; one already at the
destination is left; one found in both worlds (a world killed between the two levels' saves) keeps the destination's
copy and the source copy is discarded; one found in neither is waited for, bounded (40 observations), while its
chunk loads, then named as not having survived to the move. The world chunks under the hull at the source are held by
the transfer's own tickets (and recovery's) so an unloaded chunk is never mistaken for a lost passenger. When any
entity was moved, both levels are saved once more, destination first, before the receipt. Players keep ADR-0163's
placement and the durable crew record: a player who logged out aboard any ship that could cross is placed aboard on
rejoin only if her ship crossed while she was away; otherwise she wakes where she was saved. A server that stops with
players aboard counts as their logout (`PlanetRuntime.stop`).

### D5. The arrival obstruction walk

A crossing never clears, generates or writes a block. Blocks and space content stand only inside a dimension's build
band, so `ArrivalClearance` moves an arrival box that overlaps the band vertically out of it by the nearer side, with
a 16 m margin, then steps 32 m further away (16 candidates) until no other hull occupies it (the Ship API's
`shipsIntersecting`). The walk runs at preparation, at readiness and again at the native move's own tick, because the
body has moved since the request was sampled. If a hull flies into the box in the tick or two between readiness and
the move, the move goes ahead outside the band and the log says so: a durable intent is never quarantined for that. At the
move nothing is re-validated: the insertion is placed without its range and chart checks (`insertAtMove`, the body may
have carried her past 290 km while the transfer was prepared), and if the arrival cannot be worked out at all the
request's recorded arrival is used rather than an exception raised.
If no candidate is clear before the move, the transfer is refused `OBSTRUCTED` before any mutation.

### D6. State compatibility is declared, never assumed

`TransferCompatibility` is where each system that keeps ship state says how it crosses: `KEYED` (state keyed by the
stable `ShipKey`, untouched by the move: components, power, shields, damage, combat status, crew tasks, automation,
ownership, cargo, hangar), `DERIVED` (rebuilt from the moved blocks: atmosphere topology) or `BLOCKS_WHILE` (while it
holds something only one dimension can hold, it refuses the crossing by name: an engaged autopilot's course, a tractor
link either way, a transport in flight, and block appearances, which live in chunk attachments the engine's move does
not copy). A participant that throws is reported as blocking. ADR-0163's digests still prove components, power and
cargo unchanged across the move. `/voidcraftdev planet compat <ship>` and `/vcadmin planet compat <ship>` print the
whole report.

### D7. Presentation: crew-only progress, the loading screen, never ahead of the server

`voidcraft:planet_transition` carries one `PlanetTransition.Progress` record (versioned, strict, at most 892 bytes):
request number, body key, intent, phase (`QUEUED`, `SURVEYING`, `PREPARING`, `FENCED`, `CROSSING`, `ARRIVING`,
`ARRIVED`, `RETURNED`, `CANCELLED`, `REFUSED`, `QUARANTINED`), refusal, queue position, the stage's bounded work
(`done/total`: chunk tickets, census sides), region and a detail line. It is sent only to the crossing ship's crew:
every rostered player online and every player now aboard. Nobody else is told that a crossing exists. It carries no
coordinate, dimension or ship identity. The client (`PlanetTransitionView`, read only) shows the headline, detail and
a progress bar on the HUD and, while Minecraft's level-loading screen is up during the dimension change, on that
screen, so the wait says what it is waiting for. A record is held at most 15 s without news, a terminal one 5 s,
an older request's record never replaces a newer one's, and everything is forgotten on disconnect, join or a
quarantine. The crossing itself remains staged (ADR-0163 D6): the client still changes dimension; a seamless,
second-client-world handoff is not built and remains a later representation behind the same contracts. Region
feedback stays on the action bar from committed state, to the players aboard only; observers left behind see the hull removed exactly once and
those at the destination see it added at a valid epoch, as ADR-0163's two-client run proved.

### D8. Operator switches

`config/voidcraft-planets.properties`: `enabled` (default true) admits requests, `autobind` (default true) binds Earth
to the Overworld on the first tick its body frame is known, once, exactly as `planet bind-earth` would (ADR-0163 D1:
frozen when made). `-Dvoidcraft.planets=off` switches requests off regardless. An unreadable file keeps the defaults
and says so. Recovery of an unresolved transfer always runs.

### D9. Diagnostics

`/vcadmin planet status` (the journal, the transfer in flight, the queue, the last 16 answers with their refusals,
the switches and their origin, measured costs) and `/vcadmin planet compat <ship>`, read only, under `/vcadmin`'s
permission node and level. The server logs `PLANET-REQUEST` for every answer, `PLANET-PROGRESS` for every record sent
(with its recipient count), `PLANET-PASSENGER` for every entity placed, and ADR-0163's `PLANET-COST`, `PLANET-TICKS`,
`PLANET-MOTION` and `PLANET-EVIDENCE` lines; the client logs `PLANET-CLIENT` for every record received.

### D10. Hull limits

The engine's cross-dimension move and the scoped save are opaque blocking calls in one tick (ADR-0163 D7). They
remain measured, not called incremental, and ADR-0163's limits stand: at most 512 hull blocks in four occupied
shipyard columns. A larger hull is refused `HULL_LIMIT` by name before any mutation. Capital and mega hulls cannot
cross until the engine offers an incremental move; the census, tickets, checkpoints and observation are already
bounded per tick, so that is the one remaining blocker, and it is recorded rather than hidden.

## Consequences

- #42 and #43 submit `nav.planet_transition` from a server seat and read `PlanetTransitionRequests.Answer`; they add
  no parallel path.
- A seamless client handoff, if ever built, replaces D7's presentation behind the same progress record and ADR-0163's
  journal and recovery, without changing D1 to D6.
- A system that adds ship state must register a `TransferCompatibility` participant; one that holds dimension-bound
  state must block by name rather than be silently reset.
- The transporter's planetary phase (T17) can resolve surface targets through `PlanetBinding` and the surface world.

## Evidence

Unit: `PlanetProductionTest` (validator, insertion, clearance, compatibility, desk), `PlanetTransitionHandlerTest`,
`PlanetTransitionCodecTest`, `PlanetTransitionViewTest`, `PlanetJournalTest`
(`aManifestOfSixtyFourPassengersWithShipyardEntitiesRoundTrips`), and ADR-0163's tests unchanged. Live:
`python3 scripts/planet-transition-smoke.py --production` judged by
`python3 scripts/planet-transition-judge.py production`, and ADR-0163's `--round-trip`, `--fault-matrix` and
`--boot-guard` re-run on this code; results in
[`verification/issue-41-planet-handoff/README.md`](../../verification/issue-41-planet-handoff/README.md).

## Amendment 1 (2026-11-21): Endeavour-class crossings and the clear-air corridor

The owner asked for all three Endeavours (the Endeavour, Endeavour 2 and Endeavour 3) to fly from the Overworld to
space and back through this production path, keeping their ships, crew and systems. Live runs on the code above found
two blockers; this amendment decides both and keeps every other decision (one owner, one native move, observe before
deciding, never a blind retry, quarantine on doubt) unchanged. Evidence:
[`verification/endeavour-planet/README.md`](../../verification/endeavour-planet/README.md).

### A1. The hull limit is an Endeavour-class hull (supersedes D10's numbers)

All three Endeavours share one layout: 2,374 blueprint blocks (2,422 as `ship spawn` builds them) in a 27 by 48 by
10 box that straddles at most 3 by 4 shipyard columns. D10 refused them `HULL_LIMIT` (512 blocks in four columns).
The native move and the scoped save were then measured live on an Endeavour, which D10 asked for before any raise:
both stay opaque blocking calls in one tick, and their cost is recorded in the evidence, not called bounded. The limit
is now **4,096 blocks in 16 occupied columns** (`PlanetTransfer.MAX_HULL_BLOCKS`, `MAX_COLUMNS`): an Endeavour with
room for her crew to build on her. The Strake (about 10,000 blocks) and every capital hull are still refused by name
before any mutation; incremental engine moves remain their one blocker. Raising the constants only widens what a
journal may hold, so every earlier journal still reads; a journal written by this build with a hull over 512 blocks is
refused as unreadable by an older build, which keeps its world closed (ADR-0163 D5) rather than guessing.

The census budget is raised with it, from 128 to **1,024 cells a tick** (`WorkBudget.MAX_CELLS`, for the survey and
each destination census), so an Endeavour's ~13,000-cell box is walked in 13 ticks a census rather than about a
hundred; it remains a fixed per-tick slice. Tickets keep their 64: an Endeavour wants at most 60 at any yaw (the world
chunks under her source box and her shipyard columns in both worlds). `EndeavourPlanetLimitsTest` decides each of
these numbers from the three blueprints.

### A2. Hover's clear-air corridor (the ascent and descent themselves)

Every hull flies the surface leg under hover, whose Up and Down command a climb rate capped at 10 m/s (ADR-0064 D9).
That cap is right among terrain; on a planet it made a crossing unflyable: an Endeavour climbed to the release height
(46,528 m above the surface datum) in about 77 minutes, and the descent from an orbital insertion at 44 km took as
long. The autopilot flies through the same stick and the same cap. No block can stand above a dimension's build height
(D5), so above it and a 256 m margin, the **clear-air floor** (y 576 in the Overworld), hover's Up and Down fly
`ClearAirCorridor`'s braking curve: `min(200, sqrt(10² + 2·B·h))` m/s at `h` metres above the floor, with
`B` at most 1 m/s² and never more than half of what her own working lift can give beyond her weight
(`ClearAirCorridor.plannedBraking`, from the allocator's feasible set each tick, as the autopilot measures its braking).
Sinking with Down held, the curve itself slows her at `B` and she arrives at the floor at the terrain
layer's rate (plus the proportional hold's lag, `B` over its gain), then sinks at 10 m/s to the ground as before. The
Endeavours, with about 2.4 g of lift, get the whole metre; a hull with no lift to spare (or one that has lost it) keeps
10 m/s everywhere, so the corridor never asks a hull for braking she cannot give. The autopilot does not fly the
corridor: its guidance plans its vertical braking on the 10 m/s stick, and under it the corridor multiplied every
vertical command by up to twenty (found in review), so while the autopilot holds the stick the floor is ignored.
200 m/s is inside the speeds crew gravity holds a walker at (Issue #513). Each level's floor is read once at boot from
its build height (`HelmSystem.useClearAirFloors`); a dimension without gravity, and every height below the floor, is
exactly as before. `inspect flight` line `1a nav:` ends `climbLimit=`.

### A3. An arrived hull is held at rest until her field holds her crew (amends D4's player placement)

At the corridor's speeds the crossing lost its crew. A hull released into space arrived doing about 180 m/s (her own
velocity, D2 and ADR-0163 D4), each player was placed aboard once at the arrived pose, and their clients, behind
Minecraft's loading screen while they changed dimension, moved nobody: the hull was a kilometre and a half away when
they came back. Two further things were found on the way to the fix. Holding the body static on its own
(`ServerShip.setStatic`) kept her velocity in the engine, so her crew's clients drew her moving and her field never
took them. And a hull released into space wears Earth's orientation there, while ADR-0163's carrier put a player's
position at the feet point itself, upright in the world: weightless, the player never settled onto the tilted deck,
and her artificial gravity, which reads feet back from the eye along her own up, judged them `NO_DECK`.

So, when a crossing places any online player who is changing dimension, the runtime holds the hull at rest before
placing them (`VsShipAdapter.holdForCrew`: her own pose with zero velocity through the crossing's qualified teleport
route, then `setStatic`, inside the adapter), places each player with her eye along the ship's up
(`ShipCrewCarrier.standingAt`, the inverse of the field's reading), tells the gravity hook where their feet were put
(the turbolift arrival path, so the field takes them there and their client lands on those feet), and lets her go
at rest 40 ticks after the field holds every player she carries who is still online (one
who drops out of the field again starts the 40 ticks over); 600 ticks at the most. A held hull is refused a new
crossing (`BUSY`) until she is let go, and each held hull has her own hold, so the next ship's crossing can run while
an earlier hull is still held. The hold is written to `crew-hold.properties` beside the journal before it takes effect and
removed when it ends; a later boot lets go every hull it names at rest), and a clean stop lets go every hull held.

**A crossing that carries players therefore delivers her at rest** (amends D2 and ADR-0163 D4 for crewed crossings).
Her velocity was first given back on release, in one step through the same route: both players' clients stopped
reporting their feet within ten seconds of the 180 m/s step, their field let them go, and she left them behind. A
hovering hull's Helm damps that velocity within seconds anyway, so nothing a pilot flies is lost. ADR-0163 D4's
velocity still crosses the native move itself (`PLANET-EVIDENCE` and `PLANET-MOTION` observe it before the hold, as
#39's judge reads them), and a crossing with no player aboard is never held and keeps it. `PLANET-CREW-HOLD` and `PLANET-CREW-WAIT` (with the field's own verdict) are logged, and
`/voidcraftdev gravity` now shows each player's last verdict.

### A4. What else the live runs settled

- An engaged autopilot still refuses a crossing by name (D6's autopilot participant, unit-tested in
  `PlanetProductionTest`), and does not fly the corridor (A2), so it climbs at 10 m/s. The runs fly the ascent and
  descent on the Helm's keys, which nothing refuses. A release that ends an autopilot course is not built.
- Earth moves about 7.8 km/s through `voidcraft:space` and a released hull does not carry that (D2), so a hull
  released at the release height leaves the 290 km rendezvous range within about 40 s; asked later, a re-entry is
  refused `OUT_OF_RANGE` by name (seen live when the rig waited a minute). A pilot who means to come straight back
  asks at once.
- Apart from A3's placement, D1 to D9 ran unchanged for a hull this size: the roster, insertion, obstruction walk,
  compatibility and progress, on all three ships with two crew aboard.
- Crash recovery reactivates a hull while her chunks are still being ticketed one a tick (ADR-0163 D7). Her ADR-0121
  combat status was then derived from the part of her that had loaded (549 of 2,423 blocks) and latched `DESTROYED`,
  refusing every later crossing `SHIP_DESTROYED`. The VS adapter's block count is now unknown until every column the
  engine records her in is loaded, so status waits for her whole hull.

### A5. A held crew member rides with her through a client's hitch (the owner's 2026-11-22 report)

The owner flew the Endeavour up from her Helm console at full power in a singleplayer world; at the release height
she "disappeared after a few seconds" and crossed into space without him. Reproduced in a real client
(`verification/planet-ascent-helm/`): with the client's tick thread held 0.7 s or 1 s every half second from 44 km up,
as a slower machine's frame hitch holds it, her field let him go at the first hitch and the crossing's roster read
`players=0`. The cause: a held player's server copy is placed only from a fresh report of his feet (Issue #513), and
Valkyrien Skies' dragging is switched off for him, so during a hitch nothing moved it. At 500 m/s it was hundreds of
metres behind her within a second, the engine stopped sending her to that client, the client lost her transform
(`TRANSFORM_MISSING`) and let go, and the server judged him `UNREADABLE`. The roster, which then read one tick's world
position against her envelope with a 2-block margin, could not find him either.

So, through a real hitch, `CrewGravityHook` keeps his server copy at his last server-accepted feet (the interaction
anchor) through her current transform, in her own dimension only, until a report comes or the hold's existing bounded
grace ends. A real hitch is one where a report was accepted for this hold and no movement packet has moved him since
the hook last placed him: a hold just acquired, a refused report (a knockback past the movement budget) or a client
that let go by itself still sends where it really is, and is not pinned. Reach is still granted from fresh reports only.
The grace is what it was (a report is stale after 4 ticks, then 10 evaluations two ticks apart), so a hitch longer
than about 1.2 s still ends the hold as `UNREADABLE`, and a crossing sampled after that can leave him behind; the live
runs proved 0.7 s and 1 s hitches. A crossing's roster,
its crew count and its crew-only progress also count every player her own field holds (`PlanetRuntime.aboardWithCrew`),
and record the field's feet for him rather than a world position read back through her newer transform. A player
her field still holds in its grace after his own client let go is rostered at those feet and carried: the server's
hold is the authority, as it is for every other crew check.

### A6. Planet files on Windows: no directory force (the owner's 2026-11-28 report)

On Windows no ship ever crossed, in either direction, to Earth, Luna or Mars. The owner's log showed why at every boot:
`PLANET autobind refused: planet binding durability unavailable; admission disabled`, then Luna and Mars refused
`planet binding durability is unresolved`. `DurablePlanetFile` (bindings and the journal) forced each directory it
created or renamed into with `FileChannel.open(directory, READ)`, and Java cannot open a directory as a channel on
Windows (`AccessDeniedException`). A fresh world's first binding write creates `voidcraft/planets/`, so it failed
before writing anything; the store then refused every later binding, and with no binding nothing is admitted. Every
live run of #39 and #41 was on Linux, where the force works, so none saw it.

On Windows the directory force is skipped: NTFS journals the rename itself, and every other Voidcraft store
(`MatchRecordStore`, `FileVesselLedgerStore`, `FileContactEpisodeStore`) already did the same. Everywhere else it stays
strict: an unavailable directory force still refuses the write, as before. The choice is by `os.name`, not by catching
the failure, so a POSIX failure is never mistaken for a platform without one. An autobind refusal now names its cause
(`PlanetRuntime.withCause`). `DurablePlanetFileWindowsTest` injects Windows' exception: a fresh world binds Earth,
Luna and Mars and keeps them across a restart, the journal writes, and the strict refusal elsewhere is unchanged.
AGENTS.md now requires a Windows and a Linux check for anything that touches the operating system.

With the bindings fixed, the Moon and Mars were still out of reach from a Helm: `/helm orbit enter` (and the star
map's GO, which types it) named Earth whatever the ship's position, so near Luna or Mars it was refused
`OUT_OF_RANGE`, and `/helm orbit leave` on their surface worlds `WRONG_DIMENSION`. The command now asks for the body
`PlanetRuntime.bodyFor` names: the one whose surface world she is in, else in space the one whose drawn face is
nearest, preferring a body whose rendezvous range she is in. Heights are compared as drawn (chart height times
`PlanetTransforms.spaceScale`), not as charted: the first live run chose Earth for a hull parked 30 km (chart) above
Luna, because Luna is drawn at 1 km beside Earth and Earth's chart height there was about 8 km. A confirmed warp route
already asked for the right body (`WarpPlanetEntry`) and is unchanged.

Live, on Linux with Windows' directory refusal injected (the real client, an integrated server, the Endeavour flown
from her Helm's flight view): before the fix, the owner's three log lines and a hull that climbed to 239,790 m without
crossing; after it, Earth, Luna and Mars bound, the ascent released her into space with her pilot aboard, and the
pilot's `/helm orbit enter` brought her back into the Overworld. Without the injection, parked 30 km above Luna and
then above Mars, the same `/helm orbit enter` inserted her into `voidcraft:luna` and `voidcraft:mars`. No run was on
Windows itself.

### A7. A warp to Luna or Mars ends in its orbit, with the pilot still at the Helm (the owner's 2026-12-21 report)

The owner could warp to Luna and Mars but not get into them, on Windows, with every body bound (A6's fix was in the
jar). Their log held arrivals followed by no request, no hint and no refusal. Three causes, each enough on its own:

1. **A route that stops at the body asked for nothing.** `WarpPlanetEntry.entryAfter` wanted an ORBIT_INSERTION leg
   after the jump. A pilot picks the planet on the star map, not its orbit, and that route is the one leg
   `[SYSTEM_WARP]`. Such a route now asks for the orbit when the body is bound to a surface world, and the crew are
   told it has no surface world to enter when it is not (Venus, Mercury).
2. **A warp took the Helm from the pilot.** Moving a ship makes her a later incarnation, and the lifecycle fence ends
   every lease aboard and suspends every session. The Helm's screen stayed open over a console that no longer
   answered, so the arrival hook found "nobody at a Helm console" and a typed `/helm orbit enter` had no lease either.
   `PhysicalStationHost.reseatCarried` gives the seat back to an operator who still has that console open (or sits in
   that chair), through the ordinary seating path, retried for 100 ticks because the crew are placed after the ship.
   Only control the move itself took is given back: not a seat or lease that ended before she moved, not one whose
   operator left the console, and not one somebody else holds by then.
3. **The star map had no way on.** Beside the body every route to it is `ALREADY_THERE`, so no key was drawn. The map
   now draws GO THERE · ENTER ORBIT there, and while the body is less than 50 km past its arrival radius: Luna leaves
   her 8 km one seconds after arrival, and the key was gone in 12 s in a live run (`NavMapLayout.offersOrbitHere`).

The message and `docs/warp.md` said the body stays in range for about ten minutes. That was Earth's figure; Luna, at up
to 1,706 m/s with a 100 km rendezvous reach, can be gone in about a minute.

Cause 2 was found only by the live run: with causes 1 and 3 fixed and their unit tests green, the ship still sat beside
Luna. `verification/issue-870-luna-mars/` is that run, on Windows with a real GPU.

### A8. Nothing changes a hull's blocks while she crosses (2026-12-22)

One block changed on a ship in the middle of a crossing, a layer of snow for example, could end it badly. The hull is
counted before the move and again after it, and the two counts must match (`TransferManifest`). A change before the
fence was refused as `HULL_CHANGED` and ended the crossing. A change after the move could not be told from damage the
move did, so the transfer was quarantined, and a quarantine stops the server.

- **From her fence until she is handed back, nobody else changes her blocks.** `VsCrossingHold` holds the chunks of
  her claim: `Level.setBlock` and `destroyBlock` answer that nothing changed, and random and scheduled ticks in those
  chunks wait. The transfer port begins and ends it (`VsShipTransfer.Host.hold`), it covers a hull found again after a
  restart, and it goes with the server. The hold is short: a crossing is fenced for about a second.
- **A change just before the fence costs a new count, not the crossing.** `PlanetTransferCoordinator` goes back to
  `PREPARING` when a fence is refused for a hull that has changed and is otherwise the same ship, and `PlanetRuntime`
  surveys her again. The block may also have moved her centre of mass, where her pose is anchored, so the move is
  checked between the two poses it is made with, not against the one recorded when she was admitted.

A chest's contents are not blocks: what a player moves in or out of one during that second is still counted as a
change. `scripts/people-aboard-smoke.py server --cases 9` lays a snow layer on her deck at every stage, down and up.

### A9. A hull that never stops changing (2026-12-26)

A8 counts her again after a change. A lamp on a redstone clock changes every other tick, a count of an Endeavour takes
about thirteen, so she was counted for ever: she flew on into the planet uncounted, and when the entry timed out she was
armed again at once.

- **She is held still to be counted.** When a second count in a row is overtaken by a change, `VsShipTransfer` holds
  the ticking of her chunks (random and scheduled ticks, so the clock stops) and the blocks her own systems paint (coil
  and reactor glow, doors) until she is counted, refused or let go. What a player builds or breaks, and a hit, still
  go through: they are not kept out before the fence.
- **Ten seconds, then an answer.** What nothing aboard decides, such as a command block that sets one of her blocks
  every tick, can still overtake every count. After 200 ticks the entry is refused `UNAVAILABLE`: "her blocks could not
  be counted in 10 seconds: something on her keeps changing". Nothing was fenced, so she is free to fly on and to ask
  again.
- **An entry ends with the crossing it was armed for.** A refused or cancelled crossing left its approach alive, which
  armed the next one in the same tick.

### A10. A locked world is a screen, not a crash (2026-12-26)

The pre-launch guard (ADR-0163 D5) keeps a quarantined world closed by throwing before the save is touched. In a game
opened alone that ended the whole client. Minecraft's own world screens go on after an `IOException` and after nothing
else, so on a client `PlanetWorldAccess.beforeAccess` tells the player first (`LockedWorld`: which of the three reasons
it is, that nothing was changed, and to restore a backup or keep the save and the log) and then throws that. The world
is as closed as before, for opening, editing, copying and deleting it from the game. A dedicated server has no reader
and ends at the same `VOIDCRAFT_PLANET_STARTUP_REFUSED` line as before.
