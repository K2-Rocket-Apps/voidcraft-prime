# Empty ship level experiment

Phase 3, trial 0c for #1048. This is an optional dedicated-server test mod for Minecraft 1.20.1 on Java 17.
The normal build does not include it. Never install the trial jar on a live server or a game client.

The fixture runs the normal ServerLevel constructor. Only ship levels receive the in-memory chunk cache,
chunk map, entity store and saved data. The probe uses the JDK's internal ReflectionFactory to allocate
three objects without opening Minecraft's normal storage. It implements only the methods exercised
by the trial. Other inherited methods can depend on fields which have never been set. This is a feasibility
test, and cannot yet support ticking, saving a ship or admitting players.

## Running on an isolated machine

Use a just-built own-engine package and the operator's existing test EULA file. Start at the repository root.

```sh
probe=verification/issue-1048-ship-engine/level-trial
./gradlew -I "$probe/trial.gradle" levelTrialJar
VOIDCRAFT_ENGINE=own scripts/package-dedicated-server.sh build/server-dist-own
python3 -B "$probe/run.py" build/server-dist-own --eula /path/to/test/eula.txt
```

The runner stages a fresh folder under `build/level-trial`, checks the manifest and copies the launcher,
three mods and the optional local Minecraft server jar. It binds to loopback with an ephemeral port.
Each invocation creates its own flat world. The runner retains the exact input hashes and console log.
The server is asked to save and stop at the verdict. A failed assertion, failed exit or missing save fails
the command. The runner can take several minutes on the first launch.

## Measurements

The exporter uses the lab's Endeavour without the assembler plate. The test loads 2,388 default block states
from 61 block types per ship, creates all 59 block entities and checks the states through the level.
A hull occupies eight columns. It measures the heap before and after retaining the levels with repeated
full collections, then checks that weak references clear on close. The test compares the world's path set
and the JVM's live threads before and after the loads. It cannot detect a file created and removed between
snapshots, an in-place write to an existing file or a thread that has already stopped.

| Trial | Empty levels | 66 Endeavours | Live levels after collection |
|---|---:|---:|---:|
| First run with block entities | 5,066,296 B for 400 | 15,587,680 B | 0 |
| Gradle-built fixture | 5,260,400 B for 400 | 15,587,088 B | 0 |

The local packaged game was `632d35c92`. The second fixture exported the same cells from `e60c8b210`.
Both runs checked 157,608 cells and 3,894 block entities, saw no new paths or retained threads and exited
cleanly. Empty-level estimates vary with class loading and GC. These are heap deltas for the level data.
The test stops the server thread for repeated collections. It gives no tick-rate estimate. Saved machine
state, lighting, physics, client rendering and the moving deck need separate tests.

## Block shapes on a moving deck

Use the same package and separate temporary worlds for the negative and positive runs.

```sh
python3 -B "$probe/run.py" build/server-dist-own --eula /path/to/test/eula.txt --deck --cube-fault
python3 -B "$probe/run.py" build/server-dist-own --eula /path/to/test/eula.txt --deck
```

The first command should fail at the open door in the second level. Read the console log to confirm the
reason. The fault substitutes full cubes for the collision boxes of non-air blocks. At `babbe1d08` in
Minecraft 1.20.1 on Windows, it stopped the probe after 0.7 m. With normal shapes the probe went all
4 m. The server passed and saved the fresh test world. The two levels had opposite door states at the
same address throughout three changes. The test also checked a gate and a trapdoor in both positions,
a ladder, and a bottom slab that stopped the probe half a block above the base.

A 32 by 32 iron plate supplies the central five by five patch for 1,201 drops. Each uses a fresh upright
0.6 by 1.8 by 0.6 m box and a pose from a 60 s path sampled at 20 Hz. The path advances at 20 m/s and
turns at 20 degrees/s, with roll increasing to 60 degrees in the first three seconds. The worst distance
error against the analytic contact plane was 1.29e-13 m. The host had 2,209 chunks loaded before and
after the checks. This exercises the real Minecraft states and the movement solver with prescribed poses.
It does not measure a player's continuous motion, network prediction, rendered frames or tick rate.

At `d316ecc3b` the same command also followed a standing box and a box walking back and forth at
0.125 m per tick. Both completed 1,200 consecutive steps on the turning plate with zero measured
local drift. A one-block duct stopped the standing box. A crawling box passed through it for 4 m.
Each pose is prescribed and the steps run consecutively inside the test. These are solver results
using real block states. Live player input, rendering and network prediction remain to be tested.

## Loopback movement replay

Build both trial jars and the matching own-engine jar from the same checkout. Use a fresh disposable
normal overworld named `level-trial` with the server bound to loopback. Add this trial jar only to the
server. Set `-Dvoidcraft.levelTrial=true -Dvoidcraft.trial.network=true` on the server JVM. Wait for
`NETWORK private deck ready`. Launch the client with the [aboard setup](../client-trial/README.md)
and the same network flag, using the test name `DeckWitness`.

The client records 61 positions from its clear-lane walk and submits them one at a time over Fabric.
The server selects the ship from the connection and checks the motion against shapes in its private
level. It replies with the support record, including the accepted feet in deck coordinates. The last
five reports exercise a wrong visit, excess travel, a future step, a valid move and its duplicate.
Require 66 server replies and `NETWORK PASS` on the client. Inspect any reported ground corrections.
This is a replay of a local player's path. It leaves vanilla player position handling enabled in the
host world. Server-side player carriage and live keyboard prediction remain separate checks.
