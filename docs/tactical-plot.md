# The tactical plot

Issue #164 replaced the Science HUD's flat text lines about contacts with a **tactical plot**: a picture
of every contact a seat holds, centred on the seat's own ship. It shows *what the crew knows*, not
*what is there*. Every mark on it is something the seat's own Science report disclosed.

![The plot with contacts at mixed confidence](../verification/issue-164-tactical-plot/mixed-confidence.png)

*Drawn by the real `ContactPlotPanel` and `LockIndicator` in a development client under Xvfb, from a
synthetic report. See [`verification/issue-164-tactical-plot/`](../verification/issue-164-tactical-plot/)
for every state and what the captures do and do not prove.*

## What the crew sees

The plot is a disc with the seat's own ship at the centre, and a legend to its right.

- **North is up.** `N`, `E`, `S` and `W` mark the edges, and two dotted axes cross the centre. The
  disclosed `BEARING` is a compass bearing from the observer (`SensorGeometry.bearingDegrees`: clockwise
  from north, where north is −Z and east is +X). The report does not carry the ship's heading, so the plot
  cannot turn to it without reading another data source, which the issue forbids.
- **Rings are range bands.** The four rings split the plot's radius into quarters. A contact's
  `RANGE_BAND` bucket *i* of *n* covers `[i/n, (i+1)/n]` of the radius. The rings have no metre labels,
  because the range scale is server tuning that the client is never sent.
- **A contact is a region, not a dot.** Its bearing sector and range band cross to make a wedge. The
  wedge is stippled with small squares and outlined along its edges. It is exactly as wide as the
  disclosed buckets. When the seat's fix is loose (the report's `uncertaintyBand`), the wedge is widened
  by up to half its own width on each side. A basic detection is a whole quadrant (four bearing buckets).
  A classified contact is a 22.5° sector (sixteen buckets).
- **Nothing is drawn at a point inside the region.** The contact's label hangs on the wedge's outer edge,
  at the middle of its sector. If the label would run into the legend, it turns inward. A mark at the
  wedge's centre would claim a position finer than the one disclosed.
- **The outermost range band is open.** The server clamps range to its scale before bucketing, so the
  last band means "at least this far". Its wedge has no outer edge, ticks point outward past the rim, and
  its text reads `rng 16/16+`.
- **Freshness.** Colour and wording come from the contact's own lifecycle state, which the server
  decides. The server's own javadoc says a stale marker "is authoritative rather than a rendering guess".
  `TRACKED`/`ACQUIRING` read `live`, `DEGRADED` reads `fading`, and `STALE` reads `STALE` in the stale
  colour. A `LOST` contact is listed but not plotted, because the server no longer plots it. Separately,
  `ageTicks` fades the whole mark, from full strength when fresh to 35 % at 15 s, where the default decay
  policy loses a track. So two stale contacts of different ages still look different.
- **Identification.** A contact whose `IFF_RELATION` was not disclosed is labelled `7?`, listed as
  `unidentified`, and drawn in the unknown-affiliation colour. A disclosed relation is shown as the bucket
  it is (`IFF 3/4`) and drawn in `ConsolePalette.TEXT_INFO`. It is deliberately not drawn in
  `ConsoleState.NORMAL`, whose colour is the same as `FRIENDLY`'s. When this plot was built nothing
  the client held said which bucket meant which side, so no contact is drawn in the friendly or hostile
  colour here, in either palette. Issue #216 has since named the buckets (`IffRelation`: hostile,
  suspect, neutral, friendly, in bucket order) for the [conformal overlay](tactical-overlay.md), which
  does colour by side; the plot still shows the bucket number. Issue #224 gave the field its first
  server producer ([ADR-0053](decisions/0053-iff-relation-from-observed-conduct-and-fire-control-lead.md)),
  so a classified contact now carries a real bucket on both surfaces.
- **Confidence** is the last number on every legend row (`85%`), as well as being what widens the wedge.
- **Classification and scan progress.** Each legend row reads `basic → classified 45%`: the tier held,
  the next tier this seat's own arrays can reach, and how far the scan has got. At the suite's deepest
  tier the row reads `classified max`, so the operator knows another scan buys nothing. If the report
  carried no progress for a contact, the row reads `basic, next UNKNOWN` rather than guessing either way.
- **Locks.** A locked contact's label anchor is ringed by the lock component's own ring
  (`LockIndicator.renderRing`). That is the same ring, fill, colour and pulse as the lock rows drawn under
  the plot (`LockIndicator.render`). Both read the one `ScienceClientState.locks()` tracker, so the plot
  and the rows cannot disagree.
- **Jamming.** When the suite reports an `InterferenceBand` above `NONE`, noise speckles are scattered
  over the whole disc: 24, 64 or 128 of them for light, moderate or severe. The legend adds
  `Jamming severe — whole picture degraded, source unknown`. See [Jamming](#jamming).
- **Zero contacts.** In the Tactical console's plot view, an empty report is drawn as an empty sky whose
  legend says `No contacts held`. The corner HUD draws nothing for one (see "When the HUD shows nothing"
  below).

**The legend.** Each contact gets up to three lines:

1. **The row:** label, identity, scan depth and progress, freshness, and confidence.
2. **The facts lines:** every other field the report disclosed about it, each worded and shown at the
   resolution disclosed, wrapping across lines at the legend's width.
   - Examples are `size 2/4 · moving · shields · hull 12/16`, a banded position as `pos (…) cm` and
     velocity as `vel (…) cm/s` (the units the wire carries), and deeper scans' `freq`, `subsystem`,
     `crew` and so on.
   - The fields the plot already draws (presence, bearing, range and relation) are not repeated.
   - Nothing is converted or interpreted.
   - A contact's facts wrap to at most four lines; past that the last line ends in `…`. A deep analysis
     can disclose dozens of entries, and the Science console lists every one.
3. **The text-alternative line**, when that setting is on (see [Accessibility](#accessibility)).

Order: locked contacts come first, then live, fading, stale and lost contacts, each group in the
report's order.

**Pages.** One page is at most sixteen lines, heading included.

- **Splitting:** when the contacts do not fit, the legend splits into pages and a page line reads
  `Page 2/5 — ] for next`.
- **The key:** `]` is the *Next tactical plot page* key, which rebinds in Controls, and the line always
  shows the current binding. It works in the Tactical console too: the game does not fire key mappings
  while a screen is open, so the console answers the key itself.
- **Reset:** the page returns to the first on disconnect.
- **Coverage:** every contact is on a page, so its row and its words are always reachable.

**Labels.** Only the contacts on the page being read carry their label on the plot itself. A label
always matches a line beside it, and a crowded sky is not buried in names.

**Width.** Each line is cut to 300 scaled pixels with an ellipsis. Beside the plot, that makes the panel
418 pixels wide, which fits a 1280×720 window at GUI scale 3.

**The corner HUD now draws the holographic console's holotank, small, in the plot's square** (Issue #505,
ADR-0135 Amendment 3 B8, `HudHoloTank`), with the plot's legend beside it as below. The tank places every positioned
contact and fans a bearing-only one to the rim; a contact with only a range, or a band of range on a bearing, keeps
its words in the legend but has no place in a tank. North and the plane's scale are marked on it. The flat plot
described here is still the classic Tactical console's plot view.

**The corner HUD is compact by default** ([ADR-0094](decisions/0094-a-compact-combat-hud.md)). Everything above
is the Tactical console's plot view, which always draws in full. Over the bridge, where the crew have to see
past it, the HUD draws less:

- **Density.** The **Combat HUD** key (H by default, rebindable in Controls) cycles three settings, and the
  game says which one it chose:
  - **COMPACT** (the default): the plot, and one line for each of the first four contacts in legend order,
    `#1 HOSTILE  rng 3/16  no lock`, then `+N more`. There are no fact lines, no text-alternative line and no
    page line, and the point-defense readout is left to the Tactical console. Only the four listed contacts
    are labelled on the plot.
  - **FULL**: the whole legend described above, paged.
  - **OFF**: no contact picture. Alerts still show.
- **Scale.** Above GUI scale 2, the HUD, the alert panel and the shield-impact line are drawn at the size
  they have at GUI scale 2. At GUI scale 4 they take a quarter of the area.
- **Chat.** A scenario records an alert being raised or cleared in its own record (`scenario status`) and in
  the server log, not in the player's chat. The alert panel already shows it, and the chat was burying the
  view with one line a second.

**When the HUD shows nothing.** The corner HUD draws no plot for a *vacant* report: no contact, no
scan, no solution, no lock, no interference and no point-defense readout
(`ScienceHudPresentation.vacant`).

- **Standing up:** that is what the server sends a seat when it stands up. `ScienceReplicationHook.VACANT`
  goes once to each observer that `ScienceReportCadence.retain` reports as retired; the seam is
  `ScienceReplicationHook.notifyRetired`, and `ScienceReplicationHookTest` covers it. So a crew member who
  leaves the station stops seeing the picture they had when they stood.
- **No new field:** it is one empty report on the existing channel.
- **The trade-off:** a seated observer holding nothing gets exactly the same report, and the client
  cannot tell the two apart without a new field. The HUD therefore shows nothing for both. The Tactical
  console's plot view shows the empty sky instead, because a player looking at it is seated.

## The Tactical console's plot view

The Tactical console's view selector on its designation row steps Sections → Plot → Banks → Tractor
([ADR-0071](decisions/0071-phaser-arrays-weapon-banks-and-own-hull-interlock.md),
[ADR-0073](decisions/0073-tractor-beam-presentation.md) D6); on **Plot** it swaps
the section boxes for the same plot (`TacticalPlotView`, drawing the same `ContactPlotPanel` from the same report and lock
tracker), over `TacticalConsolePanel.plotRegion()`.

- **Covers every section.** The view is opaque, so no section shows through.
- **Keeps the controls.** The title, the alert band, the designation buttons and the command bar stay
  where they are and keep working. The plot's content ends above every one of them.
- **Buttons.** The shield overcharge buttons sit in a section the view covers, so they are hidden while
  it is open. The selector, reading **Banks**, moves on to the Banks page, and from there
  **Sections** goes back. **Page** turns the legend like the key does, and appears
  only when the legend has more than one page.
- **Nothing sent.** Opening the view or paging it sends nothing to the server.
- **Empty report.** Unlike the HUD, the view draws a vacant report as an empty sky reading
  `No contacts held`, because whoever is looking at it is seated at the console.
- **Radar.** The Plot page's **Radar** key draws the same report on a flat radar disc instead, her heading up, and
  **2D plot** turns back ([`tactical-console.md`](tactical-console.md), "Plot page: 2D plot or radar"). The 2D plot
  stays the default and the accessible view. The two do not place contacts the same way: the 2D plot is north up and
  the radar heading up, and the radar puts a contact with a disclosed estimated position at that position, where the plot
  draws its bearing sector and range band. The radar draws a contact with a bearing but no position as a strobe on
  its rim, and leaves out a contact with a range band but no bearing, which the plot does draw; it still counts in
  the radar's contact rows.

![The Tactical console with its plot view open](../verification/issue-164-tactical-plot/console-plot.png)

## Where every value comes from

The plot reads **one** `ScienceProjection` (`voidcraft:science_report`) and nothing else. It reads no
world state, no player position, and no ship transform, and it never reads server objects, even on an
integrated server. `ContactPlotPresentation.plotOf` is the only derivation.

| Shown | From |
|---|---|
| Wedge bearing edges | contact field `BEARING` (bucket), else the whole circle |
| Wedge range edges | contact field `RANGE_BAND` (bucket), else every band |
| Plotted at all | `ContactState.plotted()` and at least one of the two fields above |
| Widening, `fix` word | `progress[token].uncertaintyBand` / `uncertaintyBandCount`. With no progress entry, the same pure `ScanProgressProjection.uncertaintyBandOf(tier, confidence)` the server uses |
| Freshness word and colour | contact `state` |
| Fade | contact `ageTicks` |
| `conf` | contact `confidence` |
| Identification | contact field `IFF_RELATION` (bucket), else unidentified |
| Tier → next tier, progress | contact `tier`, `progress[token].deepestReachable`, `progressPermille`; unknown when the report has no progress entry for the contact |
| Lock ring, `lock` word | `locks[contact == token]`, through the shared `LockTracker` |
| Noise and jamming line | report `interference` |

No new wire field was added. The display uses an existing channel, so per-observer bandwidth under
ADR-0003 is unchanged: the delta is zero bytes.

## Decoys

**No client code path can tell a decoy from a real contact.** Checked by inspection and by test:

- A decoy reaches the client through `DecoyContactMerge` as an ordinary contact under an ordinary
  per-observer token (ADR-0041). What makes it a decoy is a `ShipKey` in the reserved band, and that key
  never leaves the server. `ShipKey` is not on `voidcraft-contract`'s compile classpath, so no
  projection can carry it.
- `ContactProjection` carries token, state, tier, confidence, age, provenance, grants and disclosed
  fields. `Provenance` has no "spoofed" value: a spoof reports the provenance it imitates.
- The plot decides only from those values. `ContactPlot.Contact` has no component that names a source,
  and neither the panel nor the layout branches on anything else.
- The plot also drops `Provenance` altogether. The server refuses to share a decoy between crews or
  allies (ADR-0041 D1), so a `CREW_SHARED` or `ALLY_SHARED` contact is always real. Drawing provenance
  would give the crew a way to rule some contacts out as decoys, so the plot doesn't.
- `ContactPlotDecoyTest` proves this four ways:
  - A decoy and a ship with equal disclosed values decide equal plot entries, at every tier, state and
    provenance.
  - Encoded and decoded through the real codec, the two still differ only by their token.
  - No record component or provenance value reads like a way to tell them apart.
  - No client source file names `DecoyIdentity`, `DecoyContactMerge`, `DecoyLauncher`,
    `SpoofProjectionStore`, `isDecoy`, `ShipKey` or anything in `dev.voidcraft.domain`.
- `ContactPlotPanelTest.aDecoyIsDrawnExactlyAsAShip` compares every fill, every word and every lock ring
  the panel draws for a ship and for its decoy, and they are identical.

### Through the real server pipeline

`ContactPlotPipelineTest` (in `voidcraft-bootstrap`) starts from installed hardware, not from a
hand-written report:

- **Hardware:** a survey array on the observer's hull, with a decoy launcher or a jammer array on the
  other ship.
- **Production order:** each tick runs the production systems in `VoidcraftBootstrap.endTick`'s order.
- **Reports:** each report goes through `ScienceReplicationHook.reportOf` and the real codec before it
  reaches `plotOf`.
- **Scripted part:** only the Valkyrien Skies ship directory, behind the production `SensorWorldView`
  interface.

The test launches a decoy and puts a real hull exactly where the decoy appears. The client can't tell
them apart, but the server-side decoy code gives it slightly different data:

- **Before classification:** the two plot entries are identical in every field but the token.
- **Position:** once both are classified, the disclosed position can differ by up to half the sweep's
  uncertainty plus one grid step, which is often several steps. The sweep snaps a real hull's estimate to
  a range- and confidence-dependent grid, and a decoy's estimate is not snapped.
- **Early classification:** a decoy can classify one sweep earlier than a hull.
- **Motion (from code review, not this stationary scene):** a decoy keeps the launcher's believed
  velocity and motion state while its position never moves. With `pos` and `vel` side by side on the
  facts line, that can be seen by eye.

The test pins both as bounds. They are server-side behaviour, outside this issue's scope ("no change to
… decoys, or EWAR"), and are filed as **#220**, whose fix tightens those bounds to full equality. The
client has no code path that reads them as a decoy. But a client that recorded positions over time
could, and that is exactly what #220 exists to remove.

## Jamming

`InterferenceBand` is the seat's own suite's self-observation. It names no emitter, no bearing, no
range and no count of sources. So the plot **cannot** draw a jammed sector. It degrades the whole
picture evenly instead, which is honest. The overlay is a function of the band alone:
`ContactPlot.Jamming.of(band)`. If the server ever drops a contact from the report, the overlay
cannot hint at it.

In the real system, jamming never removes a contact. `ContactPlotPipelineTest` proves this through the
production pipeline:

- **How jamming acts:** barrage jamming caps depth and confidence and suppresses no field, and
  `SpoofEffect` refuses a tier cap of `NONE`.
- **Jammed versus not jammed:** in the jammed run, the jammed contact is held shallower, less
  confidently and with a wider uncertainty band than in the unjammed run. Its plot overlay is exactly
  `Jamming.of(band)`, with the band the published interference field measured.
- **Never removed:** the contact stays on the plot on every tick of both runs.

`ContactPlotJammingTest` proves the following:

- Reports with different contacts get the same overlay.
- A jammed report that hid a ship draws the same picture as one that hid nothing.
- Jamming changes nothing about a contact the report still carries.
- The speckles fall evenly across eight sectors. Over 64 frames, each sector's share is between 10 % and
  15 %.

The server has already applied everything that jamming does to depth, confidence and locks.

## Unknown stays unknown

A field the seat's scan tier does not disclose is never given a value:

- a missing bearing spans the whole circle;
- a missing range spans every band;
- a missing relation is `unidentified`.

With text alternatives on, the detail line says `UNKNOWN` or `no position`.
`ContactPlotDisclosureTest` checks each field the plot reads. At every tier where `DisclosureMatrix`
withholds the field, it builds the richest projection that tier may legally carry, and asserts the plot
shows the field as unknown.

## Accessibility

- **`textAlternatives`** (on by default) is the text-alternative path. Each contact gets one more legend
  line that puts everything the picture shows into words. The legend pages, so this holds for every
  contact, not just the first few:
  `brg 90°–113°  rng 10/16  fix close  lock locked`, or `no position  fix vague  no lock`. Sector edges are
  rounded outward, so the words never state a narrower sector than the one disclosed.
  Every non-normal row and the jamming line carry their state's cue (`~` stale, `?` unidentified, `!`/`!!`
  jamming), so no state is carried by colour alone.
- **`colorSafePalette`** reaches every colour on the plot, because every colour goes through
  `ConsolePalette.stateArgb`.
- **`motionReduced` and `flashReduced`** hold the jamming speckles still, where they would otherwise
  re-scatter two and a half times a second. They also reach the lock ring through `LockMotion`, as they
  always have.

## Cost

- The plot is re-derived only when a new report object arrives. The legend's text is rebuilt only when
  the plot, a lock readout, or the text-alternatives setting changes (`ContactPlotPanel.prepare`).
- `ContactPlotPanel.render` is O(contacts). Each contact costs at most 10 × 4 stipples, an outline of at
  most 34 points, and 12 open-band tick pixels. On top of that come a fixed grid, at most 128 speckles,
  and one ring per lock (at most 16). The total is bounded by `ContactPayloadCodec.MAXIMUM_CONTACTS`.
- `ScienceHud` draws the plot inside `GuiGraphics.drawManaged`. Outside a managed draw, every fill and
  every string flushes the GUI buffer on its own, and at the contact ceiling that would be thousands of
  draw calls per frame.
- **The HUD's plot path allocates nothing per frame.** `ScienceHud` keeps one `ContactPlotSurface` and
  rebinds it to each frame's `GuiGraphics`, and its managed draw is one pre-built `Runnable`.
- **Draw-call ceiling:** `ContactPlotPanelTest.aFrameIsBoundedAndAllocationFree` renders 256 contacts, 16
  locks and severe jamming. It asserts the ceiling, and that the text calls stay under two legend pages'
  worth.
- **Allocation:** in the same test, 2,000 frames of the panel's own code allocate under 64 KiB in total
  (`ThreadMXBean`).

### Measured in a real client

The harness in `verification/issue-164-tactical-plot/` (state `benchmark`) times the same ceiling frame in
a real development client. Setup: 256 contacts, 16 locks, severe jamming, and 200 frames each way. Host:
a 4-core Intel Xeon at 2.80 GHz with software OpenGL (llvmpipe) under Xvfb, 1280×720 at GUI scale 2.

| | p50 | p95 |
|---|---|---|
| Not managed: one flush per fill and string | 52.6 ms | 71.3 ms |
| Managed, as `ScienceHud` draws it | **6.6 ms** | **11.0 ms** |

- **Allocation:** a managed frame allocates 97.8 KB on the render thread. That is Minecraft's own text
  and buffer path; the plot's own code allocates nothing (the unit test above).
- **Before labels were limited:** labelling every contact instead of only the current page's cost
  14.1 ms p50 and 649 KB a frame.
- **These are software-renderer numbers.** They compare the two ways of drawing the frame on the same
  host. They are not a claim about frame time on a real GPU.

## Not done here

| What | Why |
|---|---|
| Rotating the plot to the ship's heading | The Science report carries no heading, and the issue forbids other sources |
| Metre labels on the range rings | The range scale is server tuning the client is never sent |
| Colouring a disclosed relation as friend or foe | Nothing the client held mapped an IFF bucket to a side when the plot was built. Issue #216's `IffRelation` now does ([ADR-0052](decisions/0052-conformal-tactical-overlay-and-iff-bucket-meaning.md)), and the conformal overlay colours by it; bringing the plot in line is a follow-up. Issue #224 made the server disclose the field ([ADR-0053](decisions/0053-iff-relation-from-observed-conduct-and-fire-control-lead.md)) |
| A jammed *sector* | `InterferenceBand` carries no direction, by design |
| Screenshots of live contacts from a running server | When these captures were made no ship could sense anything: the fixture rig installs no sensor array, and the array blocks (#133, [ADR-0054](decisions/0054-placed-sensor-arrays-and-directional-sensing.md)) came later. The server path is proved by `ContactPlotPipelineTest` instead, and the captures use synthetic reports |
| Removing the decoy tells in the server's decoy code | #220. Out of this issue's scope: "no change to … decoys, or EWAR" |
