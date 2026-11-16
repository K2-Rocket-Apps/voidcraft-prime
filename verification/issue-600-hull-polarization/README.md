# Issue #600: hull polarization on capital hulls — live evidence

Real Minecraft 1.20.1 development client with its integrated server, on the owner's class of hardware:
**NVIDIA RTX 4070 Laptop GPU, AMD Ryzen 7 8845HS**, Windows, 1600×900 window, VSync off, render distance 14,
vanilla renderer (no Sodium/Iris). A background CPU/GPU miner on the machine was paused for the measurements.
Profile: `-Dvoidcraft.defense.renderProfile=true` (`HullFieldProfile`), one line per 10 s window: whole-frame time
p50/p95/p99 and FPS, the hull-field pass's own CPU time, faces on the GPU, CPU quads, draw calls, uploads and the render
thread's allocation per frame. "Before" is `develop` (fea51092a…origin/develop at the time) with only the same profiler
hooked in; "after" is this branch. Same world, same arena cell, same camera (`/tp` to a fixed offset), HUD on.

## Root causes (each confirmed live or by the code paths named)

1. **Half the hull.** The client skin kept at most 60,000 faces, scanned bow-to-stern in z order, so a capital hull's
   skin simply stopped at a transverse plane. Live, the original code logs `ADR-0148 skin for ship 41: 60000 faces (cut)`
   for a Bastion whose exterior is 87,014+ faces; the blueprint probe gives a Tempest 82,256. A 90,000-face per-frame
   budget across every ship and pass capped it further. **Adding emitters could not help**: the missing faces were not
   in the skin at all.
2. **Emitters the clients never heard of.** The replicated state carried 32 emitters; a Bastion already fits 24 and the
   server coordinates coverage over 63. Emitters fitted after the 32nd protected her while no client drew them.
3. **Interior lit.** (a) The client snapshot treated any block with an empty collision shape as air — an *open*
   atmosphere door (`AtmosphereDoorBlock` returns `Shapes.empty()` when `OPEN`), torches, signs, buttons — so its outside
   flood poured through open airlocks into corridors and rooms, where the server's shell (any non-air block is hull)
   stops. (b) Valkyrien Skies' *client* ship box can lag her blocks (live: a 7×1×7 assembly-plate box while she already
   spanned 95×42×192; in another run 83 wide while she was 90). A snapshot box short of her slices her open at the box
   plane: the outside floods in through the cut and paints her interior, and everything beyond the plane is unskinned.
4. **Server shell coarse on a Tempest.** Above 2,000,000 padded cells the server skipped its flood and counted every
   block as exterior; a Tempest is 3.09 M, so the server polarized her interior while clients (correctly) drew only her
   outside.
5. **~22 FPS.** Every face of every polarized hull was transformed (4 × double matrix), allocated (`float[12]` + a record),
   coloured and uploaded through the Tesselator **every frame**, and each moment (hit ripple) re-walked all faces.

## Fixes

- Skin: every exterior face, no cap (bounded by an 8 M-cell box, the same bound the server now floods to); built off the
  render thread; coverage and spread are the server's own rule (`ExteriorShell#within` radius, `HullFieldSystem#reached`
  front at 0.6 blocks/tick with its half-block tolerance), so what is drawn polarized is what is protected.
- GPU path: the skin is uploaded **once per build** into its own VAO (`HullSkinMesh`) and `voidcraft:hull_skin` animates
  spread, idle glow/shimmer, band, flicker, collapse fade and every ripple from uniforms. One draw call per ship; ripples
  batched 32 per additive pass, never dropped. CPU fallback (shader pack active, program failed) runs the identical
  arithmetic (`HullSkinLook`).
- Snapshot: any non-air block is hull (the server's rule); read by chunk section, empty sections skipped; waits only on
  her own columns; the box is grown wherever her blocks reach its pad; rebuilt when an air/hull/field transition or a
  chunk load touches her (no sooner than the server shell's 40-tick refresh), not on a blind timer.
- State carries 63 emitters; an emitter without a coverage slot is presented offline.
- Server shell: flood is incremental (262,144 cells a tick across every hull) up to 8 M padded cells — exact on a Tempest,
  no tick spike.

## Results (same scene, same client/GPU)

### USS Bastion (24 emitters, every section 100 % covered server-side), polarized

| | FPS | frame p50 | p95 | p99 | hull pass p50 | hull pass p95 | render-thread alloc/frame | draws | skin |
|---|---|---|---|---|---|---|---|---|---|
| OFF, before | 55.1–56.3 | 17.5–17.9 ms | 20.7–21.3 | 21.9–25.6 | 0.04 ms | 0.06 ms | ~0.5 MB | 0 | – |
| **polarized, before** | **25.0–26.1** | **37.9–39.5 ms** | **42.4–46.2** | **44.1–61.7** | **19.6–20.4 ms** | **22.7–24.2 ms** | **51.6 MB** | 2 (60,000 CPU quads) | **60,000 faces (cut)** |
| OFF, after | 60.2–61.2 | 15.9–16.1 ms | 19.1–19.9 | 21.3–25.0 | 0.04 ms | 0.06 ms | ~0.6 MB | 0 | – |
| **polarized, after** | **55.3–62.0** | **15.9–17.7 ms** | **18.8–22.5** | **20.7–28.9** | **0.05–0.06 ms** | **0.08–0.11 ms** | **~0.6 MB** | **1** | whole hull (168,690 GPU faces in this run*) |

Polarization went from costing ~30 FPS (−55 %) to costing nothing measurable (within window-to-window noise of OFF);
the pass's own CPU time fell ~350×, per-frame allocation by ~51 MB (GC churn gone). With the HUD hidden the same
polarized scene runs at 192–201 FPS (p50 4.8 ms) — the hull field is no longer a factor in the frame.

\* That run predates the box-growth fix and so drew an over-large skin; the performance is a worst case. With the fix,
fresh spawns at the same arena give **client 40,114 vs server 38,748** and **client 42,319 vs server 40,953** exterior
cells (`after-cell-check.log`, `after-box-growth.log`): agreement within ~3 %, the server's shell refreshing on its 40-tick
cadence while she settles.

### Endeavour (2,910–3,016 faces), polarized, same scene

| | FPS | frame p50 | p95 | p99 | hull pass p50 / p95 | alloc/frame |
|---|---|---|---|---|---|---|
| before | 61.7–64.6 | 16.3–17.1 ms | 19.9–20.7 | 22.0–23.5 | 0.77 / 1.02–1.05 ms | 2.96 MB |
| after | 70.2–72.8 | 14.4–14.8 ms | 17.5–18.9 | 19.7–21.6 | 0.05 / 0.07–0.08 ms | 0.50 MB |

### Coverage, measured on the frames

`before/bastion-polarized-BEFORE.jpg` vs `after/bastion-polarized-AFTER-same-scene.jpg` (same camera, HUD hidden),
polarization-blue pixels (B − R > 25) per eighth of the frame, left to right:

| band | 3 | 4 | 5 | 6 | 7 |
|---|---|---|---|---|---|
| before | 424 | 1,712 | 3,786 | 3,358 | 2,706 |
| after | 2,941 | 3,925 | 3,841 | 3,358 | 2,706 |

The end of the hull the old cut dropped (bands 3–4) is lit after; already-lit and background bands are unchanged.

### Frames

`after/`: idle glow, a hit ripple, the collapse fade, reactivation from the emitters (t≈0 and spreading), the Endeavour
polarized; `before/`: the original code on the same Bastion. Logs: `before-original-code.log`, `after-run1.log`,
`after-same-scene.log`, `after-cell-check.log`, `after-box-growth.log` (profile, skin and server `inspect defense` lines).

## Not shown live, and why

- **Tempest with ~20 emitters live.** She spawns with no hull-field emitters (server: `shell=0`), and a fitted emitter
  stays online only on served power (it drops offline 20 ticks unpowered), so twenty working emitters means wiring them
  into her power network. Covered instead by `HullSkinProbeTest` on her real hull data (82,256 faces, whole bow to stern,
  >60,000) and the Bastion with her 24 + 20 more (44 > the old 32 cap), `ExteriorShellServiceTest` (a 2.84 M-cell hull
  flooded exactly over several ticks within budget), and `HullFieldEmitterCapTest`.
- **Server MSPT** was not profiled live; the new server work is the incremental flood, bounded at 262,144 cells a tick
  (`ExteriorShellServiceTest.capitalHullIsExactAndBounded`) and run only on a scan.
- **Dedicated-server multiplayer, Sodium/Iris** were not rerun here. The wire change is a larger emitter cap on the same
  format; under an Iris shader pack the renderer takes the CPU path (same arithmetic, uncapped).
