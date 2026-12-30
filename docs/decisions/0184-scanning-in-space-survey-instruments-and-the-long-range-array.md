# ADR-0184: Scanning in space: the survey log, four survey instruments and the long-range array

- Status: Proposed (owner's 2026-12-26 request, "build it all"; plan Phase 7 and 7b).
- Date: 2026-12-27.
- Builds on [ADR-0054](0054-placed-sensor-arrays-and-directional-sensing.md) (placed arrays and the sweep),
  [ADR-0109](0109-space-content-framework.md) (space content), [ADR-0169](0169-navigation-destinations-routes-and-helm-map.md)
  (navigation charts), [ADR-0171](0171-warp-drive-state-machine-transit-and-hazards.md) (warp) and
  [ADR-0174](0174-supercapital-and-strategic-component-classes.md) (five component classes). Plan:
  `docs/superpowers/plans/2026-12-26-targeting-scanning-and-sensors.md`, sections 8.1 to 8.14 and rule changes R6 to
  R10 and R16. Amends ADR-0109, ADR-0169, ADR-0171 and ADR-0174 as recorded below. Keeps the Ship API boundary
  (ADR-0002 D1): nothing here names a Valkyrien Skies type.

## Context

Until now a ship's sensors saw only ships. Space content (asteroids, stations, derelicts, anomalies) was shown to a
player as glyphs in the sky, a hidden ion current was found only by flying into it, and a ship's navigation charts
grew only by going to a place. The owner asked for a space sensor, a planet scanner, a far planet scanner, a solar
system scanner and a long-range ship scanner, each in every class, each class adding something.

## Decision

**D1. Every ship keeps a survey log.** `SpaceSurveyLog` (domain) holds, per ship, every space object her instruments
have read: its best reading (`DETECTED` or `SURVEYED`), when it was first and last read, and only what was read
(position banded by the reading's uncertainty, radius, whether a structure stands there, life signs, an anomaly's
strength and edge). It is capped at 512 rows a ship and 131,072 in all; a reading past a cap is refused and counted,
never evicting. It is saved in `<world>/voidcraft/navigation/space-survey.dat` (`FileSpaceSurveyStore`, `VCSL` schema 1):
written whole to a temporary file, forced, then replaced through `FileReplace.move` (no directory channel, so it works
on Windows; `FileSpaceSurveyStoreTest` injects the `AccessDeniedException` Windows throws). A newer schema is kept byte
for byte and saves are refused that run; a corrupt file is set aside as `.unreadable`. A retired ship's rows go with
her.

**D2. Who reads what.** Search and survey arrays read space objects ahead of them through the same suite resolution
the ship sweep uses (class, mode, health, power), as `DETECTED`. A space sensor reads all round and, from STANDARD up,
surveys exactly. Vessels are never read here (they are ships, and the sweep owns ships). The pass runs every 20
ticks, round robin over at most 64 ships a pass and 64 nearest objects a ship (`SpaceSurveyService`).

**D3. Survey instruments are their own components (the R16 change to ADR-0174).** `voidcraft:planet_scanner`,
`deep_planet_scanner` (the far planet scanner), `stellar_scanner` (the solar system scanner) and `space_sensor`, each
in five classes, under the capability `voidcraft:sensor/survey_instrument`, so the ship sweep never sees them. They
are placed facing a way, draw rated power at NORMAL priority (`PowerAllocationSystem`), and work while in service,
healthy enough and served. Each class reveals what the class below does and one capability more (`SurveyCapability`),
as fixed data in `SurveyInstrumentTypes`: ranges, draws and flare warnings are in its tables.

**D4. A space sensor finds hidden anomalies (the R6 change to ADR-0109).** An ion current within a space sensor's
anomaly reach is read like any other object, and when a ship's log first holds one, every player aboard her at that
moment learns it as if they had flown in (`SpaceSkyService.discoverBySensor`; plan question 5's default). The
operator's `sensors.anomaly_detection` switch turns that off.

**D5. Instruments carry a ship's charts (the R7 and R8 changes to ADR-0169).** `InstrumentReach` is what a ship's
working planet, far planet and solar system scanners add to the plain survey, the best of each part over them all:

| Instrument | Adds |
|---|---|
| Planet scanner | bodies within its range of their arrival radius are surveyed; CAPITAL and up **resolve** them |
| Far planet scanner | bodies within its range; CAPITAL and up the whole system; SUPERCAPITAL charts one lane out, STRATEGIC two |
| Solar system scanner | CAPITAL and up survey the stars at the lanes' ends; SUPERCAPITAL their systems; STRATEGIC two lanes out |

`ChartLevel.RESOLVED` is appended after `SURVEYED` (the navigation save writes names): a resolved destination names a
`partial` feature as a survey names an open one (plan question 14's default); `hidden` stays hidden. Lanes are followed
only where the ship's own charts hold them. The solar system scanner also forecasts the next flare of the star she is
by, further ahead than the star's own warning (5 to 60 minutes by class; `FlareForecast`, a pure function of the
flare's schedule).

**D6. One report, two readers.** `SurveyReport` is the survey log as the crew read it: nearest first, each object by
world bearing (0 north, 90 east) and distance from where the server holds her, with her reach and flare horizon, and
never a coordinate. `/voidcraftdev inspect survey <ship>` prints it, and Lumen's `survey_log` read tool (domain
SENSORS, at a seat) is given the same record for its own ship only. No console page shows the survey log yet; until one
does, the log is read as ship's knowledge her crew hold, as navigation charts are.

**D7. The warp corridor is blind.** No sensor reads into or out of the warp corridor (`CorridorBlindness`, the whole
grid of corridor slots with half a slot round it): the ship sweep's world is wrapped in `BlindSensorWorldView`, and the
survey pass drops a blind eye or object.

**D8. The operator's switches.** `config/voidcraft-sensors.properties` (`SensorsConfig`): `sensors.cross_system`,
`sensors.anomaly_detection`, `sensors.survey_from_afar` (off: the instruments add nothing to the charts, D5), all on when the file is missing; a bad file or value turns
scanning in space off and says why at boot; `-Dvoidcraft.sensors.space=off` turns it all off.

**D9. The long-range array (the R9 change, partly).** `voidcraft:long_range_array`, five classes, is a ship sensor
array that only listens: always passive, all round, best tier BASIC, signal from the target's emissions alone
(`ScanProgression.listeningSignalPermille`), reaching 50 km (LIGHT) to 6,000 km (STRATEGIC). It goes through the ship
sweep, so its contacts are disclosed exactly as any array's are.

## Not built (stated, not hidden)

- **R9 across systems:** the long-range array hears within the space dimension's own reach; counting ships one or two
  lanes away (plan question 15) is not built.
- **R10 in warp:** surveying the destination during a transit (plan question 13) is not built here; a ship in the
  corridor is blind (D7) and has no route origin. Built since, from the charts only, by
  [ADR-0193](0193-surveying-the-destination-during-warp.md).
- **A Science console page** for the survey log and the flare forecast, and a Lumen read of the forecast alone beyond
  `survey_log`'s horizon line.
- `sensors.cross_system` is read and reported but nothing consults it until R9's cross-system count is built.

## Consequences

Space content becomes something a crew finds and records rather than something drawn for everyone. The survey log is
bounded and saved; the pass is bounded per tick. Every new block has assets generated by
`scripts/render-sensor-blocks.py` (`checkSensorBlocks`).
