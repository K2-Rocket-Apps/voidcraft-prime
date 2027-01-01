# ADR-0186: Warp scanners, wakes and INTERCEPT

- Status: Proposed (the owner's 2026-12-28 warp request, PR B of the chase logic plan). Amended 2026-12-30: D10
  (factors) and D11 (the star map's warp layer).
- Date: 2026-12-29.
- Amends [ADR-0171](0171-warp-drive-state-machine-transit-and-hazards.md) (Amendment 11 points here). Builds on
  [ADR-0185](0185-warp-drives-factors-and-cores.md)'s drives, factors and cores,
  [ADR-0174](0174-supercapital-and-strategic-component-classes.md)'s five classes and
  [ADR-0148](0148-hull-polarization-breach-fields-and-cloaking.md)'s stealth. Keeps the Ship API boundary (ADR-0002
  D1): nothing here names a Valkyrien Skies type outside the adapter.

## Context

A crew could not tell that another ship was about to go to warp, or where she went. The search and survey arrays
reach 1.2 and 3.2 km, a forming warp field said nothing to any sensor, and nothing marked where a ship left or came
out. The chase logic plan's PR B asks for a warp scanner in five classes, a `WARP_FIELD` knowledge field, wakes, a
louder forming field and an INTERCEPT order the Helm can give without typing.

The plan put the scanner's table in `model/survey/SurveyInstrumentClasses`, which exists only in #1064 (an open draft
by somebody else, still moving). This PR stands without #1064: the table is `model/warp/WarpScannerClasses`, and
`inspect sensors` and `sensors_long_range` stay #1064's.

## Decisions

### D1. Five classes

`voidcraft:warp_scanner` (standard), `_light`, `_capital`, `_supercapital` and `_strategic`; component type and
capability `voidcraft:sensor/warp_scanner` (`WarpScannerTypes`).

| Class | Light | Standard | Capital | Supercapital | Strategic |
|---|---|---|---|---|---|
| Range (Warp, Transwarp) | 5 km | 10 km | 15 km | 30 km | 60 km |
| Draw | 120 W | 120 W | 120 W | 480 W | 1,200 W |
| Health | the class's own (60 to 1,500) | | | | |
| Reads | that a field forms | + its band, how full, spinning up | + coils, lane, its end, drive, set and top factor | + wakes | + exact time to arrival |

A Riptide field is read at half range, and its wake lives a quarter as long. The draw is a sensor array's figure for
the class (`SensorArrayTuning.powerPermille`), a continuous load every power solve names
(`PowerAllocationSystem`). A ship reads by her largest scanner that is not blind; between equals, the lowest key.

### D2. Blind, worst cause first

`DESTROYED`, `DAMAGED` (below half health, or knocked out), `UNPOWERED` (the last solve did not serve it), `HOT` (her
own coils over their heat limit drown out any other field). The crew's picture carries the worst cause of her largest
scanner when none reads.

### D3. `WARP_FIELD` and its own channel

`KnowledgeField.WARP_FIELD` is appended, and `DisclosureMatrix` has a gate row for it: a crew is disclosed a warp field
only through a scanner, never through a contact. The picture is not a `ContactProjection` and does not ride the science
feed; it is `voidcraft:warp_scan` (`WarpScanCodec`, version 1), because the arrays' contacts end kilometres short of
any scanner's range. The server reduces every field to what the observer's class may read
(`WarpScan`, `WarpScanService`). Each crew is sent a picture of per-ship handles (no ship label, no key, no route:
system names only, and only at capital and up), bearing and elevation in whole degrees, range to 100 m. It is
sent once a second and only when it changed, and a player no longer aboard a scanning ship is sent the empty
picture once. What a player was last sent is forgotten when they leave and when they join, because their client clears
its picture on joining, so one who relogs between two scans is sent it again. (A dimension change needs nothing: the
client keeps its picture through one, and a scan while they are away sends the empty one.) A handle is given once for
as long as the server runs, from one count for every reading ship: a ship's handles are let go when she does not read
for a pass, and a crew member can move to another ship, while their client still holds the handle they chose. Every
active ship in space with a scanner reads, crewed or not, so a server seat can act on her picture.

### D4. Stealth

A ship whose stealth hides her from a crew is not in their picture, and neither is her wake: the bytes sent are the
same as if she were not there (`WarpScanServiceTest.aCloakedShipsWakeIsNotSentToThoseSheIsHiddenFrom`). A ship that
cloaks after her spin-up began is sent, to every watcher she is now hidden from and who is not aboard, the spin-up's
`CANCEL`, and they are not told her `DEPART`; their client runs the bubble back as it does for a cancelled warp.

### D5. Wakes

A ship leaves a `DEPARTED` wake where she went to warp and an `ARRIVED` wake where she came out (`WarpWakes`). A
supercapital scanner reads both and names the system at the other end; strategic reads them twice as long (15 and
30 minutes; Riptide a quarter). The server keeps at most 256, 32 a system, the oldest evicted first. A ship never
reads her own. Wakes are not saved: a restart forgets them, which costs a chase at most half an hour of trail and keeps
`warp.dat` unchanged.

### D6. A forming field is loud

`EmissionProfile` gains `warpFieldPermille`, weighted 400 by default (`EmissionTuning`): a charging field adds to her
signature in proportion to how full it is, and a spin-up counts as full, so every sensor hears a ship about to go.

### D7. INTERCEPT

`voidcraft:nav.intercept` (`InterceptPayload(handle)`, NAVIGATION, from the Helm or the Captain) aims her at the end of
the lane of a field her scanner reads now. Its refusals, in order: recovering is `UNAVAILABLE`, a warp in hand `BUSY`,
a handle no longer read `NO_WARP_READING`, a lane her class does not read `LANE_NOT_READ`, a lane that ends where she
is `ALREADY_THERE`, no charted route there `NO_INTERCEPT_ROUTE`. Otherwise the server plans and confirms the fastest
route there and arms the drive by the ordinary `ARM`, so every core, factor, power, group and drive rule still decides.
It is never refused for being late. The answer, kept in the crew's picture for a minute, gives both arrivals and the
margin: hers is the earliest she could make (her coils' top factor over what is left of her lane; exact only at
strategic), and ours is what our drive takes going now at full power: our coils' rated draw, not what our plant will
serve them, which is not known before they draw (the answer says "at full power"). It counts every warp of the route,
by the functions the drive flies them with: the first from the field as it stands, each later one from an empty field
(every ENGAGE spends it), each with ARM's checking tick, its spin-up and its transit at our factor. Between two warps
a ship drops out at speed and must be slowed before a field will charge, her coils cool, and her crew arm, confirm and
engage again: nothing can time that, so the answer counts each leg but the armed one as a stop
(`WarpScanProjection.Intercept.stops`, at most 255). With no stop the margin is as sure as her time is. With any, our
time is only the soonest we could arrive and no lead is claimed; only when her time was read exactly and we arrive
after her even so is the margin sure, and then we are at least that much later. There is no per-row preview: it is
worked out when the order is given. `/warp intercept <handle>`, `/voidcraftdev warp <ship> intercept <handle>`, and
Lumen's `warp_order` with `order: "intercept"` and its `handle` give the same order; Lumen reads the picture through
`ship_system_status` (`scanner`).

### D8. Ten ships carry one

Every Endeavour carries one at `(0, 4, 23)` in place of a nose plating cell, open to space above, on the nose spine
conduit; standard, as her arrays are, though her coils are light, so Endeavour 2 to 5 carry capital, standard,
supercapital and strategic. Every Resolution carries one at the bow cell `(0, 9, 24)` her design reserved, in her
version's class. No hull block is added, moved or lost (`WarpScannerFittingTest`).

### D9. The block shows the scan

The block has a horizontal `facing` and a `phase` of `idle`, `reading` or `blind`, written by the server once a scan
(`WarpScannerProjection`, sharing the cores' bounded writer `BlockPhaseProjection`): blind for any cause, reading for the
one she reads by while her picture holds a field, idle otherwise. Its models are placeholders (the search array's of
the same class) until its look is designed. No sound was added.

### D10. How fast her warp can go (amended 2026-12-30)

The master plan's section 7, item 1 ("how full it is, how fast it can go and where it is pointed"). A forming field's
reading carries the factor she has set and her top factor (her coils' class, ADR-0185), and a capital scanner and up
reads both with her coils' class; a standard or light scanner is not sent the bytes (`WarpScan.Field`, zero when not
read). `WarpScanProjection.Row` carries `warpFactor` and `topWarpFactor` (`voidcraft:warp_scan`, `WarpScanCodec`
version 3), and the chase page's row carries her top beside her set factor (`WarpChaseProjection.Row.topFactor`,
`voidcraft:warp_chase`, `WarpChaseCodec` version 2), so SLIPSTREAM's sum shows for a field before she goes: `NOT_FASTER`
when the chaser's factor is no higher, else `NOT_GONE_YET` (the catch is reckoned in her lane once she is in it).
Lumen's scanner read and `inspect` show both.

### D11. The warp layer on the star map

The master plan's section 8, last row, and B10's PLAN layer. The star map's view (`NavMapView.warp`,
`voidcraft:nav_map`, `NavMapCodec` version 3) carries up to 32 `MapWarpTrace`s: a forming field, or a wake's departure
or arrival end, placed on the lane its scanner reading gives, with its age in ticks (at most 30 minutes) and the grade
of the scanner that read it, and the drive kind when read. They are made only from what this ship's own scanner may
already disclose (`WarpScanService.traces`: its named reads and live wakes, placed from the rounded bearing, elevation
and range, never a ship her stealth hides from anyone), so the layer adds no knowledge: no ship label, no route, no
order. In a system frame a trace is drawn only when the ship is in that system; in the galaxy frame an arriving trace
lies at its lane's far end. The client's `NavWarpLayer` turns them into marks with a freshness (fading to 0.3); the
survey instruments' layers are Issue #1064's.

## Consequences

- The client holds the picture (`WarpScanView`) and the star map's warp layer (`NavWarpLayer`) but no screen draws
  either yet; that, the INTERCEPT key and the block's look are design work.
- `/voidcraftdev warp <ship> scan` and `inspect` print the picture and each fitted scanner's cell, class and phase.

## Evidence

- Unit: `WarpScannerClassesTest`, `WarpScannerTypesTest`, `DisclosureMatrixTest`, `WarpScanTest`, `WarpScanCodecTest`,
  `WarpScanServiceTest`, `WarpWakesTest`, `EmissionMathTest`, `WarpFieldEmissionTest`, `WarpInterceptTest`,
  `InterceptCommandTest`, `WarpInterceptRouteTest`, `WarpEventAudienceTest`, `WarpScannerFittingTest`,
  `WarpScannerProjectionTest`,
  `WarpPowerBudgetTest`, `WarpInspectionScanTest`, `LumenWarpScannerManualTest`, `LumenSystemToolsTest`,
  `WarpChaseCodecTest`, `WarpChasePageTest` (D10), `NavMapCodecTest`, `DefaultChartsTest`, `NavWarpLayerTest` (D11).
