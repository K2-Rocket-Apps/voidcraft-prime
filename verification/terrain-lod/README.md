# Endeavour terrain LOD verification

Run on an isolated checkout using the pinned Java 17 toolchain, a populated Fabric Loom cache, and a 960×540
X11 display. The harness uses the project's original Endeavour ascent fixture. It builds the real ship in a
deterministic normal Overworld, takes the Helm, commands Up and uses the ship's moving chase camera. In clear air
the witness positions the camera higher and aims it down, so the hull and terrain below both fit the frame. The
witness has no effect on the ship or on the production camera outside the fixture.

```bash
export DISPLAY=:81
./gradlew downloadAssets
verification/terrain-lod/flight.sh build/reports/terrain-8-off 8 0
verification/terrain-lod/flight.sh build/reports/terrain-8-on 8 128
verification/terrain-lod/flight.sh build/reports/terrain-11-off 11 0
verification/terrain-lod/flight.sh build/reports/terrain-11-on 11 128
TERRAIN_VIDEO=1 verification/terrain-lod/flight.sh build/reports/terrain-video 11 128
```

Days and mob spawning are fixed in the fixture. Simulation Distance is 5 chunks, the display is 960×540,
VSync is disabled, and the frame cap is 260. The twelve-second observation window begins on the first witnessed
flight tick at or above Y 780. Override the threshold with `TERRAIN_FLIGHT_Y`. Output includes the altitude trace,
FPS and frame-time percentiles, sampled maximum process RSS, and integrated-server TPS. It verifies the actual
camera and checks that the Endeavour remains present on the client's transform path at the measured ticks.
Capture is separate from the benchmark because FFmpeg can compete for CPU. The recorded chase shot looks farther down. `TERRAIN_PROFILE=1` starts JFR with
the JDK in `JAVA_HOME`. `LIBGL_ALWAYS_SOFTWARE=0` allows a hardware renderer on a suitably equipped host.

The harness temporarily installs a witness and writes run options. It restores options and sources and retains the
test world's save in the output directory. Keep other Gradle tasks out of the checkout for the duration of each run.
Each run uses a fresh save and its own output directory.

## Independent review

The first review checked the installed Minecraft, Fabric and Valkyrien Skies implementations. It found a mounted camera
replacing the culling projection, reversed daylight scaling, mesh work repeating when the cache refused an upload,
and terrain being drawn through thick fog. The follow-up review confirmed the final frustum hook, sky-brightness
correction, weather/fog guard, and budget exhaustion behavior in source. It also checked that coarse parents remain
visible as their regions refine, and that the worker's inputs contain no Level or chunk. The witness now waits for
a fresh screenshot so a previous frame cannot stand in for an evidence run.

## Persistent cache comparison

Use a fresh output directory for each run. The restart command copies the cold run's fixture save,
preserving its region files and terrain cache. The next JVM opens that save through Minecraft, despawns
the fixture ship when present, and flies a new Endeavour along the same route.

```bash
verification/terrain-lod/flight.sh build/reports/terrain-cold 11 128
TERRAIN_RESTART_FROM=build/reports/terrain-cold/save \
  verification/terrain-lod/flight.sh build/reports/terrain-warm 11 128
TERRAIN_RESTART_FROM=build/reports/terrain-cold/save TERRAIN_SETTLE_SECONDS=60 TERRAIN_EDIT=1 TERRAIN_VIDEO=1 \
  verification/terrain-lod/flight.sh build/reports/terrain-edit-video 8 128
TERRAIN_VERIFY_SAVED_EDIT=1 TERRAIN_RESTART_FROM=build/reports/terrain-edit-video/save   verification/terrain-lod/flight.sh build/reports/terrain-edited-restart 11 128
```

For a controlled comparison, use the same fixture save for both launches. Set `TERRAIN_RESET_CACHE=1` for
the cold copy. For the warm copy pass that cold run's save as `TERRAIN_RESTART_CACHE_FROM`, which copies only
its compressed mesh cache into the same native baseline world. A normal restart must record a disk hit. The edit recording places a snow marker in the fixture world before
takeoff and requires the Minecraft command confirmation and the snow block at its exact sampled height. The edited
restart checks that same block and height through the saved terrain path.
The recordings use FFmpeg and are separate from the timed comparison. Cache counters record hits, generated
meshes, compressed bytes written, saved chunks read, authoritative columns sampled, edited columns sampled,
and the widest covered radius observed in the session.

## Predictive flight replay

Run the same witness in a detached Phase 2 checkout at `e2f426b0bf816d927f06e69ea74de659899ef716` and in the
Phase 3 checkout. Copy `flight.sh`, `prepare-fixture.py`, and `TerrainFlightProbe.java.txt` from Phase 3 into the
baseline checkout's verification directory. Reuse one native fixture save and clear each copy's visual cache.

```bash
export TERRAIN_ROUTE=1 TERRAIN_RESTART_FROM=/absolute/path/to/fixture/save TERRAIN_RESET_CACHE=1
verification/terrain-lod/flight.sh build/reports/predictive-8 8 128
verification/terrain-lod/flight.sh build/reports/predictive-11 11 128
TERRAIN_VIDEO=1 verification/terrain-lod/flight.sh build/reports/predictive-video 8 128
```

The route records a stationary run, a normal ascent, a high-altitude forward leg, a commanded reversal,
and a descent using the real Helm console. The log includes observed hull speeds and altitude, frame intervals,
and coverage radius. The 1% low divides the count of the slowest 1% of intervals by their combined duration.
Terrain VBO bytes are reported separately from total process RSS. Mesa software rendering does not expose
discrete VRAM usage. Run the capture separately from the timed recordings.

Set `TERRAIN_TARGET_FPS` to 60, 120 or 144 for an adaptive replay. The default is zero. The profile line
also records process CPU use in core equivalents, the server's recent mean tick time at the end of the
observation, peak visible terrain draws, peak pending meshes and adaptive pressure. The test JVM and the
integrated server share that process. CPU use covers the whole process. The server tick time is a recent
estimate, while TPS counts ticks over the entire observation.

Set `TERRAIN_STRESS=1` alongside `TERRAIN_ROUTE=1` to launch and reverse the real hull with a one-step
Valkyrien Skies physics impulse targeting 135 m/s horizontally. The witness requires three
distinct motion observations and at least 320 m of physics displacement in each direction. The physics
callback keeps the course bounded when native chunk work delays client motion updates. The client also
has to observe 160 m of camera travel in each direction and the resulting descent. Set
`TERRAIN_LIFECYCLE=1` to follow the flight with a long-distance spectator teleport and a Nether
round trip. The witness checks terrain state at each destination.

On software-rendered hosts, an optional `TERRAIN_FRAME_PAUSE_MS` can yield CPU time to the integrated server
when checking the prefetch path. Reserve artificial pacing for separate functional runs and leave it unset during
performance comparisons.
