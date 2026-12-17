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
