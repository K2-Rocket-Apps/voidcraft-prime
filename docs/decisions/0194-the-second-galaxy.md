# ADR-0194: The second galaxy

- Status: Proposed (the master plan's Part 1 section 9 "A second galaxy" and B10 "The second galaxy").
- Date: 2026-12-30.
- Amends [ADR-0169](0169-navigation-destinations-routes-and-helm-map.md) (charts, the planner and the Helm map) and
  [ADR-0171](0171-warp-drive-state-machine-transit-and-hazards.md) (the warp machine). Builds on
  [ADR-0185](0185-warp-drives-factors-and-cores.md)'s drives and cores, [ADR-0186](0186-warp-scanners-wakes-and-intercept.md)'s
  INTERCEPT and [ADR-0187](0187-slipstream-chase.md)'s SLIPSTREAM. Keeps the Ship API boundary (ADR-0002 D1): nothing
  here names a Valkyrien Skies type. Plan: `snapshots/chase/secondgalaxy-plan.md`.

## Context

Every chart, map and sky so far had one galaxy. The master plan asks for a second, `voidcraft:andromeda`, reached by
one lane from Vael that only Transwarp flies, about ten minutes at a standard drive and five at a strategic one, its
systems uncharted until a ship gets there, with a ship whose core dies on the far side able to be repaired and come
home, and with scanners, INTERCEPT and SLIPSTREAM working on that lane as on any other. Before building it, everything
that took it that there is one galaxy was looked for in the code (the plan's table): the map had no level above a
galaxy, the sky did not say which galaxy the viewer was in, and the planner had no lane a drive could not fly. The
dimension, its 13 by 13 sectors of 1,000 km, the celestial bounds, the survey reach and `default_region` needed
nothing: Andromeda's systems are all named in the charts, so none is put under the Milky Way's default region.

## Decisions

### D1. Andromeda is data

`data/voidcraft/navigation/charts.json` adds the galaxy `voidcraft:andromeda` (centre 49, 1, 3 ly), its region
`voidcraft:andromeda/threshold`, the systems `voidcraft:ilith` (Aster, frozen; Morrow, a gas giant) and
`voidcraft:veyra` (Sable, volcanic), and two lanes: `voidcraft:lane/vael-ilith`, exactly 40 ly, which needs Transwarp,
and `voidcraft:lane/ilith-veyra`, an ordinary 3.74 ly lane. None is `public`, so all are uncharted until surveyed. The
default space pack adds the two stars and three planets, with procedural looks, anchored in sectors (0, 0, -5) and
(2, 0, -6): clear of every belt, of the other systems and of the warp corridor. The charts' schema stays 1.

### D2. A lane may need one drive

`Lane.requiredDrive` (`Optional<Warp.Kind>`, never Warp) is read from the member `requires_drive`, which accepts only
`"transwarp"`; anything else refuses the lane by name and keeps the rest, as every bad element is refused. An older
build refuses that one lane for its unknown member and never misreads it as an ordinary lane.

### D3. The planner refuses it in words, both ways

`RouteCostModel.flies(kind)` says which drives a ship can fly (by default only Warp); the runtime's model
(`WarpRouteCosts`) answers from her working cores, read each time a route is planned. A gated lane she cannot fly is no
step of any route, in either direction. When that is the only reason there is no route, the planner says so:
`RouteFault.NEEDS_TRANSWARP` ("no route: the way there is a Transwarp lane, and she has no working Transwarp core").
A gated lane she can fly is costed at Transwarp's own speed and charge, so the estimate never promises less than the
drive will take. The fault is appended to the enum (its ordinal is on the wire), and it discloses nothing beyond the
lane her charts already hold.

### D4. The warp machine refuses it too

`WarpFacts.laneRules` carries what the catalog says each lane needs, read every tick and never saved. On a gated lane
`Refusal.NEEDS_TRANSWARP` refuses ARM, RESUME, RETURN and an emergency warp unless she is set to Transwarp with a
working Transwarp core; the checklist shows it as "Transwarp for this lane". It is not overridable. A core that dies
while charging stands her down as it always did (`DRIVE_CORE_LOST`), and an emergency warp that would fall back to
Warp refuses rather than fly the lane by Warp. A core that dies in transit drops her out where she is; RESUME and
RETURN then need the core back, so a ship stranded on the far side, or on the lane, is repaired and flies home. The
save (`warp.dat` schema 5) is unchanged, and recovery by observation is untouched: no ship can be lost or doubled by
anything here.

INTERCEPT plans through the same planner, so a ship that cannot fly the lane is told NEEDS_TRANSWARP or
NO_INTERCEPT_ROUTE. A SLIPSTREAM guest rides her host's field and needs no drive of her own for the lane; a chaser on a
lesser drive is refused SHE_IS_FASTER anyway, as on any lane. Scanners read fields on this lane as on any.

### D5. The numbers

Transit is 40 ly at 30 s a light year, at Transwarp's double speed on lanes over 10 ly: 600 s at a standard drive's
factor 5, 429 s at capital (7), 353 s at supercapital (8), 300 s at strategic (9) and 857 s at light (3). The charge is
(6 + 3 x 40) s, times the mass factor, times Transwarp's 2: 252 s at the Endeavour's reference mass, 126 s at the
lightest hull and 630 s at the heaviest. Charging Transwarp heats the coils 750 a tick against the 1,000 they shed, so
it never overheats. None of this is absurd, so nothing is tuned.

### D6. The sky says which galaxy she is in

`SkyProjection.galaxy` (`Optional<CelestialKey>`) is the chart root of the system nearest the observer
(`NavigationService.galaxyAt`), filled by `SkyProjector`'s galaxy lookup; the sky codec is version 7 and carries it
after the body count. A lookup that fails names no galaxy, and the sky is sent anyway. On the client
`ViewerGalaxy.of(sky)` is one pure call: the Milky Way when the sky names none, else the key it names.
`GalaxyBackdrop`, `Starfield`, `SpaceTextures` and `SpaceSkyRenderer` are drawn by the visual side and are not changed
here; they hook to that call.

### D7. The map has a level above the galaxies

`NavMapRequest.KNOWN_SPACE` (`voidcraft:known_space`, which no chart may name) asks for the level above the galaxies.
Once a ship has charted two galaxies it is answered with each charted galaxy as a node at its centre, browsable, and
the charted lanes between them, once for each pair; with one it is answered as if it had not been asked. Every
breadcrumb then starts at Known Space. `NavMapView.MapLane.requiredDrive` carries the drive a lane needs (map codec
version 4), and the map's words say "Transwarp only". Lumen reads the same projection, so it shows nothing the crew
cannot see. The map's drawing of this level is the visual side's.

### D8. A dev scenario, and a shortened trip for looking

`/voidcraftdev scenario galaxy-crossing` builds an Endeavour off Vael as `scenario warp` builds one off Sol, charts the
lane and Ilith for her, confirms her route and charges her Transwarp field; she goes once, by herself.
`galaxy-crossing-full` is the same at the real length. The short one sets `/voidcraftdev warp <ship> trip 10`, which
scales one ship's charge and transit to a tenth (`WarpTripScale`). It is a developer's tool for looking only and is not
saved: a restart flies her at the real length again, except that a transit already begun keeps the length her record
was given when she engaged, as every transit does.

## Consequences

- A world saved before Andromeda loads under the new data: the pack is applied over the saved registry, the saved
  navigation revalidates with nothing stale, and Andromeda is uncharted until a ship surveys Vael and then Ilith
  (`SecondGalaxyOldSaveTest`).
- The map, sky and navigation wire versions moved (map 4, sky 7); both ends run one build.
- Lumen gets no new tool: its navigation tools read the same projector and planner, and say the new fault by name.

## Verification

`SecondGalaxyChartsTest`, `DefaultChartsTest`, `GalaxyLaneRouteTest`, `WarpMachineGalaxyLaneTest`,
`SecondGalaxyOldSaveTest`, `SkyProjectionCodecTest`, `SpaceSkyServiceTest`, `ViewerGalaxyTest`, `NavMapCodecTest`,
`NavTextLaneDriveTest`, `GalaxyCrossingScenarioTest` and `WarpTripScaleTest`. The live runs on a windowless dedicated
server are listed in [`docs/warp.md`](../warp.md) ("The second galaxy"): on 2026-12-31 a crossing at the real length
(charge 261 s, transit 866 s on a LIGHT core), the way home after her core was broken and repaired at Ilith, and a
server killed mid-lane and recovered by observation with nothing lost or doubled, 38 of 40 checks, the two failures the
harness's own wrong expectation (see there).
