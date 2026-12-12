# ADR-0174: the four new ships in a real Minecraft client

Run on 2026-11-28 in a cloud container, under Xvfb with Mesa llvmpipe software rendering. That shows what a real
client receives and draws. It says nothing about frame times on a real GPU.

## Client start (`scripts/client-smoke.sh`)

PASS. A real development client starts and completes its resource reload, including every supercapital and strategic
blockstate, model and texture. It runs for 45 s and is stopped without errors. The summary is in
[`client-smoke.txt`](client-smoke.txt).

## Hull witness (`scripts/large-hull-visibility-smoke.py`, Issue #494's witness)

The witness runs in a real singleplayer world for each ship. It does the following:

1. Spawns the ship with `/voidcraftdev ship spawn`.
2. Takes a census of every block on the server and on the client: count, solid columns, the active-column set, and a
   SHA-256 over each block's position and state.
3. Requires both sides to agree exactly, and the count to match the ship's measured size.
4. Photographs the ship from four angles out of the framebuffer.

| Ship | Blocks (server = client) | Active columns | SHA-256 (server = client) | Result |
|---|---|---|---|---|
| USS Endeavour 4 | 2,436 | 20 | `12d2a68e…` | PASS |
| USS Endeavour 5 | 2,436 | 20 | `736f5370…` | PASS |
| USS Thessaly | 234,695 | 104 | `36195bab…` | PASS |
| USS Concordance | 147,277 | 148 | `0f602529…` | PASS |

Each `*-witness.txt` holds that run's witness lines. Each `*-report.txt` holds the script's own checks. The
Thessaly's run was interrupted by a container restart after her capture completed; her witness log is whole and its
PASS line is in it.

One photo per ship is kept here; the other three angles stay in the build output:

- [`endeavour4-starboard-high.png`](endeavour4-starboard-high.png)
- [`endeavour5-starboard-high.png`](endeavour5-starboard-high.png)
- [`thessaly-bow-quarter.png`](thessaly-bow-quarter.png)
- [`concordance-dorsal.png`](concordance-dorsal.png)

## What the runs found

- **Expected counts.** The witness's expected counts are measured, not derived:
  - The refits stand 26 blocks more than the Endeavour's 2,410 once spawned.
  - The Thessaly keeps the assembler's 49-block plate, as the Cosco and Tempest do.
  - The Concordance's count has no plate in it.
  - The first run of each ship failed only on a guessed count. Server and client agreed on the blocks every time.
- **Endeavour 4 digests.** Her first run ended with different server and client digests, but only after 20 retries
  that ran solely because the expected count was wrong. Her rerun matched on the first census. The witness now logs
  the differing cells whenever the digests disagree.
- **Concordance length filter.** The witness picks its ship by her Z length. Her bound is 200 cells, but her blocks
  span about 188, so the filter for her is 150.

## After the grid fix (#847)

The grid fix laid six more conduit cells in the Concordance and powered both ships, so their conduits now carry a
lit load band. A rerun of both ([`after-grid-fix-report.txt`](after-grid-fix-report.txt)) passed:

| Ship | Blocks (server = client) | Active columns | SHA-256 (server = client) |
|---|---|---|---|
| USS Concordance | 147,283 | 148 | `852bd98a…` |
| USS Thessaly | 234,695 | 104 | `3fb1ad39…` |

The run before that pass failed the Concordance's digest on 1,586 cells. Every one of them was a conduit's
presentation-only `load` band: the server's census read `load=0` and the client's read `load=1`. The server writes
that band once it commits the load. The witness's retries had refreshed only the client's census and compared it
against the first server census, so they compared two moments, not two copies. A retry now retakes both sides
together. This is the likely cause of Endeavour 4's one-off mismatch above too.
