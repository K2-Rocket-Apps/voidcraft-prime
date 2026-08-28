# Issue #31 — the end-to-end torpedo cascade

What this directory records is one question: does a torpedo drive the whole chain
through the production path, or does the chain only look connected because each
subsystem was tested against a stub of its neighbour?

Everything below runs on every `./gradlew build`. There is no separate harness to
invoke, no committed capture to trust, and no scenario that skips a participating
system.

## Where the work lives

| Path | What it is |
|---|---|
| `modules/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/cascade/CascadeShip.java` | The canonical multi-deck hull, as ordinary blocks |
| `.../cascade/CascadeHarness.java` | The production composition, in ADR-0002's phase order |
| `.../cascade/CascadeRun.java` | One scripted shot, with the authoritative state recorded either side of it |
| `.../cascade/CascadeFixtureTest.java` | The fixture's own preconditions (5 cases) |
| `.../cascade/TorpedoCascadeIntegrationTest.java` | The cascade itself (16 cases) |
| `.../cascade/CascadeVariantsTest.java` | The seven required variants |
| `.../cascade/CascadeAuthorityTest.java` | Determinism, disclosure, save/reload (5 cases) |
| `.../cascade/CascadeBudgetBenchmarkTest.java` | Instrument-mode measurements (4 cases) |
| `.../cascade/CascadeTickProfile.java` | One P0-to-physics-read measurement frame |
| `.../cascade/RecordingEntityPort.java` | One of five substituted collaborators; see below |
| `.../cascade/CascadeClients.java` | Six connected clients, their sessions, and their wire |
| `.../cascade/CascadeClientPresentationTest.java` | What each client renders (8 cases) |
| `.../cascade/CascadeReconnectTest.java` | Late join, disconnect, reconnect (5 cases) |
| `.../cascade/CascadeNetworkBudgetTest.java` | Bytes per client and client decode cost (4 cases) |
| `.../cascade/CascadeAllocationBenchmarkTest.java` | Allocation per tick and per delivery (3 cases) |
| `modules/voidcraft-adapter-fabric/src/test/java/.../cascade/CascadeWire.java` | The codec bridge; see "Where the wire lives" |

## The exact commands

```
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 \
  ./gradlew build checkFormat checkArchitectureSources checkArchitectureBytecode
```

`BUILD SUCCESSFUL`. The cascade's own 57 cases:

```
./gradlew :test --tests '*cascade*'
```

| Suite | Cases |
|---|---|
| `CascadeFixtureTest` | 5 |
| `TorpedoCascadeIntegrationTest` | 16 |
| `CascadeVariantsTest` | 7 |
| `CascadeAuthorityTest` | 5 |
| `CascadeBudgetBenchmarkTest` | 4 |
| `CascadeClientPresentationTest` | 8 |
| `CascadeReconnectTest` | 5 |
| `CascadeNetworkBudgetTest` | 4 |
| `CascadeAllocationBenchmarkTest` | 3 |
| **Total** | **57**, 0 failures, 0 errors |

## What is not mocked, and the five things that are

Not mocked: the launcher, the magazine, the projectile registry and its guidance
and fuse, the shield classifier and frequency resolution, the damage engine and
its material catalog, incremental component discovery, the compartment topology
engine, the gas solve, the decompression solve, the power graph and allocator,
the reactor, propulsion, Helm, and the bridge alert system. Discovery authors the
conduits, doors, and life-support units from the same blocks the damage engine
mutates. The ship is a real Ship API ship, driven through real lifecycle epochs.

Mocked, and counted honestly because the count is the point:

1. **`RecordingEntityPort`** stands in for the Minecraft entity index and
   world-space velocity application that ADR-0035 Decision D2 puts behind the
   Ship API adapter. It computes no decompression physics — the force law, the
   caps, the category rules, and the direction all stay in production code, and
   it records the authoritative decisions verbatim so the test asserts them
   rather than a re-derivation. This is the "external presentation capture
   tooling" Issue #31's non-goals permit.
2. **The Valkyrien Skies engine id.** A client's label for a ship is minted by
   `VsShipAdapter`, and a fake-backed harness has no engine to ask; the ship's
   own `ShipKey` value stands in. It decides nothing and is carried opaquely
   from encoder to decoder.
3. **The Ship API proximity port.** `CascadeClients` answers `WITHIN` for every
   station query, so no seat is refused for being out of arm's reach of its
   console. Seat reach is Issue #18's contract and has its own tests.
4. **The two delivery loops.** `RecordingSink` stands where
   `DecompressionReplicationHook.FabricSink` would be, and `ImpactBroadcast`
   stands where `ShieldImpactBroadcast.broadcast`'s player loop would be. Both
   encode with the shipped codecs and apply the shipped rules — including the
   192 m interest sphere and dimension check, which is why a viewer placed
   outside it is told nothing. What neither can apply is Fabric's `canSend`,
   which needs a real connection.

## The chain, and what proves each link

| Stage | Asserted against |
|---|---|
| Launch | `LauncherSystem.requestLaunch` accepted; a real `ProjectileState` in the real registry |
| Flight and fuse | The round leaves the registry; a `DamagePlan` is committed against the target |
| Shield | `ShieldImpactEvent.region() == PORT`; the committed `EnergyAccount` balances incoming against absorbed plus residual |
| Hull | Ship API block samples: both flank layers gone |
| Breach | A published `CompartmentConnection` with `vacuum()` whose endpoints include Deck 6 port; the compartment reports `breached()`; durable breach cells retained |
| Topology version | Published version strictly advanced |
| Conduit | The component at the critical cell is `DESTROYED` at zero health and its block is gone |
| Power graph | Version advanced; the physically intact aft run is split onto a network with zero generation |
| Thruster | Delivered watts 8 → 0, starboard unchanged at 8 |
| Envelope | `AllocationOutcome.ACHIEVED` with no exclusions before; `POWER_STARVED` exclusion and a different achieved wrench after |
| Helm | `ControlAuthoritySnapshot` feasible 4 → 3, excluded 0 → 1; the mirrored lower pair goes from equal throttles to unequal ones |
| Atmosphere | Deck 6 port below 50 kPa, starboard above 90 kPa, Deck 1 above 90 kPa |
| Crew | The staged crewman on the breach's high-pressure side receives a velocity change; the one on the low side does not |
| Bulkhead | The armed door's committed extension goes open → closed, still `AUTOMATIC`, paid for with non-zero served watts |
| Bridge | An `ATMOSPHERE`-sourced alert is raised; `SEAL_BREACH` damage-control work is raised for the real cells |

## The client half

Six clients are connected to the run, seated through the real `StationProtocol` at stations bound
on Deck 1, and what each of them may be told is decided by `StationPermissions.standard()` rather
than by this rig:

| Client | Seat | What the shipped role table grants it |
|---|---|---|
| helm | `voidcraft:helm` | FLIGHT, NAVIGATION — its own authority readout, no compartment interior |
| engineering | `voidcraft:engineering` | POWER — reactors and networks, no compartment interior |
| damage-control | `voidcraft:damage_control` | DAMAGE_CONTROL — the venting ship; runs with flash reduced |
| relief | `voidcraft:damage_control` | the same, and never disconnects, so it is the control group |
| late-joiner | `voidcraft:damage_control` | the same, but its player is offline until partway through |
| observer | none | nothing but what it can see from outside |

**Engineering does not see the breach, and that is the shipped rule rather than a choice made here.**
`StationPermissions.standard()` grants `voidcraft:engineering` the POWER domain and no other, so
compartment interior is Damage Control's disclosure. The issue's own multiplayer note asks for Helm
and Engineering to receive *role-scoped* state, and this is what role-scoped turns out to mean.

Two production hooks carry the traffic, at the two phases the dedicated server uses:

- **P8** — `ShieldFailureEffectHook`, the interface `ShieldImpactBroadcastHook` implements. That
  class needs a running `MinecraftServer` and does not run here; what does run is its disclosure
  rule (`broadcasts`), its wire mapping (`payloadFor`), the shipped codec, and the shipped interest
  rule — `ShieldImpactBroadcast.withinInterest`, a 192 m sphere in the struck ship's own dimension.
  A client placed outside that sphere receives nothing, which is asserted rather than assumed.
- **P9** — `DecompressionReplicationCoordinator`, fed by `DecompressionEntitlements`, encoded by
  `DecompressionStatePacket`. The entitlement rule is now a pure function extracted from the
  composition root, so the cascade applies the same rule the dedicated server applies rather than a
  restatement of it.

On the far side, arriving bytes drive the shipped client stores: `DecompressionClientState` for the
topology summary and `ShieldImpactEffects` for the impact. Nothing is re-derived — the flash
intensity, alarm volume, status key, and colour a viewer experiences all come out of
`ShieldImpactPresentation` exactly as they do in a real client.

**Two surfaces on this page are weaker than that, and are marked where they appear.** Helm's and
Engineering's console readouts have no Voidcraft wire form at all: a real console is a screen fed
from vanilla `ContainerData`, so they are read from `BridgeStatusSourceImpl` — the shipped encoder
that fills those integer arrays — and not from bytes. The bridge *alert list* is weaker still.
`BridgeAlertProjector` has no production caller anywhere in the repository; the consoles do not use
it. Its role scoping is therefore asserted at a projector's return value and nowhere else, which is
the same class of claim this whole exercise exists to stop making silently.

### Where the wire lives, and why it is not next to the cascade

ADR-0002 forbids `voidcraft-bootstrap` the `net.minecraft.network` package outright: the one module
that can reach the domain must not also speak the wire. The cascade needs real encoded bytes, so
the encoding sits in `voidcraft-adapter-fabric`'s test tree as `CascadeWire` ΓÇö the module that
owns both codecs it wraps ΓÇö and hands back
`byte[]`. It defines no format of its own — every method delegates to the shipped codec, so a field
added to a packet changes these byte counts without anything in `CascadeWire` changing.

This was not a design preference. The first version of the rig encoded in place and
`checkArchitectureSources` refused it, which is the gate doing exactly what it exists for.

### What each client ends up holding

| Criterion | Asserted against |
|---|---|
| Lighting | `BridgeFeedback.flashIntensity`, undamped for a default viewer and damped — never zero — for the reduced-flash chief |
| Audio | `ImpactCue.audioVolume == 1.0`, the value a `COLLAPSE` earns, on every client connected when the round landed |
| Status | `ImpactCue.statusKey == "voidcraft:shields.impact.collapse"`, written out rather than re-derived through the code that produced it |
| Damage report | The decoded projection's `SEAL_BREACH` tasks, at the real cells, on the Damage Control clients only |
| Control readouts | The real Helm console array from `BridgeStatusSourceImpl`: feasible actuators moving 4 → 3, excluded reaching 1, and the alert lamp changing |
| Alarms | An `ATMOSPHERE`-sourced alert reaching Damage Control and reaching neither Helm nor Engineering, while the ship-wide level reaches all crew |
| Disclosure | The observer's entire share of the cascade is 47 bytes — one impact packet — and no version, aperture, cell, task, or entity count |

## Measurements

Instrument mode, on this host — a four-vCPU container, JDK 17.0.19, single-ship
tier S. **These are not ADR-0003 budget claims.** ADR-0003 D6 reserves absolute
tick, memory, network, and save budgets for a registered `ref-server`, and none is
registered; that blocker is unchanged by this issue.

```
issue-31 idle-slice ticks=400 p50ns=250594 p95ns=413971 p99ns=642067 maxns=1257884
         pendingCells=0 compartments=7 activeConnections=7
issue-31 cascade detonationTick=20 convergenceTicks=1 peakPendingCells=0 breachCells=45
         topologyVersions=46 powerVersions=3
         afterP50ns=611341 afterP95ns=804619 afterP99ns=902591
issue-31 quiescence idleTicks=200 topologyVersionDrift=0 powerVersionDrift=0

issue-31 network client=helm ticks=242 totalBytes=47 decompressionBytes=0 shieldBytes=47 packets=1 perTickP50Bytes=0 perTickP95Bytes=0 perTickP99Bytes=0 peakTickBytes=47
issue-31 network client=engineering ticks=242 totalBytes=47 decompressionBytes=0 shieldBytes=47 packets=1 perTickP50Bytes=0 perTickP95Bytes=0 perTickP99Bytes=0 peakTickBytes=47
issue-31 network client=damage-control ticks=242 totalBytes=19395 decompressionBytes=19348 shieldBytes=47 packets=145 perTickP50Bytes=133 perTickP95Bytes=133 perTickP99Bytes=219 peakTickBytes=298
issue-31 network client=relief ticks=242 totalBytes=19395 decompressionBytes=19348 shieldBytes=47 packets=145 perTickP50Bytes=133 perTickP95Bytes=133 perTickP99Bytes=219 peakTickBytes=298
issue-31 network client=observer ticks=242 totalBytes=47 decompressionBytes=0 shieldBytes=47 packets=1 perTickP50Bytes=0 perTickP95Bytes=0 perTickP99Bytes=0 peakTickBytes=47
issue-31 network changeOnly ticks=242 silentTicks=97 busiestTickBytes=298 tailTicks=40 tailBytes=0
issue-31 network largestDecompressionPacketBytes=298 contractMax=8192 impactBytes=47

issue-31 graph-work ticks=240 compartmentVisits=188 compartmentPeak=183
         powerVisits=52 powerPeak=52
issue-31 atmosphere-active-set ticks=240 activeTicks=219 peakCompartments=3
         peakConnections=2 totalCompartments=7
issue-31 physics-command ticks=240 acceptedResults=478 targetRoundTrips=239
         frameAgeMaxTicks=0
```

The `late-joiner` client prints no row in that run: it is never brought online by
`CascadeNetworkBudgetTest` and its figures would all be zero, so the case skips it rather than
recording "0 is under the ceiling" as a budget result. It is brought online in
`CascadeReconnectTest`, which is where its late join is actually exercised.

Every byte figure in the network block above is **deterministic** — three consecutive
`--rerun-tasks` runs produced identical numbers.

**Nothing below this line is.** The timing and allocation figures vary run to run, so they are
quoted as ranges across three consecutive `--rerun-tasks` runs rather than as a single line. An
earlier revision of this file quoted one run of each as though it were a result; for the
allocation block that single line turned out to sit below every subsequent run.

The phase figures below are nanoseconds across all 240 flight ticks with the six-client rig
attached. P0 and P1 run the fake adapter's real lifecycle reconciliation and
`PhysicsResultIngestor`; P9 includes the shipped entitlement, projection, codec, and client-store
path. They are instrument-mode observations on this host, not ADR-0003 budget claims.

| ADR-0002 phase | p50 range | p95 range | p99 range |
|---|---:|---:|---:|
| P0 reconcile lifecycle | 1,302–1,894 | 2,705–3,026 | 3,747–9,577 |
| P1 ingest physics results | 24,837–37,069 | 61,875–74,328 | 89,907–370,930 |
| P2 apply structure events | 5,160–7,053 | 17,182–21,720 | 34,985–58,528 |
| P3 ingest commands | 13,705–18,284 | 30,547–38,862 | 48,360–54,631 |
| P4 publish topology | 2,354–4,088 | 5,560–8,846 | 14,787–17,884 |
| P5 solve power | 64,069–84,197 | 127,547–150,740 | 188,561–218,266 |
| P6 solve systems | 108,091–145,311 | 244,975–298,825 | 363,055–431,452 |
| P7 resolve interactions | 14,307–19,206 | 43,982–64,039 | 124,161–154,368 |
| P8 commit | 21,230–28,353 | 48,741–58,479 | 133,107–164,155 |
| P9 derive replication | 146,563–181,798 | 346,224–439,958 | 786,282–1,901,617 |
| P10 persist and publish | 3,917–4,959 | 8,706–11,161 | 15,289–24,777 |

The held Helm command's P3-to-fake-physics-read path measured p50 **393–516 µs**, p95
**0.92–1.04 ms**, and p99 **2.34–2.87 ms** across those runs. Every published target and attacker
frame after the first profiled tick returned through P1: 478 accepted results, exactly
`2 × (240 - 1)`, including 239 target frames whose returned version exactly matched the prior P10
frame. `frameAgeMaxTicks=0` proves the fake physics step read each actuator frame on its source server
tick. This is the deterministic Ship API fake, not a claim about Valkyrien Skies' wall-clock
scheduling; ADR-0011 owns the live backend cadence measurement.

```
issue-31 client-presentation replays=200 packets=144
  run 1  perDeliveryMeanP50ns=4007  P95ns=9100   P99ns=9444   MaxNs=9720
  run 2  perDeliveryMeanP50ns=8981  P95ns=14646  P99ns=19746  MaxNs=47319
  run 3  perDeliveryMeanP50ns=3343  P95ns=6302   P99ns=7552   MaxNs=18812

issue-31 allocation idle-slice windowTicks=200 separationTicks=2000
  run 1  earlyBytes=8258008  lateBytes=7283424  perTickBytes=36417  growthRatio=0.882
  run 2  earlyBytes=8256640  lateBytes=7102880  perTickBytes=35514  growthRatio=0.860
  run 3  earlyBytes=8257720  lateBytes=7607280  perTickBytes=38036  growthRatio=0.921

issue-31 allocation breached-vs-intact windowTicks=200 breachCells=45
  run 1  intactPerTick=35505  breachedPerTick=46361  ratio=1.306
  run 2  intactPerTick=35348  breachedPerTick=46087  ratio=1.304
  run 3  intactPerTick=37129  breachedPerTick=46693  ratio=1.258

issue-31 allocation client-delivery replays=20 packets=144 meanPacketBytes=134
  run 1  totalBytes=2955984  perDeliveryBytes=1026
  run 2  totalBytes=2955760  perDeliveryBytes=1026
  run 3  totalBytes=2957176  perDeliveryBytes=1026
```

The graph and active-set counts reproduce exactly across runs. The physical breach consumed 188
compartment-topology visits in total, peaking at 183 in one P4 pass against the tier-S synchronous
cap of 8,192. The conduit cut consumed 52 power-topology visits, all in its one connectivity pass,
against the same cap. Gas work was active on 219 of 240 flight ticks and peaked at three of the
ship's seven compartments plus two moving connections. Those are the work figures section 9 asked
for: they come from the real `CompartmentTickResult`, `PowerTickResult`, and `AtmosphereShipView`
returned by the participating systems, not from a second counter maintained by the test.

**These are payload bytes, not wire bytes.** A real `ServerPlayNetworking.send` wraps each of these
in a vanilla custom-payload frame carrying the channel name, which adds roughly 25 bytes for
`voidcraft:shield_impact` and 31 for `voidcraft:decompression_state`. The observer's 47 becomes
about 72 on the wire and the entitled seat's 19 395 becomes about 24 KB. Neither crosses a ceiling
named below, but the comparison is optimistic by that margin and should be read that way.

**`perDeliveryMean` means what it says.** Each sample times one whole replay of a client's stream
and divides by its length, so these are percentiles of per-delivery *averages*. They say what a
delivery costs on average; they say nothing about the tail of any individual one.

Read the allocation lines as: a settled ship allocates roughly 35–38 KB per tick on the thread
that runs it, and — the claim that matters — **its rate does not grow**. Two windows two thousand
ticks apart give ratios of 0.86 to 0.92, so the later window allocates slightly *less*, which is
what continued JIT compilation looks like. A ship that has finished venting allocates about
1.26–1.31× an intact one's rate, measured against an intact fixture in the same run rather than
against a number from another test class. One client delivery costs about 1 026 bytes to decode
against a 134-byte mean packet.

**The separation between those two windows is load-bearing, and an earlier version of this
measurement was wrong without it.** Sampling two *adjacent* windows cannot detect linear growth at
any severity: for a per-tick cost of `b + c·n`, the ratio between ticks 400–599 and 200–399 tends
to 1.668 as `c` grows without bound, so no threshold above that can ever fail and any threshold
below it fails on noise. The first version of this test used adjacent windows, a threshold of 2.0,
and a comment claiming it caught accumulation. It could not have. Two thousand ticks of separation
move the same limit to about 8.3.

**An allocation rate is not a leak check, and this file does not claim it is.** It catches work
that grows — a solve walking an ever-longer list, a projection rebuilt from an index nothing
prunes. It does not catch retention: a leak that appends one object per tick to a collection
nothing drains allocates a constant number of bytes per tick forever, so its rate is flat while
its heap is not. Retained heap is a different measurement and is not made here.

Measured with `com.sun.management.ThreadMXBean`'s per-thread allocation counter rather than a
profiler, because the question is what one server tick allocates on the thread that runs it and
that counter answers exactly that. The whole cascade composition is synchronous — both topology
schedulers run on inline executors and no persistence is wired in — so the calling thread really
is the only one working inside the measured window. That also means the figure does not
generalise to production, where ADR-0003 D7 puts persistence off the tick thread.

Read as: a settled thirteen-by-thirteen-by-nine hull with seven compartments,
flying under a held stick, costs a few hundred microseconds of whole-slice work
per tick at p50 on this host, with no classification backlog at all. The breach is
absorbed one tick after it lands and never builds a backlog, because ADR-0033's
same-tick P8 classification path takes the committed mutations directly rather
than waiting for the next P2. After the cascade the ship is roughly twice as
expensive per tick and then stops changing: two hundred idle ticks publish no
further topology or power version.

**Only the counts above are deterministic; the timings are not, and the ratio
between them least of all.** The byte, version, backlog, and convergence figures
reproduce identically run to run. The `p50ns` figures do not: independent re-runs
on this same host have produced idle p50 anywhere from 250 µs to 310 µs and a
post-cascade ratio anywhere from about 1.7× to about 2.4×. An earlier revision of
this file quoted the single committed run's 2.4× as though it were a result. It is
one sample from an unpinned four-vCPU container, and the honest reading of the
whole timing block is "same order of magnitude, roughly double afterwards" —
which is all an instrument-mode measurement without a `ref-server` can support.

Read the network lines as: an entitled Damage Control seat costs about 19 KB of
payload across the whole cascade, in 145 packets, none larger than 298 bytes against
a declared per-packet ceiling of 8 KiB and a per-observer tick ceiling of 16 KiB. An
unentitled observer's whole share is one 47-byte impact packet, and a viewer standing
outside the 192 m interest sphere gets nothing at all. Decoding and applying one
delivery costs a client between about 3 µs and 9 µs at p50 on this host, depending
on the run.

**A second figure deserves to be read as a question rather than a result.** The
decompression channel is silent on 97 of 242 ticks, which means it sent something on
145 of them. That is not a change-only channel misbehaving: the room really is
venting, and `DecompressionSourceProjection` carries `pressureGradientPascals` as a
double that genuinely differs every tick while it does. But it means a venting
compartment costs one packet per entitled client per tick for as long as it vents,
which is the same shape of question at fleet scale as the version ratio below. The
bounded-work claim that *is* asserted is the one a broken channel would fail: forty
ticks after the ship settles, an entitled client is sent nothing at all. Recorded
here rather than asserted away.

**One figure deserves to be read as a question rather than a result.** A single
breach published 46 compartment topology versions against 3 power graph versions,
for 45 breach cells. That is close to one version per breach cell, where the power
graph published one per actual connectivity change. It is bounded and it converges,
so it is not a defect this issue can call a failure — but it is the kind of ratio
that would matter at fleet scale, and Issue #48's profiling campaign is where it
should be looked at. Recorded here rather than left for someone to rediscover.

## Live dedicated-server evidence

Two live runs against a real dedicated server on this host, booting the mod jar this branch builds:

```
scripts/dedicated-server-smoke.sh
  PASS: dedicated server booted and shut down cleanly

verification/issue-26-guided-weapons-point-defense/scripts/run-ordnance-fixture-smoke.sh
  PASS: the launcher, magazine, and point-defense fixture components install,
        inspect, and remove correctly, with no regression to the pre-existing rig
```

The second matters to this issue specifically: it is Issue #26's own live harness, and it is what
shows that merging the guided-weapon path onto main's line did not break the live component,
power, thruster, reactor, shield, and station checks the pre-existing rig already made.

That script had never been executable — `100644` on `dev`, so its own documented usage line could
not run it. Fixed here, because it reaches `main` through this branch and evidence nobody can run
is not evidence.

## What is *not* proven here

Stated plainly, because the issue's definition of done asks for material gaps to be
named rather than absorbed:

1. **No live Minecraft client process.** Sessions, entitlement, encoding, decoding,
   and the client stores are all the shipped ones, and late join, disconnect,
   reconnect, and an unauthorized observer are all exercised through them — but in
   one JVM, against the fake Ship API backend, with no `MinecraftServer` and no
   rendering client process. What that leaves unproven is narrow and worth naming
   exactly: Fabric's channel registration and its `canSend` refusal, the real
   `ClientPlayConnectionEvents` firing order, and anything a GPU does. The
   simulation, disclosure, and byte-level halves are not among them.

   The blocker on going further is concrete rather than a matter of effort: **no
   developer command fires any weapon on a live server**, for any weapon system in
   this repository — not the beam and spinal mounts of Issue #25, and not the
   launchers of Issue #26, whose own smoke script says so in its header. Driving
   this cascade live also needs an equivalent of `CascadeShip`'s multi-deck hull
   with its conduit runs and blast door, which the developer fixture rig does not
   build. Both are production tooling, and both are now
   [Issue #107](https://github.com/CrazyMan28/voidcraft-prime/issues/107).
2. **No rendered frame or played sample.** The flash intensity, alarm volume,
   status key, and colour a viewer experiences are all captured, from the shipped
   presentation code, driven by bytes off the shipped codec. What is not captured
   is a screenshot or an audio buffer: `voidcraft-adapter-vs-client` is still
   unpopulated, so a rendered exterior effect remains the documented absence
   Issue #22 recorded, and this issue does not change that.
3. **Two of AC 6's surfaces have no wire at all, and are therefore not proved end
   to end.** The shield impact and the decompression summary are. Helm's and
   Engineering's *console readouts* are not: a console is a screen fed from vanilla
   `ContainerData`, so they are asserted against `BridgeStatusSourceImpl`, the
   shipped encoder that fills those arrays. The bridge *alert list* is weaker
   again — `BridgeAlertProjector` has no production caller anywhere, so its role
   scoping is asserted at a projector's return value and nothing more. Giving
   those two a wire is
   [Issue #110](https://github.com/CrazyMan28/voidcraft-prime/issues/110), not
   something this issue quietly did.
4. **No absolute budget verdict.** `ref-server` remains unregistered, so ADR-0003 D6
   reserves absolute tick, memory, and network budgets. Bytes per client are now
   counted rather than estimated, and they are checked against the ceilings the
   packets declare for themselves — which is a contract claim, not a budget verdict.
   They are also *payload* bytes; see the note above the measurements.

Section 9's longer measurement list is now complete too: the table above supplies p50/p95/p99 for
all eleven ADR-0002 phases, the two topology result types supply graph visits, the gas solve supplies
its active set, and the P3-to-physics-read path supplies command latency. The `ref-server` limitation
still applies to every absolute interpretation of those timings.

## Defects this work found

Filed as findings rather than worked around, per the issue's instruction not to
weaken the gate:

1. **`ProjectileSystem` collision is point-sampled at end of tick.** A torpedo at
   its 8 m/tick cruise steps clean over a hull three metres thick and never
   samples a solid cell. The scenario stands its launch platform off by exactly
   the distance a round of that tuning travels before its fuse arms, so the first
   legally armed sample lands on the aimed-at cell — derived from
   `ProjectileTuning`, not tuned by hand. The underlying limitation is real and a
   swept test is the fix. Filed as Issue #108.
2. **A shield field box left at `ShieldFieldGeometry.standard()` misclassifies.**
   The default box is about model `(0, 0, 0)`; a hull whose model coordinates are
   entirely positive normalises against a box it is not centred in, and a
   port-flank hit classifies `DORSAL`. `DevFixtureRig.fitShieldField` already
   fixes this for the developer fixture; nothing fits it for a ship built any
   other way, which is the same defect Issue #25's live run found on a real hull.

Both are behaviours of shipped code, not of this issue's tests. Both are recorded
in ADR-0037 D5 and both are now filed: Issue #108 and Issue #109.

## Findings against this issue's own fixture

Kept because they are the reason the assertions are worth anything:

- A Deck 1 power run crossing the deck's full width silently partitioned it into
  two compartments. A solid line across a deck is a wall whether or not it was
  meant as one.
- The starboard distribution reached one cell further inboard than its port
  mirror and split Deck 6 starboard in two.
- Two thrusters five metres above the centre of mass cannot answer a forward
  stick: an *undamaged* ship reported `INFEASIBLE`, so the cascade would have
  measured a change against an already-broken baseline. Four thrusters, mirrored
  above and below, fixed it.
- A blast door fed from inside the compartment it exists to seal loses its motor
  to the same hit that breaches the room, and can never close.
- The stand-off derived over `armDelayTicks` steps rather than `armDelayTicks + 1`
  put the round on the armour exactly one tick before its fuse was legal: it
  sampled the cell, was refused for being unarmed, and flew on through the ship.
