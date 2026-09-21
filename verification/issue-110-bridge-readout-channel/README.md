# Issue #110 — the bridge readout channel

Issue #110's finding, in its own words: **`BridgeAlertProjector` has no production caller anywhere
in the repository.** Issue #19 built it and the consoles do not use it, so its role scoping —
Engineering power alerts requiring `POWER`, atmosphere alerts requiring `DAMAGE_CONTROL` — was live
only in tests. `HelmStationProjector`, `EngineeringStationProjector` and `StationProjector` were in
the same position.

This directory is the evidence that they are not any more.
[ADR-0045](../../docs/decisions/0045-bridge-readout-channel-and-role-scoped-console-disclosure.md)
records the decision and why the alternative was rejected; this page records what was run and what
it produced.

## The decision, in one paragraph

A Voidcraft channel, `voidcraft:bridge_readout`, not the console path. `ContainerData` is a
fixed-width array of `int` scoped by an open menu, so it can carry neither a variable-length alert
list nor a per-seat role scope; the console path is therefore left exactly as it was — it is the
interactive surface a player stands at — and the role-scoped disclosure travels beside it. Nothing
was deleted, because after this change no station or alert projector in `voidcraft-replication` is
without a production caller.

## What now runs in production

| Layer | Class | What it decides |
|---|---|---|
| Entitlement | `BridgeReadoutEntitlements` (`voidcraft-replication`) | which seated, online crew member is owed a readout, and which of `FLIGHT`/`POWER`/`DAMAGE_CONTROL` the server's own table grants their role |
| Projection | `BridgeReadoutProjector` (`voidcraft-replication`) | composes the four existing projectors; adds no rule of its own |
| Cadence | `BridgeReadoutCoordinator` + `BridgeReadoutCadence` | change-only at console precision, plus a four-tick interval gate per observer/ship pair, plus the clear-on-loss and disconnect cursor |
| Wire | `BridgeReadoutPacket` / `BridgeReadoutSend` (`voidcraft-adapter-fabric`) | the bounded codec and the Fabric queue |
| Client | `BridgeReadoutClientState` / `BridgeReadoutClientNetworking` (`voidcraft-adapter-fabric-client`) | version-gated store; resets on connect and disconnect |
| Wiring | `BridgeReadoutReplicationHook` (`voidcraft-bootstrap`) | the frame, the online player list, the engine id — and nothing else |

`VoidcraftBootstrap` constructs the hook at server start, calls `publish` in the same publish phase
as `DecompressionReplicationHook`, and calls `disconnect` on `ServerPlayConnectionEvents.DISCONNECT`.
`VoidcraftClientBootstrap` registers the receiver.

## Acceptance criteria

**AC1 — every station and alert projector has a production caller or is deleted.** All four now have
one, through `BridgeReadoutProjector`:

```
$ for p in BridgeAlertProjector EngineeringStationProjector HelmStationProjector StationProjector; do
    echo "$p -> $(grep -rln "new $p(" --include=*.java modules | grep -v /build/ | grep -v /src/test/ | grep -v "$p.java" | tr '\n' ' ')"
  done
BridgeAlertProjector -> modules/voidcraft-replication/src/main/java/dev/voidcraft/replication/bridge/BridgeReadoutProjector.java
EngineeringStationProjector -> modules/voidcraft-replication/src/main/java/dev/voidcraft/replication/bridge/BridgeReadoutProjector.java
HelmStationProjector -> modules/voidcraft-replication/src/main/java/dev/voidcraft/replication/bridge/BridgeReadoutProjector.java
StationProjector -> modules/voidcraft-replication/src/main/java/dev/voidcraft/replication/bridge/BridgeReadoutProjector.java
```

`BridgeReadoutProjector` is reached from production by `BridgeReadoutCoordinator` ←
`BridgeReadoutReplicationHook` ← `VoidcraftBootstrap`. `HelmProjector` is called by
`HelmStationProjector`, so it is now reachable too.

One residual, at method rather than class granularity, because an independent review looked for it:
`StationProjector.subscriptionFor` still has only a test caller. It is the interest-set half of
that class, and its own javadoc assigns the dispatcher that would consume it to Issue #49. The
criterion is about projectors, and this projector has a production caller; the method is named here
so the next reader does not have to find it twice.

**Named honestly rather than left unsaid:** eight projectors in `voidcraft-replication` still have
no production caller — `AtmosphereProjector`, `ComponentProjector`, `DamageProjector`,
`PowerProjector`, `ReactorProjector`, `ShieldPowerProjector`, `ShieldProjector` and `SkyProjector`.
None of them is a station or alert projector, so none is in this criterion's scope; they belong to
their own subsystems' issues. The list is recorded here so the next reader inherits it instead of
rediscovering it.

**AC2 — a seated Helm operator's readout reaches a client through a path that runs in production.**
`BridgeReadoutReplicationHook.publish` runs every tick from `VoidcraftBootstrap.endTick`; a
flight-permitted seat is delivered `HelmStationProjection` on `voidcraft:bridge_readout`; the client
receiver stores it in `BridgeReadoutClientState`. In the cascade rig, that store is asserted:

```
CascadeClientPresentationTest > Helm's readout shows the authority the hit cost ...
  BridgeReadoutProjection stored = helm.bridgeStoreState().orElseThrow();
  assertTrue(stored.helm().present());
```

This is the same strength of evidence Issue #31 accepted for the decompression channel — the shipped
codec, the shipped client store, one JVM, no live Minecraft client. No *screen* draws it yet; the
shipped Helm and Engineering screens still read their integers from `ContainerData`, and a console
UI redesign is one of Issue #110's explicit non-goals. Issue #135 is the screen consumer.

**AC3 — role scoping, not depending on a test calling a projector.** `BridgeReadoutCoordinatorTest`
asserts on what a `BridgeReadoutCoordinator.Sink` was handed — the transport boundary the
composition root's Fabric sink sits behind — after a real `StationProtocol` seated the crew:

- an Engineering seat is delivered `AlertSource.POWER` entries and no `AlertSource.ATMOSPHERE` ones;
- a Damage Control seat is delivered the atmosphere entries and no power ones;
- a Helm seat is delivered the ambient level with an empty entry list, and its own station detail;
- an actor the protocol never seated is in no frame at all.

`CascadeClientPresentationTest` makes the same assertions on **decoded bytes** at the end of a full
scripted cascade, which is where the rig previously read a projector's return value directly.

**AC4 — bytes per client are measured and bounded.** See *Measurements* below, including the one
Issue #31 measurement this channel does not carry over and why.

**AC5 — Issue #31's record and ADR-0037 D7 drop the gap.** Both updated:
[`verification/issue-31-vertical-slice/README.md`](../issue-31-vertical-slice/README.md) and
[ADR-0037 D7](../../docs/decisions/0037-end-to-end-cascade-vertical-slice.md). The remaining,
correctly-stated gap is the *console arrays* themselves, which have no Voidcraft wire because a
console block syncs through vanilla `ContainerData`.

## Commands

Everything below is on the baseline gate set in `AGENTS.md`; nothing here needs a separate
invocation to reproduce.

```
$ ./gradlew build
BUILD SUCCESSFUL

$ ./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode
findings: 0            # checkFormat
violations: 0          # source boundary scan, 14 modules
violations: 0          # bytecode boundary scan, 10 class roots
BUILD SUCCESSFUL
```

The architecture gates matter here specifically: this change adds a packet, and ADR-0002 forbids
`voidcraft-bootstrap` the `net.minecraft.network` package. The codec is in
`voidcraft-adapter-fabric` for that reason, and `checkArchitectureBytecode` is what enforces it.

`scripts/gate-failure-experiments.sh` was run too, and **18 of its 19 experiments behaved as
required. The nineteenth did not, and it does not on `main` either.**

```
==> 11/19 client-only packaging gate
FAIL client-only-packaging: gate failed, but not for the seeded reason (the client source set produced no classes)
...
FAILED: 1 gate experiment(s) did not behave as required.
```

That experiment deletes every `.java` under `voidcraft-adapter-fabric-client` and `voidcraft-client`
and requires `verifyClientOnlyPackaging` to fail citing "the client source set produced no classes".
It now fails earlier and for a different reason: `voidcraft-bootstrap`'s test tree references client
classes — `AccessibilityConfig`, `ShieldImpactEffects`, `dev.voidcraft.client.audio`,
`dev.voidcraft.client.projectile` — so `compileTestJava` fails before the gate can report its own
message.

It was checked against `main` rather than assumed: the same experiment was run on a clean clone at
`d98ca19`, with none of this issue's work present, and failed identically with
`package dev.voidcraft.client.audio does not exist` and fifteen more. So it is a pre-existing defect
in the experiment (or in what the cascade test tree is allowed to depend on), it is not Issue #110's
to fix, and it is recorded here rather than omitted from a transcript that would otherwise read as
nineteen green.

The two runtime smoke scripts matter for a different reason, and both were run: this change
registers a channel receiver on the client and publishes from the server tick, which is exactly the
shape of change that classloads a client-only type on a dedicated server or a server-only type on a
client.

```
$ scripts/dedicated-server-smoke.sh
ok   client entry point did not run on the server
ok   no class-loading failure (25 Valkyrien Skies optional-compat mixin warnings ignored)
ok   no Voidcraft class failed to load
PASS: dedicated server booted and shut down cleanly

$ scripts/client-smoke.sh
ok   client entry point ran
ok   no class-loading failure (36 Valkyrien Skies optional-compat mixin warnings ignored)
ok   no render thread exception
PASS: development client started, rendered, and was stopped without errors
```

New and changed tests, all on `./gradlew build`:

| Suite | Cases | What it holds |
|---|---|---|
| `BridgeReadoutCoordinatorTest` | 16 | role scoping at the sink; change-only silence; the interval gate measured from the last *consideration*; a refused delivery waiting for the gate; an undelivered pair not leaking its cursor; a seat change skipping the gate; clear on losing a seat; version restart after disconnect; the display quanta in both directions |
| `BridgeReadoutEntitlementsTest` | 5 | domains come from the server's table; each seat carries its own station; offline and closed sessions are excluded; a seat with no relevant grant still holds a seat |
| `BridgeReadoutPacketTest` | 5 | widest-legal round trip inside the declared ceiling; every alert source's own target; omitted members staying omitted; entitlement removal; the client store refusing a replayed version |
| `CascadeClientPresentationTest` | changed | the same role assertions, now read off decoded bytes, and three of them out of the shipped client store |
| `CascadeNetworkBudgetTest` | +2 | the new channel's per-seat bytes, arrival spacing, silence and ceiling; and what decoding one readout costs a client |

## Measurements

Captured by `./gradlew build` and archived in
[`evidence/network-measurements.txt`](evidence/network-measurements.txt).

**The widest readout the contract can legally hold**, against the ceiling the packet declares:

```
issue-110 network-wire maximumBytes=8309 contractMax=12288
```

That fixture is every cap at once: 32 alerts at the 64-character cause-key limit, 64 reactor rows,
64 network rows, 64 degraded actuators, eight crew rows at `StationRole`'s own 129-character
identifier maximum, and Minecraft's own 16-character name limit. 12 KiB is below the smallest hard
per-observer tick ceiling any ADR-0003 tier names.

The two generous caps are deliberate. The role cap is `StationRole`'s own maximum, so a role an
add-on mints through `StationPermissions.with` is never refused replication by this codec; the
cause-key cap is twenty-three characters clear of the longest key `BridgeAlertSystem` can build
today (`voidcraft:atmosphere.decompression.breach`, forty-one characters). Beyond the ceiling,
`write` refuses and `BridgeReadoutSend` logs and returns false — which the `Sink` contract already
defines as "the channel could not queue this", so the coordinator retries at the next interval
rather than the tick dying.

**What a real cascade costs each seat**, over a 452-tick scripted run with six clients:

| Client | bridge bytes | readouts | decompression bytes | peak tick bytes (all channels) |
|---|---|---|---|---|
| helm | 1 072 | 4 | 0 | 268 |
| engineering | 3 416 | 7 | 0 | 593 |
| damage-control | 1 422 | 6 | 19 348 | 396 |
| relief | 1 422 | 6 | 19 348 | 396 |
| observer | **0** | **0** | 0 | 48 |

```
issue-110 network client=helm ticks=452 bridgeBytes=1072 readouts=4 largestReadoutBytes=268 \
  perTickP50Bytes=0 perTickP95Bytes=0 perTickP99Bytes=0 arrivalTicks=[0, 236, 268, 432] \
  contractMax=12288 minIntervalTicks=4
issue-110 network changeOnly client=damage-control ticks=452 readouts=6 silentTicks=446 \
  busiestTickBytes=263 tailTicks=40 tailBytes=211 arrivalTicks=[0, 236, 268, 300, 376, 432]
issue-110 client-presentation replays=200 readouts=6 perDeliveryMeanP50ns=14826 \
  perDeliveryMeanP95ns=29982 perDeliveryMeanP99ns=696716 perDeliveryMeanMaxNs=803446
```

The figures are deterministic: two runs of the same fixture produce the same bytes, the same
readout counts and the same arrival ticks.

Two readings worth stating plainly:

- **The observer's row is zero, not small.** An actor seated nowhere is in no entitlement frame, so
  the channel costs them nothing at all. `CascadeNetworkBudgetTest` asserts that rather than
  printing it.
- **Four readouts in 452 ticks is the display comparison doing the work, not the interval gate.**
  This fixture's hull barely moves, so the quantised velocity almost never changes and the
  change-only rule suppresses nearly everything. The *gate* is what bounds a ship that is genuinely
  accelerating, and it is proved by `BridgeReadoutCoordinatorTest` — `theIntervalGateBoundsRepublication`
  changes the pilot's roster on every tick of an interval and asserts the pilot is not republished
  until the gate opens, and `aSuppressedTickStillClosesTheGate` asserts the same of a tick the
  change comparison suppressed. Saying the cascade proved the rate limit would be reading more into
  these numbers than they carry.
- **One of Issue #31's measurements is not carried over.** The decompression channel asserts *zero*
  bytes in the last forty ticks of the run. This channel does not, because it is not zero: the
  chief is queued one 211-byte readout at tick 432 of 452 — `tailBytes=211` above — when the
  ship-wide alert level moves. Six readouts across 452 ticks leave it silent on 446 of them.
  That is a real change rather than churn, and asserting zero would be asserting that the scenario
  is shorter than it is. What is asserted instead is that an entitled seat is silent on the
  overwhelming majority of ticks; the tail bytes and every arrival tick are printed beside it, so a
  reader checks the claim rather than taking it. An independent review asked for exactly this
  rather than for the comment that stood in its place.

These are **payload** bytes. A real `ServerPlayNetworking.send` wraps each in a vanilla
custom-payload frame carrying the channel name — 26 more for `voidcraft:bridge_readout`, being its
twenty-four characters plus two, the same arithmetic the other two channels' figures follow. And
ADR-0003 D6 still reserves absolute network budgets for a registered `ref-server`, which remains
unregistered, so this is a contract claim and not a budget verdict — the same qualification Issue #31
carries.

## What was not verified

- **No live Minecraft client process.** Entitlement, projection, cadence, encoding, decoding and the
  client store are the shipped ones, exercised in one JVM against the fake Ship API backend. Fabric's
  channel registration and its `canSend` refusal, the real `ClientPlayConnectionEvents` firing
  order, and the custom-payload envelope the byte counts exclude are not.
- **No screen draws the readout.** A console UI redesign is an explicit non-goal; the store has no
  production reader yet, exactly as `DecompressionClientState` had none when Issue #30 landed it.
- **The alert role table is unchanged, including where it reads oddly.** `BridgeAlertProjector` gates
  every non-atmosphere source — including `HAZARD` — on `powerPermitted`, so a Damage Control seat is
  not named hazard entries. That is Issue #19's rule and Issue #110's scope is to wire the scoping
  the projectors already implement, so it was recorded (ADR-0045 D2) rather than changed.
- **The projectors' *relation* gate does not run in production, and this record does not claim it
  does.** `BridgeReadoutEntitlements` is the only production constructor of an `Observer` and it
  always says `OWNER`, so `BridgeAlertProjector`'s owner-or-ally check never refuses on this path.
  What refuses a non-crew observer is the entitlement rule: they are not in the frame at all. The
  three *domain* rules are what this change brings into production. ADR-0045 D3 states it.
- **"Crew" here means "holds an open station session", which the protocol grants on proximity
  rather than on ownership.** A boarder who reaches a console is crew for this channel — and can
  already scram that ship's reactor through the same session, which is the argument for not
  inventing a stricter answer here. ADR-0045 D3 records it; tightening station admission is Issue
  #18's to reopen.
- **No `ref-server`, so no absolute budget verdict.** See *Measurements*.

## Independent review

See [`review/README.md`](review/README.md).
