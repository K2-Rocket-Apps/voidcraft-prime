# Issue #134 — layered hull verification

The production catalog resolves the four-block stack in outside-in order:
`ablative_plate` → `hull_plate` → `belt_armor` → `spall_liner`.
`ProductionHullMaterialTest` pins every per-cell field for the issue's 204, 32, and 22-energy
examples and the merged 250-energy beam. Four repeated 204-energy hits at the same cell exit
the stack with **0, 0, 0, 8** energy, four obsidian cells with **0, 0, 0, 72**, and four plain
`hull_plate` cells already leak **105** on the second hit. The repeated test carries surviving
integrity and the ablative-to-slag remnant between shots.

## Server-side cost

`ProductionHullLookupBenchmarkTest` calls `MaterialCatalog.profileOf` on eleven existing
component ids and eleven new hull ids through the same production hash-backed catalog. On the
local Windows 11, amd64, 16-logical-CPU, JDK 17.0.20.1 host, 200 warm-up batches and 1,000
measured batches of 1,408 lookups produced:

| 1,408-lookup batch | p50 | p95 |
|---|---:|---:|
| Existing component ids | 42.3 µs | 78.3 µs |
| New hull ids | 13.1 µs | 24.3 µs |

This same-catalog comparison confirms that new ids use the existing map lookup path. Key hashes,
cache effects, and JIT state differ; these numbers do not establish a performance improvement.
The harness is `System.nanoTime`, not a reference-server profiler, and makes no absolute tick
budget claim.

`IncrementalDiscoveryBenchmarkTest.twentyFiveThousandComponentFreeHullPlacementsKeepDiscoveryBounded`
authored 25,000 mixed hull/interior blocks through fake Ship API placement notifications on that
host. Placement took **693 ms**; discovery examined exactly **25,000** cells in **391** passes of
at most 64 cells, its invalidation queue peaked at **1** entry, added **0** components, and sampled
**0** cells across 100 settled calls. The wall-clock figure is a local observation; the bounded
visit, queue, and settled-work assertions are the portable gate.

The reactive-wall test commits the parent blast against densely placed `reactive_plate`, records
queue-cap refusal, and drains eight later-tick secondaries through the fake Ship API. Every plan
is held to the tier-S 96-unit single-plan cap and the configured server-tick cap; secondary blasts
do not recurse. The separate 128-cell ray test reaches the 96-unit cap and reports truncation.
Slag substitutes one `SetBlock` for one `RemoveBlock`, so its first defeat consumes one mutation
unit. Clearing the slag on the next shot consumes another.

## Client cutaway and frame timing

`capture.sh` temporarily installs `HullPreview.java.txt` into the client source set, starts a real
Minecraft 1.20.1 development client under Xvfb when needed, then removes the temporary source
and bootstrap call. The harness creates a superflat creative world, verifies a four-layer
**64×64×4 (16,384-block)** dense wall, and times 300 actual rendered frames after a 120-frame
warm-up from the same fixed camera both before and after placement. It records the renderer,
resolution, Java version, mean, p95, and p99 in `timings.csv`. There is no shader or extra resource
pack. These are framebuffer times on the named host, not a reference GPU or a whole-ship
simulation benchmark.

The same client builds a stepped cutaway, verifies each layer, and asks Minecraft's own
`Screenshot.grab` for `cutaway-before.png`. It then stages the **tested committed outcome** of a
204-energy beam at a visible 3×3 patch: ablative cells become slag, hull cells become air, and the
belt remains. It verifies those states before `cutaway-after.png`. The visual staging uses
`/fill`; the authoritative damage and remnant execution are exercised by the domain and fake
Ship API tests. The client also opens `voidcraft:main`, checks its menu contains exactly every
registered `voidcraft:` item, and captures `creative-tab.png`. The capture fails on missing
textures, missing blocks, missing tab content, or an incomplete screenshot callback.

The inspected [cutaway before](captures/cutaway-before.png) and
[cutaway after](captures/cutaway-after.png) show the four exposed material strips and the dark
slag patch where the skin was consumed. The [creative inventory](captures/creative-tab.png)
shows the Voidcraft tab in the same world; the client asserted that its menu held all **58**
registered Voidcraft items after Issue #133 landed on main. The separate
[repair-content view](captures/repair-content.png) is from the Issue #126 regression harness,
which checked the moved repair items before repositioning the menu window for this screenshot.
The client trace is in [shots.txt](captures/shots.txt).

[CI run 36146497400](https://github.com/CrazyMan28/voidcraft-prime/actions/runs/36146497400)
recorded [timings.csv](captures/timings.csv) on the Linux self-hosted runner: Java 17.0.20,
1280×720, llvmpipe (LLVM 20.1.2, 128 bits), 120 warm-up and 300 measured frames per scene.
The empty view measured mean/p95/p99 **76.567/102.196/119.761 ms**; the dense wall measured
**77.696/95.312/108.567 ms**. The same-run mean difference was **+1.129 ms (1.5%)**.
The lower dense-scene tail percentiles and substantial run-to-run variation on this shared
software renderer preclude a production-GPU or ship-scale performance claim.

Run `bash verification/issue-134-layered-hull/capture.sh` on the pinned JDK 17 Linux client
runner. `scripts/client-smoke.sh` and `scripts/dedicated-server-smoke.sh` separately cover client
startup and server-only classloading. CI runs the capture and retains the full output; the files
above are the durable selected evidence.
