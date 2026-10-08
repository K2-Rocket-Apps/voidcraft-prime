# Issue #139 — in-world contact sheet and client frame cost

Evidence for [Issue #139](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/139)'s
visual-review and client-cost acceptance criteria, taken from a real development client.
This is evidence tooling. It is not a gate and not part of the mod.

## What it does

`capture.sh` copies `VisualLanguagePreview.java.txt` into the client module, registers it from
`VoidcraftClientBootstrap`, launches `./gradlew runClient` under `xvfb-run` (software rendering),
and removes both edits on exit, including when the run fails or is killed. The harness creates a
superflat creative world and, from the client tick:

1. places every registered `voidcraft:` block (95 at the time of writing) in a gallery and
   photographs each one from the same pose, failing the run if a block's baked model is the missing
   model or its sprite is `missingno`;
2. photographs reactor heat 0–3 and power-conduit load 0–3 at midnight;
3. builds one hull section (plating, capital armour and plate, markings, viewport band, nozzles,
   reactor, emitters, ribs, conduits, catwalk, grate, consoles) and photographs it at about 4 m,
   14 m and 40 m;
4. builds three scenes, waits until the chunk builder reports nothing pending or uploading for 40
   ticks, and times every rendered frame for 15 s:
   - **interior**: a closed 33×9×33 hull room with a grate floor, conduit runs every fourth row,
     light strips, ribs, six 25-block rows of consoles and machinery, and two catwalk mezzanines;
   - **exterior**: a 64×24×48 hull seen from outside, with capital armour and plate, markings,
     viewport bands, sixteen thrusters, emitters, phaser arrays, main engines and beam mounts;
   - **worst**: a solid 24×24×12 block layered from every open model (grate, catwalk, rib, power
     conduit at load 3, coolant conduit) — the case where none of those blocks hides another.

It also logs the GL renderer, CPU, options, the block atlas's size, mip levels, sprite count and
memory, and the machine's load average at each measurement.

Run it with the same harness against two trees: a worktree at `46d95788`, the commit before Issue
#139's production pass (the Layer 1 placeholder assets), and the production pass. The block set is
identical in both. The difference is all of #447, not only its textures: the custom models, the
`noOcclusion` open shapes, the reactor `heat` and conduit `load` properties and their light levels,
and the server-side emissive projection — plus whatever else merged in between (one shield/TNT
fix, which touches no block or asset).

```sh
git worktree add --detach ../voidcraft-prime-baseline-139 46d95788
h=verification/issue-139-visual-language/capture.sh
$h /tmp/vl-prod1 && TREE=../voidcraft-prime-baseline-139 $h /tmp/vl-base1 &&
    $h /tmp/vl-prod2 && TREE=../voidcraft-prime-baseline-139 $h /tmp/vl-base2
python3 verification/issue-139-visual-language/compose.py /tmp/vl-prod1+/tmp/vl-prod2 \
    /tmp/vl-base1+/tmp/vl-base2 verification/issue-139-visual-language/evidence
```

`capture.sh` needs Java 17 (it looks in `JAVA_HOME`, `/usr/lib/jvm` and `~/.gradle/jdks`) and
`xvfb-run`; `VISUALLANG_DISPLAY=host` uses `$DISPLAY` and the real GPU instead. It exits non-zero
unless the harness reported `DONE`, no `voidcraft:` model logged a missing texture, every block
resolved to a real model whose every quad has a real sprite, every block shot exists, and all three
scenes reported frame times after the chunk builder had settled (a scene that never settles fails
the run rather than being measured).

## Evidence (runs of 2026-10-08)

Production is `9fd5d47e` (main after #447); the baseline is `46d95788`. Four runs on the same host,
alternating production, baseline, production, baseline, between 21:51 and 22:05 UTC, at 1280×720,
render distance 12, Fancy graphics, smooth lighting, 4 mip levels, vsync off, 260 fps cap. The
pictures come from the first run of each side.

- [`evidence/contact-sheet.jpg`](evidence/contact-sheet.jpg) — all 95 blocks in-world, production.
- [`evidence/contact-sheet-baseline.jpg`](evidence/contact-sheet-baseline.jpg) — the same frames
  with the placeholders.
- [`evidence/section-close.jpg`](evidence/section-close.jpg),
  [`section-medium.jpg`](evidence/section-medium.jpg), [`section-far.jpg`](evidence/section-far.jpg)
  — placeholder above, production below, at about 5, 14 and 41 m.
- [`evidence/emissive-night.jpg`](evidence/emissive-night.jpg) — reactor heat (back row) and conduit
  load (front row), 3 on the left down to 0 on the right.
- `evidence/scene-*.jpg` and `evidence/scene-*-baseline.jpg` — each timed scene as it was measured;
  `evidence/gallery-overview.jpg`.
- `evidence/frames.md` — the table below, generated; `evidence/frames-*.txt` and
  `evidence/host-*.txt` — the raw harness lines and host description of each run.

### Frame cost against the 50 ms budget

[`docs/visual-language.md`](../../docs/visual-language.md) states the budget before measurement:
a dense interior and a dense exterior at fixture scale stay at or under a 50 ms mean frame on a
development machine, software rendering included. The worst case is reported, not budgeted.

| Scene | Assets | Run | Frames | Mean ms | p50 | p95 | p99 | Max | Over 50 ms | 1-min load | Within 50 ms mean |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|
| interior | placeholder | 1 | 698 | 21.48 | 21.03 | 25.09 | 27.61 | 32.35 | 0 | 12.21 | yes |
| interior | placeholder | 2 | 621 | 24.13 | 24.25 | 28.32 | 30.34 | 35.66 | 0 | 14.52 | yes |
| interior | production | 1 | 392 | 38.22 | 36.11 | 47.81 | 59.15 | 66.85 | 14 | 16.37 | yes |
| interior | production | 2 | 399 | 37.52 | 35.43 | 48.43 | 52.98 | 56.97 | 9 | 18.49 | yes |
| exterior | placeholder | 1 | 725 | 20.69 | 19.89 | 25.14 | 38.33 | 47.67 | 0 | 11.80 | yes |
| exterior | placeholder | 2 | 619 | 24.20 | 24.75 | 29.19 | 32.24 | 41.40 | 0 | 13.29 | yes |
| exterior | production | 1 | 731 | 20.51 | 19.98 | 24.81 | 26.47 | 33.32 | 0 | 16.48 | yes |
| exterior | production | 2 | 762 | 19.69 | 19.28 | 23.60 | 26.24 | 29.47 | 0 | 16.49 | yes |
| worst | placeholder | 1 | 811 | 18.50 | 18.09 | 22.35 | 25.36 | 29.60 | 0 | 12.08 | yes |
| worst | placeholder | 2 | 784 | 19.13 | 18.85 | 23.63 | 26.62 | 31.31 | 0 | 16.00 | yes |
| worst | production | 1 | 286 | 52.40 | 51.73 | 56.54 | 75.98 | 87.25 | 251 | 16.57 | **no** |
| worst | production | 2 | 269 | 55.61 | 51.77 | 76.51 | 85.92 | 89.21 | 200 | 16.24 | **no** |

Every scene in every run settled (the chunk builder reported nothing pending or uploading for 40
ticks) before it was timed for 15 s.

Host: AMD Ryzen 7 8845HS (8 cores, 16 threads), 60 GiB RAM, Linux 7.1.4 (Fedora 44), OpenJDK
17.0.17. Renderer: Mesa llvmpipe (LLVM 22.1.8, 256-bit), OpenGL 4.6 core, Mesa 26.2.3 — software
rendering on the CPU, not the machine's RTX 4070 Mobile or Radeon 780M.

Block atlas: 1024×512 with 4 mip levels in both trees, 2,793,472 bytes including mips (computed
from the atlas's size and mip count, not measured from the driver). The production pass adds 7
sprites (139 to 146 `voidcraft:` sprites, 1,725 to 1,732 in total) — the load variants and the
custom-model parts — and does not grow the atlas.

**Reading it.**

- Both budgeted scenes are within 50 ms in both runs. The exterior costs the same as with the
  placeholders (about 20 ms against 22 ms).
- The dense interior is **about 1.7 times** the placeholders' cost (37.9 ms mean against 22.8 ms)
  and its tail now crosses 50 ms (9 and 14 frames of about 400). It is within budget, with about
  12 ms of headroom on this renderer.
- The worst case is **about 2.9 times** the placeholders' cost (54.0 ms against 18.8 ms) and over
  50 ms. It is a solid 24×24×12 mass of grate, catwalk, rib and both conduits. With the
  placeholders those were full cubes, and a solid mass of cubes draws only its outside; now they are
  open shapes that occlude nothing, so every face of every block is drawn. That is the inferred
  cause — this harness counts frames, not vertices — but it is the only part of #447 that changes
  what a solid mass of those blocks hides. The interior's extra cost is probably the same effect at a
  smaller scale — its floor, mezzanines and conduit runs are those blocks, and through the open
  grate the camera now sees the conduit runs and ribs behind it — but that is not isolated either.
- Twelve layers of open models stacked solid is not a shape a ship is built from. It is here to put
  a number on the ceiling.

**What this does not prove.**

- Nothing here measures a GPU. llvmpipe puts rasterisation on the same CPU cores as the game, so its
  numbers are a pessimistic bound for the same scene on hardware.
- Other agents' clients were running on the host throughout. The 1-minute load average was 11.8 to
  16.0 for the baseline runs and 16.2 to 18.5 for the production runs, so production ran on the
  busier machine. That can inflate production's numbers; it does not explain the interior and
  worst-case gaps, because production's exterior ran no slower under the same load.
- Two runs of each, alternating. The runs agree within about 3.5 ms on every mean, but this is not a
  statistical comparison, and the percentiles are within-run.
- The pictures are evidence for a judgement; they do not make it. Visual-direction approval is the
  owner's call (Issue #139's 2026-10-08 update).

### What the pictures show, plainly

- `hull_marking` and `hull_marking_light` render as flat near-black and off-white cubes. That is
  [ADR-0070](../../docs/decisions/0070-component-classes-and-capital-armour.md) D6: they are flat
  paint for lettering on a capital hull, not textured plating.
- The `_light` and `_capital` component variants share their standard block's look by design
  (ADR-0070); they differ in their class marks, which are small at gallery distance.
- At night, conduit load 0 to 3 is a clear brightness ramp: each band has its own model and its
  own block light. Reactor heat 0 to 3 changes only the block light the core emits, as the emissive
  rules in `docs/visual-language.md` say (glow is block light); the model is the same at every band,
  so at the distance of `emissive-night.jpg` the four reactors differ only faintly.
