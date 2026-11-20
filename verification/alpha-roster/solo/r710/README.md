# Solo Skirmish on the R710

These are measurements, not an acceptance of ADR-0133. The runs used `develop` commit
`e87e2202fc3ef1ee9ca01722567d467f905d5ef1`, a dedicated development server in its own directory and port on
Proxmox VM 102, and the existing `solo-skirmish-measure.sh` harness. The VM's existing server remained running.

The VM has eight vCPUs, Intel Xeon X5690 @ 3.47 GHz, approximately 32 GiB RAM, Ubuntu kernel 6.8.0-147-generic,
OpenJDK 17.0.21.0.3, and a 12 GiB maximum heap for each measurement server. The host has 24 logical CPUs. Other
VMs were active. Proxmox host CPU samples every ten seconds, retained as `host-samples.jsonl`, give p50/p95/max
92.0/95.5/95.5% from first spawn command to despawn in the two-ship run (12 samples) and 83.6/91.9/92.3% in the
long four-ship run (135 samples). The p95 uses the nearest-rank method. The VM's own load averages appear in the
summaries. The busy host and the existing server are part of
these measurements; they do not prove what an unloaded R710 would do.

| Hulls | Setup | Staging max | Worst p95 (idle, fire, fly) | Ticks over 1 s from build onward |
|---|---:|---:|---:|---:|
| 2 | 8.2 s | 1,388.070 ms | 67.625 ms | 1 |
| 4 | 13.2 s | 1,157.064 ms | 80.477 ms | 2 |

The long four-ship run had 960 seconds idle and 360 seconds firing, and a real observer joined during idle and
remained through firing. The idle window contained 19,014 ticks, p95 51.362 ms, max 903.321 ms, and zero ticks over
one second; the fire window contained 6,308 ticks, p95 80.477 ms, max 514.520 ms, and zero over one second. Both
over-one-second ticks occurred in build, before the observer joined. This is a 16-minute idle window plus a six-minute
fire window, **not a 15-minute production match**. The summary's generic wording that the run is only a few minutes
is stale for this run.

G1 is correlated by window, not by individual tick: the two-ship build window contains five pauses totaling 801.7 ms,
longest 296.3 ms, while the four-ship build window contains eight totaling 1,084.1 ms, longest 235.3 ms. The probe
does not log the wall time of each slow tick, so these records cannot establish which pauses overlap an individual
slow tick or prove its cause. The logs preserve the evidence for further analysis.

A later `4-correlation` run added timestamped individual slow-tick witnesses: 960 seconds idle and 60 seconds
fire. A real client was connected for approximately 3 minutes 20 seconds during idle, but disconnected before fire;
the original long `4/` run had its client through fire. The correlation run recorded three ticks over one second in the whole run: warmup tick 107
(1,462.776 ms), and build ticks 411 and 412 (1,525.210 and 1,134.575 ms). Their timestamps overlap G1 pauses
GC(32), GC(39) and GC(40), respectively. These overlaps do not establish causation. Wall and monotonic clocks are
read separately; the analyzer uses an assumed 6 ms boundary tolerance, not a proven bound on scheduling or clock
error. G1 timestamps are rounded to milliseconds. No slow ticks were recorded in the idle or fire windows.
The whole-run counter also reported three slow ticks. Reproduce the correlation with:

```sh
python scripts/solo-skirmish-gc-correlation.py verification/alpha-roster/solo/r710/4-correlation/server.log \
  verification/alpha-roster/solo/r710/4-correlation/gc.log
```

## Client and network

A local real development client connected through a loopback SSH tunnel. Its NVIDIA GeForce RTX 4070 Laptop GPU
reported OpenGL 3.2.0, NVIDIA 621.24. With VSync off and Minecraft's **Unlimited** frame limit (`fps_limit=260` is
the game's unlimited sentinel), two-minute world-frame samples were:

| View | p50 | p95 | Conditions |
|---|---:|---:|---|
| Spectator, four ships idle | 0.975 ms | 2.155 ms | Uncapped; 893.6 fps mean |
| Spectator, four ships firing | 1.315 ms | 2.721 ms | Uncapped; 690.8 fps mean |
| Seated in a Halcyon, four ships idle | 4.391 ms | 7.587 ms | Uncapped; 213.4 fps mean; separate run |

The seated client reported `riding=true seated=true`; `4-seated/seated.png` shows the view. These are whole-frame
intervals, not an isolated measurement of the hologram renderer's contribution. Issue #506 identifies the plan's
1.5 ms p95 budget as the **seated rig's** budget. A later one-Halcyon local integrated-world run with mining off
measured the rig's render-thread world and HUD callbacks at 1.9017 ms p95, exceeding that budget under those
conditions. It includes scheduling and driver waits and does not isolate asynchronous GPU time. The separate
0.6 ms CPU budget remains undecided because the Windows CPU timer was too coarse. See [`rig-local/`](rig-local/)
for the method and limits. The earlier capped sample in the client witness is retained as context only and is not
used for the uncapped results.

The separate `4-network` run installed temporary witnesses at Fabric's three-argument
`ServerPlayNetworking.send` boundary and at the server's window markers. They count uncompressed `voidcraft:`
payload bytes by observer and server tick; they do not count protocol framing, vanilla, Valkyrien Skies, or traffic
that bypasses that boundary. The run recorded the real client joining, then spectator mode at (40.5, -40, 90.5).
It ran 300 seconds idle and 60 seconds fire. An extra `network-ready` marker separates join from steady state and
resets the combat tick probe's current window in this **supplemental** run; it does not alter the long run above.

| Window | Mean KiB/s | p95 KiB/s | Max bytes/tick | Tick range (end exclusive) |
|---|---:|---:|---:|---|
| Join, 27 s | 1.177 | 3.235 | 26,110 | 910–1393 |
| Idle after positioning, 253 s | 0.009 | 0.000 | 1,919 | 1393–6456 |
| Fire, 60 s | 0.375 | 1.135 | 190 | 6541–7451 |

The 26,110-byte `voidcraft:lumen_reply` on tick 917 exceeds even the 24 KiB Fleet hard per-tick ceiling, and the
16 KiB S-Patrol ceiling, before framing. Therefore the network gate is **NOT MET** despite the lower steady rates.
The per-second p95 uses the log's whole-second timestamps; marker durations have one-second precision. The raw
events and reproducible inputs are in `4-network/server.log` and `network-summary.json`.

The separate connection counter on the long run includes vanilla and Valkyrien Skies as well as Voidcraft and is
not used to judge ADR-0003. In the long run only 395 of 3,362 fire commands were APPLIED; 2,339 were rejected as
`COMPONENT_UNAVAILABLE`, 589 as `INSUFFICIENT_RESOURCE`, and 39 as `LIFECYCLE_INVALIDATED`. It is not continuous
successful weapon fire. All hulls were on superflat overworld ground; setup was sequential developer spawning,
not production match staging in `voidcraft:space`.

## Commands and artifacts

On the isolated VM checkout, with `HOME`, `GRADLE_USER_HOME`, and `TMPDIR` also confined to the run directory:

```sh
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
export SKIRMISH_HEAP=12G SKIRMISH_GRADLE_OPTS=--offline
SKIRMISH_OUT="$D/evidence/2" bash scripts/solo-skirmish-measure.sh 2
SKIRMISH_OUT="$D/evidence/4" SKIRMISH_IDLE_SECONDS=960 SKIRMISH_FIRE_SECONDS=360 \
  bash scripts/solo-skirmish-measure.sh 4
SKIRMISH_OUT="$D/evidence/4-network" SKIRMISH_IDLE_SECONDS=300 SKIRMISH_FIRE_SECONDS=60 \
  bash scripts/solo-skirmish-network-measure.sh 4
SKIRMISH_OUT="$D/evidence/4-correlation" SKIRMISH_IDLE_SECONDS=960 SKIRMISH_FIRE_SECONDS=60 \
  bash scripts/solo-skirmish-network-measure.sh 4
SKIRMISH_OUT="$D/evidence/4-seated" SKIRMISH_IDLE_SECONDS=360 SKIRMISH_FIRE_SECONDS=30 \
  bash scripts/solo-skirmish-measure.sh 4
```

Here `D=/home/kihi2024/voidcraft-live/issue499`. Each run had a private generated port; the client used
`runClient --args="--gameDir <client-dir> --width 1280 --height 720 --username SkirmishObserver
--quickPlayMultiplayer 127.0.0.1:<tunnel-port>"`. The server console placed the observer in spectator mode for
the long and network runs. The seated run used the existing `SoloPilot.java.txt` witness to find the Conn seat and
right-click it, and `RendererMatrixWitness.java.txt` for frame timings. The server's console dismounted the client
afterward. The pilot witness first attempted to stand but reported `stood=false after 60 ticks seated=true`; this is
an observation of the automated harness on Windows, not by itself a diagnosis of a game bug. The console's
`ride SkirmishObserver dismount` then succeeded and the client reported `riding=false seated=false`. The witnesses
and network mixin were removed after their respective runs.

The concrete forwarding commands for these observations were the following, with an ephemeral SSH listener and key
on the admin-only route. That listener, its key, and the temporary firewall rule were removed after the runs. The
ports and process IDs are historical, not defaults or instructions to reuse them:

```sh
ssh -i "$KEY" -p 22499 -N -L 127.0.0.1:25580:127.0.0.1:43093 root@10.10.70.10
python "$PROXY" 25581 25580 build/issue499-network.jsonl
ssh -i "$KEY" -p 22499 -N -L 127.0.0.1:25582:127.0.0.1:51875 root@10.10.70.10
ssh -i "$KEY" -p 22499 -N -L 127.0.0.1:25583:127.0.0.1:48677 root@10.10.70.10
```

The first client used `127.0.0.1:25581`, the second `127.0.0.1:25582`, and the seated client `127.0.0.1:25583`.
The proxy counted all connection bytes and is not the Voidcraft-only witness. After validating the console pipe and
its owning process, the long run received `gamemode spectator SkirmishObserver` and
`tp SkirmishObserver 40 -40 90 90 15`. The supplemental run received those same commands followed by
`say MARKER-network-ready`. The seated run received `gamemode creative SkirmishObserver` and the same teleport;
the client witnesses then ran `find`, `boardsit`, and `status`. After recording, the console sent
`ride SkirmishObserver dismount`, `gamemode spectator SkirmishObserver`, and the same teleport.

The saved network summary can be regenerated exactly from the recorded windows:

```sh
LOG=verification/alpha-roster/solo/r710/4-network/server.log
python scripts/solo-skirmish-network-report.py "$LOG" --observer SkirmishObserver --start-tick 910 --end-tick 1393 --seconds 27 --start-clock 06:17:42 --include-join
python scripts/solo-skirmish-network-report.py "$LOG" --observer SkirmishObserver --start-tick 1393 --end-tick 6456 --seconds 253 --start-clock 06:18:09
python scripts/solo-skirmish-network-report.py "$LOG" --observer SkirmishObserver --start-tick 6541 --end-tick 7451 --seconds 60 --start-clock 06:22:26
```

The bounded network probe and the wrapper's checkout lock and conflict-preserving cleanup were exercised live in
the later `4-correlation` run as well as checked with local tests. A probe overflow invalidates the report rather
than silently dropping records.

Use the wrapper only in a disposable, isolated checkout. A SIGKILL or host crash prevents its EXIT trap from running.
Before any later build, check for `.gradle/solo-skirmish-network.lock`, the two `SkirmishNetwork*.java` files in
the source tree, and `SkirmishNetworkMarkers.register` or `SkirmishNetworkProbeMixin` in the bootstrap or mixin
config. If a lock remains, first verify that no measurement process is running; its `backup/` contains the original
and installed bootstrap/config versions. Compare those with the current files and preserve any concurrent edits
before restoring the originals and removing only the two temporary witness files and the lock. The wrapper refuses
an existing lock or witness rather than guessing that it is stale.

`2/`, `4/`, `4-network/`, `4-correlation/`, and `4-seated/` contain summaries and their G1/jstat/server logs where applicable. The
original measurement's `summary.txt` is named `summary-2.txt` or `summary-4.txt` here. A report-only replay of the
two-ship run exited zero; the long and network runs' recorded shell exits were zero. The network report is generated
with `python scripts/solo-skirmish-network-report.py`, using the tick ranges and durations in the table above.
