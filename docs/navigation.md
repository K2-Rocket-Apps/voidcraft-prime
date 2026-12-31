# Navigation: destinations, charts, routes and the Helm star map

Issue #42, [ADR-0169](decisions/0169-navigation-destinations-routes-and-helm-map.md). This page is for players,
operators and contributors; the ADR has the reasons.

## For the Helm

On the Helm console's **NAV** page, **STAR MAP** opens the ship's charts over the console. The console stays yours:
the seat and the Helm lease are kept while the map is up, and **CLOSE** (or Escape) puts the console back.

- **Where you are.** The map opens on the system the ship is in, with the ship drawn in green. The line at the top is
  the breadcrumb, from the galaxy down to what you are looking at.
- **Browsing.** Click a place to select it. **OPEN**, Enter or a double click looks inside it (a region's systems, a
  system's planets, a planet's moons and orbits, a low orbit's surface targets). **UP** or Backspace goes back up.
  The wheel zooms and a drag pans; **CENTRE** resets both. **<** and **>** page through a level with more than 40
  places. Tab and the arrow keys move the selection without the mouse.
- **What a place is.** The side panel says what the ship's charts know: whether it is *charted* (known to exist) or
  *surveyed*, its security and faction (or *unknown*), and its hazards, obstacles and anomalies. A **!** on the map is
  a known hazard; a **?** a suspected one. A place that is only charted says its hazards are *unknown until
  surveyed*; a surveyed place with none says *none detected*, which is not a promise.
- **Routes.** For a place a route can end at, the panel compares two: **FASTEST** and **SAFEST**, each with its legs,
  distance, time, whether it needs warp and its warp energy. **CONFIRM FASTEST** or **CONFIRM SAFEST** sets it as the
  ship's route; only the officer holding the Helm can, and the server plans it again before it takes it. If the charts
  changed since you looked, it says the route was superseded: look again and confirm. **CLEAR ROUTE** clears it.
- **The confirmed route** is shown at the bottom of the panel. *STALE* means a place or lane it names has gone, or a
  known obstacle now blocks it: plan again.
- **The look.** A star system is drawn on a tilted plane, with its orbits as ellipses and nearer planets larger; **T**
  flattens it. Planets are lit from their star and coloured by what they are (terran, oceanic, desert, barren...).
  A **!** is a known hazard and a **?** a suspected one; a dashed amber collar marks a place charted but not
  surveyed. The selection carries a reticle with its range, and FASTEST (amber) and SAFEST (green) are drawn as
  course lines with their times. The breadcrumb chips under the title jump to any level above.
- **LIST** (or L) shows the same map as text: every place with its tier, what is known of it and its distance from
  the centre, every lane, and both routes leg by leg. It is the accessible alternative to the drawn map, and the
  screen narrates the same lines.

Distances name their frame. Inside a system they are world metres actually flown through `voidcraft:space` (the
system's scale is shown, for example 1 world m = 100,000 m); between systems they are light-years along a warp lane;
on a surface chart they are metres from each face's centre.

Warp legs are planned and costed, but nothing flies them yet: warp is Issue #43.

## How a ship learns her charts

A ship starts with the public charts (Sol's planets, the lanes out of Sol, the neighbouring stars as names on the
map). She learns more from where the server holds her, once a second:

- in a system, she **surveys** it (security, faction and the lanes out of it, with the systems at their far ends) and
  **charts** every body in it; every body she comes within 60 km of its approach she **surveys**;
- in a planet's surface world, she surveys that planet.

Charts are the ship's own, not a player's: every officer aboard reads the same ones, and they are saved with the world
in `<world>/voidcraft/navigation/navigation.dat`.

### Surveying from afar (ADR-0184 D5)

A ship's working survey instruments carry the same once-a-second survey further (`InstrumentReach`, the best of each
part over every instrument she has working):

| Instrument (block) | LIGHT | STANDARD | CAPITAL | SUPERCAPITAL | STRATEGIC |
|---|---|---|---|---|---|
| Planet scanner (`planet_scanner`): bodies within range of their approach are surveyed | 100 km | 200 km | 400 km, **resolved** | 800 km, resolved | 1,600 km, resolved |
| Far planet scanner (`deep_planet_scanner`) | bodies 1,000 km | bodies 3,000 km | the whole system | + charts one lane out | + two lanes out |
| Solar system scanner (`stellar_scanner`) | flare forecast 5 min | 10 min | + the lanes' stars surveyed | + their systems surveyed | + two lanes out |

A **resolved** destination (`ChartLevel.RESOLVED`, after `surveyed`) names a feature whose concealment is `partial` as
a survey names an open one; `hidden` stays hidden. Lanes are followed only where the ship's own charts hold them.
`sensors.survey_from_afar=false` in `config/voidcraft-sensors.properties` turns all of this off. In warp the same
instruments survey the end of her lane from the charts, from where she will come out, in a share of the trip set by
their class ([ADR-0193](decisions/0193-surveying-the-destination-during-warp.md); [`warp.md`](warp.md), "Surveying the
destination in warp"); the corridor stays blind to every other reading.

## The shipped charts

`data/voidcraft/navigation/charts.json`, over the default space pack:

- **Milky Way** > **Orion Arm** > **Local Bubble** (Sol, Alpha Centauri, Barnard's Star) and **Vael Reach** (Vael).
- **Sol**: Mercury, Venus, Earth, Earth's Moon **Luna**, Mars. Earth has its upper and low orbit (ADR-0163's bands)
  and three surface targets on its home and far faces; Luna and Mars have a low orbit.
- **Lanes**: Sol to Alpha Centauri (a suspected radiation belt), Sol to Barnard's Star (a charted gravitational
  shear), Alpha Centauri to Barnard's Star (a debris field), Sol to Vael (a collapsed corridor that blocks it), and
  Barnard's Star to Vael, which nobody has charted.

So from Sol, FASTEST to Barnard's Star takes the direct lane through the shear and SAFEST goes by Alpha Centauri; Vael
is charted but has no route until a ship has surveyed Barnard's Star.

**Andromeda** ([ADR-0194](decisions/0194-the-second-galaxy.md)): **Andromeda** > **The Threshold** with **Ilith**
(Aster, frozen; Morrow, a gas giant) and **Veyra** (Sable, volcanic), 49 ly from the Milky Way's centre. Nothing of it
is public. One lane reaches it, Vael to Ilith, 40 ly and flown only by Transwarp (`"requires_drive": "transwarp"`);
an ordinary lane joins Ilith to Veyra. A ship that surveys Vael charts that lane and Ilith; Veyra waits until she
surveys Ilith. A route for a ship without a working Transwarp core leaves the lane out, both ways, and when that is
why there is none the planner says `NEEDS_TRANSWARP`. With two galaxies charted the star map has a level above them,
Known Space (`NavMapRequest.KNOWN_SPACE`), with each galaxy at its centre and the charted lanes between them, and every
breadcrumb starts there; a map lane says which drive it needs (`MapLane.requiredDrive`, "Transwarp only").

## Charts for operators

An operator lays charts over the jar's with `<world>/voidcraft/navigation-charts.json`, keyed by id: an entry with the
id of a shipped one replaces it, any other is added. `/voidcraftdev nav reload` reads it again. The format:

```json
{
  "schema": 1,
  "default_region": "voidcraft:orion_arm/local_bubble",
  "survey_range_m": 60000,
  "destinations": [
    {"id": "voidcraft:my_region", "tier": "region", "parent": "voidcraft:orion_arm", "name": "My Region",
      "centre_ly": [12, 0, -3], "public": "charted"},
    {"id": "voidcraft:prism", "tier": "system", "parent": "voidcraft:my_region", "name": "Prism",
      "public": "charted", "security": "contested", "faction": "Prism League",
      "features": [{"category": "anomaly", "label": "sensor ghost", "severity": 1, "concealment": "partial"}]},
    {"id": "voidcraft:prism/gaia", "tier": "body", "parent": "voidcraft:prism", "name": "Gaia",
      "arrival_radius_m": 60000, "surface_radius_m": 40000},
    {"id": "voidcraft:prism/gaia/orbit/low", "tier": "orbit", "parent": "voidcraft:prism/gaia",
      "name": "Gaia orbit", "band": "low_orbit", "altitude_m": 8000}
  ],
  "lanes": [
    {"id": "voidcraft:lane/barnard-prism", "from": "voidcraft:barnard", "to": "voidcraft:prism",
      "public": "charted",
      "features": [{"category": "obstacle", "label": "interdiction field", "severity": 3, "blocking": true,
        "concealment": "partial"}]}
  ]
}
```

- `tier` is `galaxy`, `region`, `system`, `body`, `orbit` or `surface_target`. A region sits under a galaxy or region,
  a system under a region, a body under a system or (a moon) under its planet, an orbit under a body, and a surface
  target under a body's `low_orbit`.
- A `system` or `body` id must be a celestial registry key (the space content's own id, `docs/space-content.md`), in
  that system and orbiting its parent; anything else is refused at load, by name, with everything under it. A registry
  system or body the charts do not name is still navigable: it is added under `default_region` and its orbit parent,
  uncharted, and a ship that flies there charts it.
- Distances are world metres: `arrival_radius_m` (where an approach to a body ends, from its centre),
  `surface_radius_m` (its drawn half-extent) and `altitude_m` (an orbit band's height above that surface). A region's
  `centre_ly` is light-years. A surface target's `site` is `{"face": "pos_y", "u": 0, "v": 0}` on ADR-0163's charts.
- `public` is `uncharted` (the default), `charted` or `surveyed`: what every ship knows from the start.
- A feature's `concealment` is `none` (a survey sees it), `partial` (a survey only suspects something of that
  category) or `hidden` (no survey sees it). Only an `obstacle` may be `blocking`, and a route avoids it only once it
  is known.
- `security` is `secure`, `patrolled`, `contested`, `lawless` or `hostile`. A lane has no security or faction of its
  own.
- A lane's `requires_drive` is `transwarp` or absent (ADR-0194): with it, only a ship set to Transwarp with a
  working Transwarp core plans or flies that lane. Any other value refuses the lane.

A file of another schema, or one that is not JSON, is refused whole and the jar's charts stand; a bad element is
refused by itself and named in the log and in `nav status`.

## Developer command

`/voidcraftdev nav ...` (developer flag, permission level 4), on the same navigation the Helm uses:

| Command | Does |
|---|---|
| `nav status` | the catalog revision, sizes, refusals, chart and plan counts, and whether saving is on |
| `nav reload` | reads the jar's and the operator's charts again and rebuilds the catalog |
| `nav where <ship>` | the route origin the server holds for her |
| `nav route <ship> <destination> [fastest\|safest]` | plans and prints both routes (or one), leg by leg |
| `nav plan <ship>` | her confirmed route, its status and what a consumer is told (`check=`) |
| `nav plan <ship> confirm <destination> [preference]` | confirms one **without** the Helm lease, for tests |
| `nav plan <ship> clear` | clears it |
| `nav chart <ship> <key> <charted\|surveyed>` | raises her charts of one destination or lane |

A destination without a namespace is read as `voidcraft:`, and `here` as the ship is the ship you stand on, so
`nav route here sol/earth/site/home` works.

## For Issue #43 and other consumers

The plan is `RoutePlanBook.of(ship)`: legs by stable key, the catalog revision, and a digest. Before acting on one, ask
`RoutePlanBook.check(ship, digest)`, which answers `CURRENT`, `STALE`, `SUPERSEDED` or `NO_PLAN`. A descent leg's
`SurfaceSite.addressOn(binding)` is ADR-0163's address on the planet's binding. Times and energies come from
`RouteCostModel`; warp should supply one built from a ship's drive. See ADR-0169 D6.
