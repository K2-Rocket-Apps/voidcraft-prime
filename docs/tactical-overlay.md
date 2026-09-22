# The conformal tactical overlay

Issue #216 puts the crew's picture **where the targets are in the view**. It is the fighter-jet HUD idea:
a box around every ship the seat believes it can see, coloured by what it believes that ship is, with a
lock ring closing on it, a range and closing-rate tag, and a lead pip showing where to aim.

Every mark says something precise about **what the seat knows**, and nothing more. The overlay reads the
seat's own Science report (`ScienceProjection`) and nothing else: no world state, no server object, even on
an integrated server. A mark is drawn at the *believed* position, sized by how well the seat believes it,
and a field the seat has not earned is never given a value.

![A designated hostile, locked, with a lead pip](../verification/issue-216-tactical-overlay/locked-hostile-pip.png)

*Drawn by the real `TacticalOverlayPanel` in a development client under Xvfb, from a synthetic report and
a synthetic view. See [`verification/issue-216-tactical-overlay/`](../verification/issue-216-tactical-overlay/)
for every state, the text audit, the timings, and what the captures do and do not prove.*

## Where it is shown

The Tactical console has a **View** button on its designation row. It hides the whole panel, stops dimming
the world behind the screen, and draws the overlay over the full window from the game's own camera.

- **Look around by dragging** with the left button. A screen frees the cursor, and closing the console
  would leave the seat, so dragging turns the player's head instead.
- **Buttons that stay live:** Next target, Release, Fire and Launch stay where the panel had them. The
  plot and point-defense buttons, and the shield presets, belong to parts of the panel the view hides.
  **Panel** goes back.
- **Nothing is sent** when the view is opened, closed or looked around in. It is a view, not a command.
- **Shared slot.** The View button shares its place with the plot view's Page button. Page appears only
  while the plot view is open, and View only while it is closed, so they are never shown together.

The overlay is built once, as an engine-agnostic model plus one renderer, so the viewscreen, the
HUD-glass window and the weapon array sight (#214's other sub-issues) each hand it their own view and
draw the same marks.

## What each mark means about knowledge

| Mark | Drawn when | What it says |
|---|---|---|
| **Bracket**: four corners | `ESTIMATED_POSITION` disclosed, and in view | *The seat believes the contact is inside this box.* The box is as large as the seat's own uncertainty, never a crisp box in the wrong place |
| Bracket drawn in **dots** | the fix is in the looser half of the uncertainty bands | *The fix is shaky.* |
| **Strobe**: two dotted lines through the view | `BEARING` disclosed, no position | *It is somewhere in this bearing sector.* There is no box, because nothing says where along the sector it is. The lines are the sector's two edges, every elevation along them |
| **Chevron** on the view's edge, **solid** | a believed position outside the view | *Turn this way.* |
| Chevron, **hollow** | a bearing only, outside the view | *Turn this way; there is only a bearing.* |
| Chevron, **doubled** | the contact is behind the eye | *It is behind you.* Dead astern points down |
| **Colour** | `IFF_RELATION` disclosed | hostile, suspect, neutral or friendly |
| **UNKNOWN** colour | `IFF_RELATION` not disclosed | *Not known.* Never neutral, which would be a claim nobody sent |
| **Lock ring** | the seat holds a lock | the lock component's own ring: it fills as the acquisition closes, is solid when locked, and is **broken** when lost |
| **Lead pip**: a diamond joined to the bracket | `ESTIMATED_VELOCITY` disclosed, a known round speed, and a known own velocity | *Aim here to hit it.* Missing any one of the three, there is no pip, never a guess |
| **Tag**: `7 HOS  RNG 4.2k  CLS +120` | always | the contact's number, its relation in words, the distance to the believed position (or the range band alone, `RNG 2/4`, when there is no position), and the closing rate when it is known |
| **Doubled corners and selection ticks**, others faded | the seat's designated target | *This is the target.* Every other mark steps back |
| **Faded**, **dashed** | an old or stale track | *This is a memory.* |
| **Noise** over the whole view | the seat's suite reports jamming | *The whole picture is degraded; the source is unknown.* |

### The bracket's size

The bracket is the sphere the seat believes the contact is in, projected into the view.

- **Radius.** It is the larger of two things. The first is the position's own disclosure grid: half its
  diagonal, so 13.9 m for a classified contact's 16 m grid. The second is the seat's uncertainty band:
  band *b* of *n* is 8 m × 16^(*b*/(*n* − 1)), so the five default bands are 8, 16, 32, 64 and 128 m.
- **Why the band, and not a metre sigma.** The band is the one `ScanProgressProjection.uncertaintyBandOf`
  derives from the disclosed tier and confidence alone. It deliberately does not grow with range, so
  sizing a bracket by it cannot leak the range the band was designed to withhold.
- **Limits.** The box is never smaller than 6 pixels across each half, so a distant contact stays
  visible, and never larger than 30 % of the view's height.

### The lead pip

The pip is the analytic intercept. With the target at **p** relative to the eye, moving at **v** relative
to the eye, and a round leaving at speed *s*, the round meets the target at the first positive *t* with
|**p** + **v**·*t*| = *s*·*t* (`LeadSolution.interceptSeconds`), and the pip is drawn at **p** + **v**·*t*.

- **Relative velocity.** The velocity is the target's minus the observer's own, because a round leaves the
  muzzle carrying the ship's motion. A view whose own velocity is unknown gets no pip and no closing rate.
- **Own velocity.** The seated view's own velocity is the eye's displacement over the last tick, through
  `VsClientShipTransforms.worldVelocityAt` when the player is aboard a ship (so a turning hull's rotation
  is included), and the player's own motion otherwise. It is the crew's own motion, which the Helm already
  shows; it says nothing about any other ship.
- **Round speed.** The round speed is the selected mount's. Selecting a mount is #211, which is still
  open, so **the Tactical view passes no round speed and draws no pip today**. The pip is hidden, not
  faked. The model, its tests and the harness captures solve it for a supplied speed.

### The tag

A tag is `<number> <relation>  <range>  <closing>`:

- **Number.** The contact's own opaque per-seat token, the same number the plot and the lock rows show.
  A designated contact's number reads `> 7`.
- **Relation.** A three-letter cue: `HOS`, `SUS`, `NEU`, `FRD` or `UNK`. This is so that a relation is
  never told by colour alone.
- **Range.** `RNG 850` in metres or `RNG 4.2k` in kilometres, to the believed position. When only a
  range band was disclosed, it reads `RNG 2/4`: the band, never a number inside it.
- **Closing rate.** `CLS +120` in metres per second, positive when closing. It needs a believed
  position, a disclosed velocity and the view's own velocity.

## Declutter

- **Cap.** At most **24** contacts are marked (`OverlayFrame.DRAW_CAP`). Past that, a line reads
  `+N more contacts not marked`.
- **Priority.** The places go in this order: the designated target, then locked contacts, then hostile
  or suspect ones, then unknown ones, then everyone else. Within a rank, the report's own order holds.
- **Contacts that cannot be drawn.** A contact with nothing the view can place (a bare presence, or one
  the server no longer plots) does not use up a place. It is still listed in the text alternative.
- **Tag stacking.** Tags never collide (`OverlayTagStacker`). Tags are placed in priority order, so the
  designated target's tag never moves. A tag that would overlap an earlier one moves below it, or above
  it when that would leave the view. Only the tag moves; the mark stays where the contact is believed
  to be.

## Where every value comes from

| Shown | From |
|---|---|
| Bracket position | contact field `ESTIMATED_POSITION` (centimetres, world frame), through `ViewProjection.toView` |
| Bracket size | `progress[token].uncertaintyBand` / `uncertaintyBandCount`, or `ScanProgressProjection.uncertaintyBandOf(tier, confidence)` without a progress entry; the position's own quantum |
| Strobe | contact field `BEARING` (bucket) |
| Colour, relation word | contact field `IFF_RELATION` (bucket), read through `IffRelation`; else UNKNOWN |
| Lead pip | `ESTIMATED_POSITION`, `ESTIMATED_VELOCITY`, the view's own velocity, the selected mount's round speed |
| Range tag | the distance from the eye to `ESTIMATED_POSITION`; else `RANGE_BAND` (bucket) |
| Closing rate | `ESTIMATED_POSITION`, `ESTIMATED_VELOCITY` and the view's own velocity |
| Lock ring | `locks[contact == token]`, through the shared `LockTracker` |
| Emphasis | `solution.contact`, the seat's own designation |
| Fade, dash | contact `ageTicks` (the plot's own fade) and contact `state` (`DEGRADED`, `STALE`) |
| Noise | report `interference`: `ContactPlot.Jamming.of(band)`, the plot's own count |
| Not drawn at all | `LOST` contacts (`ContactState.plotted()` is false) |

**No new wire field and no new packet.** Per-observer bandwidth under ADR-0003 is unchanged: the delta
is zero bytes. What this issue does add is the meaning of the existing field's four buckets.
`IFF_RELATION` has been a four-bucket coarse field since #34, and until now nothing said which bucket was
which side. `dev.voidcraft.model.sensor.IffRelation` names them in bucket order, from most to least
threatening, in the one module the server and every client share: hostile, suspect, neutral, friendly.
It adds no field and no precision. `ConsoleState` gains `NEUTRAL` so a neutral contact never reads as
friendly, which `NORMAL`'s colour would.

**No server path discloses `IFF_RELATION` yet.** `TruthReduction` reduces it from a ship's declared
scalars, and nothing declares one, so today every contact on the overlay (and on the plot) is UNKNOWN.
That is the honest reading of what the seat is told, not a gap in the overlay. Deciding what a ship's
believed allegiance is, and disclosing it, is sensor work this issue excludes.

## Coordinates

`ViewProjection` is the one conversion from a believed world position to view space
(`ViewProjection.toView`, with `directionToView` for a bearing).

- **View space.** It is the view's own right, up and look axes. Pixels run from the viewport's top-left
  corner.
- **Behind the eye.** A point behind the eye, or level with it, has no position on the glass. The overlay
  points at it from the edge instead, using the view-space offsets, which stay valid behind the eye.
- **A view on a ship.** `ViewPose.onShip` carries an eye and a look direction from a ship's frame into
  world space. The frame is the one `VsClientShipTransforms.renderShipToWorld` returns, and the sibling
  surfaces use it from there, never from anywhere else.
- **The seated view.** It needs no ship frame. The game camera is already in world space, because Valkyrien
  Skies carries a player standing on or seated in a ship through the world and turns the camera with the
  hull.
- **Tests.** `ViewProjectionTest` covers a point straight ahead, a point behind the camera, the exact edge
  of the frustum (top and side), a rotating ship sweeping a world-fixed contact across the view, a
  quarter-turned ship, and a uniformly scaled ship frame.

**Field of view.** The seated view takes its field of view from the player's own setting. The game
narrows or widens it slightly while sprinting or under a speed effect. A seated player is doing neither,
so the marks sit where the world is rendered.

## Decoys

**No code path in the overlay can tell a decoy from a ship.** A decoy reaches the client as an ordinary
contact under an ordinary per-seat token (ADR-0041). What makes it a decoy is a reserved `ShipKey` that
never leaves the server.

- **What the overlay reads.** It reads `OverlayContact`, which carries only disclosed values, the
  contact's own lifecycle state and age, and this seat's lock and designation.
- **Provenance is dropped**, for the reason [the plot's documentation](tactical-plot.md#decoys) gives: a
  shared contact is never a decoy, so drawing provenance would let the crew rule decoys out.
- **`TacticalOverlayDecoyTest`** proves this five ways:
  - A decoy and a ship with the same disclosed values get the same mark, token aside, at every tier,
    state and provenance, locked or not, designated or not.
  - Side by side in one report, they differ only by token.
  - The same holds through the real `ScienceProjectionCodec`.
  - No `OverlayContact` component names a source.
  - No overlay source file names `DecoyIdentity`, `DecoyContactMerge`, `DecoyLauncher`,
    `SpoofProjectionStore`, `isDecoy`, `ShipKey` or anything in `dev.voidcraft.domain`.
- **`TacticalOverlayPanelTest.aDecoyIsDrawnExactlyAsAShip`** compares every fill, every ring and every
  word drawn for a ship and for its decoy.
- **The server's own decoy tells are not the overlay's.** A classified decoy's disclosed position can
  differ from a real hull's by a sweep quantum, and it keeps the launcher's velocity, which a lead pip
  would lead. `ContactPlotPipelineTest` pins both, and #220 removes them on the server.

## Truth and belief

`ContactPlotPipelineTest.theOverlayBracketsBeliefNotTruth` starts from installed hardware and the real
server sweep, not from a hand-written report.

- **Why truth and belief differ.** The sweep snaps a real hull's estimate to its own uncertainty, and the
  disclosure grid bands it.
- **The setup.** For every classified sweep, a view is placed on the observer's hull looking straight at
  the hull's *true* position.
- **What it asserts.** The bracket sits exactly where the *disclosed* position projects, and whenever the
  two differ by a metre or more, it is not at the middle of the view where the truth is.
- **Truth never reaches the client.** The test holds the truth only to compare against.

## Jamming

`InterferenceBand` is the seat's own suite's self-observation. It names no emitter, no bearing, no range
and no count of sources. So there is **no degraded sector** for the overlay to wash. It washes the whole
view evenly instead, exactly as the tactical plot does: `ContactPlot.Jamming.of(band)` speckles, 24, 64 or
128 for light, moderate or severe, and a line reading `Jamming severe — whole view degraded, source unknown`.

`TacticalOverlayJammingTest` proves the following:

- **The wash is the band's alone.** Reports with the same band and different contacts get the same wash.
- **A withheld contact leaves no trace.** A jammed report that withheld a contact draws exactly what a
  report that never held it draws.
- **Jamming changes no remaining mark.** It changes nothing about a contact the report still carries.
- **The wash is even.** Over 64 seeds, each of eight sectors of the view gets between 10 % and 15 % of
  the speckles.

In the real system, jamming never removes a contact. The jamming half of `ContactPlotPipelineTest` also
runs the overlay over both runs. The jammed contact is still marked, and it is either a *bigger* bracket
(a looser fix) or, below classification, a strobe. It is never a crisp box.

## Unknown stays unknown

`TacticalOverlayDisclosureTest` runs one case per `KnowledgeField`, on `KnowledgeLeakTest`'s pattern. Each
case starts from the richest projection a seat can legally hold, withholds one field, and asserts:

| Withheld | The overlay shows |
|---|---|
| `ESTIMATED_POSITION` | a strobe, no box, no pip, no closing rate, the range band alone |
| `ESTIMATED_VELOCITY` | the same bracket, no pip, no closing rate |
| `IFF_RELATION` | UNKNOWN colour and word |
| `BEARING` / `RANGE_BAND` | the same bracket (the position still places it); the text alternative says the bearing or band is unknown |
| any other field | exactly the same marks and listing, and the same again with that field's value changed |

A second pass walks every tier. Wherever `DisclosureMatrix` withholds a field the overlay reads, the
richest projection that tier may carry is marked as unknown for it.

## Accessibility

- **`colorSafePalette`** reaches every colour on the overlay, because every mark's colour goes through
  `ConsolePalette.stateArgb`.
- **Not colour alone.** The relation is also a word on every tag, and a lost lock's ring is broken rather
  than just dimmer.
- **`motionReduced`** stops the overlay from animating:
  - The lock ring does not ease, settle or decay (`LockMotion`, as it always has).
  - The jamming noise holds still where it would otherwise re-scatter two and a half times a second.
  - The age fade becomes a fixed step per lifecycle state: live, degraded 70 %, stale 45 %. It no longer
    keeps dimming while the operator watches.
- **`flashReduced`** also holds the noise still and steadies the ring's pulse.
- **`textAlternatives`** (on by default) adds a listing in the top-right column. It has one line per
  contact the seat holds, drawn or not:
  `> 7  HOSTILE  boxed  brg 0°–23°  rng 5/16  lock locked  live`.
  - Bearing sectors are rounded outward, so the words never claim a narrower sector than the one
    disclosed.
  - A listing longer than the view has room for is cut at the bottom. The Tactical plot's legend pages
    every contact.

**Every string is a translation key** (`OverlayKeys`). `OverlayLangKeysTest` proves each key has an
English string, and that the renderer draws no literal text.

## Cost

- **The decision** (`TacticalOverlay.compute`) is O(contacts), bounded by
  `ContactPayloadCodec.MAXIMUM_CONTACTS`.
  - It writes at most 24 pooled marks into an `OverlayFrame` and allocates nothing.
  - `TacticalOverlayTest.aFrameAllocatesNothing` runs 2,000 frames at the 256-contact ceiling and asserts
    under 16 KiB in total (`ThreadMXBean`).
- **The report** is decoded once per report (`OverlayContacts.of`), not per frame.
- **The draw** (`TacticalOverlayPanel.render`) is O(marks) plus the fixed wash.
  - Every piece of text is rebuilt only when what it says changes: the listing once per report, and a
    tag when its own values change.
  - The whole view is one managed batch.
  - `TacticalOverlayPanelTest.aFrameIsBoundedAndAllocationFree` draws the ceiling frame 2,000 times under
    64 KiB of allocation in total, with one ring per lock.
- **Zero new packets.** It consumes the existing Science report.

### Measured in a real client

MEASURED_TABLE

## Not done here

| What | Why |
|---|---|
| A lead pip in the real Tactical view | The selected mount, and so the round speed, is #211 (open). The pip is hidden until it lands, not faked |
| Hostile/friendly colours on a live server | No server path discloses `IFF_RELATION` yet. What a ship's believed allegiance is, and disclosing it, is sensor work this issue excludes |
| The viewscreen render pass, the glass block and the gunner sight | #214's sibling sub-issues. Each hands the same model its own `ViewPose` (`ViewPose.onShip` for a ship-mounted view) |
| A jammed *sector* | `InterferenceBand` carries no direction, by design |
| Firing or designating from the overlay | Out of scope. The designation comes from the Tactical console's own buttons, which stay live over the view |
| Screenshots over a live world with live contacts | No ship can sense anything yet: the fixture rig installs no sensor array, and the array blocks are #133 (open). The server path is proved by `ContactPlotPipelineTest`; the captures use synthetic reports and a synthetic view |
