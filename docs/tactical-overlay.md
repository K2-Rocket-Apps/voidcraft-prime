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

- **Look around by dragging** with the left button on the view. A screen frees the cursor, and closing
  the console would leave the seat, so dragging turns the player's head instead. It uses the player's own
  mouse sensitivity and inverted-look settings, on the same curve the game applies to a captured mouse.
  A click on a button is still a click on that button.
- **Buttons that stay live:** Next target, Release, Fire and Launch stay where the panel had them. The
  plot and point-defense buttons, and the shield presets, belong to parts of the panel the view hides.
  **Panel** goes back.
- **No packet of its own.** Opening, closing and looking around send nothing new: the head turn travels as
  ordinary player movement, and a click on the view is consumed rather than read as a container click. It
  is a view, not a command.
- **The corner HUD makes way.** The Science corner readout would otherwise sit, undimmed, under the
  overlay's own marks and listing, so it is not drawn while the view is showing.
- **Bound consoles only.** Like the plot view, the overlay draws only while the console is bound to a
  ship.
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
| **Lock ring** | the seat holds a lock | the lock component's own ring, just outside the bracket (at most 28 pixels, where 32 segments still read as a ring): it fills as the acquisition closes, is solid when locked, and is **broken** when lost |
| **Lead pip**: a diamond joined to the bracket | `ESTIMATED_VELOCITY` disclosed, a known round speed, and a known own velocity (not needed for a hitscan weapon) | *Aim here to hit it.* Missing any one, there is no pip, never a guess |
| **Tag**: `#7 HOSTILE  4.2 km  closing 120 m/s` | always, except on a ghosted mark (seen through your own hull) | the contact's number, its relation in words, the distance to the believed position (or `range band 2 of 4` when there is no position), and the closing rate when it is known |
| **Ghosted** (faint, broken, no pip, no tag) | the line of sight to the believed position is blocked — from inside your own hull | *It is behind the hull, in this direction.* The main viewscreen shows it on target (below) |
| **Doubled corners and selection ticks** (a **framed** chevron off-screen), others faded | the seat's designated target, when the view can draw it | *This is the target.* Every other mark steps back. A designated contact the view cannot draw (one the server lost) mutes nothing |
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

### Lock-on v2: the hull, depth, the ring and the card

[ADR-0078](decisions/0078-one-click-external-views-and-lock-on-overlay-v2.md) D5 draws the same decisions
with more of the contact in them, on the HUD, the main viewscreen and its full-screen view at once:

- **The hull.** When the seat holds the contact's `SIZE_BAND` (from `BASIC` scans), the bucket stands for a
  hull size on the scale the server bucketed with (`DisclosureMatrix.SIZE_SCALE_METRES`, 512 m: bucket *b*
  of *n* is *b* to *b* + 1 × 512/*n* m). The overlay projects a cube that size around the believed position
  and sizes the bracket to enclose it, so the corners sit on the hull's bounds and grow and shrink with
  range and zoom: the bracket's half-size is the distance from its centre to the box's farthest projected
  corner (so it keeps its size as the view rolls) plus the belief's error radius (so a shakier fix is still
  a bigger box). The designated target's box is drawn in perspective, a third of each
  edge from each corner. Without a size the bracket is the belief sphere above, unchanged.
- **Depth.** A bracket's lines are heavier and brighter near and lighter far: the depth cue falls with the
  logarithm of range from 150 m to 4 km, taking the lines' opacity from all of it to 60 % (85 % for the
  designated target). This is kept apart from the mark's own opacity, which still says only how far the
  overlay trusts or mutes it. A **range ladder** down the view's left edge (50 m to 10 km, logarithmic,
  graduated 100, 300, 1k, 3k, 10k) ticks every believed range.
- **The lock ring** around a bracket starts 12 pixels outside its settled radius and closes on the target
  as the acquisition fills; when the lock is made it snaps with a brief outer flash. Both are the lock
  component's own animation (`LockIndicator.renderRing`), not the overlay's.
- **The target card.** The designated target's tag is a card — token, relation, range, closing rate, and a
  lock line (`NO LOCK`, `LOCKING 40%`, `LOCKED`, `LOCK DEGRADED`, `LOCK LOST`) — pinned beside the bracket,
  or beside its edge chevron when it is off screen, with a leader to it.
- **The lead pip** is joined to the bracket's edge by a line, and ringed for the designated target.

`TacticalOverlayLockOnTest` pins the box inside the bracket at every turn and roll of the view, the
scaling with range and zoom, the depth cues, the closing ring and the ladder.

### The lead pip

The pip is the analytic intercept. With the target at **p** relative to the eye, moving at **v** relative
to the eye, and a round leaving at speed *s*, the round meets the target at the first positive *t* with
|**p** + **v**·*t*| = *s*·*t* (`LeadSolution.interceptSeconds`), and the pip is drawn at **p** + **v**·*t*.

- **Relative velocity.** The velocity is the target's minus the observer's own, because a round leaves the
  muzzle carrying the ship's motion. A view whose own velocity is unknown gets no closing rate, and no pip
  for a finite round. A hitscan intercept is immediate and needs none (below).
- **Own velocity.** The seated view's own velocity is the eye's displacement over the last tick, through
  `VsClientShipTransforms.worldVelocityAt` when the player is aboard a ship (so a turning hull's rotation
  is included), and the player's own motion otherwise. It is the crew's own motion, which the Helm already
  shows; it says nothing about any other ship.
- **Round speed.** The round speed is the fire-control mount's: slot 1 of the seat's own
  `voidcraft:tactical_readiness` report, the mount the console's fire control commands
  (`FireControlMount.roundSpeed`, Issue #224). Both energy-weapon kinds resolve as a raycast in the tick
  they fire (ADR-0028), so that speed is `LeadSolution.HITSCAN` and the intercept is immediate. No report,
  or nothing in slot 1, means no pip — a muzzle speed is never guessed. Selecting another mount is #211.
- **Age.** The disclosed position is where the target was when it was last observed. The pip is solved
  from that position carried forward by the disclosed velocity (`LeadSolution.extrapolated`, twenty ticks
  to the second).
  - **Over what time.** The contact's age when the server built the report, plus the client ticks the report
    has since been held (`ScienceClientState.ticksSinceReport`). The held part is capped at
    `TacticalOverlay.MAXIMUM_REPORT_HOLD_TICKS`, 40 ticks.
  - **Hitscan.** For a hitscan weapon that carried-forward position *is* the pip. An immediate intercept
    needs no relative velocity, so a view whose own velocity is unknown still gets it.
  - **The bracket moves on too.** Since ADR-0066 D5 the bracket, the range and the closing rate are all
    measured from the same carried-forward position (`TacticalOverlay.carryTicks`), so a fast contact's box
    does not trail it by the age of its fix. A degraded or stale track is not carried: its dashed box stays
    on what was disclosed.
- **Failing tracks.** A degraded or stale track gets no pip. The server has marked its estimate as going
  bad, and leading it for seconds at its last velocity would be a guess.
- **Inoperative mounts.** An inoperative slot-1 mount fires nothing, so it gets no pip. A charging or
  cooling one does.

### The tag

A tag is `<number> <relation>  <range>  <closing>`, every part legible without a legend:

- **Number.** `#7`: the contact's own opaque per-seat token, the same number the plot, the lock rows,
  the console and the viewscreen show. A designated contact's reads `> #7`.
- **Relation.** The word: `HOSTILE`, `SUSPECT`, `NEUTRAL`, `FRIENDLY` or `UNKNOWN`, so a relation is never
  told by colour alone. The three-letter cues (`HOS`, `NEU`, …) remain only in the viewscreen's compact
  status strip.
- **Range.** `850 m` in tens of metres or `4.2 km` in kilometres, the distance from this view's eye to the
  believed position. It is never finer than ten metres, because the fix behind it is good to eight metres
  at the very best. Two contacts reading the same range are genuinely at the same believed distance — the
  shipped scenarios stage their ships about 190 m out, which reads `190 m` or `200 m`. When only a range
  band was disclosed it reads `range band 2 of 4`: the band, never a number inside it.
- **Closing rate.** `closing 12 m/s` or `opening 12 m/s`, or `range steady` when the gap changes by less
  than a metre per second (two stationary ships). It needs a believed position, a disclosed velocity and
  the view's own velocity; without them there is no closing part at all, never a zero.

## Declutter

- **Cap.** At most **24** contacts are marked (`OverlayFrame.DRAW_CAP`). Past that, a line reads
  `+N more contacts not marked`.
- **Priority.** The places go in this order: the designated target, then locked contacts, then hostile
  or suspect ones, then unknown ones, then everyone else. Within a rank, the report's own order holds.
- **Contacts that cannot be drawn.** A contact with nothing the view can place (a bare presence, or one
  the server no longer plots) does not use up a place. It is still listed in the text alternative.
- **Tag stacking.** Tags never collide (`OverlayTagStacker`).
  - **What a tag avoids.** Every earlier tag, every mark's footprint (its own included), and the text
    column.
  - **Order.** Tags are placed in priority order, so the designated target's tag is moved by nothing but
    the marks.
  - **Where it moves.** A tag that would overlap something moves below it, or above it when that would
    leave the view. If that whole side of its mark is taken, it goes to the mark's other side.
  - **Chevrons on the right edge** put their tag to their left, inside the view.
  - **Only the tag moves.** The mark stays where the contact is believed to be.

## Where every value comes from

| Shown | From |
|---|---|
| Bracket position | contact field `ESTIMATED_POSITION` (centimetres, world frame), through `ViewProjection.toView` |
| Bracket size | `progress[token].uncertaintyBand` / `uncertaintyBandCount`, or `ScanProgressProjection.uncertaintyBandOf(tier, confidence)` without a progress entry; the position's own quantum; the projected hull box when `SIZE_BAND` is held (ADR-0078) |
| Hull box | contact field `SIZE_BAND` (bucket) on `DisclosureMatrix.SIZE_SCALE_METRES` |
| Depth cue, range ladder | the distance from the eye to `ESTIMATED_POSITION` |
| Strobe | contact field `BEARING` (bucket) |
| Colour, relation word | contact field `IFF_RELATION` (bucket), read through `IffRelation`; else UNKNOWN |
| Lead pip | `ESTIMATED_POSITION`, `ESTIMATED_VELOCITY` and the contact's `ageTicks`, the view's own velocity, and slot 1 of `voidcraft:tactical_readiness` for the round speed |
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
It adds no field and no precision. [ADR-0052](decisions/0052-conformal-tactical-overlay-and-iff-bucket-meaning.md)
records the order as the contract a future producer must follow. `ConsoleState` gains `NEUTRAL` so a neutral contact never reads as
friendly, which `NORMAL`'s colour would.

**Where the relation comes from.** Issue #224 gave `IFF_RELATION` its first server producer
([ADR-0053](decisions/0053-iff-relation-from-observed-conduct-and-fire-control-lead.md)).
`IffAssessor` decides it per observer ship from what that ship could actually know:

- **Friendly:** the crews share a scoreboard team. This outranks conduct.
- **Hostile:** the contact's crew fired on us within the last minute, or holds a lock on us that is
  acquiring, held or degraded.
- **Suspect:** it has us designated.
- **Neutral:** none of those.

The relation rides the per-pair `ObservationGeometry`, and `TruthReduction` withholds it below `BETTER` as
the matrix says. So a detected but unclassified contact is still UNKNOWN, however hostile it has been. A
decoy reads as its launcher does. `IffOverlayPipelineTest` carries it from the assessor through the real
sweep, report and codec to the bracket's colour.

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

**Field of view.** The seated view uses the field of view the world was actually rendered with this
frame, read as `GameRenderer.getFov` returns it (`PlayerViewFov`, a client mixin): the player's setting,
the eased modifier, the underwater narrowing and the zoom, exactly. Before the first world frame it falls
back to rebuilding the number from settings.

## From inside your own hull

Seated at a console, the eye is inside the hull, and a contact is usually visible only on the main
viewscreen — a picture taken by a hull camera somewhere else, facing another way, with its own field of
view. An eye-space bracket is still geometrically right (the contact is in that direction, behind the
bulkhead), but drawn over the viewscreen's picture it reads as a bracket on the wrong ship. So
(ADR-0066 D5):

- **Line of sight.** Each positioned mark asks whether a short ray from the eye (from 1.5 m, past the
  console; to 64 m, past any hull; visual shapes, so a glass window does not block) hits a block of
  **your own hull**. Valkyrien Skies' `Level.clip` hits every ship's blocks, so the first block on the
  ray is checked against the ship carrying you (`OverlayLineOfSight.occludes`): the target's own plating,
  another ship, or terrain does not ghost a mark, and a ship in plain sight inside 64 m keeps its pip.
  A blocked mark is **ghosted**: drawn where the
  contact is believed to be, at 35 % opacity, broken, with no lead pip, and with **no words**: no tag,
  no target card — the designated target's included — and no tick on the range ladder, and a ladder with
  nothing to tick is not drawn ([ADR-0078](decisions/0078-one-click-external-views-and-lock-on-overlay-v2.md)
  D5). On a bridge those words lay over the main viewscreen's picture, which carries the same contact's tag
  on target; the first live capture of a lock showed the two tags, and the two ladders, drawn over each
  other. The view says *Faint marks are behind the hull; the main viewscreen shows them on target*, and
  its read-out still names the designated target.
- **The viewscreen carries the reticle.** The main viewscreen draws the same overlay into its own image
  with the hull camera's projection, so there the reticle is on the ship in the picture
  ([viewscreen.md](viewscreen.md#the-tactical-picture-on-the-screen)).
- **Read-out.** The View mode's box at the bottom left shows the target read-out (target, lock,
  acquisition or quality, range and bearing, reason), the ghosting line, the zoom, and the firing feedback
  (`»`), which the hidden panel's row would otherwise have floated mid-view. It stands on the View's one
  row of keys at the foot of the screen — Next target, Release, ZOOM, Panel, Fire, All, Launch — and grows
  upward, so no line is ever under a key and the keys never move as lines come and go. The ship's alert
  strip stands on the read-out, and every word the overlay draws (listing, range ladder, tags) stays above
  both ([ADR-0078](decisions/0078-one-click-external-views-and-lock-on-overlay-v2.md) D5).

## Zoom

The View mode's **ZOOM** button (in the view selector's place) and the scroll wheel step 1×, 2×, 4× and 8×.
The zoom narrows the player's own world field of view — the world is rendered magnified — and the overlay
projects with that same field of view, so every mark stays on its target (`ViewZoomTest`). Dragging to
look around turns proportionally less at a magnification. The zoom returns to 1× when the view or the
console closes; the first-person hand is never zoomed.

## Decoys

**No code path in the overlay can tell a decoy from a ship.** A decoy reaches the client as an ordinary
contact under an ordinary per-seat token (ADR-0041). What makes it a decoy is a reserved `ShipKey` that
never leaves the server.

- **What the overlay reads.** It reads `OverlayContact`, which carries only disclosed values, the
  contact's own lifecycle state and age, and this seat's lock and designation.
- **Provenance is dropped**, for the reason [the plot's documentation](tactical-plot.md#decoys) gives: a
  shared contact is never a decoy, so drawing provenance would let the crew rule decoys out.
- **`TacticalOverlayDecoyTest`** proves this five ways:
  - A decoy and a ship with the same disclosed values get the same mark, token aside, at every tier and
    state, locked or not, designated or not. The ship arrives under every provenance, the decoy only as
    the seat's own sensors' return, as a real decoy does.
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
- **A withheld contact leaves no trace.** With a contact withheld, every other mark is drawn exactly as
  it was with the contact there, and the wash neither thickens nor moves.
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
  - The lock ring does not close in as the acquisition fills; it stays at its settled radius and fills.
- **`flashReduced`** also holds the noise still and steadies the ring's pulse, and drops the lock ring's
  snap flash.
- **`textAlternatives`** (on by default) adds a listing in the top-right column. It has one line per
  contact the seat holds, drawn or not: `> 7 HOSTILE box 0–23° rng 5/16 locked live`.
  - **Bearing sectors are rounded outward**, so the words never claim a narrower sector than the one
    disclosed.
  - **At most twelve contacts are listed.** Past that, or past the room the view has, the last line
    says how many more there are. The Tactical plot's legend pages every contact.
  - **Marks draw over the column**, never under its backing, and no tag covers it.

**Every string is a translation key** (`OverlayKeys`). `OverlayLangKeysTest` proves each key has an
English string, and that the renderer draws no literal text.

## Cost

- **The decision** (`TacticalOverlay.compute`) is O(contacts), bounded by
  `ContactPayloadCodec.MAXIMUM_CONTACTS`.
  - It writes at most 24 pooled marks into an `OverlayFrame` and allocates nothing.
  - `TacticalOverlayTest.aFrameAllocatesNothing` runs 2,000 frames at the 256-contact ceiling and asserts
    under 16 KiB in total (`ThreadMXBean`).
- **The report** is decoded once per report (`OverlayContacts.of`), not per frame.
- **Outside the loop.** Each frame, the seated view builds its `ViewPose` from the camera and looks up its
  own ship's readiness report for the fire-control round speed (`FireControlMount.roundSpeed`). That
  lookup is the same one the console's panel makes, and it allocates a few `Optional`s and an iterator.
  These are the only per-frame allocations outside Minecraft's own text path. The decision itself still
  allocates nothing.
- **The draw** (`TacticalOverlayPanel.render`) is O(marks) plus the fixed wash.
  - Every piece of text is rebuilt only when what it says changes: the listing once per report, and a
    tag when its own values change. The range is worded in tens of metres, so a tag is not re-worded
    every frame as the eye drifts.
  - The whole view is one managed batch.
  - `TacticalOverlayPanelTest.aFrameIsBoundedAndAllocationFree` draws the ceiling frame 2,000 times under
    64 KiB of allocation in total, with one ring per lock.
- **Zero new packets.** It consumes the existing Science report.

### Measured in a real client

The harness in `verification/issue-216-tactical-overlay/` (state `benchmark`) times the overlay at its
draw cap in a real development client. Setup: 256 contacts, 24 marks drawn and 232 counted as hidden, 16
locks, severe jamming, and 200 frames. Host: a 4-core Intel Xeon at 2.80 GHz with software OpenGL
(llvmpipe) under Xvfb, 1280×720 at GUI scale 2.

| | p50 | p95 |
|---|---|---|
| The decision alone (`TacticalOverlay.compute`) | 0.021 ms | 0.037 ms |
| Draw not managed: one flush per fill and string | 15.3 ms | 30.5 ms |
| Decision and managed draw, as `TacticalOverlayView` does it | **3.7 ms** | **16.4 ms** |

- **Allocation.** A managed frame allocates 168 KB on the render thread. That is Minecraft's own text and
  buffer path; the overlay's own code allocates nothing (the unit tests above).
- **These are software-renderer numbers.** They compare the ways of drawing the frame on the same host.
  They are not a claim about frame time on a real GPU. The decision itself is a few microseconds.

## Not done here

| What | Why |
|---|---|
| Choosing which mount the pip leads for | Mount selection is #211. Until it lands the pip leads for slot 1, the mount fire control commands (Issue #224) |
| Factions, shared IFF between allied crews, IFF spoofing | Issue #224 uses scoreboard teams and observed conduct only ([ADR-0053](decisions/0053-iff-relation-from-observed-conduct-and-fire-control-lead.md)) |
| The glass block and the gunner sight | #214's sibling sub-issues. Each hands the same model its own `ViewPose` (`ViewPose.onShip` for a ship-mounted view). The viewscreen surface is done: [viewscreen.md](viewscreen.md#the-tactical-picture-on-the-screen) |
| A jammed *sector* | `InterferenceBand` carries no direction, by design |
| Firing or designating from the overlay | Out of scope. The designation comes from the Tactical console's own buttons, which stay live over the view |
| Screenshots over a live world with live contacts | When these captures were made no ship could sense anything: the fixture rig installs no sensor array, and the array blocks (#133, [ADR-0054](decisions/0054-placed-sensor-arrays-and-directional-sensing.md)) came later. The server path is proved by `ContactPlotPipelineTest`; the captures use synthetic reports and a synthetic view |
