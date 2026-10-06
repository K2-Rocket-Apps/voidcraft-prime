# Issue #38: space content evidence

Evidence for slice 1 of [Issue #38](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/38) and
[ADR-0109](../../docs/decisions/0109-space-content-framework.md): the data-driven space content, projected to a
real client. The operator's guide is [`docs/space-content.md`](../../docs/space-content.md).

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
- **Anything built or simulated.** An asteroid is a direction and a size in this slice. Mining, stations,
  derelicts, the ion current and vessels are slices 2 and 3.
- **The default pack's coordinates are not reachable on foot.** The Cradle Field is 150 km out for the reasons in
  ADR-0109 D3, so this run reaches it by a dev teleport.
- **Different worlds place rocks differently.** Each fresh world draws its own seed (58, 64, 61 and 52 rocks in the
  baseline of four runs), and identity is asserted *within* a world, across a restart.
