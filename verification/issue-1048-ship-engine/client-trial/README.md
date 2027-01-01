# Scripted client plate

This standalone client mod belongs only in a temporary test profile. The Gradle init script keeps it out of both game jars. Build it with Java 17 in the prototype worktree.

```sh
./gradlew remapJar plateTrialJar -Pvoidcraft.engine=own -I verification/issue-1048-ship-engine/client-trial/trial.gradle
```

Use matching own-engine builds on a disposable localhost server and client. Add `build/client-trial/platetrial.jar` only on the client and pass `-Dvoidcraft.trial.plate=true` to that JVM. On a fresh flat test map, put a stone ledge behind the plate with `fill -44 140 19 44 149 24 minecraft:stone`. Set the time to noon. Use a spectator camera at (0, 174, -61) looking south with a downward pitch of 21 degrees.

The client draws ordinary registered block states in four deck sections. The server clock advances the plate one metre and one degree per tick. The probe samples the exact start, middle and end of the three-second path even if rendering skips a tick. The game directory receives `plate-0.png`, `plate-30.png` and `plate-60.png`. The client log records camera position, ship pose and section count. The probe uses the production visibility calculation and vanilla block drawing with full brightness. It does not create a physical ship, synchronize players, enable controls, or measure production rendering cost.

For the additional renderer runs use the Sodium and Iris versions and SHA-512 hashes in `scripts/protected-jar-live.py`. Keep all profile, mod and world directories separate.
