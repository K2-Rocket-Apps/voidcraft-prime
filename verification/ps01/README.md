# PS-01 qualification workbench

Tracks #1080 and #1081 against develop. This harness creates a separate superflat world under
build/pslive-*, bound to 127.0.0.1 in offline mode. Use an isolated workstation. It needs the
normal Loom and Minecraft assets, acceptance of the Minecraft EULA and a real GPU.
The classpath is the Gradle development runtime. The host uses KnotServer. The two
KnotClient processes load the capture fixtures in a private copy of the launch groups.
Deck runs also add an operator command and rack instrumentation to the disposable server.
Use a private runtime while other checks run. Once psClasspath and compilation have
finished, `python verification/ps01/snapshot.py` copies all build classpath entries
and fixtures into a sibling directory and prints its location. Run the commands
below from that directory to keep Gradle changes out of the game.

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
roughly 20 Hz. The short edit uses nearest samples. On Windows set `PS01_CAPTURE_AUDIO=1` for the
wearer's own OpenAL wave file, with music and records off. The audio starts at
the file offset sampled with the first frame. It never uses the desktop or microphone.
The default is silent. Set `PS01_COMPACT=1` to use JPEG samples instead of lossless RGB.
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
| protectionDegrees | 360 | Full shell only. Partial angles fail startup to keep the visible and physical surfaces identical. |
| maxConcurrent | 1 | One field per wearer. Set to 0 to disable the projector even if the game rule is on. Higher limits fail startup. |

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
`Rack.java.txt` adds a short spur off a loaded conduit, inserts six empty projectors
and logs the armory's power allocation and milli-EU. The latest fixture uses
a four-watt emergency cable from tick 100. The spur is removed at tick 250
and restored at 450. Check for a flat charge during the outage, then a renewed rise.
The partial allocation check requires simultaneous charging in the first slot
and no charge in the last slot with the feeder still connected.

Run `python verification/ps01/scale.py --lifecycle` separately for the dedicated
two-boot test. The protocol clients use normal interaction packets. Test resources
are granted by operator commands. The test checks a repeated activation sequence,
an expired nonce, blocked and grazing arrows, an outgoing arrow, hand and hotbar
changes, a dimension round trip, friendly fire, simultaneous disconnects, reconnect,
a critical arrow, restart and a spare projector. The output directory is recorded
in `build/pslife.txt`. Both server logs and the sampled values are retained.

Run `python verification/ps01/scale.py --weapons` to exercise every personal phaser
setting over two local protocol connections. The target starts with one charged projector.
Each shot waits for paid recovery. The final three maximum shots run inside the
regeneration delay. The last must consume 16 EU and apply exactly 6 EU to the
unarmoured target. [View the server and owner trace](phaser-settings.txt).
The scale fixture uses only loopback clients and its own server.

## Dedicated observations

| Code revision | Scene | Finding |
| --- | --- | --- |
| 4b04e788c | [EVA with audio](eva-contacts.txt) | Two 6 EU pistol hits, a 30 EU hit and an 18 EU collapse. The suited wearer took 12 EU, dropping from 20 to 13.8 HP. |
| 561e70cb | EVA | Two 6 EU pistol hits and AX-07 hits of 30 and 18 EU exhausted 60 EU. The suited target received the remaining 12 EU and recovered 16 EU of field by sample tick 615. |
| e13fe5119 | Endeavour | Both flight inspections read 8.8089 m/s. The moving deck retained both clients. The same four contacts collapsed the field. |
| e13fe5119 | [Armory trace](rack-e13fe5119.txt) | The initial one-slot test held 125 EU through 200 ticks without its feeder. It read 130 EU at tick 460 after restoration. |
| e13fe5119 | [Two boots](lifecycle-e13fe5119.txt) | Duplicate toggle, old nonce, blocked and grazing arrows, outgoing shot, hotbar, dimension, team, melee, concurrent leave, rejoin and restart checked. A fresh device could not bypass the wearer lock. |
| c8764037f | Strategic Endeavour 5 | Cruise at 2.3292 m/s. The wearer's offhand pistol took 6 EU to the other player's body. Two pistol hits and two AX-07 hits in response collapsed the field. The final shot sent 12 EU to the wearer. |
| c8764037f | [Ground range](range-contacts.txt) | All four AX-07 modes, including three 8 EU pulses, a 44 EU torpedo, an arrow and a TNT collapse. Both clients exited normally. |
| c8764037f | [Mounted beam](beam-contacts.txt) | Station fire exhausted 60 EU and the suited wearer received a lethal 36 EU. |
| Local follow-up to c8764037f | [Nullstar](nullstar-contacts.txt) | The short wave originally vanished without a sweep. With the final sweep, the field overheated at 60 EU absorbed. Both exposed players died. |
| Local follow-up to c8764037f | [Trident](lifecycle-trident.txt) | A slow trident spent 14 EU once and remained available for pickup after two server boots. |
| c8764037f | [Six-slot brownout](rack-brownout.txt) | A new branch behind a 4 W emergency cable served four slots. The sixth stayed at 50 EU. Removing the cable froze both sampled cells at 112.5 and 50 EU. Replacing the original feeder restored six slots. The take missed the initial deck position tolerance at tick 100, so it only qualifies charging. |
| Local follow-up to c8764037f | [Weapon matrix](phaser-settings.txt) | The nine settings, two paid cutting pulses and three maximum shots were resolved by the real server. The final shot passed 6 EU to the wearer after spending 16 EU on the field. |

The [beam](beam-b02625766.txt) and [Nullstar](nullstar-b02625766.txt) were repeated on
b02625766. Both committed a 60 EU thermal trip and lethal 36 EU crew damage.
The observer saw the beam strike the hexagonal surface. The Nullstar wave
killed both clients, so the final shot includes the observer's death screen.

The first 45 m/s strategic take had an obstructed view after staging and is excluded.
The placement check uses ship-local coordinates up to the last sample before the
penetrating shot, which can knock the crew member off the original spot. Both clients
must remain on the deck through recovery. The original near-Sol Creative range
gave lethal crew radiation readings in Survival. Deck checks use a remote location
in the same space dimension, with environmental exposure enabled.

Recheck an existing take with `python verification/ps01/evidence.py RUN_DIRECTORY endeavour5`.
Re-encode it with `python verification/ps01/film.py ffmpeg NAME RUN_DIRECTORY`.
The optional `beam` and `nullstar` modes select a registered weapon on the ordinary
Endeavour and call the operator's station fire command. Each uses a separate world.
Firing a command alone does not qualify the weapon. Inspect acceptance, the field
debit, any personnel damage and both cameras.


## Moving and turning together

Run `python verification/ps01/qualify.py ffmpeg turn`. During incoming fire the
observer signals the operator to hold yaw left. The server inspection readings
between the first and last impacts must show a heading change. Both clients
must retain a deck pose and remain in the staged lane until the penetrating hit.
The [b02625766 run](turn-b02625766.txt) recorded headings from -16.5 to -85.3
degrees between impacts. The field absorbed 6, 6, 30 and 18 EU. The wearer
received 12 EU and rebuilt 16 EU by tick 615. The same run passed the
four-of-six rack allocation, power cut and restoration checks.

## Observer and Fleet Battle checks

Run `python verification/ps01/scale.py --lifecycle` for a late join while a field is live.
The second connection must receive the short public payload and never the owner nonce,
battery or heat. Invisibility and a move 70 m away must each withdraw disclosure, then
the server must resume updates once visible and in range. The [two-boot trace](lifecycle-b02625766.txt)
also covers hand swaps, a dimension round trip and recovery after a thermal trip.
These conditions exercise vanilla visibility. Ship cloaking needs a separate run.

Use `python verification/ps01/scale.py --fleet` on the isolated runtime. Both test
connections are in Survival before the match. The normal match service holds their
inventories, boards them on opposite ships and issues its own kits. The operator
places a projector on the first player only in the disposable match world and
replays the former lease. The check fails if that enables a field. After abort the
original projector must return once with no energy increase. On b02625766 the
[match check](fleet-b02625766.txt) passed and reactivation spent exactly 5000 mEU.
A first launch hit a concurrent login failure in Minecraft's handshake. The fixture
now waits for one join before opening the other connection.

## Transporter with an active field

Run `python verification/ps01/qualify.py ffmpeg transport` on the private runtime.
The operator fixture stages the two crew members and moves the operator from the
console onto the source pad after the ordinary self countdown begins. The ship
console, lock, window requests, countdown and crossing use production code.
`python verification/ps01/evidence.py RUN_DIRECTORY transport` checks the
ordered server commit stages, separate deck identities, displacement, HP and
paid maintenance. The first attempt rejected an exponent in the source coordinates.
Only the second take passed. On 7923fa550 the wearer stayed at 60/60 EU and 20 HP
from sample 330 to 780 as the cell went from 222 to 199 EU. The second client saw
an obstructed view of the source bay. The cut uses the wearer throughout this
scene. See the [transport record](transport.txt).

## Sustained load

Run `python verification/ps01/scale.py --sustained` on a private runtime. Use one
rendered observer and 1, 10, 25 and 50 Survival protocol connections. After each
180-tick idle interval, fire a 1 HP arrow at each holder every 50 ticks for
1,200 ticks. The 60-tick delay prevents regeneration between impacts. Each
holder must report 24 contacts at 2 EU each and have 12 EU remaining. This
checks continuous fire without injecting power during the measured interval.
The workstation and reference runs are separate qualifications.

## Additional station tests

Run `python verification/ps01/qualify.py ffmpeg array flak spinal`. The staging
helper finds the bore of a registered mount, places two Survival players and,
for warheads, builds a stone backstop. The station command goes through the
normal fire handler. At b02625766 the [phaser array](array-b02625766.txt)
and [Thessaly spinal mount](spinal-b02625766.txt) each exhausted the 60 EU field
and killed the wearer. The [flak shot](flak-b02625766.txt) also spent 60 EU
but passed 19 EU to the suited wearer, leaving 9.2 HP. The first evidence
check expected death for every mount. The same footage and logs passed the
corrected flak check. The stone backstop obscures the flak observer at impact.
The mount type and station receipt identify the weapon. The personnel log uses
the generic ship beam label for ship-originated residuals.

For a guided round run `python verification/ps01/qualify.py ffmpeg launcher`.
The station refused the initial targetless request. The fixture now assembles
a second ship beyond the backstop, reads its actual ship key and designates it
through the station. A first targeted run ended with a server exception in
LumenService during disconnect ([#1104](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/1104)).
The [d6897b59c retry](launcher-d6897b59c.txt) finished with a clean server exit.
The guided blast spent 60 EU and dealt a lethal 36 EU to the wearer. This
does not establish a fix for the disconnect crash.

## Simultaneous exit

Run `python verification/ps01/capture.py --course --disconnect`, then
`python verification/ps01/scale.py --lifecycle`. A mixin installed only in
the private runtime records the thread of the computer tick. Each named
player must finish Lumen cleanup once on that same thread. Before the fix
a probe at entry saw two different Netty threads enter the method. With
the disconnect change applied to the d6897b59c runtime, the stronger return
probe saw both calls finish on the server thread. The [two-boot trace](disconnect-1104.txt)
also covers the same user reconnecting, the recovery lock and the spare
projector. It does not force an old callback to run after the new login.
The original exception was intermittent.

## Camouflage and cloak

Run `python verification/ps01/capture.py --cloak`. At b02625766 the wearer was
on the Endeavour and the second player was 36 m above the lane. Both clients
reported the field while the ship was visible. The owner kept the active view
through both concealment modes, while the exterior client lost it each time and
regained it on release. See the [disclosure samples](cloak-b02625766.txt).

## Survival workbench and movement

Run `python verification/ps01/qualify.py ffmpeg course`. The operator supplies nine
ingredients in the hotbar. The player opens a real crafting table, places each
item, moves the one result to the offhand and closes the menu. The operator
then supplies a pistol and pack. The [d6897b59c trace](course-d6897b59c.txt)
captures server inventories and samples from both rendered clients. The
projector stopped a 5 EU arrow, recharged, stayed active through walking,
crouching, sprinting, jumping and swimming, and switched off under water.
The observer's view of the swimmer is partially obstructed by the pool edge.
Capture starts after crafting. The inventory trace covers the earlier steps.

## Sol to Centauri

Run `python verification/ps01/qualify.py ffmpeg warp`. This uses the existing
warp crew capture settings of two seconds per standard-coil light-year and
120,000 m arrival standoff in its own world. Two suited Survival players board
an Endeavour. After the projector reaches full charge, the station plans the
route, arms, confirms and engages. After arrival the second player fires a
pistol. The [d6897b59c trace](warp-d6897b59c.txt) records departure at tick
5190 and arrival at 5440. Both clients reported deck attachment and an
active field before and after the transition. The server spent 6 EU at the
post-arrival intersection. The field recovered to 60 EU and the wearer had
20 HP. Battery readings went from 223 to 170 EU including maintenance.

## Editing the recordings

After recording all seven scenes with audio, place the verified takes under
`range`, `strategic`, `endeavour`, `eva`, `beam`, `nullstar` and `transport` in the gameplay
directory. Run `python verification/ps01/reel.py ffmpeg GAMEPLAY_DIRECTORY FONT.ttf`
to produce the 720p cut. It selects the actual wearer or observer framebuffer
from the paired clips and uses wearer audio where available. A silent EVA take is labelled on screen. The observer remains
on the subject during the mounted impacts. Allow both clients to leave normally.
A dying player's entity stops ticking before the observer's camera does, so the
battery scenes use the client tick clock for the final camera hold.

Pass `--extended` after the font to add the movement course, turn, flak,
phaser array, spinal and guided launcher trials. This writes
`PS-01-Extended.mp4` separately. The flak cut uses the wearer camera.

## Sustained combat on d6265b561

Ryzen 7 8845HS laptop, about 62 GiB usable RAM, RTX 4070 Laptop and Radeon 780M
adapters installed. One rendered 1280 x 720 spectator and up to 50 loopback
protocol holders, 4 chunks, 3 GiB maximum Java heap per game JVM. The command
`python verification/ps01/scale.py --sustained` samples a quiet interval followed
by 1,200 ticks of combat at each size. Each holder reported 24 paid hits of 2 EU,
ending at 12 EU. No mid-window refills. Rates are observer render callbacks per
second. Field submission is render-thread time, not a GPU timer.

| Holders | Contacts | Tick p50 / p95 / p99 ms | FPS | Field p95 ms | Holder inbound B/s | Peak server / client MiB |
|---:|---:|---:|---:|---:|---:|---:|
| 1 | 24 | 3.01 / 4.03 / 5.08 | 642.9 | 0.32 | 766 | 790 / 822 |
| 10 | 240 | 3.81 / 5.88 / 8.78 | 230.4 | 0.58 | 19,347 | 819 / 831 |
| 25 | 600 | 6.59 / 15.76 / 31.83 | 90.6 | 1.05 | 97,655 | 820 / 831 |
| 50 | 1,200 | 9.86 / 17.61 / 25.89 | 55.5 | 1.23 | 359,927 | 834 / 831 |

[All windows and both traffic directions](sustained-d6265b561.csv) include a
50-holder idle interval at 43.25 ms p95 and 28.0 FPS. The 25-holder combat
window contained a 1,089.10 ms tick. Raw samples in the local qualification archive
were matched by interval length, median, p95 and maximum used heap.
Where adjacent start ticks matched, the p99, peak and count over 50 ms agreed.

ADR-0003 gives whole-server p50/p95/p99 limits of 40/50/75 ms.
The observed tick-hook percentiles were below these thresholds, but the hooks
do not cover all Minecraft tick work. Traffic is aggregate across holders and
includes protocol framing and vanilla traffic. It cannot establish compliance
with the per-observer Voidcraft-only budget. Peak heap measures JVM use, not
isolated projector allocation. No R710 endpoint was available. Variability
between runs and the long tick preclude a reference hardware or performance guarantee.

## Tick-scheduled repeat on d6265b561

An instrumented console-driven attempt missed the end-balance assertion at
one holder (12.5 EU after 24 contacts). It is excluded. A fresh run scheduled
actual arrows on the dedicated server thread every 50 ticks. It retained
the exact 12 EU end-balance check for each holder. All four sizes passed.

| Holders | Contacts | Tick p50 / p95 / p99 ms | FPS | Field p95 ms | Holder inbound B/s | Peak server / client MiB |
|---:|---:|---:|---:|---:|---:|---:|
| 1 | 24 | 4.30 / 6.21 / 9.50 | 199.9 | 0.81 | 761 | 686 / 580 |
| 10 | 240 | 5.79 / 9.25 / 17.36 | 96.8 | 1.12 | 19,288 | 743 / 578 |
| 25 | 600 | 9.50 / 16.06 / 35.72 | 48.1 | 1.63 | 98,271 | 759 / 579 |
| 50 | 1,200 | 13.81 / 22.83 / 33.27 | 33.8 | 1.99 | 362,117 | 769 / 579 |

The two longest combat ticks were 1,089.10 ms and 1,452.44 ms. Both were
sample 6,000, counting from one. Minecraft 1.20.1 calls saveEverything every
6,000 ticks, as checked in the mapped MinecraftServer bytecode. The largest
JVM safepoint among seconds sampled during the repeat's 25-holder combat
interval was 13.57 ms. This identifies an autosave coincidence. The hooks
cannot attribute the full stall to any one subsystem. Both spikes are included.

The [scheduled results](scheduled-d6265b561.csv) include tick counts, maxima and the number of ticks above 50 ms.

## Per-connection traffic

A third dedicated run measured incoming custom payloads on each holder's
loopback connection. All 2,064 paid contacts and all 86 final balances passed
again. The protocol clients registered only the Aegis channel. Each count
includes the Minecraft packet length, packet ID and channel name. It excludes
TCP/IP, the rendered spectator, vanilla traffic and any unregistered channels.

| Holders | Largest mean B/s | Largest p95 B/s | Largest 1 s total B | Largest mean packets/s |
|---:|---:|---:|---:|---:|
| 1 | 464 | 464 | 464 | 4.00 |
| 10 | 1,284 | 1,832 | 1,832 | 14.78 |
| 25 | 2,672 | 4,112 | 4,460 | 33.05 |
| 50 | 4,971 | 7,912 | 7,912 | 63.30 |

Each column takes the maximum across individual connections during combat.
Means include the fractional last second. The p95 and peak use complete
one-second wall-clock intervals. The Aegis channel alone remained below the
ADR-0003 S-Patrol mean and p95 allowances of 8 and 24 KiB/s in this test.
The test does not establish the per-tick ceiling or the budget for a crew
member subscribed to other systems. The rendered observer averaged 27.9 FPS
in this 50-holder window, compared with 33.8 and 55.5 in the two previous
runs. Expect variability under contention.

The [traffic run](traffic-run-d6265b561.csv) includes the observer timings.
Recompute the [summary](bandwidth-d6265b561.csv) from the [connection
samples](traffic-d6265b561.csv) with the first command below. To repeat
the live traffic test, use the remaining commands in a disposable checkout
prepared with the launch classpath as above. To run at d6265b561, copy
traffic.py, the CSV and [fixture patch](traffic.patch) from this directory. It adds a server tick
schedule, per-holder counters and JVM pause logging to the isolated harness.
The patch stays outside the mod.

```
python verification/ps01/traffic.py verification/ps01/traffic-d6265b561.csv bandwidth.csv
git apply verification/ps01/traffic.patch
python verification/ps01/scale.py --sustained
```

The fixture writes traffic.csv under the temporary path in build/psscale.txt.
Run traffic.py with that file and a new output path to summarize a fresh run.

## Overlapping wearers on d6265b561

Run `python verification/ps01/overlap.py` with the original scale fixture.
[Two Survival holders](overlap.txt) stood 0.85 m apart. A grazing arrow
spent 44 EU on the front field, then a 22 EU arrow spent 16 EU there and
6 EU on the rear field. Both players retained 20 HP. Creative and spectator
controls each passed a 4 EU arrow to the rear field. This checks the live
projectile path, physical order, residual energy and protected bystanders.
