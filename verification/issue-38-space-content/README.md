# Issue #38: space content evidence

Evidence for slices 1 and 2 of [Issue #38](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/38) and
[ADR-0109](../../docs/decisions/0109-space-content-framework.md): the data-driven space content, projected to a
real client (slice 1, `pr1/`), and made real as blocks (slice 2, `pr2/`, at the end of this file). The operator's guide
is [`docs/space-content.md`](../../docs/space-content.md).

## What is here

| Path | What it is |
|---|---|
| `SpaceContentWitness.java.txt` | The temporary client harness. It reports the sky the client **actually holds** and what its framebuffer **actually shows**. It is a `.java.txt` so no build tool picks it up, and the script copies it in for a run and restores the tree afterwards. |
| `../../scripts/space-content-smoke.sh` | The run. It boots a dedicated server and one real client under Xvfb, and a Python judge prints PASS or FAIL for every assertion. |
| `pr1/summary.txt` | The verdict of the committed run: 25 of 25 assertions. |
| `pr1/far.png`, `sun.png`, `rim.png`, `inside.png` | What the client drew at each stop. |
| `pr1/evidence-lines.txt` | The harness, content and diagnostic lines the verdict was read from. |

Re-run it with `SPACE_CONTENT_EVIDENCE=1 scripts/space-content-smoke.sh` (JDK 17, Xvfb).

## What the run shows

1. A real dedicated server boots the default pack: one type, nine regions, nine distributions and one curated
   rock, `refused=0`, generation 1.
2. A real client teleported into `voidcraft:space` holds exactly the sky the geometry predicts:
   - **far**, 10 km out: the Sun, planets and the Cradle as one dust entry of angular radius **0.29147 rad**
     (the prediction is `atan(3000 / 10000) = 0.29146`), and no individual rock;
   - **rim**, 600 m outside the disc: the dust entry (0.69481 rad) **and** individual rocks;
   - **inside**: the dust entry gone and the rocks in its place.
3. The server and the client agree **exactly** on which rocks the observer is told: 52 on the server, 52 on the
   client, no difference either way.
4. The framebuffer is not the End's violet skybox: it has thousands of bright pixels, four shots that differ from
   each other, and looking at the Sun adds thousands more (its disc and corona).
5. A restart on the same world changes nothing: the same counts, generation and fingerprint, the same 52 rocks at
   the same distances and levels of detail, and a byte-identical `space-objects.dat`.

## What it looks like

Looked at by the author, not asserted:

- `far.png`: a starfield and, on the horizon, the Cradle as a thin bright band: a 3 km disc seen edge-on from the
  slab's own plane, about 17 degrees either side of its centre.
- `sun.png`: the Sun as a clean yellow-white disc with a soft corona.
- `rim.png`: the dust band across the whole horizon with lit rock discs beside it.
- `inside.png`: a few large rocks shaded as lit spheres, bright on the side toward the Sun.

**One thing a reader should know.** The dust is a perfectly thin sheet, while the rocks fill the slab's 384 m
thickness, so in `rim.png` the rocks scatter above and below the band. The wire carries no region radius or
distance (that is the point of it), so the client cannot derive a thickness. It is a limitation of this slice and
is listed in `docs/space-content.md`.

## What it does not show

- **Frame times.** The client runs under Xvfb with Mesa's software rasteriser, so a frame time from it means
  nothing for a player's hardware and none is recorded. Slice 4 measures on the reference server and a real GPU.
- **That it is convincing.** That is a judgement, and the four screenshots are what to judge it by.
- **Sodium, Iris or shader packs.** Only vanilla Fast and Fancy are covered here; the Sodium and Iris matrix is
  slice 4's (ADR-0109 D14).
- **Anything built or simulated, in slice 1's run.** An asteroid is a direction and a size there. Slice 2's run
  (below) builds them; the ion current and vessels are slice 3.
- **The default pack's coordinates are not reachable on foot.** The Cradle Field is 150 km out for the reasons in
  ADR-0109 D3, so this run reaches it by a dev teleport.
- **Different worlds place rocks differently.** Each fresh world draws its own seed (58, 64, 61 and 52 rocks in the
  baseline of four runs), and identity is asserted *within* a world, across a restart.

---

# Slice 2: objects made real (`pr2/`)

`scripts/space-realization-smoke.sh` (with `SPACE_REALIZATION_EVIDENCE=1`) is the run, `SpaceRealizationWitness.java.txt`
its temporary client harness (the same `.java.txt` arrangement as slice 1's) and `scripts/space-realization-judge.py` the
judge: **70 of 70 assertions** in three stages on one machine, a dedicated server and one real client under Xvfb.

| Path | What it is |
|---|---|
| `pr2/summary.txt` | The verdict, one PASS line per assertion with the evidence it was read from. |
| `pr2/station-near.png`, `station-close.png`, `station-above.png`, `rock-near.png`, `wreck-near.png` | What the client drew at each stop. |
| `pr2/station-restart.png` | The station after a server restart, from a new client session. |
| `pr2/evidence-lines.txt` | The harness, server and diagnostic lines the verdict was read from. |

## What the run shows

**Stage A, a fresh world.** A client in spectator is teleported (`tp`, no ship) around the Cradle:

1. With nobody in the dimension nothing is held and no record exists.
2. Approaching, in turn, the station (radius 40, 9,016 blocks), the landmark rock (radius 24, 23,520 blocks) and the
   wreck (radius 22, 2,871 blocks): each is `ACTIVE` with the cause `PLAYER_RANGE` and `realized`;
   `/voidcraftdev space objects verify` finds **every block of the blueprint** in the world; the client is told
   **`SIMULATED`** for it; the client's own scene builder, fed the sky the client actually holds, **draws no glyph** for
   it and would draw one for an ordinary object; and **the same block counts reach the client's own level** (9,016 blocks
   round the station, 23,520 round the rock, 2,871 and **two chests** round the wreck).
3. Both of the wreck's chests hold items (read with `data get block`), and the client's level holds the chests.
4. 230 m from the station's edge, beyond the 160 m the client can see, the station is `ACTIVE` with the cause
   `HYSTERESIS`, its position is **readable** (so its chunk is loaded), the server's own count says all 36 of its chunks
   are resident, and `if loaded` is *false* there: the chunk is held at full status **without ticking**, which is what a
   level-33 ticket does and what only the renewed tickets can explain.
5. Retreating 3 km, the station is `RELEASING` with the cause `GRACE`, is gone after **10 seconds**, its chunk is
   **no longer loaded** a few seconds later (the tickets lapsed), and the client is told the station at its ordinary
   level of detail again: the glyph is back.
6. With `limits.max_active_objects` set to 1 and a reload, an object a player is at stays `ACTIVE` while a second demand
   is `DEFERRED` with `CAP_DEFERRED`, warned **once**; when the player moves to the second, the first (held by hysteresis
   alone) is evicted with `CAP_EVICTED` and the second is admitted.
7. A player standing **inside** the second object (teleported into its cells) is not built into: it is `ACTIVATING` with
   `OCCUPIED`, not realized, the cell they stand in is still air in the middle of an otherwise built rock, the wait is
   logged once; when they step beside it, it finishes.
8. A block a real client breaks in the rock (`startDestroyBlock` as a creative player) marks the rock `modified`.
9. The placer's busiest tick wrote **exactly 2,048 blocks**, its budget, and never more.
10. After the server stops, `space-objects.dat` is schema 2 with a record for every object built, the station and wreck
   realized and untouched, the rock realized and modified.

**Stage B, the same world restarted, the client back.** The records are exactly the ones the first run ended with and
nothing is held. The client first stands **inside the station's ring**, where the keep-out round a player overlaps the
ring's walls (blocks already built): the station's check finishes at once, it is `ACTIVE` and realized with no
`OCCUPIED` event, and the client is told `SIMULATED` with the player standing in it. The station and the wreck are **verified, not built again** (`RESTORED_FROM_SAVE`) and hold exactly the
blocks they did; the rock the client broke a block of is checked for chunks a crash lost and nothing is refilled (**one block still
missing**); **the restart wrote no block at all**; the client is told `SIMULATED` for the station again; and
`space-objects.dat` is **byte for byte** what it was.

**Stage C, no client.** A world whose `space-objects.dat` is garbage and one whose file is from a newer schema (99, with a
valid checksum): each file is left **byte for byte**, procedural placement is off, the log says the file was left in
place, and the curated objects continue.

## What it looks like

Looked at by the author, not asserted (every picture is dim: `voidcraft:space` has no ambient light, so an object is
lit only by its own light blocks and the lightmap's own floor):

- `station-near.png` (120 m from the edge): a flat ring seen side-on with a mast above and below it, the ring's lit
  windows a row of green panes, and the grey rocks of the Cradle's distant glyphs around it.
- `station-close.png` (30 m): the ring's windows read as separate lit panes with a ribbed rim above and below, and the
  mast's docking collar at its top.
- `station-above.png` (150 m above): a wheel: the ring, its spokes, a hub and the mast end-on.
- `rock-near.png`: a lumpy dark block rock, mottled with lighter tuff, with the planets' glyphs beside it; the rock's own
  glyph is gone.
- `wreck-near.png`: the same kind of structure, ragged: the lit windows are gone, and dark and reddish patches mark the
  plates that are burnt or missing.
- `station-restart.png`: the station after the restart, identical to `station-near.png`.

## What it does not show

- **Frame times.** The client runs under Xvfb with Mesa's software rasteriser, so a frame time from it means nothing for
  a player's hardware and none is recorded. Slice 4 measures.
- **A hull trigger.** A hull cannot be spawned in production; `HULL_RANGE` is proved by in-process tests only.
- **Two clients.** One client; the two-player behaviour is an in-process test.
- **That it is convincing.** That is a judgement; the screenshots are what to judge it by. They are dark, and a station
  is a ring, spokes and a hub that a player will read as a station only from a distance; the interior was not
  looked at.
- **A client whose render distance is below the activation range.** It sees neither glyph nor blocks in the band
  between (ADR-0109 gaps).
- **A crash.** The restart is a clean one; the crash behaviour is the verification pass's unit tests.
