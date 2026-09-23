# Issue #160 — decompression's first production client, not just a store

`DecompressionClientState` has been populated over the network since the decompression
replication channel shipped, with exactly one reader anywhere in the codebase before this change:
`CascadeClients`, a server-side test harness. This issue gives it real production readers: a
particle-venting renderer, a survival HUD, and a Damage Control console section, all reading only
what the server already committed.

No screenshot harness accompanies this note (unlike `verification/issue-158-hull-impact-vfx/`).
This sandbox has no display and no time budget to stand up and drive a full `xvfb-run` Fabric Loom
dev client the way that issue's evidence did; what follows instead is exactly what a reviewer can
re-run: the real `./gradlew :test` and `./gradlew :voidcraft-replication:test` suites against the
real Minecraft/Fabric classpath (Loom compiled every file named below against real Minecraft, VS,
and Fabric API types — nothing here is a mock of the engine), plus a written walk of how each
acceptance criterion is met and the one place each is provably true.

## What was built

| File | What it is |
|---|---|
| `modules/voidcraft-client/.../atmosphere/DecompressionVentBudget.java` | pure per-source/per-tick particle cap, the same split `HullImpactSparkBudget` makes |
| `modules/voidcraft-client/.../atmosphere/DecompressionHudPresentation.java` | pure math: nearest breach, severity→alert-level mapping, bulkhead→alert-level mapping, directional bearing |
| `modules/voidcraft-adapter-fabric-client/.../atmosphere/DecompressionAtmosphereClientState.java` | the client's own tick clock and live `DecompressionVentBudget` instance |
| `modules/voidcraft-adapter-fabric-client/.../atmosphere/DecompressionVentingRenderer.java` | spawns directional venting particles at every committed breach, budgeted, ship-transform-anchored |
| `modules/voidcraft-adapter-fabric-client/.../atmosphere/DecompressionHud.java` | the player's own survival HUD: pressure warning, directional cue, bulkhead hazard line |
| `modules/voidcraft-adapter-fabric-client/.../atmosphere/DecompressionClientState.java` | **edited**: added `knownShipIds()`, the enumeration a renderer/HUD needs and the store did not expose before |
| `modules/voidcraft-adapter-fabric-client/.../bridge/DamageControlConsoleScreen.java` | **edited**: added an "Active Breaches" and a "Bulkheads" section, reading `DecompressionClientState` directly |
| `modules/voidcraft-adapter-fabric-client/VoidcraftClientBootstrap.java` | **edited**: registers the renderer and HUD, ticks the budget clock, in the existing single tick block |
| `modules/voidcraft-client/.../resources/assets/voidcraft/lang/en_us.json` | **edited**: new translation keys for every string the two new screens draw |
| `modules/voidcraft-replication/.../atmosphere/DecompressionUnentitledDisclosureTest.java` | the negative entitlement test (#6) |
| `modules/voidcraft-client/.../atmosphere/DecompressionVentBudgetTest.java` | budget unit tests, including the multi-breach particle-cap test (#7) |
| `modules/voidcraft-client/.../atmosphere/DecompressionHudPresentationTest.java` | pure-math unit tests for nearest-breach, severity mapping, bearing, bulkhead mapping |
| `modules/voidcraft-adapter-fabric-client/.../atmosphere/DecompressionClientStateTest.java` | **edited**: added a test for `knownShipIds()` |

## Acceptance criteria

**1. Visible directional venting at the committed source position.**
`DecompressionVentingRenderer.tick` reads `DecompressionClientState.knownShipIds()`, then for each
ship's `DecompressionShipProjection.sources()` resolves the source's `cellX`/`cellY`/`cellZ` to a
world point through `VsClientShipTransforms.renderShipToWorld` — the identical call
`HullImpactRenderer.spawnBurst` makes for a struck cell — before spawning any particle. Direction is
not random (ADR-0021): `ventDirection(connectionId)` derives a stable per-breach unit vector from
the source's own `connectionId` via a golden-angle spread, so one breach streams the same way every
tick and two simultaneous breaches on one hull read as two distinct jets rather than one shared
cloud.

**2. Intensity tracks committed flow; stops when venting finishes or is sealed.**
`requestedParticleCount(source.severity(), budget.maxPerSource())` scales the requested particle
count directly off `DecompressionSourceProjection.severity()` (which the server derives from
`pressureGradientPascals()` upstream of this projection — nothing here re-derives it). Nothing is
cached across ticks: `tick()` re-reads `DecompressionClientState.state(shipId)` fresh every call, so
the moment a source stops appearing in `DecompressionShipProjection.sources()` — because the
compartment finished equalizing, or a bulkhead sealed the connection, or the server otherwise
retired it — the very next tick simply has nothing to iterate for it. There is no per-source timer,
fade, or "still playing" flag to leak a vent past its committed lifetime.

**3. A directional cue toward the nearest active breach.**
`DecompressionHudPresentation.nearest(breaches, playerX, playerY, playerZ)` finds the closest
breach by world distance; `DecompressionHud.render` then computes
`DecompressionHudPresentation.bearingDegrees(player.getYRot(), ...)` and renders an eight-way
compass glyph (`↑ ↗ → ↘ ↓ ↙ ← ↖`) plus a text distance-and-bearing line
(`voidcraft.decompression.cue`, e.g. "↗ breach 14m, bearing 37°"). Text is the primary indicator
(`AccessibilityConfig#textAlternatives()`'s own discipline, matching `ShieldImpactHud`); colour is a
second channel from `AlertPalette`.

*Known limitation, documented rather than hidden:* `DecompressionSourceProjection` carries no
compartment identity by design — ADR-0003 disclosure rules keep interior topology off the wire
entirely, so a client cannot literally know "which compartment am I in". The HUD's stand-in is
proximity: the nearest active breach on the ship the player is aboard, gated to
`NEARBY_BREACH_RADIUS_BLOCKS` (32 blocks) so a breach on the far side of a capital ship does not
nag a player nowhere near it. This is a presentation approximation of "your compartment", not a new
disclosure — every field it reads was already sent to this exact observer.

**4. Pressure/oxygen warnings at Damage Control and on the affected player's own HUD.**
- Damage Control console: `DamageControlConsoleScreen.renderBreaches` lists every
  `DecompressionSourceProjection` (kind, cell, flow percent) colour-coded through
  `DecompressionHudPresentation.alertLevelOrdinal` and `AlertPalette`, under a new "Active Breaches"
  section, read straight from `DecompressionClientState` for the ship the viewing player is aboard —
  the same `VsClientShipTransforms.shipCarrying` lookup `BridgeReadoutClientState` already uses.
- Player HUD: `DecompressionHud.render` draws `voidcraft.decompression.warning` ("HULL BREACH —
  pressure loss NN%") whenever the nearest breach is within the proximity radius, coloured by the
  same severity mapping.
- `DecompressionSourceProjection` has no separate oxygen field (only `severity`, `vacuum`,
  `pressureGradientPascals`) — the wire already treats breach severity as the one committed number
  a presentation layer has for "how bad is this vent", so both readouts key off it rather than
  inventing a second number the server never sent.

**5. Bulkhead sealed/open state visually reflected.**
`DecompressionHudPresentation.bulkheadAlertOrdinal(open, outcome)` maps `BulkheadProjection.open()`
and `.outcome()` onto the same four-level vocabulary: closed-and-normal is nominal, open-by-command
is a caution, unpowered is a warning, obstructed/damaged/commit-conflict is critical.
`DamageControlConsoleScreen.renderBulkheads` lists every bulkhead's cell, open/sealed word, and
outcome under a new "Bulkheads" section; `DecompressionHud` surfaces the single worst bulkhead as an
extra HUD line when one exists. No new door geometry — exactly the "simple HUD/console indicator"
the issue asks for, nothing more.

**6. Entitlement respected — negative test at the replication layer.**
`DecompressionUnentitledDisclosureTest` (new, in `voidcraft-replication`) proves three things
without touching `DecompressionEntitlements` or `DecompressionProjector` themselves:
- `unentitledSeatReceivesNoBreachPayload`: a Helm-seated observer produces an empty entitled-observer
  list from `DecompressionEntitlements.observersOf`, and publishing an active breach through
  `DecompressionReplicationCoordinator` with that empty list never calls `Sink.send` at all — the
  exact call a real server-side network sender would otherwise use to build the packet
  `DecompressionClientNetworking` decodes into `DecompressionClientState.accept(...)`. No call, no
  packet, no accepted state: the client-side store for that observer stays empty by construction,
  not by a client-side filter that could be bypassed.
- `unauthorizedRelationProjectionCarriesNothing`: projecting directly for
  `ObserverRelation.UNAUTHORIZED` returns `DecompressionShipProjection.omitted()` — no sources, no
  version, `available() == false` — reusing the same fixture shape `DecompressionProjectorTest`
  already exercises for its own enemy-observer case, confirmed independently here.
- `entitlementRevokedOnSessionClose`: a Damage Control chief who is seated receives the breach
  (`Sink.send` called), and the moment their session closes, the very next publish both stops
  sending to them and actively calls `Sink.clear` — proving revocation is not merely "stop
  refreshing", which would leave stale breach data client-side, but an explicit clear a client would
  turn into `DecompressionClientState.clear(shipId)`.

Run: `./gradlew :voidcraft-replication:test --tests "dev.voidcraft.replication.atmosphere.*"` — all
pass (see Validation below).

**7. Particle budget — per-breach and global caps, with a measured peak.**
`DecompressionVentBudget` mirrors `HullImpactSparkBudget`'s two-cap shape exactly: a per-source cap
(`DEFAULT_MAX_PER_SOURCE = 6`) and a global per-tick cap (`DEFAULT_MAX_PER_TICK = 48`).
`DecompressionVentBudgetTest#globalCapHoldsWithManySimultaneousBreaches` simulates **40 simultaneous
active breach sources** (more than `DecompressionShipProjection.MAX_SOURCES` of 32 on a single ship,
so this also covers the multi-ship case) each demanding the per-source maximum every tick, across 50
ticks, and asserts the granted total never exceeds the global cap on any tick.

**Measured peak granted-per-tick total: 48 particles** (`DecompressionVentBudget.DEFAULT_MAX_PER_TICK`,
exactly — with 40 sources × 6 requested = 240 demanded per tick, the cap saturates at 48 every single
tick rather than merely staying under it). The test's own `System.out.println` line
(`issue-160 vent-budget-cap simultaneousSources=40 maxPerSource=6 maxPerTick=48
measuredPeakGrantedPerTick=48`) is captured in
`build/test-results/test/TEST-dev.voidcraft.client.atmosphere.DecompressionVentBudgetTest.xml`
under that test's `<system-out>`.

**8. `DecompressionClientState` has a real production reader.**
Two, registered in `VoidcraftClientBootstrap.onInitializeClient()` right after
`DecompressionClientNetworking.registerAll()`:
- `DecompressionVentingRenderer.tick(client)`, called every client tick from the bootstrap's existing
  `ClientTickEvents.END_CLIENT_TICK` block, calls `DecompressionClientState.knownShipIds()` and
  `DecompressionClientState.state(shipId)`.
- `DecompressionHud.render`, registered via `HudRenderCallback.EVENT`, calls
  `DecompressionClientState.state(shipId)` directly.
- `DamageControlConsoleScreen.currentDecompression()` also calls `DecompressionClientState.state`.

`CascadeClients` (the pre-existing test harness the issue names) remains untouched and still
compiles/runs — nothing here changed `DecompressionClientState`'s public shape beyond the additive
`knownShipIds()` accessor.

## Validation

Run from the repository root:

```
./gradlew :test --tests "dev.voidcraft.client.atmosphere.*" \
                 --tests "dev.voidcraft.adapter.fabric.client.atmosphere.*"
./gradlew :voidcraft-replication:test --tests "dev.voidcraft.replication.atmosphere.*"
./gradlew :test    # the full client+adapter suite, to confirm nothing else regressed
```

All three were run in this environment against the real Fabric Loom `compileClientJava` classpath
(remapped Minecraft 1.20.1, Fabric API, and Valkyrien Skies were already resolved/cached in this
sandbox from prior work in this repository, so no network fetch was needed to compile or run them —
every file this issue touches, including the two Minecraft-classpath screens, compiled for real, not
just with `javac` against stubs).

- `dev.voidcraft.client.atmosphere.*` (new): `DecompressionVentBudgetTest` (10 tests) and
  `DecompressionHudPresentationTest` (13 tests) — all pass.
- `dev.voidcraft.adapter.fabric.client.atmosphere.*`: `DecompressionClientStateTest` (3 tests,
  including the new `knownShipIds` coverage) and the pre-existing `DecompressionStatePacketTest` —
  all pass.
- `dev.voidcraft.replication.atmosphere.*`: the pre-existing `AtmosphereProjectorTest`,
  `DecompressionEntitlementsTest`, `DecompressionProjectorTest`,
  `DecompressionReplicationCoordinatorTest`, plus the new `DecompressionUnentitledDisclosureTest` —
  all pass.
- Full `./gradlew :test` (every test in the root Loom project, i.e. every client and adapter module):
  **1093 tests, 0 failures, 0 errors** — this change did not regress `ConsoleScreenLiteralsTest`
  (the governance test scanning `DamageControlConsoleScreen.java` for raw string literals; every
  new string drawn there is a translation key), `HullImpactRenderer`/`HullImpactSparkBudget`'s own
  tests, or anything else in the suite.

## What was not proved

- **No rendered screenshot or running-client capture**, unlike Issue #158's evidence. This sandbox
  has no display and standing up an `xvfb-run` Loom `runClient` session plus a developer fixture
  ship was outside this change's time budget. What compiled and ran instead is the real Minecraft/VS
  classpath the client module builds against — the two new client-visible classes
  (`DecompressionVentingRenderer`, `DecompressionHud`) and the edited `DamageControlConsoleScreen`
  all compile clean against real `net.minecraft.client`, `net.fabricmc.fabric.api`, and
  `org.valkyrienskies` types, and every pure decision behind them (nearest breach, severity
  mapping, bearing math, particle budgeting) has a passing unit test — but nobody has watched actual
  pixels.
- **The "which compartment am I in" cue is a documented proximity approximation**, not a real
  compartment membership test, for the ADR-0003 reason given under criterion 3 above. A future issue
  that widens the wire contract to carry compartment membership (if that is ever judged safe to
  disclose) could replace `NEARBY_BREACH_RADIUS_BLOCKS` with an exact test.
- **Oxygen is read through breach severity, not a separate committed number.** No wire field the
  decompression channel carries names oxygen fraction directly (`CompartmentAtmosphereProjection`
  carries one, but that is `AtmosphereShipProjection`'s own channel, which has no client networking
  or client state at all yet, and standing one up is out of this issue's scope per its own
  atmosphere-simulation exclusion). If that channel is ever wired to the client, the HUD/console
  warnings here would be a natural place to read its real oxygen number instead of severity alone.
