# ADR-0134: The hull silhouette, a disclosed exterior shape (milestone M-E)

- **Status:** **Proposed**, 2026-10-14, for the owner to accept with its pull request.
- **Decision date:** 2026-10-14
- **Owner's direction:** the approved command-experience master plan (Revision 2), decision D11 and milestone M-E:
  the real 3D target hull is a required milestone, built from disclosed data, never from blocks the client holds.
- **Amends:**
  - [ADR-0031](0031-per-observer-sensor-knowledge-and-disclosure.md): the disclosure matrix gains one row.
  - [ADR-0041](0041-decoys-in-the-contact-stream-and-per-observer-jamming.md): a decoy imitates its launcher's shape.
- **Replaces:** [ADR-0131](0131-seat-hologram-rig-and-display-classes.md)'s T1 class glyph on the seat's target glass,
  for every contact whose shape was disclosed. The glyph stays for the rest.

## Context

The seat's target glass drew a class glyph: one shape for every contact of a size band, labelled as a
classification. The owner's reference (Star Citizen's canopy HUD) shows the target's own hull. Plan §5.3 explains why
that cannot come from the client's blocks:

- a decoy has no blocks, so it would be told apart at once;
- a hull's interior would show;
- the client would learn which hull a contact is.

So the shape has to be a fact the server decides to tell an observer, through the same matrix as every other fact.

Two facts about the existing design shaped this one:

- **Field size.** Every contact fact is a `DisclosedField` inside the contact's projection. ADR-0031 D11 caps a contact
  at 240 bytes below `DEEP` (248 since this record's flag, below) and 1,536 at `DEEP` (`KnowledgeBudgetCostTest`). A 16-cell grid of bits is up to 512 bytes
  and a 32-cell one up to 4 KiB, so the shape cannot be a field.
- **Report cadence.** The Science report is resent whenever it changes and at least every 20 ticks. Anything carried
  in it is resent that often.

## Decision

### D1. One existence field gates a separate channel

`KnowledgeField.HULL_SILHOUETTE` (appended last, after `COMBAT_STATUS`) is an existence flag:

| Tier | Precision |
|---|---|
| `NONE`, `BASIC` | absent |
| `BETTER`, `DEEP` | `EXISTENCE` |

- There is no role gate, as for `SIZE_BAND`: an exterior shape is what an optical and radar return resolves.
- It carries one entry, and the matrix's entry total goes from 112 to 113 of the codec's 128.
- `HullSilhouetteTruthContributor` says every hull has one. It says so unconditionally: tying it to whether a shell had
  been scanned would make the field's arrival a reading of the scanner's queue.

The shape travels on a new clientbound channel, `voidcraft:hull_silhouette`. An observer is sent a shell only for a
contact whose report carries this field, at the resolution that contact's tier earned:

| Tier | Grid |
|---|---|
| `BETTER` | at most 16 cells along the longest side |
| `DEEP` | at most 32 cells |

The matrix alone decides who may be told; the channel decides only what and when.

### D2. Exterior only, by construction

`HullOccupancy` lays a grid over the hull's own voxel extent (`ShipBlockPort.extentOf`):

- **Cells.** The grid's longest axis is always exactly the resolution: 16 or 32 cells. Every cell is the same size on
  every side, a fraction of a block when the hull is shorter than the resolution. The grid therefore keeps the hull's
  proportions and never says how many blocks long she is.
- **Occupied.** A cell any part of a block falls in is occupied. A block straddling two cells marks both, which only
  ever closes an opening.
- **Which blocks.** Both adapters report every block that is not air as solid, so glass, doors, panes and conduits all
  count. A window or an open door is not a way in.
- **Flood fill.** It floods the empty cells from one cell of padding outside the grid. The shell is every occupied cell
  the flood touched.

A room, a deck or an interior wall that no path of empty cells reaches from outside is therefore never in it.
`INTERNAL_LAYOUT` stays undisclosed: a sealed compartment's pillar and the bulkhead between two rooms are absent
(`HullOccupancyTest`).

**What is open to space shows.** Through a breach, a hangar bay's open door or any opening at least one cell wide, the
volume behind it is outside, and its walls are in the shell. That is what an optical return of such a hull would see.

The shell carries:

- no scale: the size band still says how big;
- no position: the estimate says where;
- **no orientation**. See D6.

**It does identify a design.** A shell is the hull's exterior at the cell size, so two contacts with the same shell
are hulls of one design, or one hull and the decoy wearing its shape (D5). Across a reacquisition, a fresh token
showing the same shell is very likely the same design. ADR-0031 D9 keeps tokens from linking contacts by themselves;
the shape is a fact about the hull and does link them, as a visual identification would. This is the disclosure the
milestone asks for, and it starts at `BETTER`, where weapon class and drive output are already told.

### D3. Built on demand, within a fair budget

`HullSilhouetteService` scans only hulls the replication has demanded, which means the subjects of some observer
(D4). A hull nobody looks at costs nothing.

**The scan:**
- It reads sections through `ShipBlockPort.readSection` on the server thread.
- At most 24 sections a tick are read across all hulls. The budget is shared evenly among the hulls being scanned,
  starting where the last tick left off, so one huge or constantly changing hull cannot starve the others.
- Each section is folded at once into a 32-cell and a 16-cell occupancy, so a scan holds two small bitsets and never
  a copy of the hull.
- The flood fill runs over at most 34³ cells.

**History.** Each finished scan is kept with the tick it started and the tick it finished; the last four are kept.

**Rescans:**
- A structure change, or a demand for a scan newer than the latest (D4), makes the hull due again.
- She is rescanned no sooner than 40 ticks after the last scan finished, and no sooner than twice that scan's own
  length, so a hull whose doors cycle all day does not keep the scanner busy.
- A new incarnation of the ship (a new epoch) clears her history.
- A hull no one has demanded for 600 ticks is forgotten, and at most 64 are held. A demand beyond that waits until
  one is forgotten.
- A section that cannot be read (the hull is unloading) abandons the scan until the next refresh.

The cost of a section read is not yet measured. The budget is a count, not a time.

### D4. Knowledge, not live truth; few, and once

For each observer with a screen, `HullSilhouetteReplicator` works as follows.

**Subjects.** The designated contact, then the two nearest others by range band. Only contacts whose report carries
the field qualify.

**When.** ADR-0031 D3 says truth is reduced at observation time; a shell is no exception. A shell is sent only from a
scan that:

- started no earlier than the tick this observer began asking about the contact (it became a subject); and
- finished no later than the tick this observer last saw it (`ContactRecord.lastObserved`).

Three consequences follow:

- A contact gone out of sight is not sent its hull's later changes.
- A contact designated only after it was lost is sent nothing.
- Because every new subject asks for its own scan, when a shell arrives depends on that scan and on nothing before
  it. It does not depend on whether somebody else had looked, and not on whether a decoy's launcher was scanned
  already.

The release is no sooner than 60 ticks after the contact became a subject. A capital hull's scan takes longer than
that (the Cosco's extent is a few thousand sections, so over a hundred ticks), and the arrival then follows the scan.
How long the scan takes depends on the hull's extent, which the size band already discloses, and on how many hulls
the server is scanning at once, which is load and not anyone's attention.

**How often:**
- A shell is sent once per (token, resolution, scan), and never again unchanged.
- A contact that stops being a subject and becomes one again is sent its shell again, so a client that has let it go
  (the client keeps sixteen) gets it back.
- At most one a second per observer, eight a tick across the server.
- A shell is never sent in a tick its actor was sent a Science report: each channel fits ADR-0003's 16 KiB per-tick
  ceiling on its own, and the two together might not. The replication is asked only after the reports have gone out,
  and only for actors sent none.

**On the wire (`HullSilhouetteCodec`):**
- version, token, sizes, then the cells as raw bits or as runs, whichever is shorter (raw on a tie);
- at most 2,048 bytes;
- strict and canonical both ways: the decoder refuses any encoding but that one, including longer varints and the
  longer format;
- fuzzed in `HullSilhouetteCodecTest`.

A 32-cell shell too long for the cap is sent at 16, which always fits raw (512 bytes). A typical hull is a few
hundred bytes.

### D5. A decoy wears its launcher's shape

- **The field.** `DecoyContactMerge.imitate` runs the silhouette contributor over the decoy's launcher, so a
  classified decoy carries `HULL_SILHOUETTE` exactly as a classified hull does (`DecoyContactMergeTest`, through the
  real merge).
- **The shape.** `DecoyShapes` maps the ship behind each contact to the hull whose shape it wears: itself for a hull,
  its launcher for a decoy, read from the observer's own projection of it. The replication keeps that mapping for as
  long as the contact is held, so a decoy whose projection has expired goes on wearing its launcher's last-seen shape
  and stops changing, exactly as a hull that went out of sight does.
- **Byte for byte.** A decoy's shell is its launcher's, so two contacts with one shell may be a hull and its decoy (D2).

**This does not make decoys indistinguishable.** A classified decoy still carries none of the component, shield or
combat-status fields a classified hull does, because `imitate` copies only the silhouette contributor. That set of
tells predates this record and is the decoy work tracked under #220. This record adds no new tell: the silhouette
field, the shell, its timing and its bytes all follow the launcher.

### D6. Orientation is not disclosed yet

The plan had `DEEP` disclose a quantised attitude. It is left out here: a decoy's attitude would have to be modelled
(launch attitude plus bounded drift) so that attitude is not a tell, and that is its own piece of work.

Until then every shell turns about its own vertical on the glass, as the class glyph did, and points nowhere in
particular. Nothing claims an attitude that was not disclosed.

### D7. Drawn where the class glyph was, while the report allows it

- **Client state.** `HullSilhouetteClientState` keeps the last 16 shells by token. It is not pruned by the report: a
  shell can arrive a tick before the report naming its contact, and a token is never reused (ADR-0031 D9).
- **Entitlement.** A shell is drawn only while the current report still carries its contact with
  `HULL_SILHOUETTE`. A contact that has decayed to a bare detection is drawn as the class glyph again.
- **Outline.** `SilhouetteOutline` turns a shell into its corners once, on arrival, merging each straight run into a
  single edge. It draws only the edges where faces of different directions meet, so a box is twelve lines, not a
  grid.
- **Drawing.** `SeatScreenHud` draws it on the target glass with `SilhouetteHologram`, at the same tilt and depth
  shading as the glyph, sized by the size band and coloured by the relation.
- **Fact text.** The plot and the Science console word the field as "shape resolved".

## Consequences

- The seat's target glass shows the contact's real exterior, from disclosed data only, at `BETTER` and `DEEP`. A
  `BASIC` contact still shows the class glyph.
- **Network.** At most one shell a second per observer, each at most 2 KiB, typically a few hundred bytes. Nothing is
  re-sent unchanged, and there is no per-tick cost while nothing changes.
- **The contact budget grows by 8 bytes.** The flag is two bytes in every contact that carries it. A saturated `BETTER`
  Tactical contact went from within 240 bytes to 242, so `KnowledgeBudget.CONTACT_BYTES` is now 248 (ADR-0031's
  amendment). Every tier's refresh still fits: S needs 8,824 of its 9,824 bytes.
- **Server.** At most 24 section reads a tick across all hulls, shared among them, and only for demanded hulls.
  Nothing when nobody designates or classifies anything.
- **Tests:**
  - `HullOccupancyTest`: exterior only, a breach opens the room behind it, proportions, a short hull spread over the
    whole grid, only blocks the adapter reports solid.
  - `HullSilhouetteCodecTest`: round trip, the cap, malformed input, refusal of non-canonical encodings, a 20,000-case
    fuzz.
  - `HullSilhouettePipelineTest`, through the Ship API's section reads:
    - `BASIC` is owed nothing and nothing is scanned;
    - `BETTER` gets the coarse shell once;
    - `DEEP` gets the fine shell without the interior;
    - a breach is sent again;
    - a contact out of sight is not sent its hull's later changes;
    - a contact designated only after it was lost is sent nothing;
    - a decoy mapped to its launcher wears its shell byte for byte.
  - `DecoyContactMergeTest`: a classified decoy carries the silhouette field through the real merge, and `DecoyShapes`
    maps it to its launcher until its projection expires.
  - `SilhouetteOutlineTest`: corners, not seams; straight runs merged.
  - `DisclosureMatrixTest`: still holds the matrix's invariants with the new row.

## What this does not do

- **Orientation** (D6).
- **The Tactical console and the viewscreen.** Their 3D target viewport is milestone P4b (Tactical v3), which will
  draw this same shell through `HologramRenderer`. This record puts the shell on the seat's glass only.
- **Weak points and subsystem markers on the shell.** Plan §5.3 puts these on the shell from the existing
  `DEEP`-gated fields. They are not drawn yet.
- **A statistical decoy test.** The plan asks for one in the style of #220. No such harness exists in the tree yet,
  and decoys are already distinguishable by other fields (D5).
- **A live run.** No real-client run of a shell arriving has been made yet.

## Alternatives considered

- **The shape as a contact field.** It would break ADR-0031 D11's per-contact byte budget by an order of magnitude,
  and the report's resend cadence would resend it every 20 ticks.
- **Meshing the client's own blocks of the target.** Rejected in plan §5.3: decoys, interiors and identity all leak.
- **A worker thread with an immutable snapshot.** Section reads are game-thread, the fold into two bitsets is cheap,
  and the flood fill is over at most 34³ cells. A snapshot would copy the whole hull to save a few hundred
  microseconds spread over ticks.

## Amendment — designated Tactical exterior

The observer with a weapons grant may receive a finer exterior of the designated contact when both the
contact and the firing solution have reached DEEP. The exterior is still computed from the observed
shape, including a decoy's borrowed shape, using the same outside flood fill, history, freshness and
settle rules. Neither the extent in blocks nor the interior is transmitted. The existing markers remain
limited to the cells independently disclosed by the report. A change of designation or tier removes
eligibility. Other contacts keep the original 16 and 32 cell grids.

The optional grid has a fixed longest edge of 100 and at most 160,000 cells. Its occupancy is folded
from the same section visits. A version 3 payload carries format 2, the marker count (including zero),
the markers and one zlib stream of the raw grid. Its decoded length must match the grid exactly and
it must consume the entire stream. The sender tries 32 and then 16 if detail exceeds the existing
2,048 byte cap. No extra packet or increase in cadence is allowed. Versions 1 and 2 retain their
original size checks and canonical representations. The matching client and server build is required
for a seat receiving version 3.
