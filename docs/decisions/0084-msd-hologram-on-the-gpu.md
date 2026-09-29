# ADR-0084: The Master Systems Display's hologram on the GPU

- **Status:** **Accepted**
- **Decision date:** 2026-09-29
- **Owning request:** the repository owner's report on the USS Cosco (Issue #279): the Captain's Master
  Systems Display was "too 2D ... fix this hologram". There is no separate GitHub issue.
- **Amends:** [ADR-0061](0061-whole-ship-systems-display-and-the-captains-feed.md) D7 (how the hull's
  shape is derived and bounded) and D8's hologram bullets (additive, CPU-projected, orthographic,
  24,576 faces, 16,384 cells a frame). Nothing that crosses the wire changes: D1 to D6 stand.
- **Developer guide:** [`docs/ship-systems-display.md`](../ship-systems-display.md).
- **Verification:** every build runs
  - `HullVoxelsTest` — the store reads back exactly, clips to the extent, compares canonically,
    refuses writes once frozen, and holds a Cosco-sized hull within 8 MB;
  - `HullScanTest` — no step past its cell budget, a step stops on its clock, an unchanged hull reports
    nothing, one changed block names exactly its section, and the power cap is reported;
  - `HullMesherTest` — greedy merging, every exposed face covered once and nothing else across region
    boundaries at one- and two-block cells, the surface closed with outward normals (the divergence
    theorem gives back the block count), counter-clockwise winding, and the feature edges;
  - `HologramModelTest` — the first scan meshes everything, an unchanged rescan nothing, a changed
    block only the regions it touches, a stale job is refused, and past the budget the hull is meshed
    coarser;
  - `HoloCameraTest` — the ship's centre at the stage's, never a mirror, a slight perspective, and the
    GPU's matrices giving exactly the points and depths the CPU places the overlays at;
  - `HologramBudgetTest` — a million-block hull over the Cosco's own extent, and a checkerboard;
  - `CoscoHologramTest` — the Cosco herself, from the blocks her generator emits;
  - `HullDecksTest`, `HologramLookTest`, `StageFooterTest`, `SystemsDisplayLayoutTest.footerNeverOverlaps`
    and `CaptainConsoleTextAuditTest` (the footer, the shield plan's labels, in the font the game ships).

  The three shaders were compiled and linked, and the Cosco rendered through the production vertex
  writer, camera and look, under a GL 3.2 core context on Mesa llvmpipe (the context Minecraft asks
  for) by an offline harness kept outside the repository. Nothing here was run in Minecraft by the
  author; `verification/systems-display/capture.sh` is the live check.

## Context

The owner ran the Cosco — 1,180,202 blocks over a 266 × 156 × 523 extent — and photographed the display:
a generic blue ellipsoid (the shield wireframe) round two or three over-bright white and yellow blobs,
with the status note and the controls hint printed over each other at the bottom. Three causes, all
in ADR-0061 D8's hull:

- **Resolution.** `SchematicVoxels` held a byte a cell up to 262,144 cells and `SchematicMesh` at most
  24,576 faces, so the Cosco — twenty-one million cells, 1.8 million exposed faces — was drawn from 4-
  and 8-block cells.
- **No depth.** Every face was projected on the CPU every frame and added up: where plates overlapped
  the light saturated to white, and nothing said which surface was in front.
- **No perspective and no light.** An orthographic projection and a shade by facing gave the eye no
  depth cue at all.

## Decisions

### D1. The hull at one block a cell, read within a frame budget

`HullVoxels` stores the client's blocks a 16-cube section at a time — aligned to Minecraft's own chunk
sections — with a palette: an empty section is a null, a section of one family its palette, anything
else 1, 2 or 4 bits a cell. It covers any extent up to 1,024 blocks a side and 2^27 cells (600 × 320
× 640 fits). The Cosco's store is **1.40 MB**. The encoding is canonical, so two sections hold the same
cells exactly when their encodings are equal.

`HullScan` reads it on the render thread, the only thread that may read the client's blocks, a whole
section at a time: a section the client holds nothing in costs a null check, and a step stops before a
section that could take it past **262,144 cells**, and after any section once its clock runs out —
**0.75 ms** a frame, **1.5 ms** while nothing is shown yet. A block state's family and facing are
resolved once per state. Each section read is compared with the same section of the last pass; the pass
reports exactly which sections changed and whether anything did. The hull is read again every two
seconds, as before.

### D2. Meshed off the render thread, from frozen snapshots, only where it changed

A finished pass's store is frozen and handed to `HologramModel`, which divides the hull into regions of
64 mesh cells a side and issues a job for every region a changed section, grown by one block, touches.
An unchanged hull issues nothing, however often it is read. Jobs run on two daemon threads
(`ShipHologram`); each region is read with a one-cell halo so a face on its boundary is decided by the
block beyond it, and each region owns its faces and edges exactly once.

`HullMesher` greedy-meshes a region: for each direction and layer, the faces it shows are laid out as a
mask of family codes and swept into maximal rectangles of one family, each with its outward direction.
It also finds the feature edges — a grid edge with one, three, or two diagonal cells of the four round
it filled — and joins runs of them along a line. The worker writes the region's vertices in Minecraft's
position-colour-normal layout into native memory that is freed whether the bytes are uploaded, stale
or orphaned.

Every job carries its region's version and the model's generation; a stale job's mesh is dropped. The
generation moves when the grid does — a new extent, or a coarser cell — and the last complete generation
is drawn until the new one is whole. A generation past **1,500,000** quads and edge segments (120 MB of
vertices) is meshed again from cells twice the size; a single region past an eighth of that sends the
whole hull coarser at once and has no bytes written, and a generation already past the budget uploads
nothing more. The Cosco fits at one block a cell (D8).

### D3. Uploaded once, drawn with one matrix

The render thread hands the GPU at most **4 MB** and about **1 ms** of finished vertices a frame, beyond
the first region. Each region is a vertex array on Minecraft's shared sequential quad index buffer,
bound again at every draw because that buffer grows and widens in place. Turning, tipping and zooming
the hologram changes only the model-view-projection matrix: no hull face is projected on the CPU.

### D4. One slight-perspective camera for the hull and every overlay

`HoloCamera` stands four scene radii from the ship's centre, turned about her vertical and tipped over
her, with the scale at her centre that ADR-0061's orthographic fit gave each mode — so each mode's
framing is unchanged — and zoom narrows the lens rather than moving the camera. It is a rotation, never
a mirror (ADR-0062). Its projection is off-centre, covering the viewport the hologram may draw in with
the ship's centre at the middle of the stage.

Every overlay mark is placed on the CPU with the same camera's `project`, which returns the GUI pixel
and the normalised depth, and drawn through a projection that passes that depth through. Marks are
drawn twice, depth-tested against the hull: where the hull is in front of them, dimmed (to between 30
and 55% at full hull weight, less dimmed the fainter the mode draws the hull); where it is not, in full.
The shield bubble's far side passes behind the ship, the sensor ring through her, and a reactor inside
her glows through the plate over it. What each overlay says is still only the server's projection.

### D5. It reads as a hologram

Three core shaders (`voidcraft:hologram_hull`, `hologram_edge`, `hologram_overlay`), GLSL 150 as
Minecraft's own, registered through Fabric's core shader callback:

- **Depth pre-pass, then colour.** The hull is drawn once writing only depth and once with `LEQUAL`,
  added as light: each pixel shows the one plate nearest the viewer.
- **Light.** Lambert against a key light fixed above the viewer's left shoulder, over a 30% ambient; a
  fresnel rim where a plate is seen edge-on; panel lines ruled across the plates at the finest spacing
  that keeps them seven pixels apart, fading where perspective crowds them; an exposure curve so light
  piles toward white without clipping.
- **Hologram.** Soft scanlines, a scan band climbing through the hull and a gentle shimmer. Reduced
  motion stills the scanlines, removes the band and stops the shimmer; reduced flashing stops the
  shimmer.
- **Edges.** Feature edges stretched a GUI pixel wide on screen, pulled a sixth of a cell toward the
  eye so they beat the plate they lie on, blended by taking the brighter so a bundle of steps on a
  curved hull cannot pile into a white bar, and each faded by its own length on screen: from afar only
  the long structural lines of a large hull show, and drawn near every fold does.
- **The mode's palette.** Each family's colour and emphasis — the hull in the mode's tint, systems
  outside the mode receding — come from the mode's eased transition as uniforms, so a mode change still
  swings and cross-fades.

Minecraft loads core shaders inside one reload, and a program a driver refuses throws out of all of it.
Each of these is registered inside its own guard: one that fails is logged and left absent, and the
hologram falls back to vanilla's position-colour shader — a depth-tested hull in its vertices' own lit
colours, without edges — rather than the game failing to start.

### D6. An interior cutaway

`HullDecks` finds the decks from the blocks alone: a layer holding at least 1.8 times the blocks of the
emptiest layers two and three above and below it, and at least as many as its neighbours, is a floor; a
double-thick floor is one, at its upper layer. On the Cosco it finds 28 floors, every five blocks. **I**
cuts the hull away above the widest deck, just under the floor above it; **]**/**[** (or Page Up/Down)
step it. The shaders discard everything above the cut, and a back face that becomes the nearest surface
there — the inside of cut plate — is drawn flat and pale as the section. Rooms above the cut, their
labels and power runs above it are not drawn; systems' marks are, dimmed through the hull.

### D7. The words along the bottom, and the text audit

`StageFooter` places the status note, the cutaway's deck and the hint: each has a row of its own unless
two fit side by side with a gap, the note keeps the bottom row, the hint is dropped before it would
overlap or leave the stage, and the footer never takes more than half the stage. The pinned alerts and
the hologram's tags keep clear of it. The same audit found two more overlaps in the display's text, both
fixed: a chip's figure at normal size was not fitted to the room beside its ring gauge, and the shield
plan's dorsal and ventral labels were hung from the plan's own edges and met in its middle.

### D8. Measured

On the review container (a shared cloud VM, Java 17, no GPU), by the tests above:

| Hull | Blocks | Store | Exposed faces | Quads | Edges | Vertices | Mesh time |
|---|---|---|---|---|---|---|---|
| The Cosco (`CoscoHologramTest`) | 1,180,202 | 1.40 MB | 1,825,566 | 296,631 | 424,277 | 57.7 MB | 1.4–1.7 s, one thread, 135 regions |
| Cosco-sized synthetic (`HologramBudgetTest`): an ellipsoid over her 266 × 156 × 523 extent, one plate thick, decked every 12 blocks | 1,172,857 | 3.65 MB | — | 328,168 | 412,536 | 59.3 MB | 1.6 s, two threads, 135 regions |
| 192 × 128 × 192 checkerboard | 2,359,296 | — | — | settles at 2-block cells: 36 | | | 0.6–1.0 s |

These are off-thread times on a slow machine: they are how long the Cosco takes to appear the first
time the console is opened, not a frame's cost. A frame's cost is bounded by D1 and D3 and was not
profiled in a live client for this record; the live run is where it is measured.

## Review

This work has not yet been through an independent review by a separate agent context. The offline GL
harness found one defect before it was committed: a depth clear with the depth write mask left off by
the previous pass keeps the last frame's depth, and the next pre-pass fails wherever the old hull was
nearer. `HologramRenderer` sets the mask before every clear. A reviewer should be briefed on the GL state
the display leaves behind for the rest of the GUI, the worker's native-memory ownership, and whether
the overlays' depth really registers on a real GPU.

## Consequences and known limitations

- **GPU memory is held between openings.** The last ship's hologram — 58 MB of vertices for the Cosco
  — stays on the GPU until the client disconnects or a Captain's console on another ship is opened,
  so reopening is instant. Meshes finished while the console is closed wait, in native memory, for it
  to open again; they are at most one generation's.
- **The first opening of a large hull takes seconds.** The Cosco is read in a few hundred frames at
  0.75–1.5 ms each and meshed in a second or two on two threads; the overlays are drawn meanwhile and the
  footer says "Scanning hull…".
- **Deck numbers are the display's own.** The cutaway counts the floors it found from the top; a hull's
  own deck plan (the Cosco's 29 decks) may number them differently.
- **The look depends on the driver.** The shaders were compiled on Mesa only. A driver that refuses one
  gets the vanilla fallback, logged once per reload.
- **An edge is one GUI pixel wide** and is faded by its length on screen, so from afar a large hull
  shows only her long structural lines.
- **A room is still its bounding box**, as ADR-0061 records; the cutaway drops a box whose floor is above
  the cut and clips one that crosses it.
- **The hull is the blocks the client holds.** A section the client has not loaded reads as empty until
  a later pass reads it.
