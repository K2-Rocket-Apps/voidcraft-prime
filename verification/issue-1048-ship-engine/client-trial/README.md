# Scripted client plate

This standalone client mod belongs only in a temporary test profile. The Gradle init script keeps it out of both game jars. Build it with Java 17 in the prototype worktree.

```sh
./gradlew remapJar plateTrialJar -Pvoidcraft.engine=own -I verification/issue-1048-ship-engine/client-trial/trial.gradle
```

Use matching own-engine builds on a disposable localhost server and client. Add `build/client-trial/platetrial.jar` only on the client and pass `-Dvoidcraft.trial.plate=true` to that JVM. On a fresh flat test map, put a stone ledge behind the plate with `fill -44 140 19 44 149 24 minecraft:stone`. Freeze the daylight cycle and set time to 4000 before players join. Use a spectator camera at (0, 184, -82) looking south with a downward pitch of 23 degrees. Once every spectator logs `PLATE ready minecraft:overworld`, run `time set 6000` and `gamerule doDaylightCycle true` together. Day ticks 6080 through 6140 drive translation, yaw and roll at one metre and one degree per tick.

The game directory receives `plate-0.png`, `plate-30.png` and `plate-60.png` only at the three exact daylight ticks. Inspect the images. Require all eight section addresses, no missed or culled frames and the same state digest and three corner positions as the furnished level trial. Compare the logged game ticks as well as the shared day ticks for simultaneous clients. A paused or hidden client must never replay missed poses as evidence of motion.

This is a scripted view using the production visibility calculation, full brightness and vanilla block drawing. It does not create a physical ship, enable controls, or measure production rendering cost.

For the additional renderer runs use the Sodium and Iris versions and SHA-512 hashes in `scripts/protected-jar-live.py`. Keep all profile, mod and world directories separate.

Add `-Dvoidcraft.trial.endeavour=true` to draw the same 2,388 unplated design cells as the lab's Endeavour with their default states. Move the ledge beyond Z=38 for that run. Add `-Dvoidcraft.trial.terrain=true` to request 24 chunks of distant terrain in the disposable client. This variant waits for a nonzero visible terrain radius on the remote source. Inspect the terrain log at every capture and reject a disabled or failed renderer. Use a fresh normal overworld with `ungenerated=generator` in its temporary server terrain properties for both halves of the comparison.

A daylight correction can move a client back a tick. The test logs the actual correction and holds the last drawn pose until the server catches up. Capture still checks the actual day tick at the end of the render pass. Log and reject any repeated or decreasing drawn tick, missed checkpoint or hidden section.

For the client physics check use a separate disposable loopback profile and both `-Dvoidcraft.trial.plate=true` and `-Dvoidcraft.trial.aboard=true`. Freeze daylight at 4000. Set a temporary landing pad with `fill -32 149 -9 -27 149 -4 minecraft:stone`, teleport the spectator to (-29.5, 150, -6.5), yaw and pitch zero, then switch that player to survival. The check runs once on the client thread. It restores the original player position and velocity after the check. Inspect the console for four private columns, an empty host block, 61 held samples in each of the three runs and `ABOARD PASS`.

Standing and walking use the clear lane two blocks from the centre. Check for zero drift and at least 59 grounded samples in each. A third run follows the centre line over the half slab. Require the half-block rise during contact, a grounded landing on the far side and at least five blocks of forward travel.

The probe supplies the hold packet and the scripted poses locally. It exercises the actual client player and deck movement in one batch. It does not verify server authority, network prediction, keyboard input or reconnects.

For the [separate loopback replay](../level-trial/README.md#loopback-movement-replay) add
`-Dvoidcraft.trial.network=true` to the aboard run on both sides. Use the matching dedicated-server trial.
Keep all existing local checks. After `ABOARD PASS` wait for the network verdict before closing the game.
