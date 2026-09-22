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
  `ConsoleState.NORMAL`, whose colour is the same as `FRIENDLY`'s. Nothing the client holds says which
  bucket means which side, so no contact is ever drawn in the friendly or hostile colour, in either
  palette.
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
- **Zero contacts.** The plot is still drawn, and the legend says `No contacts held`. An empty sky is an
  answer too.

The legend lists at most sixteen lines, heading included. Locked contacts come first, then live,
fading, stale and lost contacts, each group in the report's order. With text alternatives on, each
contact takes two lines. Contacts that do not fit are counted on one `+N more` line; the Science console
lists every contact in full. Each line is cut to 300 scaled pixels with an ellipsis. Beside the plot,
that makes the panel 418 pixels wide, which fits a 1280×720 window at GUI scale 3.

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

## Jamming

`InterferenceBand` is the seat's own suite's self-observation. It names no emitter, no bearing, no
range and no count of sources. So the plot **cannot** draw a jammed sector. It degrades the whole
picture evenly instead, which is honest. The overlay is a function of the band alone:
`ContactPlot.Jamming.of(band)`. Any contact the jamming suppressed is simply missing from the report,
and the overlay cannot hint at it.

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

- **`textAlternatives`** (on by default) is the text-alternative path. Each contact gets a second legend
  line that puts everything the picture shows into words:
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
- `ContactPlotPanelTest.aFrameIsBoundedAndAllocationFree` renders 256 contacts, 16 locks and severe
  jamming. It asserts the draw-call ceiling, and that 2,000 frames allocate under 64 KiB in total
  (`ThreadMXBean`).

## Not done here

| What | Why |
|---|---|
| Rotating the plot to the ship's heading | The Science report carries no heading, and the issue forbids other sources |
| Metre labels on the range rings | The range scale is server tuning the client is never sent |
| Colouring a disclosed relation as friend or foe | Nothing the client holds maps an IFF bucket to a side |
| A jammed *sector* | `InterferenceBand` carries no direction, by design |
| Every disclosed fact (size, motion, shields…) on the HUD | The old corner line printed them all. The plot shows position, identification, depth, freshness and confidence; the Science console (`ScienceConsoleScreen`) still lists every fact, and the Tactical console lists the designated target's |
| Embedding the plot in the Tactical or Science console | Their layouts belong to #162 and #135. The plot is a self-contained panel (`ContactPlotPanel.render` on any `Surface`) that either can place |
