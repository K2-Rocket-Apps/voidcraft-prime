# ADR-0193: Surveying the destination during warp

- Status: Proposed (the master plan's B9 "R10: surveying the destination during warp", answered by Q13: "yes, charts
  only").
- Date: 2026-12-30.
- Builds on [ADR-0184](0184-scanning-in-space-survey-instruments-and-the-long-range-array.md)'s survey instruments,
  class tables, survey log and blind corridor (#1064), [ADR-0169](0169-navigation-destinations-routes-and-helm-map.md)'s
  charts, and [ADR-0171](0171-warp-drive-state-machine-transit-and-hazards.md)'s warp transit and recovery. Keeps the
  Ship API boundary (ADR-0002 D1): nothing here names a Valkyrien Skies type.

## Context

A ship in warp is in the corridor, which ADR-0184 D7 makes blind to every sensor (since this branch's merge of #1064
with ADR-0187, except between ships in one bubble). Her crew arrive knowing only what their charts held when they
left. The master plan asks that a planet, far planet or solar system scanner that reads (powered, whole) learn from
the charts what is at the end of her lane before she is there, by the class tables, charts only: never what is live
there (ships, a station's state), never a `hidden` feature. It takes time in proportion to the trip and the class, goes
on after a resume, is saved in the survey log like any find, says which sensor found it and when, and a ship that drops
out or aborts keeps what she had.

## Decisions

### D1. What it reads: the charts, through the instrument's own reach

What an instrument reads ahead is what it would read from where she will come out (`WarpRuntime.arrivalOf`), by its
class: ADR-0184 D5's `InstrumentReach` from `SurveyInstrumentTypes.reachOf`. A planet scanner surveys the bodies in its
range of her arrival point, nearest first, and resolves from its resolving class up; a far planet scanner surveys the
bodies in its range, the whole system from CAPITAL, and the systems one or two lanes out at SUPERCAPITAL and
STRATEGIC; a solar system scanner surveys the stars at the ends of the destination's lanes from CAPITAL and the systems
one or two lanes out above that. Lanes are followed only where her own charts hold them.

Each item is raised in her own chart knowledge through the same `raiseIfNew` her charts use, with its ancestors
charted (`NavigationSurvey.planAhead` and `learn`). Only a level that rises is a find. No chart level discloses a
`hidden` feature (`NavFeature.disclosedAt`), so none is ever shown. Nothing reads a space object, a ship, a station's
state or a coordinate, so no survey log row (a space object reading) is ever written from the corridor; the corridor
stays blind to everything else.

### D2. How long it takes: the lane is the clock

Each kind of charting instrument keeps its own track: how far along the lane she has travelled while that kind worked,
led by its best working class. A class has read everything it can once it has travelled its share of the trip:

| Class | Share of the trip |
|---|---|
| Light | 90% |
| Standard | 75% |
| Capital | 60% |
| Supercapital | 45% |
| Strategic | 30% |

Its plan's items are read in order: item *i* of *n* once the track passes (*i* + 1) / *n* of its share. So a trip twice
as long takes twice as long, and a better class finishes sooner. The distance comes from `WarpMachine.reachedAt` (the
warp's own pure function of the journal's start tick), so a restart, a skipped pass or a ship left for a later pass
loses nothing: her survey advances by how far she has travelled since it last looked. An instrument that is unpowered,
damaged or missing for part of the trip does not count that part. When a better class takes over a kind, it starts from
that kind's track so far.

### D3. Which survey: named by lane and end

A ship holds one survey, named by her lane and its end system (`WarpSurvey`). A RESUME down the same lane goes on from
its progress, and so does a later trip down the same lane to the same end, from where she is then; a RETURN or a warp
anywhere else starts a new one, and the old finds stay. It stays after an arrival, a drop-out
or an abort, so a ship that drops out keeps what she had, and her crew see it held (`underway` false, no instrument
reading).

### D4. Saved with the survey log

`SpaceSurveyLog` keeps each ship's finds (`ChartFind`: destination, level, instrument, class, server tick, lane, end
system; 256 a ship and 32,768 in all, refused and counted past them, never evicting) and her survey (one a ship).
`space-survey.dat` is `VCSL` schema 2: the rows, then the finds, then the surveys; schema 1 is still read. A retired
ship's finds and survey go with her.

Her chart knowledge is saved by the navigation store and the survey by the survey store, on their own cadences. A crash
between the two cannot leave her charts behind her progress for long. If the survey was saved and the charts were not,
the next pass reads the same items again: their levels rise again, and the find is logged a second time. If the charts
were saved and the survey was not, the items are known already, so nothing is logged twice. No warp state is written
by any of this, so ADR-0171's recovery keeps every guarantee: no ship is lost or doubled.

### D5. The pass

`WarpSurveyPass` (domain) runs once a second, right after the space-object survey. It steps up to 64 ships in transit
with a leg (`TRANSIT` only), going on from the last ship it stepped. It reads the warp through two read-only answers,
the ships the warp holds and where one in transit is (lane, end system, arrival point, permille reached), and her
instruments through `SpaceSurveyService.chartingGrades` (ADR-0184's `working`: in service, healthy enough, served).
It does nothing while scanning in space or the survey from afar (`sensors.survey_from_afar`) is off. Each find is
logged on `voidcraft/survey` as `WARP-SURVEY found <key> <LEVEL> toward <system> by the <instrument> (<CLASS>) at
tick <n>`.

### D6. What the crew are shown

`SurveyReport` carries an `Ahead`: her survey's lane and end, each instrument's class and progress, and her finds
newest first, with what each found and when. `/voidcraftdev inspect survey` prints it, and Lumen's `survey_log`
renders the same record, so the computer shows it with no new tool. Reading what the crew's own instruments read
bypasses nobody's consent, so Lumen should have it.

`voidcraft:warp_survey` (`WarpSurveyProjection`, `WarpSurveyCodec` version 1, at most 4,976 bytes) carries the same to
each crew member aboard a ship with a survey or finds: the lane, the systems at both ends and each find as chart key
and name, each instrument's class, share and whether it reads now, and the server tick the picture was made at. Never
a coordinate. It is sent when what it shows changed, made as of that tick, so a find's age is right on the client
however long ago it was sent. A player no longer aboard such a ship is sent the empty picture once. The client holds
it in `WarpSurveyView`; drawing it is a separate job.

## Consequences

- A crew arriving from a long trip with good scanners know their destination's bodies, and sometimes what lies a lane
  or two beyond, before they come out. They know it only as charts.
- Two stores decide the state after a crash, and only a duplicate find row can come of it (D4).
- No screen draws the picture yet. `snapshots/chase/warpsurvey-wire.txt` names its classes and fields for whoever
  draws it.

## Verification

In-process only, as the request allows: `WarpDestinationSurveyTest` (the class tables, charts only, never hidden, time
by class, a pause, drop-out and resume, a new destination), `WarpSurveyPassTest` (time in proportion to the trip and the
class, read from a warp's transit; drop-out and resume; nothing working; the cap), `SpaceSurveyServiceTest`
(`chartingGrades`; the report's `Ahead`), `FileSpaceSurveyStoreTest` (schema 2 round trip, schema 1 still read, a corrupt
find set aside), `SurveyReportTest`, `LumenSurveyReadTest`, `WarpSurveyCodecTest`, `WarpSurveyViewTest` and
`WarpSurveyRuntimeTest`. The last flies Sol to Alpha Centauri over the shipped charts, tells the crew, saves to
`space-survey.dat`, restarts, and goes on after a resume. No server or client was run.

## Amendment 1 (2026-12-30): a Resolution built without her scanners, and the crew told why nothing reads

A live flight (`scenario chase-quarry`, the Kestrel, a Resolution, Sol to Alpha Centauri, over a minute in warp) logged
no `WARP-SURVEY found` line and sent her crew no picture. On a headless server `inspect component` found no planet, far
planet or solar system scanner aboard her at all: `ResolutionRefit` keeps a reserved cell's planned block only when the
scenario hulls' discovery catalog (`OriginalHulls.catalog()`) knows it, and that catalog was a copy of the server's kept
by hand that never learned the survey instruments, so all four of her survey cells were hull plating. The in-process
`ScenarioHarness` kept a third copy, missing the same families. A ship a player builds was never affected: the server's
own discovery has authored the survey instruments since plan 8.4.

- `ProductionComponents` is now the server's one list of component types and discovery rules. `VoidcraftBootstrap`,
  `OriginalHulls`, `ScenarioHarness` and `BlueprintPowerGrid` all use it, so a family added to the server cannot be
  missing from a scenario hull or a test again.
- A crew whose scanners read nothing in warp used to be sent nothing, so they could not tell an unpowered scanner from
  none. `WarpSurveyProjection` now carries a `SurveyAheadStatus` (`READING`, `READ_ALL`, `NO_SCANNER`, `UNPOWERED`,
  `DAMAGED`, `DESTROYED`, `IDLE`), `WarpSurveyCodec` version 2. Everyone aboard a ship in transit with a leg is sent a
  picture even when she holds no survey. When none of her charting scanners works, it gives the reason nearest to
  working (`SpaceSurveyService.chartingBlindness`: unpowered before damaged before destroyed), as
  `WarpScanProjection.Status` does for the warp scanner. Each change is logged as
  `WARP-SURVEY status ship=<ship> <STATUS> (was <STATUS>) at tick <n>`.
  `snapshots/chase/surveyfix-wire.txt` names the fields for whoever draws them.

Verified in process by `ResolutionSurveyInstrumentsTest` (all five versions: the blocks are built, discovered, intact
and served), `ResolutionPowerTest`, `SpaceSurveyServiceTest.chartingBlindness`, `WarpSurveyPassTest`,
`WarpSurveyRuntimeTest.crewToldWhyNothingReads` and `WarpSurveyCodecTest.whyNothingReads`.

Verified live on 2026-12-31 on a headless dedicated server (`scenario chase-quarry cast`, two listening client
stand-ins, `snapshots/chase/evidence/surveyfix-after2/`). `inspect component` found one planet, far planet and solar
system scanner aboard the Kestrel, and `inspect survey` read Centauri ahead at 18%, 24% and 24%, then done. The log
showed `WARP-SURVEY status ship=ship#1 READING (was IDLE)`, then `found voidcraft:centauri/tessaly` and `found
voidcraft:centauri/tessaly/orbit/low` by her planet scanner, then `READ_ALL` and, on arrival, `IDLE`; the chase
COMPLETED. Her crew were sent version 2 pictures, status `READING` and `READ_ALL` with zero, one and then two finds,
then `IDLE`. The quarry's crew, whose ship has no charting scanner, were sent `NO_SCANNER` and then `IDLE`.
