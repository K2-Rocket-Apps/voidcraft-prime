# Hull defense: live evidence (ADR-0148, Issue #548)

What a test cannot settle about hull polarization, emergency breach fields, camouflage and the cloak: how they look
from a real client, who sees a cloaked ship, and what they cost a server. Three harnesses, each judged PASS/FAIL per
assertion, none of them part of the mod:

| Harness | What it runs | Judged by |
|---|---|---|
| `capture.sh` + `HullDefenseTour.java.txt` | one real development client and its integrated server under Xvfb, filmed: a USS Strake spawned in `voidcraft:space`, her Tactical and Defense Consoles pressed by their keys, struck with `/voidcraftdev damage inject`, framed by fixed cameras outside and inside her | `judge.py`: the server's own `inspect defense` replies, the client's draw mode per frame, and pixel comparisons of the frames |
| `scripts/hull-defense-multiplayer-smoke.sh` + `HullDefenseMpWitness.java.txt` | a dedicated server and two real clients, A aboard her and B outside her, then a second boot with no client | `scripts/hull-defense-multiplayer-judge.py`: both clients' witness lines, the server's per-player answers, frames from both clients, payload bytes per channel |
| `scripts/hull-defense-server-perf.sh` | a headless dedicated server, N Strakes and an Endeavour, windows of ticks with the fields off, polarized, under fire, breached, camouflaged and cloaked | `scripts/hull-defense-server-perf-report.py`: CombatTickProbe's whole-tick percentiles per window, G1 pauses, heap |

The `.java.txt` harnesses are copied into the client source tree for one run and removed afterwards; the scripts
restore every file they touch. Run nothing else under Gradle while one runs.

## The single-client tour

```bash
verification/hull-defense/capture.sh build/reports/hull-defense/run
```

`HULL_DEFENSE_MODS=<dir>` puts the jars in a directory (Sodium 0.5.13, Iris 1.7.6, fetched by hand, never committed)
in `run/mods` for the run; `HULL_DEFENSE_RENDERER` labels the report. ADR-0126's moving cube planets and motes are
switched off by default (`HULL_DEFENSE_SKY=full` keeps them) because a moon orbits across the frame between two shots.
The two cloaked frames are compared only inside her projected bounding box, which the harness logs for every frame.

What it decides: she polarizes and her sections charge; a breach field holds her hole and collapses under the larger
hit; camouflage and the cloak go ACTIVE (the cloak with her weapons locked); the server counts the player aboard on
her bridge and hides her from the same player outside; the client draws her NORMAL, GHOST under camouflage, HIDDEN
cloaked from outside, NORMAL aboard, HIDDEN again outside and NORMAL after the decloak; the hull's pixels, the ghost's,
the cloak's (the background's) and the decloak's are told apart; the camouflage skin, the breach sequence and the
polarization glow move; the Defense Console's own screen follows her state.

## The two-client run

```bash
scripts/hull-defense-multiplayer-smoke.sh
```

`HDMP_MODS_B=<dir>` and `HDMP_RENDERER_B` put client B on Sodium (or Sodium with Iris) while A stays vanilla.

## The server measurement

```bash
scripts/hull-defense-server-perf.sh 2
```

Decided only on the reference server (the R710). The numbers below from this container are labelled as such.

## Runs

All on 2026-11-03, on this container (Xvfb, software rendering through llvmpipe, so no frame time is a claim), on the
code as it stands after both reviews' fixes. Frames, the compressed film and the judge's output of each are under
`evidence/<run>/`.

| Run | Renderer | Result | Key measurements |
|---|---|---|---|
| `2026-11-03-vanilla` | vanilla | 29/29 | her two cloaked frames differ in 0.01% of the pixels of her box (1.6% of the whole frame, where the sky's moons orbit); the ghost changes 27% of her pixels from the background and 72% from her hull; after the decloak 77% of her pixels differ from the cloaked frame; the console's screen changes 53% of its frame between POLARIZE and CAMO |
| `2026-11-03-sodium` | Sodium 0.5.13 (`sodium render lists` hide path) | 29/29 | 0.01% in her box; ghost 26% / 72%; decloak 72% |
| `2026-11-03-sodium-iris` | Sodium 0.5.13 + Iris 1.7.6, shaders off | 29/29 | 0.01% in her box; ghost 28% / 71%; decloak 73% |
| `2026-11-03-two-clients` | dedicated server, A and B vanilla | 46/46 | every draw mode (17 frames across both clients) as intended; B's rejoined client hid her on its second frame with the stealth list in hand; B, outside, was told no section, emitter or field (38 samples) and no event but the cloaked-hit ripple; A was told her breach field; hull-field payload 43.5 B per client per second over 284 s (state 42.4, stealth 0.6, event 0.3, occupancy 0.1); A's bridge frame changed 0.2% under the cloak |

What these runs do **not** show:

- **Restoring her state after a restart, live.** The developer `ship spawn` gives its ship back when the server stops,
  so there is no Strake on the second boot. The two-client run's restart boot shows only that the file written at
  shutdown is read back intact; restoring a stored field and cloak onto the ship is
  `HullDefenseIntegrationTest.aBreachFieldRestoredFromDiskIsPresentedOnItsFirstTick`.
- **Iris with a shader pack**: not run (ADR-0060 D9 allows only an observation, and llvmpipe was not tried with a pack).
- **Tractor beams, crack overlays and sounds of a hidden ship** (the second review's findings): the fixes are in the
  code and their hooks are exercised by every tour (the mixins load and the frames pass), but no tour tows, mines or
  plays a sound on a cloaked hull.
- **Frame time**: software rendering. The owner's own laptop draws a Strake at well over 1,000 fps; what this work costs
  a server is `scripts/hull-defense-server-perf.sh`'s question (below).

### Server cost

`2026-11-03-server-perf`: `scripts/hull-defense-server-perf.sh 2` on this container (4 CPUs, 15 GB, JDK 17, `-Xmx4G`),
two Strakes and an Endeavour on a headless dedicated server, every check ok. **This host decides nothing**: the targets
are decided on the reference server, the R710, where the same command should be run. The whole server tick, ms:

| Window | p50 | p95 | p99 | max | p95 vs the baseline |
|---|---|---|---|---|---|
| baseline (fields off, ships settled) | 9.0 | 12.5 | 15.3 | 25.8 | |
| polarizing (shell scans and the spread) | 9.3 | 12.8 | 16.0 | 18.9 | |
| polarized, standing | 8.4 | 11.0 | 11.9 | 19.0 | -1.5 |
| fire (one 120-energy strike a tick, round-robin) | 15.5 | 26.3 | 35.8 | 68.2 | +13.9 |
| breach (one 2,400-energy strike a tick: holes, 714 field blocks written) | 14.1 | 22.7 | 27.7 | 57.0 | +10.2 |
| fields standing (16 stable) | 10.2 | 13.8 | 17.1 | 76.2 | +1.3 |
| camouflage | 10.6 | 14.3 | 17.8 | 511.0 (the world's autosave at tick 6,000) | +1.9 |
| cloaked | 9.8 | 13.6 | 16.9 | 61.4 | +1.1 |
| cloaked, burning forward | 11.7 | 18.1 | 22.1 | 61.8 | +5.6 |

No tick over 1,000 ms after warmup; G1's longest pause in a steady window was 15.6 ms; the heap peaked at 2,049 MB. The
fire and breach windows include the damage engine's own work for a strike every tick (no control window strikes the
same ships with their fields off), so their excess over the baseline is an upper bound on what the hull fields add, not
a measurement of it alone. Payload bytes per client are the two-client run's (43.5 B/s).
