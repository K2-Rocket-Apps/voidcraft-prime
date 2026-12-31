# PS-01 qualification workbench

Tracks #1080 and #1081 against develop. This harness creates a separate superflat world under
build/pslive-*, bound to 127.0.0.1 in offline mode. Use an isolated workstation. It needs the
normal Loom and Minecraft assets, acceptance of the Minecraft EULA and a real GPU.
The classpath is the Gradle development runtime. The host uses KnotServer. Only the two
KnotClient processes load the capture fixtures in a private copy of the launch groups.
Do not run another build while recording.

From the checkout with Java 17, Python 3, Pillow, NumPy and FFmpeg available, run

```
./gradlew -I verification/ps01/launch.gradle psClasspath
python verification/ps01/capture.py
python verification/ps01/film.py ffmpeg
```

The clients use their ordinary inventory, key mappings and attack handlers. The harness asks
the server to give both players equipment, switches them to Survival and records both clients.
The shield must be filled with a power pack and enabled. Inspect the committed impact log,
actual wearer HP and the recovered charge. The raw framebuffer recorder limits sampling to
roughly 20 Hz. The short edit uses nearest samples and has no synthetic overlay or audio.
Recording throughput is not an uncapped FPS or MSPT benchmark. This range alone does not
qualify moving vessels, EVA, transitions, all weapon modes or the dedicated scale matrix.
