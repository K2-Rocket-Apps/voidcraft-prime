# Scripted client plate

This standalone client mod belongs only in a temporary test profile. The Gradle init script keeps it out of both game jars. Build it with Java 17 in the prototype worktree.

```sh
./gradlew remapJar plateTrialJar -Pvoidcraft.engine=own -I verification/issue-1048-ship-engine/client-trial/trial.gradle
```

Use matching own-engine builds on a disposable localhost server and client. Add `build/client-trial/platetrial.jar` only on the client and pass `-Dvoidcraft.trial.plate=true` to that JVM. On a fresh flat test map, put a stone ledge behind the plate with `fill -44 140 19 44 149 24 minecraft:stone`. Freeze the daylight cycle and set time to 4000 before players join. Use a spectator camera at (0, 184, -82) looking south with a downward pitch of 23 degrees. Once every spectator logs `PLATE ready minecraft:overworld`, run `time set 6000` and `gamerule doDaylightCycle true` together. Day ticks 6080 through 6140 drive translation, yaw and roll at one metre and one degree per tick.

The game directory receives `plate-0.png`, `plate-30.png` and `plate-60.png` only at the three exact daylight ticks. Inspect the images. Require all eight section addresses, no missed or culled frames and the same state digest and three corner positions as the furnished level trial. Compare the logged game ticks as well as the shared day ticks for simultaneous clients. A paused or hidden client must never replay missed poses as evidence of motion.

This is a scripted view using the production visibility calculation, full brightness and vanilla block drawing. It does not create a physical ship, enable controls, or measure production rendering cost.

For the additional renderer runs use the Sodium and Iris versions and SHA-512 hashes in `scripts/protected-jar-live.py`. Keep all profile, mod and world directories separate.
