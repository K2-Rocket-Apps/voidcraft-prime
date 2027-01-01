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
