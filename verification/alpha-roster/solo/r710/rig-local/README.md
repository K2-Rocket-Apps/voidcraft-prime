# Seated rig on the owner's GPU

On 2026-11-19 the owner turned off CPU and GPU mining and requested a repeat; the earlier sample with mining on
is discarded. This supplemental run used a local integrated development server and one powered Halcyon in a copy
of a single-player overworld, not four hulls on the R710. It is a component measurement on the same GPU as the
R710 client observation, not a replacement for the reference-server run. The 1280 x 720 client was in first
person, Combat mode, with GUI scale automatic, fancy graphics, VSync off and the Minecraft Unlimited FPS sentinel
(`fps_limit=260`). It reported an NVIDIA GeForce RTX 4070 Laptop GPU, driver 621.24, OpenGL 3.2.0; the CPU was an
AMD Ryzen 7 8845HS and Java was OpenJDK 17.0.20. The witness confirmed `riding=true`, `seated=true` and generation
of 1,020 W. The integrated server shared this laptop with the client.

`RigMeasure.java.txt` wraps the first-person `SeatHoloRenderer` world callback and `SeatCanopyHud` HUD callback,
adding their render-thread times per frame while seated. The HUD callback includes the exit/controls hint, so this
is a slightly wider scope than the rig readouts alone. It does not instrument asynchronous GPU completion. Over
26,890 frames, elapsed callback time was **1.3052 ms p50, 1.9017 ms p95, 3.1715 ms p99**, max 168.0557 ms. Under
these conditions the observed render-thread elapsed p95 exceeds the plan's 1.5 ms budget. This is elapsed time,
including any scheduling and graphics-driver waits, not proof that the GPU took 1.9017 ms.

Java's per-thread CPU timer was supported and enabled but returned samples quantized to 15.625 ms: p50 0 and p95
15.625 ms. Its resolution is too coarse to decide the separate 0.6 ms CPU budget. A finer CPU profiler and an
asynchronous GPU timer are still needed for separate CPU and GPU attribution; #506 tracks the wider renderer
qualification. The rig callback and full-frame sample windows overlap but are not identical.

The `RendererMatrixWitness` records whole frames separately. The visible run had 27,936 frames over 120 seconds:
p50 3.941 ms, p95 7.218 ms, p99 8.284 ms and 232.8 FPS mean. The HUD-hidden run suppresses `SeatCanopyHud.draw`
but keeps the world rig, camera and exit hint: 45,554 frames, p50 2.410 ms, p95 5.165 ms, p99 6.278 ms and
379.6 FPS mean. The frame recorder started on the same tick just before the hidden-mode marker, so its first frame
may still contain the visible HUD. This is an A/B observation, not the GPU time of the whole rig. The
two sequential p95 values cannot be subtracted to obtain a per-frame component p95. See `witness.txt` for the
observed logs and the screenshots for the two states.

## Reproduction

This was a temporary instrumented development build, with no witness installed in production. On an isolated
checkout at `e87e2202fc3ef1ee9ca01722567d467f905d5ef1`, run
`git apply --ignore-space-change --ignore-whitespace rig-instrument.patch` using the path to this directory; copy `RigMeasure.java.txt`
to `modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/seat/holo/RigMeasure.java`,
`SoloPilot.java.txt` to the adjacent `seat/SoloPilot.java`, and
`verification/issue-38-space-content/pr4/matrix/RendererMatrixWitness.java.txt` to
`modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/RendererMatrixWitness.java`.
Use an isolated game directory and world, set `-Dvoidcraft.devCommands=true`, and run `./gradlew runClient` with
the usual `--gameDir`, `--width 1280`, `--height 720`, `--username` and `--quickPlaySingleplayer` arguments.
This run sent `gamemode creative` and `voidcraftdev ship spawn halcyon` through `solo-control.txt`; after the spawn,
it sent `find`, `boardsit`, and `status`. `matrix-witness-control.txt` selected GL details, screenshots and each
120-second frame sample. Creating `rig-hidden` in the isolated game directory switched the HUD off for the second
sample; the witness logs the transition. Keep the pilot seated and camera still. Remove the temporary source copies
and revert the patch after the run; never use this instrumentation in a published jar.
