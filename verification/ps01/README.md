# PS-01 qualification workbench

Tracks #1080 and #1081 against develop. This harness creates a separate superflat world under
build/pslive-*, bound to 127.0.0.1 in offline mode. Use an isolated workstation. It needs the
normal Loom and Minecraft assets, acceptance of the Minecraft EULA and a real GPU.
The classpath is the Gradle development runtime. The host uses KnotServer. The two
KnotClient processes load the capture fixtures in a private copy of the launch groups.
Deck runs also add an operator command and rack instrumentation to the disposable server.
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

## Controls and configuration

The recipe makes one empty unstackable projector from four iron ingots, a gold ingot,
two diamonds, an amethyst shard and a redstone block. In a free hand, press the rebindable
Aegis key (keypad 5) while sneaking and switched off to draw from a phaser power pack.
Any charge left over stays in that pack. The phaser armory also accepts the projector.
Tap the same key while standing to activate. Tap again to switch off. A pistol fits in
the other hand. A rifle, AX-07 or second projector prevents activation.

The server's `voidcraftAegis` player rule defaults to true. Fleet participants are
excluded pending explicit match loadouts. The following Java properties configure the
server at startup. Prefix each with `-Dvoidcraft.aegis.`. Invalid combinations fail startup.

| Property | Default | Meaning |
| --- | ---: | --- |
| capacity | 60 | Whole EU of field storage |
| cell | 300 | Whole EU in the battery |
| regen | 5 | EU transferred per second from battery to field |
| maintenance | 1 | EU spent each second of operation |
| activation | 5 | EU spent at the start of deployment |
| delayTicks | 60 | Quiet period after a hit |
| lockTicks | 120 | Minimum collapse recovery time |
| trip | 100 | Thermal trip point |
| reset | 40 | Restart threshold after cooling |
| cooling | 1 | Heat removed per tick |
| heatPerEU | 2 | Heat added for each EU stopped |

Coverage is fixed at 360 degrees with one lease per wearer. The two hands have no
priority when both hold projectors. The HUD and available absorption floor milli-EU
to whole EU. An unfunded final fraction stays stored. The controller shuts off when
the battery is empty. Re-equipping requires another paid deployment.

## Additional runs

The `--eva` and `--endeavour` arguments to capture.py run separate space checks with
pressurized suits. The latter installs the existing operator-only moving-ship
fixture in the disposable launcher and selects a clear deck lane once at setup.
Check both clients' DECK records at each hit, the flight inspection and wearer HP.
A staged teleport alone does not establish that the vessel moved or a hit landed.
Save artifacts before launching a new run, e.g. `python verification/ps01/film.py ffmpeg deck`.
The recorder stores lossless, individually compressed RGB frames. Allow 4 GB free for a ground run.

Run `python verification/ps01/scale.py` separately. It launches a dedicated host and
a 1280 × 720 spectator at 4 chunks, then connects 1, 10, 25 and 50 local Minecraft 1.20.1
protocol clients. These have no display. Each receives a charged test stack and sends
the ordinary activation packet with the server nonce. Each group waits for the
owner snapshots to report full charge in every field. Six arrow volleys use vanilla
entities at 30 tick intervals. Each idle and combat sample lasts at least 180 ticks.
The harness checks holder integrity and counts authoritative hit messages.

The last directory is recorded in `build/psscale.txt`. The CSV reports server start/end
tick hook wall time, peak used JVM heap, aggregate holder bytes including protocol
framing with compression disabled, and observer frame frequency and field submission
CPU wall time. The latter includes driver stalls and excludes asynchronous GPU
completion. Network figures exclude the spectator and TCP headers. Measurements include
the rest of the loaded game and diagnostic logging. The one-machine loopback fixture
cannot establish R710 acceptance or wide-area latency.

## Initial local measurements

The [raw CSV](scale-7fa0aa10.csv) is from 7fa0aa10, before grouped impact rendering,
the third mesh level and the revised transaction bridge. This Windows workstation
has a Ryzen 7 8845HS and both an RTX 4070 Laptop and Radeon 780M. Other Java workloads
were active. Each process had a 3 GiB maximum heap and four JVM processors. The table
shows the combat windows, each at least 180 ticks. Every volley hit every holder.

| Fields | Contacts | Median tick ms | p95 tick ms | Observer FPS | p95 field submission ms | Aggregate bytes/s to holders |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 6 | 7.72 | 26.69 | 75.6 | 2.47 | 816 |
| 10 | 60 | 12.92 | 31.91 | 26.8 | 4.04 | 22,514 |
| 25 | 150 | 18.57 | 65.01 | 10.5 | 10.39 | 117,227 |
| 50 | 300 | 26.99 | 76.34 | 5.7 | 13.03 | 439,340 |

Both 25 and 50 exceeded a 50 ms tick at p95. These short samples have no unloaded
control and cannot isolate the cost of the projector. No R710 sign-off is implied.
Run `python verification/ps01/distance.py` to reproduce the additional 16 m mesh
from the approved reduced meshes. The script preserves both nearer levels verbatim.

## Repeat after batching and distance culling

The [second run](scale-561e70cb.csv) used 561e70cb on the same workstation with
the same fixture. The CSV includes idle windows, traffic in both directions and
the peak used heap of the client and server. Every arrow in the combat windows
below produced a field contact.

| Fields | Contacts | Median tick ms | p95 tick ms | Observer FPS | p95 field submission ms | Aggregate bytes/s to holders |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 6 | 3.97 | 5.29 | 565.4 | 0.50 | 817 |
| 10 | 60 | 5.47 | 9.02 | 225.8 | 0.67 | 22,194 |
| 25 | 150 | 6.76 | 15.34 | 117.4 | 0.89 | 118,162 |
| 50 | 300 | 8.24 | 16.67 | 70.2 | 0.98 | 435,725 |

Background load varied across the runs. These results establish local observations only.
They cannot quantify the isolated gain from batching, predict moving ship performance
or replace longer R710 tests.

For a sequential run of all four scenes, use
`python verification/ps01/qualify.py ffmpeg range eva endeavour endeavour5`. Each camera writes
one independently compressed RGB stream. The runner decodes both MP4s before deleting
its own temporary buffers. Evidence from unsuccessful scenes stays in the run directory.

The strategic refit (`endeavour5`) and the optional ground variant (`reverse`) give the
wearer the pistol in the off hand and require a return shot. For the ship fixtures,
`Rack.java.txt` adds a short spur off a loaded conduit, inserts one empty projector
and logs the armory's power allocation and milli-EU. The spur is removed at tick 250
and restored at 450. Check for a flat charge during the outage, then a renewed rise.
A disconnected feeder does not exercise partial allocation on a saturated grid.

Run `python verification/ps01/scale.py --lifecycle` separately for the dedicated
two-boot test. The protocol clients use normal interaction packets. Test resources
are granted by operator commands. The test checks a repeated activation sequence,
an expired nonce, blocked and grazing arrows, an outgoing arrow, hand and hotbar
changes, a dimension round trip, friendly fire, simultaneous disconnects, reconnect,
a critical arrow, restart and a spare projector. The output directory is recorded
in `build/pslife.txt`. Both server logs and the sampled values are retained.
