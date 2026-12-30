# ADR-0169: Navigation destinations, knowledge-gated routes, and the Helm star map

- Status: Accepted for Issue #42.
- Date: 2026-11-21.
- Owning issue: [#42](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/42).
- Builds on: [ADR-0025](0025-space-dimension-sectors-celestial-registry-and-transitions.md) (the celestial registry,
  its exact registry metres, per-system world scale, pure ephemeris, and D6's rule that a range reading is disclosed
  under its own authority), [ADR-0163](0163-planet-orbit-and-surface-transitions.md) (planet identity, orbit bands,
  surface charts and addresses), [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md) (the
  station pipeline, sessions and leases), [ADR-0077](0077-helm-throttle-autopilot-and-navigation-target.md) (the
  Helm's NAVIGATION domain), [ADR-0126](0126-space-visuals-presentation-and-cube-celestials.md) (visual radii and
  their clearance rule) and [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md) D5 (per-observer
  network budgets).
- Consumed by: Issue #43 (warp), and ordinary orbit and surface operations (ADR-0163's transfer, the autopilot).

## Context

The Helm could fly to a waypoint or a contact, but it had no idea where anything *was*: the celestial registry held
Sol and four planets as positions for the sky, and nothing on the bridge could say "Barnard's Star, 5.96 ly, warp
required, a gravitational shear charted on the lane". Issue #42 asks for the whole hierarchy (Galaxy, Region or
Sector, Star System, Planet or Moon, Orbit, Surface Target) as validated, versioned data with stable identities;
route queries with distance, time, warp, energy hooks, and hazard, obstacle, anomaly and security knowledge that can
be unknown or uncertain; a Helm map that browses and compares without bypassing sensors or loading worlds; and a
server-owned route plan that warp (#43) and orbit and surface operations can consume.

## Decision

### D1. One hierarchy, one identity type, checked once

A **destination** (`model.navigation.Destination`) has a stable namespaced key (`CelestialKey`), a tier
(`DestinationTier`: `GALAXY`, `REGION`, `SYSTEM`, `BODY`, `ORBIT`, `SURFACE_TARGET`), a parent, a name, and what its
tier needs: a galaxy's or region's map centre in registry metres; a system's or body's registry key, which **is** its
own key, so the charts and the registry can never disagree about which star `voidcraft:sol` is; a body's arrival
radius and drawn surface radius in world metres; an orbit's band (ADR-0163 D3's upper or low orbit) and altitude; a
surface target's `SurfaceSite` (face and chart u, v). Nesting is fixed: a region under a galaxy or region (sectors are
regions of regions), a system under a region, a body under a system **or a body** (a moon under its planet: Earth
then Luna), an orbit under a body, a surface target under a body's low orbit. Every rule is the record's or the
catalog's, so nothing downstream asks.

### D2. Charts are data, the registry decides what exists, and the catalog is versioned

`data/voidcraft/navigation/charts.json` in the jar, with `<world>/voidcraft/navigation-charts.json` laid over it by
key (as space content is, ADR-0109), declares destinations and lanes (schema 1, strict: a newer schema or non-JSON
file is refused whole; one bad element is refused by itself and named; `NavigationChartsParser`).

`NavigationCatalog.build(charts, registry, previous)` validates charts against themselves and against the live
celestial registry. Parents are admitted before children, so the hierarchy is acyclic by construction (as the
registry's orbits are). A system key must be a registry system; a body must be a registry planet or moon of that
system whose orbit parent is its parent destination's body. A destination that fails, and its whole subtree, is
refused **by name** and kept out; charts can describe a place, never create one. A registry system or body the charts
do not name is still derived (under the charts' default region and its orbit parent's destination, uncharted), so an
operator's new system becomes navigable once a ship finds it. Belts, stations, waypoints and content objects are not in
the hierarchy (D10).

The catalog is immutable. Its **revision** changes only when its content's fingerprint does, so a registry update
that touches nothing the Helm can see leaves every plan and every reviewed route standing. Bounds: 16,384
destinations, 2,048 lanes, 12 levels; what does not fit is refused by name.

The default pack gains **Luna** (Earth's Moon, a `MOON` orbiting `voidcraft:sol/earth`) and three systems for the
lanes to join: **Alpha Centauri** (with the planet Tessaly), **Barnard's Star** and **Vael**, anchored in sectors
(5, 0, −5), (−5, 0, 5) and (−5, 0, −5), far outside Sol's two-sector sky (ADR-0025 D6). The Moon's size is forced by
ADR-0126's clearance rule, not chosen: Earth's drawn cube reaches 261,193 m and Venus's sweep leaves the Moon's
annulus 7.6 km of room, so Luna is drawn 1 km to the half-extent at 264,400 m (`2.644e10` registry metres). A larger
Moon needs Earth's or Venus's visual radius changed, which is the owner's call, not this issue's.

### D3. What the charts record about a place: features, security, faction

`NavDetails` holds up to eight `NavFeature`s (category `HAZARD`, `OBSTACLE` or `ANOMALY`; label; severity 1 to 5;
`Concealment`; and, for an obstacle only, whether it **blocks** a route), plus an optional `SecurityLevel` and faction
name. A lane's details are its own features; its security and faction are its systems'. This is charted data, not a
faction simulation: nothing here changes with play.

### D4. Knowledge is the ship's, per destination, and every field can be unknown

The knower is the **ship** (`NavigationKnowledge`, keyed by `ShipKey`): every officer at her Helm, her Captain and any
automation flying her read one set of charts. Each destination and lane has a `ChartLevel` for her, the higher of its
**public level** (charts every ship starts with, from the file) and what she has raised it to: `UNCHARTED` (not
disclosed at all, not even that it exists), `CHARTED` (name, place in the hierarchy, position) or `SURVEYED`.

Disclosure (`NavDetails.disclosedFeatures`, `NavFeature.disclosedAt`): below `SURVEYED`, no feature is disclosed,
not even a suspicion; at `SURVEYED`, a `Concealment.NONE` feature is known in full, a `PARTIAL` one is only
**suspected** (category, no label, no severity, no blocking flag), and a `HIDDEN` one is never disclosed. So "none
detected" is never "none", and an `UNKNOWN` or `UNCERTAIN` field carries no value that could be read back into the
truth. Security and faction are disclosed only for a surveyed place.

Knowledge grows only from where the **server** holds the ship (`NavigationSurvey`, once a second a ship): in a system
of `voidcraft:space`, the system is surveyed, every body in it is charted (with its orbits and sites), every body
within 60 km of its arrival radius is surveyed, and the lanes out of the surveyed system are charted with the system
at each far end; in a planet's surface world, that body and its subtree are surveyed. The regions and galaxy above
anything charted are charted, so the map can browse down to it. Levels only rise. Entries are kept for keys the
catalog no longer holds, so content that returns finds the charts as they were. Bounded: 4,096 ships, 262,144
entries; a raise past either is refused and counted.

### D5. Routes are planned on the server over the ship's own charts

`RoutePlanner` is a bounded A* over a graph generated as it is searched, never stored:

- **Nodes** are routable destinations the ship has charted, and the ship's origin. Nothing uncharted is ever a node,
  an end or a step, so a route can neither reveal nor use a place she does not know. A place or lane a **known**
  blocking obstacle holds is not entered; a hidden one is not known, so it is not avoided (D6, D10).
- **Edges**: `SUBLIGHT` between the bodies of one system; `ORBIT_INSERTION`, `ORBIT_CHANGE` and `ORBIT_DEPARTURE`
  within one body's bands; `DESCENT` from low orbit to a surface target and `ASCENT` from a surface world; `WARP`
  along a charted lane between two systems. Two systems with no charted lane are **disconnected**, whatever their
  distance in the world.
- **Origin** (`RouteOrigin`): in space, the nearest system whose charted bodies reach the ship's world position
  (plus 250 km), and the body whose arrival radius she is inside, if any (she is then *at* that body: a route from
  here is a route from it, and that body is `ALREADY_THERE`); in a planet binding's surface world, that planet.
  Anywhere else there is no origin.
- **Distances** name their frame (`DistanceFrame`): world metres flown through `voidcraft:space` for sublight and
  orbital legs (registry distance divided by the system's `metres_per_world_metre`, ADR-0025 D3), celestial registry
  metres for warp (lanes join system origins). Body to body is centre to centre less the target's arrival radius;
  insertion is arrival radius less surface radius and band altitude; descent and ascent are the low orbit's altitude.
- **Times and energy** come from `RouteCostModel`, the estimate hook #43 replaces with a ship's own drive. The
  standard model: 200 m/s sublight, 100 m/s orbital, 30 s for a capture or release, a light-year in 30 s of warp plus
  a 20 s spool, 2 GJ a light-year of warp, nothing beyond ordinary flight for sublight. Play figures, not physics.
- **Preferences**: `FASTEST` minimises estimated time; `SAFEST` adds a time-equivalent penalty a step for each known
  hazard (600 s a severity point), unblocking obstacle (300 s), anomaly (200 s), suspected feature (900 s) and
  unsurveyed end (600 s). The Helm compares one of each.
- **A warp arrives at a system's root**, so no route warps back into the system it started in (that was a jump across
  her own system, which the first search found and the planner now refuses), and a system's bodies are expanded only
  in the system the route ends in, a body's orbits only under the destination's body: neither prune removes a best
  route, because a warp leg's length is the same from any body of its system. The heuristic is the straight-line warp
  time between systems, which never overstates.
- **No stopovers.** A body reached by sublight is never a waypoint for more sublight: the first real-client run showed
  FASTEST to Mars "stopping" at Mercury because skimming its 50 km approach saved about that much, which is no route
  a pilot would fly. A ship already on a planet of the system asked for is `ALREADY_THERE`, as one in its space is; a
  ship inside an uncharted body's approach starts from her position, not from that body.
- **Bounded**: 65,536 expansions and 2,000,000 edge evaluations a query; past either, `SEARCH_LIMIT`. Faults are
  `NO_ORIGIN`, `UNKNOWN_DESTINATION` (no such place *and* not charted are one code, so a refusal never says whether an
  uncharted place exists), `NO_ROUTE`, `SEARCH_LIMIT` and `ALREADY_THERE`.

### D6. The server owns the route plan, and its consumers ask whether it is still true

A `RoutePlan` names its ship, destination, preference, the catalog revision it was planned under, the tick its
estimates were computed at, and up to 24 `RouteLeg`s, each with its ends, mode, lane, frame, distance, time, energy,
warp requirement, the ship's chart level at its end, the features disclosed there, and the band or site an orbital
leg ends in. It names places by key, never by world coordinate: positions move, keys do not. Its **digest**
(`RoutePlan.digestOf`) is its shape (ends, modes, lanes), not its estimates.

`voidcraft:nav.set_route` (NAVIGATION, desired state) is the only way to set it: `CommandPayload.RoutePayload` names
a destination, a preference, the catalog revision and the digest the pilot reviewed, or clears the route. The station
pipeline decides who (the Helm's session on her own ship, NAVIGATION, **the seat's lease**: of two Helms only the
leaseholder confirms), and `RouteHandler` plans the route **again** on the server from her own charts at submission and
at drain. A changed catalog revision or a different route is `SUPERSEDED`; an unknown, uncharted or unroutable place is
`TARGET_UNAVAILABLE`. A client cannot confirm a route the server would not plan.

`RoutePlanBook` holds one plan a ship and re-checks each one whenever the catalog or her charts change: a plan naming a
destination or lane no longer in the catalog, or a place no longer charted or now known to be blocked, goes `STALE`
with its `StaleReason` (`DESTINATION_MISSING`, `LANE_MISSING`, `ROUTE_BLOCKED`), is kept so the crew sees why, and is
never repaired silently. **The contract for #43 and orbit and surface operations** is `RoutePlanBook.check(ship,
digest)`: `CURRENT`, `STALE`, `SUPERSEDED` or `NO_PLAN`, asked before acting on a plan the consumer holds; a descent
leg's site becomes ADR-0163's address with `SurfaceSite.addressOn(binding)`, checked against the binding's extent.
Confirmation checks the ship's knowledge, never hidden truth (a refusal there would disclose a hidden obstacle); a
hidden hazard is for execution (#43) to meet and report.

Charts and plans are saved in `<world>/voidcraft/navigation/navigation.dat` (`NavigationSaveCodec`, magic `VCNV`,
schema 1, enums by name, keys as text): encoded on the server thread, written whole on one daemon thread, forced and
moved over the last. A newer schema is never read and **never overwritten** (no save that run); an unreadable file is set
aside as `navigation.dat.unreadable`. Restored plans are re-checked against the catalog boot built, which is what turns
a plan whose destination vanished while the server was down into a stale one.

### D7. The Helm star map is a projection, one level and one page at a time

The NAV page's **STAR MAP** key opens `HelmNavigationMapScreen` over the console. Like the Helm's chat line it replaces
the console's screen on the client only, so the server keeps the menu, the seat and the lease.

- `voidcraft:nav_map_request` (serverbound, ≤ 512 bytes): focus key, selection key, page. `voidcraft:nav_route`
  (serverbound, ≤ 512 bytes): a route order, submitted as `nav.set_route` under the player's own Helm session. Both
  are decoded strictly on the network thread, rate-limited (10 a second a player), and acted on only on the server
  thread and only for a player whose open menu is a Helm console; neither names a ship.
- `voidcraft:nav_map` (clientbound): that seat's `NavMapView` (`NavMapProjector`): the focus, its breadcrumb, one page
  of at most 40 **charted** children in the focus's named frame (`CELESTIAL` light-years for a galaxy or region;
  `SPACE` world metres for a system or body, with its scale; `SURFACE_CHART` for an orbit's sites), the lanes among
  them, the ship's place and position in the frame, the selection's disclosed details and one route option a
  preference, and the confirmed route. An uncharted focus or selection is answered as if it had not been asked.
  Sent in answer to each request, two ticks after an order, and every 2 s while the map is open (the client keeps it
  open every 1.5 s; the server forgets a silent map after 7 s). Capped at 14,336 bytes, under ADR-0003 D5's 16 KiB hard
  per-tick ceiling; a view over it is sent with each option cut to its last leg.
- Each charted system or body child carries its admitted look's surface category and atmosphere colour (ADR-0126,
  ADR-0168): presentation only, the same data the sky already sends, so a planet is drawn as what it is.
- The client draws it (`NavMapLayout`: fit, zoom 0.25 to 64, pan, a round-number scale bar in the frame's unit, the
  3-by-2 atlas for surface charts) with `StarMapGfx`'s GPU geometry (radial glows, lit discs with a terminator,
  soft-edged lines, rings and ellipses): nebulae and a layered starfield, range rings and orbit tracks, a system or
  body on a tilted plane with depth-scaled planets, shadows and stems (T flattens it), stars with coronas, lanes with
  travelling light and a red cross where blocked, course lines per option with flowing chevrons and their ETA, a
  pulsing ship, a closing reticle with the selection's range, and a fly-in when a level opens. The side panel is
  cards: the selection (security and faction chips, a row a feature with severity pips), FASTEST and SAFEST side by
  side (ETA, warp, energy and risk chips, a glyph a leg), and the active route. Every figure on it is the view's; or
  it lists it (`NavText`, the **text alternative**: every place with its tier, chart
  level, distance, hazards and security, every lane, the selection's fields with "unknown" and "suspected" said as
  such, both routes leg by leg, and the confirmed route with its status). LIST (L) shows the list; the screen narrates
  the same lines. Click selects; OPEN, Enter or a double click looks inside; UP or Backspace goes up; the wheel zooms;
  a drag pans; Tab and the arrow keys move the selection. The client caches nothing between sessions: a join or a
  disconnect forgets the last view.

### D7a. What the independent review found, and what changed

A separate reviewer read the whole diff with a brief on disclosure, planner correctness, staleness and networking.
Its confirmed findings, each fixed and pinned by a test (`ReviewRegressionTest`, `DefaultChartsTest`,
`NavigationStoreTest`):

- a charted, childless system under an uncharted region made the projector recurse until the server crashed: it now
  climbs at most once, and only to a charted parent;
- the breadcrumb and the ship's place could name an uncharted region or body: both are charted-only now;
- every survey stored entries the public charts already gave, and a retired ship's charts were kept forever: surveys
  store only what is new, and `RETIRED` forgets her charts and route;
- the catalog revision restarted at 1 on every boot: the save records it and its fingerprint, so it never goes back;
- an oversized save could be written and then refused at the next boot: encode refuses it and the last file stands;
- a close that timed out could write beside the writer thread: writes are serialised;
- a click resolved against a newer view than the one drawn could crash the client: clicks use the drawn view;
- smaller ones: a surface origin asking for its own system, an uncharted body as an origin, a request queued after
  a disconnect, the lane-blocked test's category check, and the systems list rebuilt on every call.

### D8. Budgets, measured

On this container (4 cores, OpenJDK 17), not the reference server:

| What | Fixture | Result |
|---|---|---|
| Route query, SAFEST | registry at its caps: 512 systems, 8,192 bodies; catalog at its 16,384-destination cap; 1,102 lanes admitted of 2,048 | p50 0.35 ms, p95 1.5 ms, max 17 ms, at most 300 expansions (`NavigationLargeCatalogTest`) |
| Same, before the prunes and A* of D5 | same | p50 18 ms, p95 82 ms, 16,263 expansions |
| Catalog build | same | 212 ms, at boot and on a registry change only |
| Worst realistic map view | every list at its cap | 6,767 bytes; 5,117 trimmed; cap 14,336 (`NavMapCodecTest`) |
| Client layout + text, one full page | 40 children | p50 0.10 ms, p95 0.15 ms (`NavMapLayoutTest`) |

Browsing loads nothing: the projector reads the registry's pure ephemeris (ADR-0025 D4) and one level of the catalog.
The survey pass costs one distance a catalog system and one a body of the ship's system, a ship, once a second.

### D9. Developer command

`/voidcraftdev nav status | reload | where <ship> | route <ship> <destination> [fastest|safest] | plan <ship>
[confirm <destination> [preference] | clear | check] | chart <ship> <key> <charted|surveyed>`, behind the developer
flag and permission level 4, reads and drives the same `NavigationService` the Helm uses. `plan ... confirm` skips the
station lease and says so; it is for tests and live checks, never for players.

### D10. What this does not do

- **Warp transit** (#43): a warp leg is planned, costed and marked `warpRequired`; nothing flies it. Hidden hazards are
  for that execution to meet.
- **Autopilot along a plan**: the plan is a contract, not a course; ADR-0077's autopilot is unchanged.
- **Faction simulation**: security and faction are charted data.
- **Stations, belts, waypoints and content objects** (ADR-0109) are not destinations yet; the catalog's derivation
  skips them, and a later issue can add a tier without changing the planner's contract.
- **Literal astronomical scale**: distances are compressed as ADR-0025 D3 compresses them, and the Moon is small
  (D2).

## Rejected options

- **Per-player knowledge.** ADR-0109 keeps anomaly discoveries per player, which suits "who has seen this glow". A
  route is the ship's, confirmed by her Helm, flown by whoever holds it: per-player charts would make the plan one
  officer confirmed unroutable for the next. Per-ship it is; a player's own discoveries can feed a ship's charts later.
- **Sending the whole catalog to the client and routing there.** It would disclose every uncharted place and let a
  client route where the server would not, and it does not scale (16,384 destinations).
- **A stored, precomputed graph with all-pairs body edges.** Body positions move every tick; edges are cheap to
  generate on the way, and the prunes of D5 keep a query to the systems it crosses.
- **Refusing a confirmation over a hidden obstacle.** It would turn the confirm button into a hidden-hazard detector.

## Verification

Exact commands and results are on the pull request. The tests:

- `NavigationChartsParserTest`, `NavigationCatalogTest`: schema, element refusal, overlay, nesting, registry checks,
  derivation, subtree refusal, revisions.
- `RoutePlannerTest`, `DefaultChartsTest`: golden routes on a fixture and on the shipped data (Earth to its surface,
  Earth to the Moon, Sol to Barnard's Star two ways, Vael disconnected until surveyed, unknown places, ascent from a
  surface).
- `NavigationKnowledgeTest`: disclosure by level, per-ship surveys, ancestors and lane ends, restore.
- `RoutePlanBookTest`: consumer checks, stale on registry and lane removal, restore then revalidate, the surface
  address.
- `RouteHandlerTwoHelmsTest`: two Helm seats and a Tactical seat through the real station pipeline.
- `NavigationStoreTest`: round trip, newer schema kept byte for byte, corrupt file set aside.
- `NavMapCodecTest`, `NavMapLayoutTest`, `DefaultChartsTest`: bytes at the caps, strictness, 10,000-case fuzz, the
  hidden truth absent from a projected view's bytes, layout, scale and the text alternative.
- `NavigationLargeCatalogTest`: D8's figures.
- `ReviewRegressionTest`: the review's findings (D7a).
- `CrewCodecTest`: the crew save's pinned shape moves for the new payload variant, additively, and a crew order
  carrying a route round-trips.
- `verification/issue-42-star-map/capture.sh`: the star map in a real development client under Xvfb, judged from the
  client's own view lines and the server's `nav plan here` reply: 19 of 19, three runs (frames in `captures/`).

## Amendment (ADR-0184, 2026-12-27)

A ship's working planet, far planet and solar system scanners survey from afar (rule change R7), and a capital-or-larger planet scanner resolves a destination, naming its `partial` features; `ChartLevel.RESOLVED` is appended after `SURVEYED` (rule change R8). See [ADR-0184](0184-scanning-in-space-survey-instruments-and-the-long-range-array.md) D5.
