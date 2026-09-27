# Issue #31 — the end-to-end torpedo cascade

> **Amended by [ADR-0062](../../docs/decisions/0062-ship-handedness-port-is-plus-x.md).** Where this
> record names a side, face or flank, it uses the earlier convention that called `+X` starboard.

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
| `.../cascade/CascadeCompositionTest.java` | Issue #121's gate: the fixture composes production, and is asked to prove it (5 cases) |
| `.../cascade/TorpedoCascadeIntegrationTest.java` | The cascade itself (16 cases) |
| `.../cascade/CascadeVariantsTest.java` | The seven required variants |
| `.../cascade/CascadeAuthorityTest.java` | Determinism, disclosure, save/reload (5 cases) |
| `.../cascade/CascadeBudgetBenchmarkTest.java` | Instrument-mode measurements (4 cases) |
| `.../cascade/CascadeTickProfile.java` | One P0-to-physics-read measurement frame |
| `.../cascade/RecordingEntityPort.java` | One of five substituted collaborators; see below |
| `.../cascade/CascadeClients.java` | Six connected clients, their sessions, and their wire |
| `.../cascade/CascadeClientPresentationTest.java` | What each client renders (8 cases) |
| `.../cascade/CascadeReconnectTest.java` | Late join, disconnect, reconnect (5 cases) |
| `.../cascade/CascadeNetworkBudgetTest.java` | Bytes per client and client decode cost (6 cases) |
| `.../cascade/CascadeAllocationBenchmarkTest.java` | Allocation per tick and per delivery (3 cases) |
| `.../cascade/CascadeProfileBenchmarkTest.java` | Section 9's four remaining measurements (4 cases) |
| `.../cascade/CascadePhaseProfiler.java` | Per-phase timing for `CascadeHarness.step` |
| `.../cascade/CascadePhase.java` | The ADR-0002 phases the harness drives |
| `.../cascade/CascadePercentiles.java` | The percentile view every instrument case prints |
| `modules/voidcraft-adapter-fabric/src/test/java/.../cascade/CascadeWire.java` | The codec bridge; see "Where the wire lives" |

## The exact commands

```
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 \
  ./gradlew build checkFormat checkArchitectureSources checkArchitectureBytecode
```

`BUILD SUCCESSFUL`. The cascade's own 61 cases:

```
./gradlew :test --tests '*cascade*'
```

| Suite | Cases |
|---|---|
| `CascadeFixtureTest` | 5 |
| `TorpedoCascadeIntegrationTest` | 17 |
| `CascadeVariantsTest` | 7 |
| `CascadeAuthorityTest` | 5 |
| `CascadeBudgetBenchmarkTest` | 4 |
| `CascadeClientPresentationTest` | 8 |
| `CascadeReconnectTest` | 5 |
| `CascadeNetworkBudgetTest` | 6 |
| `CascadeAllocationBenchmarkTest` | 3 |
| `CascadeProfileBenchmarkTest` | 4 |
| `CascadeCompositionTest` | 5 |
| **Total** | **69**, 0 failures, 0 errors |

The 61 this table used to report was 61 when it was written and 62 by the time Issue #121 ran it:
`TorpedoCascadeIntegrationTest` gained a case between, and its row said 16 for as long. 62 existing
plus Issue #121's 5 is 67, and Issue #110 added two more to `CascadeNetworkBudgetTest` — the new
channel's change-only figures and its client decode cost — for the 69 above. Nothing has ever been
removed from this table; every case that changed is narrated below.

## What is not mocked, the six things that are, and two ratings that are not

Not mocked: the launcher, the magazine, the projectile registry and its guidance
and fuse, the knowledge ledger, the sensor sweep, the target-solution service,
the designation registry and the lock system that guidance reads, the
server-configured protection policy that authorises the hit at all, the shield
classifier and frequency resolution, the damage engine and
its material catalog, incremental component discovery, the compartment topology
engine, the gas solve, the decompression solve, the power graph and allocator,
the reactor, propulsion, Helm, and the bridge alert system. Discovery authors the
conduits, doors, and life-support units from the same blocks the damage engine
mutates. The ship is a real Ship API ship, driven through real lifecycle epochs.

**Two of those were mocked until Issue #121, and this record did not say so.** The fixture
handed `DamageEngine` a `ProtectionPolicy.ALLOW_ALL` and `ProjectileSystem` a provider that
answered `LockQuality.FULL` for every query, while the dedicated server composes
`DamageProtectionPolicies.configured` and `KnowledgeLockQualityProvider`. Each decided an
outcome — whether the server authorised the hit at all, and how far the round was allowed to
turn — so each broke the rule this section states, and neither appeared in the list below. An
independent Codex review found them; Issue #120 replaced the first and Issue #121 the second.
`CascadeCompositionTest` now asks the composed collaborator to do the one thing its lookalike
cannot, so the list below is enforced rather than merely maintained.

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
6. **The torpedo boat's tactical seat.** `SensorObserverSync` reconciles observers against open
   station sessions, and a server-automation hull has no console to sit at, so the boat's seat is
   registered into the ledger directly. It is an identity, not an outcome: everything the seat
   knows is computed by the production sweep against `StationPermissions.standard()`, and the
   contact, the confidence, the firing solution, the lock's progress and its delivered quality are
   all computed downstream of it. The same absence bypasses the station command pipeline on the way
   in: `acquireTorpedoLock` calls `TargetSolutionService.solve` and
   `TargetDesignationRegistry.designate` directly, which is what `TargetSelectionHandler` does with
   an admitted command, without the admission stages around it. The rest of the boat is real — its
   own survey array, its own generator, and the power network that has to serve the array before the
   sweep returns anything at all.
7. **Two declared capacities the fixture authors**, because no placed block declares them:
   `widenDiscoveredConduits` raises a discovered conduit's link rating, and `upratePlant` raises the
   boat's discovered generator to warp-core class. Neither records nor routes, so neither is a
   stand-in under the rule above — but both are load-bearing, and `upratePlant` especially so, which
   is why they are named rather than left for a reader to reconstruct.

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

**One surface on this page is weaker than that, and is marked where it appears.** Helm's and
Engineering's *console arrays* have no Voidcraft wire form: a real console is a screen fed from
vanilla `ContainerData`, so they are read from `BridgeStatusSourceImpl` — the shipped encoder that
fills those integer arrays — and not from bytes. They carry no role scoping, because in production
the console block is the scoping.

**The alert list is no longer in that position.** When this record was written,
`BridgeAlertProjector` had no production caller anywhere in the repository and its role scoping was
asserted at a projector's return value — the same class of claim this whole exercise exists to stop
making silently. [Issue #110](https://github.com/CrazyMan28/voidcraft-prime/issues/110) gave it, the
two station projectors and the crew-roster projector the `voidcraft:bridge_readout` channel
([ADR-0045](../../docs/decisions/0045-bridge-readout-channel-and-role-scoped-console-disclosure.md)),
published by a composition-root hook that runs every tick. The rig now publishes through the shipped
`BridgeReadoutCoordinator`, encodes with the shipped `BridgeReadoutPacket`, and every assertion on
this page about what a seat may see is read off decoded bytes rather than off a projector's return
value. Three of those assertions go the whole way through the shipped `BridgeReadoutClientState`
and its version gate; the rest read what the client decoded as each readout arrived, which is the
arrival-time reading an alert needs because an alert is a condition and a condition ends.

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
         pendingCells=0 compartments=7 gasCompartments=7
issue-31 cascade detonationTick=20 convergenceTicks=1 peakPendingCells=0 breachCells=45
         topologyVersions=46 powerVersions=3
         afterP50ns=611341 afterP95ns=804619 afterP99ns=902591
issue-31 quiescence idleTicks=200 topologyVersionDrift=0 powerVersionDrift=0

issue-31 network client=helm ticks=452 totalBytes=1120 decompressionBytes=0 bridgeBytes=1072 shieldBytes=48 packets=5 perTickP50Bytes=0 perTickP95Bytes=0 perTickP99Bytes=0 peakTickBytes=268
issue-31 network client=engineering ticks=452 totalBytes=3464 decompressionBytes=0 bridgeBytes=3416 shieldBytes=48 packets=7 perTickP50Bytes=0 perTickP95Bytes=0 perTickP99Bytes=541 peakTickBytes=593
issue-31 network client=damage-control ticks=452 totalBytes=20818 decompressionBytes=19348 bridgeBytes=1422 shieldBytes=48 packets=151 perTickP50Bytes=0 perTickP95Bytes=133 perTickP99Bytes=250 peakTickBytes=396
issue-31 network client=relief ticks=452 totalBytes=20818 decompressionBytes=19348 bridgeBytes=1422 shieldBytes=48 packets=151 perTickP50Bytes=0 perTickP95Bytes=133 perTickP99Bytes=250 peakTickBytes=396
issue-31 network client=observer ticks=452 totalBytes=48 decompressionBytes=0 bridgeBytes=0 shieldBytes=48 packets=1 perTickP50Bytes=0 perTickP95Bytes=0 perTickP99Bytes=0 peakTickBytes=48
issue-31 network changeOnly ticks=452 silentTicks=308 busiestTickBytes=298 tailTicks=40 tailBytes=0
issue-31 network largestDecompressionPacketBytes=298 contractMax=8192 impactBytes=48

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

The phase figures below come from
`CascadeBudgetBenchmarkTest.capturesEveryRemainingSectionNineMeasurement` by way of
`CascadeHarness.profileStep`, and are nanoseconds across all 240 flight ticks with the six-client
rig attached. They are a separate instrument from the nine-phase breakdown in "Section 9's four
remaining measurements" further down, which profiles the plain `CascadeHarness.step`. P0 and P1 run
the fake adapter's real lifecycle reconciliation and `PhysicsResultIngestor`; P9 includes the
shipped entitlement, projection, codec, and client-store path. They are instrument-mode observations on this host, not ADR-0003 budget claims.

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

### Section 9's four remaining measurements

Acceptance criterion 8 names six things to measure and section 9 names more. These four were the
ones section 9 asked for and nothing measured; `CascadeProfileBenchmarkTest` takes them.

**The counts below are deterministic** — identical across three consecutive `--rerun-tasks` runs.
Only the nanosecond figures move, and those are quoted as ranges across the same three runs.

```
issue-31 graph-work breachCells=45 traceTicks=242 flightTicks=240
  idle-slice   ticks=400 compartmentVisits=0 powerVisits=0 compartmentPublished=0 powerPublished=0
  pre-shot     ticks=2   compartmentVisits=516 powerVisits=0
  flight       compartmentVisits=188 powerVisits=52 ticksDoingWork=2 peakFlightTickVisits=235
  quiet-tail   ticks=100 compartmentVisits=0 powerVisits=0

issue-31 atmosphere-active-set compartments=7 breachCells=45
  intact-settled ticks=400 peakCompartments=0 peakConnections=0
  cascade        traceTicks=242 peakCompartments=3 peakConnections=2 peakTick=24
  cascade        settledConnections=0 tailFloorLow=1 tailFloorHigh=1 ticksAtPeak=2 degradedSolves=0

issue-31 physics-command-latency ticks=400 sampled=400 warmupTicks=20 ticksToFirstThrust=0
  run 1  p50ns=118985  p95ns=217904  p99ns=295619  maxns=329420   shareOfTickP50=0.942
  run 2  p50ns=135293  p95ns=229844  p99ns=279003  maxns=341501   shareOfTickP50=0.944
  run 3  p50ns=127954  p95ns=266051  p99ns=353248  maxns=6398286  shareOfTickP50=0.932

issue-31 tick-phases ticks=400
  run 1  wholeTickP50ns=60558  summedPhaseP50ns=56378  charged/window >= 99%
  run 2  wholeTickP50ns=64379  summedPhaseP50ns=61364  charged/window >= 99%
  run 3  wholeTickP50ns=41846  summedPhaseP50ns=39170  charged/window >= 99%
```

Per-phase p50 share of the summed breakdown, across the same three runs:

| Phase | p50 share | p50 (ns) |
|---|---|---|
| P5 power | 0.436 – 0.502 | 17 083 – 30 780 |
| P6 systems | 0.191 – 0.231 | 9 042 – 11 728 |
| P3 demand | 0.098 – 0.101 | 3 937 – 6 073 |
| P8 commit | 0.093 – 0.105 | 3 922 – 5 903 |
| P7 resolve | 0.071 – 0.079 | 3 104 – 4 489 |
| P10 publish | 0.019 – 0.023 | 886 – 1 268 |
| P4 topology | 0.016 – 0.022 | 867 – 967 |
| P2 structure | 0.004 – 0.007 | 243 – 260 |
| P9 replicate | 0.001 – 0.002 | 68 – 82 |

**Read the shares as approximate, and the absolute times as belonging to this container only.** An
independent review of this work, run on a different container in the same session, measured P5 at
0.468 and P6 at 0.233 — inside the P6 range above and below the P5 one. The ordering is stable and
the leading term is not in doubt; the third decimal place is noise, and a table of three runs is not
a distribution.

**Graph work is one of the two of the four that are asserted rather than reported,** because it is
the architectural invariant "never add an all-block-per-tick scan" written as a number. A settled,
undamaged ship consumes **zero** graph visits across 400 ticks — not few, none. A ship that has
finished venting goes back to zero across the last 100 ticks. And the breach's own cost is **188
compartment visits and 52 power visits, landing on 2 flight ticks of 240**. A per-tick scan of a
thirteen-by-thirteen-by-nine hull could not produce that shape: it would show a per-tick floor that
never reaches zero, whatever the wall clock said.

**The 516 pre-shot visits are the torpedo boat's, not the breach's, and the distinction is not
cosmetic.** The trace opens before the boat is positioned, and creating that second ship dirties
both graphs — the harness registers the topology systems as lifecycle listeners for every ship, not
only for the target. An earlier revision of this measurement totalled the whole trace and reported
704 compartment visits as the breach's cost. That was wrong by a factor of nearly four, and it also
left "the breach cost graph work" passing on a hypothetical run where the warhead did nothing at
all, because the boat's index build alone would have satisfied it. Independent review caught it; the
window is now scoped to the flight and the boat's share is printed separately rather than folded in.

**The atmosphere active set does not return to zero, and asserting that it did would be asserting a
bug.** An intact settled ship solves no connection at all — and the case checks that all 400 of its
solves actually *ran*, because a solve that refuses comes back as a degraded view reporting the same
zeros a calm ship does. The breach wakes a peak of two connections across three compartments at
trace tick 24, holds it for two ticks, then settles on a floor of **one**, not zero.
`CompartmentAtmosphereSystem.movedGas` keeps a vacuum connection awake for as long as its room still
holds gas, and the breached room never empties: life support keeps pushing gas into a compartment
that is open to space, so that connection is awake because it is genuinely still venting.

What the case asserts about that floor is its *shape*, not its value: that it is a constant rather
than a drift, that it is below the peak the breach woke, and that it is bounded by the ship's
apertures rather than by the 45 cells the warhead removed. The value 1 is printed, not pinned — it
is not derived from anything the test knows, and a second aperture or a different aim cell would
move it. Pinning it would report a fixture change as a regression in the atmosphere solver.

**Physics command latency is ADR-0002 expectation C5 as a number.** A held stick reaches the physics
bridge on the tick it was submitted — `ticksToFirstThrust=0`, counted by stepping until thrust
appears rather than by testing one tick. On each of the 400 sampled ticks the published frame is
checked to carry the wrench P6 solved and P8 committed *for that tick*, and to advance the bridge's
frame version by exactly one.

That last part is the assertion, and the obvious one is not: `ActuatorFrame.sourceTick` is the tick
argument `PropulsionSystem.publish` was handed, so comparing it against the tick the harness passed
to `step` compares a value with itself. An earlier revision did exactly that and presented it as the
C5 evidence. It would have passed unchanged had P10 published `Wrench.ZERO` for a ship P6 had just
solved — which is the precise violation it claimed to rule out. Independent review caught it; the
check is now against the payload.

The nanosecond figure is the span from the accepted intent in P3 to the published frame in P10 —
about 94% of the tick that carries it. **It is not a queueing delay,** and reading it as one would be
reading it backwards: there is no queue, the frame is computed and published inside the tick the
command arrived on. Accepted is literal — the stamp is taken only when `submitIntent` returns an
available result, so a refused command cannot contribute a span. The whole-tick figure printed
beside it is measured over the *same* ticks, which is the only comparison the two are good for; the
tick figures here and in the `tick-phases` block come from different fixtures at different points in
one JVM's life and are not comparable with each other.

**The phase breakdown's coverage is checked structurally, not from the clock.** The spans are
contiguous — each boundary closes the previous span and opens the next at the same instant — so
deleting a boundary does not remove its time from the total, it moves that time into the phase
before, and the summed figure is unchanged. Comparing the sum against the whole tick therefore
cannot detect a phase nobody wrapped, and an earlier revision of this file claimed it could. What
does detect it: every phase is asserted to have been *opened* exactly once per tick, which a deleted
boundary takes to zero, and the charged nanoseconds are asserted to be at least 99% of the profiled
window, which catches the other failure — work inside the tick but outside every span. Neither
depends on the host's clock granularity, which matters here: P9 iterates an empty hook list and its
span is two `nanoTime` calls wide, so a "must be greater than zero" check on it would have been
measuring the clock.

`summedPhaseP50ns` runs 93–95% of the whole-tick p50. **That gap is arithmetic, not a gap in
coverage:** medians do not add, so a sum of nine per-phase medians sits systematically below the
median of the summed tick whenever the phases are skewed and imperfectly correlated. `advanceTick`
is *inside* the P10 span, not outside it, and the profiler's own boundary calls are inside the spans
they delimit; neither is the explanation, and an earlier revision of this file said they were.

The shape it reveals: **P5 — generation, routing, allocation, and heat — is a little under half the
tick**, and P5 with P6 is about two-thirds to three-quarters of it. Damage, replication, and topology
are not where this slice's time goes on a settled ship; the power solve is. That is a fact about an
idle ship under a held stick on this host, not a budget verdict, and Issue #48's profiling campaign
is where it should be taken seriously.

**The allocation figures above were taken on a JDK 17.0.19 host and do not reproduce exactly on a
different one.** Re-measured on a JDK 17.0.20 container while adding §9's four measurements, the
idle slice comes out at 39 424-41 279 bytes per tick rather than 35 514-38 036. That is the host,
not the instrumentation: `origin/main` measured on the same container in the same session gives
39 384 and 40 856, which is the same population. §9's counters accumulate into primitive fields and
build a record only when an accessor is called — once per measured window, not once per tick — so a
tick allocates nothing for them.

**That was not true of the first revision, and the difference was measurable.** It accumulated
through immutable records instead: four per tick, 224 bytes. Independent review A/B'd it against
`origin/main` on one container using the benchmark's *early* window — the deterministic one, spread
±0.02% — and resolved it cleanly at 223 bytes per tick, with the two populations disjoint by
13.7× their own spread. It broke no threshold, because both windows shift by the same constant and
the ratios move toward 1. It was removed anyway: the `perTickBytes` figure this file quotes comes
from the *late* window, whose 5-7% run-to-run spread hides a 0.6% effect, and "our benchmark cannot
see it" is not the same claim as "it is not there".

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

## The live torpedo cascade (Issues #107 and #31)

```
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 scripts/torpedo-cascade-smoke.sh
  all 57 checks passed
```

Four boots of a real dedicated server, this four-vCPU container, JDK 17, the pinned Valkyrien Skies
jar. The committed summary is [`live-torpedo-cascade-summary.txt`](live-torpedo-cascade-summary.txt);
[ADR-0055](../../docs/decisions/0055-live-fire-server-seats-and-the-cascade-rig.md) records the
decisions. What the run does, and what it read back from the server's own `inspect` output:

1. **The hull.** `fixture cascade` commits this gate's own hull — `CascadeShip.blocks()` is
   `DevCascadeHull.blocks()` — onto a real plate through `ShipBlockPort.commit`: 1 204 blocks, and
   production discovery authors 63 components from them, including Helm, Engineering, and Damage
   Control stations from placed consoles.
2. **The attacker** is a second real plate 200 m abeam of the Deck 6 port armour cell, with a
   placed launcher, magazine, reactor core, and Tactical console.
3. **Refusals, live:** an unknown ship (`SHIP_UNKNOWN`), no fire-control station, a missing mount,
   a magazine that is not a weapon, and a guided launch with no target — accepted at submission and
   refused `TARGET_UNAVAILABLE` by the shipped launcher a tick later, without spending a round.
4. **Authority:** the world's own `damage-claims.txt` names the console actor as entitled to damage
   the target, reloaded with the operator command production ships. The configured policy decides
   the hit; there is no allow-all anywhere.
5. **Before the shot:** one network, 4 096 W generation; the door open and `AUTOMATIC`, set through
   the Damage Control pipeline; both Deck 6 rooms filled by their own life support to 66 kPa; Helm
   4 feasible / 0 excluded.
6. **The shot** goes through the Tactical station pipeline and is applied by `LauncherFireHandler`.
   The magazine reads `rounds=3` a second later. The hit is classified `PORT` on the aimed-at armour
   cell, caused by `projectile:projectile#1`.
7. **After:** the critical conduit's block is gone and the conduit aft of it is intact; 63 → 62
   components; power topology v117 → v121, 1 → 2 networks, and the aft run (3 conduits) at zero
   generation; compartment topology v1255 → v1282, one room breached, 26 durable breach cells, open to
   vacuum; Deck 6 port at 1 Pa while starboard holds 76 kPa; the armed door closed itself; Helm
   3 feasible / 1 excluded, the excluded one the port thruster, `POWER_STARVED`.
8. **Restart without the flag:** `/voidcraftdev` does not exist.
9. **Restart with it:** 62 components, 26 breach cells, the vented room still vented, the sealed room
   holding, the door shut, the aft run still dark, Helm still 3/1 — nothing lost, nothing repeated.
10. **A restart in the middle of a cascade.** A second round down the same bearing flies through the
    first breach into the blast door; the server is stopped on the first tick the hit is visible.
    In the same breath it prints what the next boot is held to: the door gone, 58 breach cells, 58
    components, two networks, and Deck 6 starboard at 16 158 Pa with 10.3 mol venting that tick. The
    reloaded ship's very first atmosphere solve still holds 14 507 Pa and is still venting it — the
    save kept the gas, and the reload neither refilled nor emptied it — and it finishes at 487 Pa.
    Breach cells, components, and the power graph match the stopped boot exactly: 58 = 58, 58 = 58,
    two networks with the same dark run.

    What "in the middle" means, precisely: the damage commit, the compartment topology, and the
    power graph converge within a tick of the hit — faster than a console `stop` can land — so for
    those the check is exact equality across the restart. The gas is what is genuinely in flight.

**Against seeded defects it fails, on the right checks.** Two opt-in experiments in
`scripts/gate-failure-experiments.sh` (`VOIDCRAFT_LIVE_GATE_EXPERIMENTS=1`):

- `LauncherFireHandler.apply` reporting every launch applied without asking the launcher. The
  pipeline still says `APPLIED` and the verb still says `ACCEPTED`, and the smoke fails 25 checks
  on the unspent round, the intact hull, the unchanged graphs, and the missing breach.
- The composition root no longer reinstalling persisted atmosphere on load. Every first-boot line
  is unchanged, and the smoke fails five restart checks: the breach lost across the restart
  (26 → 0 cells, and 32 → 0 for the mid-cascade one) and the gas the save held gone from the
  reloaded ship's first solve.

Independent review found that the first version of the restart checks could not have caught the
second defect — a gas reload that dropped the air was indistinguishable from one that finished
venting it, and the "exactly once" bounds let a doubled breach through. Those checks were rewritten
to compare against what the stopped boot printed in the same breath as `stop`, and this experiment
is the proof that they now fail when they should.

**It found a shipped defect in the damage pipeline.** The first version of step 10 fired, detonated,
and did nothing: every hit on a ship that had been hit before a restart was refused `STALE_SEQUENCE`,
because the durable replay watermark is per target ship and the sequence it compared was the
attacker's station command counter, back at 1 in the new process. Fixed in ADR-0055 D5, with
`DamageStateTest` and `SweptContactFuseTest.aRoundAfterARestartStillLands` failing on the old code.

**And building the hull for real changed it once.** Four auxiliary generators scrammed in turn
under the hull's own ~80 W of load. The shared plant is four reactor cores now; every in-process
cascade case is green on it, and the deterministic figures below are unchanged by it (they were
measured on the base commit and on this branch; see ADR-0037 D10 for the two that had drifted).

What it does not establish, and why, is ADR-0055 D6: no client process, no rendered frame or played
sample, and an unguided round, because a headless server has no seated observer to hold a lock.

## Live dedicated-server evidence (Issue #105)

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

*Written before the live run. Items 1 and 4 below are superseded by "The live torpedo cascade"
above and by ADR-0037 D10; the rest still hold.*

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
3. **One of AC 6's surfaces still has no Voidcraft wire, and it is no longer the
   alert list.** The shield impact, the decompression summary and — since
   [Issue #110](https://github.com/CrazyMan28/voidcraft-prime/issues/110) — the
   role-scoped bridge readout are all proved to a client's decoded bytes. Helm's
   and Engineering's *console arrays* are not: a console is a screen fed from
   vanilla `ContainerData`, so they remain asserted against
   `BridgeStatusSourceImpl`, the shipped encoder that fills those arrays. What
   Issue #110 changed, and
   [ADR-0045](../../docs/decisions/0045-bridge-readout-channel-and-role-scoped-console-disclosure.md)
   records, is the half that was weaker again: `BridgeAlertProjector` had no
   production caller anywhere, and now has one. No screen draws the new readout
   yet — that consumer is Issue #135.
4. **No absolute budget verdict.** `ref-server` remains unregistered, so ADR-0003 D6
   reserves absolute tick, memory, and network budgets. Bytes per client are now
   counted rather than estimated, and they are checked against the ceilings the
   packets declare for themselves — which is a contract claim, not a budget verdict.
   They are also *payload* bytes; see the note above the measurements.
5. **§9's measurements are all taken now, and three of them are host figures
   rather than verdicts.** Acceptance criterion 8's six nouns were completed by the
   allocation profile; §9 asks for more than the criterion does, and its four
   remaining items — p50/p95/p99 tick *phases*, graph work, the atmosphere active
   set, and physics command latency — are the block above. What that does *not*
   settle: **graph work and command latency are assertions**, because "no
   all-block-per-tick scan" and ADR-0002 C5 are checkable without reference
   hardware; **the phase breakdown and the active-set sizes are measurements on
   this host and nothing more.** Knowing that P5 is a little under half the tick
   here says which phase to profile first, not whether it fits a budget, and it
   cannot: `ref-server` is still unregistered. Independent review on a second
   container put P5 outside the range three runs on this one produced, which is
   about what a nine-way split of a 40-60 µs tick is worth. The phase division is
   also the harness's nine, not `TickPhase`'s eleven — this composition reconciles
   no lifecycle transitions in a phase of its own, ingests no physics results, and
   persists nothing, so P0, P1, and P9's save half would have been columns of zeros
   reported as though they had been measured.

Section 9's longer measurement list is taken a second way as well, by
`CascadeBudgetBenchmarkTest.capturesEveryRemainingSectionNineMeasurement`, which drives the same
240-tick six-client flight through `CascadeHarness.profileStep`: the eleven-row phase table above
supplies p50/p95/p99 for every `TickPhase`, the two topology result types supply graph visits, the
gas solve supplies its active set, and the P3-to-physics-read path supplies command latency. That
composition runs P0 and P1 for real — the fake adapter's lifecycle reconciliation and
`PhysicsResultIngestor`, driven through `FlightTickDriver` and a fake physics step — which is why
those two columns carry figures there and are columns the nine-phase breakdown above does not have.
The `ref-server` limitation applies to every absolute interpretation of either set of timings.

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

## What independent review found in §9's measurements

Two reviewers in separate agent contexts, given deliberately different briefs — one on measurement
rigour, one on design and regression risk — as AGENTS.md asks. Both found real defects, and the
first three below are the kind that make a suite worse than useless, because a measurement nobody
can trust is still quoted as though it could be.

1. **The ADR-0002 C5 assertion compared a value with itself.** It checked
   `frame.sourceTick()` against the tick the harness had just passed to `step` — and
   `PropulsionSystem.publish` builds the frame from that same argument. It would have passed
   unchanged with `publish` rewritten to emit `Wrench.ZERO` for a ship P6 had just solved, which
   is exactly the violation it named. Replaced with a check against the committed wrench and the
   frame version.
2. **The check labelled "the load-bearing one" could not detect the failure it named.** The phase
   spans are contiguous, so deleting a phase boundary moves its time into the neighbouring phase
   rather than out of the total; the summed figure does not move, and comparing it against the
   whole tick proves nothing about coverage. Replaced with an exact per-phase entry count and a
   charged-versus-window check, neither of which depends on the host's clock.
3. **The graph-work figure credited the torpedo boat to the warhead.** The trace opened before the
   boat was positioned, and creating that ship dirties both graphs, so 516 of the 704 compartment
   visits reported as the breach's were the attacker's own index build. The window is now scoped to
   the flight; the breach costs 188.
4. **The idle atmosphere check passed on a solver that never solved.** A refused solve returns a
   degraded view reporting the same zeros a calm ship does, so a fixture whose topology never
   settled would have printed an identical evidence line. The case now asserts every solve ran.
5. **A hardcoded floor of 1 pinned fixture geometry as a requirement.** Deterministic, but not
   derived from anything the test knows: a second aperture would have reported a fixture change as
   a regression in the atmosphere solver. The floor's shape is asserted and its value printed.
6. **The instrumentation allocated 223 bytes a tick**, measured by A/B against `origin/main` on the
   benchmark's deterministic early window — small, breaking no threshold, and cleanly separable
   despite a claim in an earlier draft of this file that it was not. Removed rather than documented.
7. **Smaller things, all fixed:** a `max() > 0` check on P9 that was really measuring clock
   granularity; three write-only fields on the graph-work record; an unguarded subtraction that
   could print negative graph visits; `profile`/`observeEachTick` silently dropping an existing
   attachment; a profiler span that survived an exception and charged the gap to the wrong phase;
   `CascadePercentiles` claiming a deduplication that had not happened, and calling its own quantile
   rule "nearest-rank" when it is a rounded R-7 index; a phase count of ten where `TickPhase`
   declares eleven; and an evidence line that broke the `key=value` shape every other one uses.

Two claims in this file were wrong and are corrected above rather than quietly edited: that the
8-11% gap between the summed phase medians and the whole tick was `advanceTick` and profiler
overhead sitting outside the spans — `advanceTick` is inside P10, and the gap is that medians do not
add — and that the per-tick allocation could not be separated from zero.

## What Issue #121 changed, and what it found

Issue #121 is the follow-up an independent Codex review of the merged cascade produced: two
outcome-deciding stand-ins that D1 forbade and this record did not list. Issue #120 replaced the
protection policy. This is the lock half, and it turned out to be the more interesting of the two.

### The boat earns its shot

`CascadeHarness` now composes `KnowledgeLedger`, `SensorSuiteIndex`, `SensorSweep`,
`TargetSolutionService`, `TargetDesignationRegistry`, `LockRegistry`, `LockSystem`, and
`KnowledgeLockQualityProvider` with the tunings `VoidcraftBootstrap` composes, at the phase it
composes them: P7, after P5 has settled every array's power and every shield bank and P6 has
bound their frames, before
anything resolves a launch or steers a round.

The torpedo boat carries a real survey array on a real generator through real conduit, and the
chain is load-bearing at every link — `SensorPowerPort.ofAllocation` reads delivered watts, so an
unserved array is silent, and `CascadeCompositionTest` proves that by taking the generator out of
the world. Its tactical officer detects the target, waits out a deep scan, gets a firing solution
the production service is willing to resolve, designates it into the registry
`TargetSelectionHandler` writes to, and holds a lock to `LockState.LOCKED` before a torpedo leaves
the tube.

### The geometry had been hiding the substitution

The canonical run stands the boat on the exact bearing of the aim cell. That was always
deliberate, and its consequence had not been drawn: `ProjectileMotionMath.integrate` scales the
turn budget by lock quality, so a round at `LockQuality.NONE` cannot turn — and **a round that
does not need to turn arrives anyway**. The constant-quality stand-in and the production provider
therefore produced the same impact cell, which is why sixty-one cases and three rounds of
independent review did not notice one had replaced the other.

So the entitlement case is fired from off the bearing, displaced by
`CascadeHarness.clearOfFieldOffsetMetres` — derived from the hull the fixture built and the
standoff `fitShieldField` fitted rather than picked, so it keeps meaning "clear of the field" when
a deck is added. A crewed boat's round turns onto the hull. The identical shot from a boat with
nobody at its console flies past, commits nothing, publishes no shield impact, and leaves the
compartment topology where it was.

### Two things it found in shipped code

**An auxiliary-class plant cannot run a survey array, and neither can an underrated trunk.** Two
separate limits, and the fixture met only the first at review time.

A generator block declares `PowerDiscoveryRules.DEFAULT_GENERATION_CAPACITY`, which puts it on
ADR-0024's auxiliary profile: 50 heat per hundred watts against 24 cooled plus 2 shed per tick, so
it holds about 52 W sustained. The allocator loads generators in order rather than sharing, so a
180 W array scrams them in turn whatever the block count. `upratePlant` declares the boat's
generator at warp-core class instead. (The arithmetic is from `ReactorTuning.defaults()`; the scram
cascade itself was observed while building this fixture and no committed case reproduces it.)

That fixed what the plant may produce and said nothing about what the trunk may carry.
`OverloadMath.networkRating` is `conduitCount * conduitRatingWatts`, 32 W a conduit, so the boat's
three conduits rated its run at 96 W against a 180 W draw: **permanently overloaded on every tick of
every cascade run.** It was invisible because the harness stepped the boat's reactor in P5 and then
committed thermal for the target only, where production's P8 loop commits it for every active ship —
and `ReactorThermalSystem.step` clears its queue at the top of each call, so the unprotected-overload
damage was discarded unexecuted every tick. Review found it by adding the missing commit and watching
D8's bounded-work assertion go red. Both halves are fixed: the commit is restored, and the run is six
conduits, rating it at 192 W.

**`SensorSweep.estimateOf` quantised a believed position with `Math.floor`, not by rounding, so
every belief was biased toward the origin by up to one quantum.** (Fixed by #174; the subsection
below has the re-measured numbers. What follows describes the defect as it stood.) At this stand-off the quantum is
1.59 m — the range is 159 m and an analysis discloses at full confidence — and the bias is
systematic rather than symmetric: the boat believes a hull at world `(2000, 80, 2000)` is at
`(1998.67, 79.50, 1998.67)`, short in all three axes at once. A round guided by that belief lands
one cell aft of one guided by the truth, and the blast that used to be centred on
`IMPACT_ARMOUR_CELL` at `(0, 11, 4)` is now centred at `(0, 11, 3)`.

The chain is unchanged by it: the armour goes, the critical conduit goes, Deck 6 port opens to
vacuum, and every one of the cascade's assertions about those cells still holds, because a
2 000-energy warhead has a four-cell blast radius.

#### Fixed by Issue #174, and the round's impact cell moved back

Both quantisers on that path now take the nearest grid line rather than the one below it:
`SensorSweep.estimateOf`, which is the one this section found, and `TruthReduction.quantised`,
which is the same defect one step downstream on a sixteen-metre grid and which nobody had looked
at. ADR-0031 Decision D3 states what the reduction guarantees now — half a quantum per axis, a
sign that is not a function of where the target is in the world, and a signed error that averages
to zero. [`verification/issue-174-sensor-reduction-bias`](../issue-174-sensor-reduction-bias/README.md)
has the measurements and the commands.

Re-run against this fixture, the boat at the moment it holds its lock:

| | Believed position of a hull at `(2000, 80, 2000)` | Signed error, metres | Displacement |
|---|---|---|---|
| Flooring | `(1998.669, 79.502, 1998.669)` | `(−1.331, −0.498, −1.331)` | 1.96 m, short on every axis |
| Nearest quantum | `(2000.260, 79.502, 2000.260)` | `(+0.260, −0.498, +0.260)` | 0.62 m, two long and one short |

The tier is `DEEP` and the quantum is 1.590 03 m, so the flooring error reached 0.84 of a quantum
on x and z; the rounded error reaches 0.31 of one, and no axis passes the half-quantum bound. The
y axis is identical under both, which is the point rather than a curiosity: 80 m is 50.31 quanta,
so the grid line below it and the grid line nearest it are the same one. Flooring is not always
wrong — it is wrong in one direction whenever it is wrong at all, and that is what an observer
could have corrected for.

**The blast is centred on `IMPACT_ARMOUR_CELL` at `(0, 11, 4)` again**, where the aim point always
was. The committed plan's 45 mutations run from `z = 2` to `z = 6`, symmetric about `z = 4`, and
the first mutation is the aim cell itself; under flooring the same footprint sat one cell aft. No
cascade geometry was touched to get there — Issue #174's non-goals forbid it — and every one of
the cascade's 67 cases stayed green across the change, in both directions, which is what the
section above predicted would happen and is now evidence rather than a prediction.

**Two existing cases moved, not the one a draft of this file claimed.** `TRUNK_TOP_CELL` survived
the old footprint and did not survive that one, and two cases named it. `CascadeVariantsTest`'s
alternate-route variant asserted the aft run still shared its network, and went red, which is how
the shift was found at all. `TorpedoCascadeIntegrationTest`'s isolation case asserted the aft run
did *not* share it — and stayed green, because `networkOf` answers empty for a destroyed cell and
`assertNotEquals(empty, aft)` passes whether or not the graph split. That is the same green for the
opposite reason, and nothing but a reader would have caught it; an independent review did. Both now
name Deck 1's generation, five decks below any blast, and both assert each side is on a network
before comparing them, so an absence cannot stand in for a split. Nothing was removed.

The bias itself was recorded rather than fixed, the way ADR-0037 D5 records #108 and #109: a
one-line change from `Math.floor` to a rounding quantiser affects every guided weapon, every
client plot, and every stored contact in the game, and it belonged in an issue of its own with its
own tests. Filed as **#174**, and closed by it — see the subsection above. It compounds with #108 — the point-sampled contact fuse is the reason the boat stands
159 m off at all, and the quantum is one hundredth of that range, so fixing #108 shrinks what is
left of this error as a side effect.

### What this does not close

Superseded — see "What is left" at the end of this record.

## What is left

Issue #31 closes with this change. The live run is done (above); the restart at a staged boundary is
done live (step 10); #108 and #109 are fixed and #110 gave the alert list a wire. The acceptance
criterion 8 budgets are the relative ones ADR-0037 D10 records, approved by the repository owner;
the absolute half is [Issue #234](https://github.com/CrazyMan28/voidcraft-prime/issues/234), blocked
on a registered `ref-server`. Still true, and named rather than claimed: no client process renders a
frame or plays a sample in either run, and the Tactical console's own launch button cannot launch a
guided round — [Issue #235](https://github.com/CrazyMan28/voidcraft-prime/issues/235).
