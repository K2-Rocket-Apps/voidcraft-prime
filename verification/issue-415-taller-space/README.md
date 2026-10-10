# Issue #415: a taller `voidcraft:space`, the evidence

The measurements and experiments behind [ADR-0113](../../docs/decisions/0113-a-taller-space-dimension.md), which decides
whether `voidcraft:space` should be taller than 384 m and how a saved world crosses the change. Nothing here is part of the
mod: no production code or resource was changed to produce it (the two temporary patches, below, are restored by their
scripts and `git status` is clean). The Phase A scripts ran on a dedicated server built from slice 1's head `a99b2040`; the Phase B scripts (`scripts/space-taller-migration-smoke.sh`, `blueprint-ceiling.sh`) need the tree the ADR names, and `G1PlanDigest.java.txt` / `g1-digest.sh` are the record of the pre-change classes (their six-argument `ContentType` and two-argument `admit` no longer compile on a tree with the band, so they run against `a99b2040` only).

## The host, and what that does to the numbers

Everything ran on one machine: AMD Ryzen 7 8845HS (16 threads), 62 GB, Fedora 7.1.4, Amazon Corretto 17.0.18, a server JVM of
`-Xms4G -Xmx4G` unless a file says `12G`. **It is not the R710 reference server.** The R710 was running a live
`voidcraft-live` server (up seven hours, 12 GB heap) when this was done, and a measurement started beside it would have disturbed
whoever was using it, so it was left alone. The machine here was also busy with other work (load average 5 to 25 at the start
of runs, recorded in every record). So:

- **Bytes, counts and object sizes are host-independent**: the heap one chunk holds, region and packet bytes, the packed
  heightmap length, what a save contains.
- **CPU times are the process's own CPU seconds** (`OperatingSystemMXBean.getProcessCpuTime`, per-thread CPU), which a busy host
  inflates far less than wall time. Wall times are recorded and labelled, and `cost-first-pass-wall-clock-only.json` is kept to show
  the noise that made the first pass unusable for time.
- **Nothing is a frame time.** The two client runs are Java heap objects under Xvfb with Mesa's software rasteriser; no frame time,
  GPU memory or driver cost is recorded or claimed.
- **The R710 was used afterwards, beside its live server**, for a reduced run (`results/cost-r710.json`, `cost-r710-summary.txt`: 384, 1,024 and
  2,096 m, two repetitions, `nice -n 19`, its own directory, a loopback port, `H415_SYNC_CHUNK_WRITES=false`); the ratios agree with this host's.
  To run the full matrix there, stop the live server first (it was not stopped), copy `build/h415/server` and this directory, set `H415_HOME` to a scratch
  directory and `JAVA_HOME` to its JDK 17, and run `python3 measure_cost.py cost.json 3` (and `measure_save.py`, `measure_ticks.py`
  with `H415_HEAP=12G`). `python3` and JDK 17 are installed there.
- `phase-b/` holds the Phase B live evidence (copied with trailing blanks stripped, `sed -i 's/[[:space:]]*$//'`, because the repository's whitespace check refuses them; the summary scripts do the same themselves): the four smokes' summaries, the 70 realization assertions, and the blueprint measurement on the merged tree.

## Files

| Path | What it is |
|---|---|
| `H415Probe.java.txt` | The temporary server-side probe: console commands `h415 info/load/save/packet/scan/light/block/height/ticks/gc`. It never writes a block. |
| `build-probe-server.sh` | Copies the probe in, patches one line into `VoidcraftBootstrap`, runs `:remapJar`, restores both files. `H415_DIMENSION_TYPE="<min_y> <height>"` also patches the dimension JSON for the build (restored), to test the type shipped in the jar. |
| `h415.py`, `region.py` | The driver (boot the server, send console commands, a world datapack that overrides the dimension type) and an Anvil/NBT reader that looks at the region files' bytes. |
| `measure_cost.py`, `analyze_cost.py` | Memory, generation, light, disk and packet cost per height. Output `results/cost.json`, `results/cost-summary.txt`. |
| `measure_save.py`, `measure_ticks.py`, `summarize_extra.py` | Save cost of fresh chunks and per-tick CPU of every thread. `results/save*.{json,txt}`, `results/ticks*.{json,txt}`. |
| `profile_load.py`, `profile_callers.py` | A Java Flight Recording of chunk loading and saving at 384 m and 2,096 m, and who the hot samples belong to. `results/profile-load.json`, `results/profile-callers.txt`. |
| `heap_pressure.py` | The heap a 128 by 128 block of forced columns (24,335 chunks) takes at 384, 1,024 and 2,096 m on a 4 GB heap. `results/heap-128grid.json`. |
| `limits_probe.py` | Boots a dimension type at ten limits to record what 1.20.1 accepts and says. `results/limits.json`. |
| `upgrade_experiment.py`, `summarize_upgrade.py`, `trim_fixture.py` | The upgrade-safety experiments (a world built at 384 m, then the type changed under it six ways and rolled back two), the readable summary `results/upgrade-summary.txt`, and the cut-down pre-change world. `results/upgrade-*.json`, `results/fixture-*.json` (the committed fixture booted on 384 m and 1,024 m), `fixture-g1-384/`. |
| `ship_flight.py`, `client_view.py`, `summarize_extra.py` | A Valkyrien Skies ship assembled and flown at the extremes, and a real client's heap, per height. `results/ship-flight*.{json,txt}`, `results/client-view*.{json,txt}`. |
| `capacity.py`, `G1PlanDigest.java.txt`, `g1-digest.sh` | What the height buys, as arithmetic; and the digest of every generation-1 object, taken from the pre-change classes. |
| `BlueprintCeiling.java.txt`, `blueprint-ceiling.sh` | What a block-built object costs at radius 128, 200 and 320, on a tree that has slice 2's `Blueprints` (`results/blueprint-ceiling.txt` is from slice 2's tip with the ceiling patched to 320 in a scratch copy). |
| `migrate_args.py` | A Phase B tool: appends one argument (here `SlabBand.G1`) to every call of a method in the files it is given, however the call wraps. |
| `shipped-dimension-type.json` | A copy of the dimension type as slice 1 shipped it, so the scripts run without the source tree. |
| `fixture-g1-384/` | A world saved by the pre-change build, 282 KB, with `expected.json` (what it reported then) and `control.json` (what the same world reports on the build under test with the old 384 m dimension put back, recorded by `H415_CONTROL=1 scripts/space-taller-migration-smoke.sh`, because the default pack has grown since the fixture was saved). Phase B's migration smoke boots it. |

## What each experiment shows, and what it does not

See the ADR's Evidence and Honest gaps sections; the short form is in `results/*-summary.txt`, and each JSON holds every raw record.
