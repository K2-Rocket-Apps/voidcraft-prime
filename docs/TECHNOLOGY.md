# Technology Baseline

> **Engine note (2026-12-22).** Valkyrien Skies 2.4.11 is pinned, still moves every ship, and must be installed by
> players. The owner has approved replacing it with Voidcraft's own ship engine. Phase 1 is being built on other
> branches and changes neither gameplay nor these pins. Later phases need the owner's go-ahead, and Valkyrien Skies
> leaves the build only in Phase 8. This page describes the build as it is today.

Issue #424 adds an off-game, Python-standard-library Blockbench Java-block exporter and
drift gate for committed client assets. Its supported source subset, commands, seeded
failure tests, and real-client capture are documented in
[`verification/issue-424-asset-pipeline/README.md`](../verification/issue-424-asset-pipeline/README.md).
No Blockbench or Blender library is loaded by the mod at runtime.

Issue #427's screens-only candidate extends that exporter with a bounded static mesh source for
seven existing bridge monitors. Client models bake to ordinary quads from immutable prepared
resources. [ADR-0118](decisions/0118-static-bridge-monitor-meshes.md) records the format and the
narrow shared-resource boundary; [ADR-0117](decisions/0117-physical-bridge-monitor-readouts.md)
records the public physical readouts.

Decision date: **2026-08-10**. Issue #1 accepted the build baseline and archived executable dependency/API evidence in [ADR-0001](decisions/0001-toolchain-vs-physics-baseline.md). This proves resolution, compilation, locking, and classpath composition; it does not claim a successful Minecraft client, dedicated server, or physics simulation.

## Accepted initial pins

| Component | Initial pin | Confidence and reason |
|---|---:|---|
| Minecraft Java Edition | `1.20.1` | VS 2.4.11 runtime metadata requires exactly 1.20.1, and the current public VS release line targets it. |
| Java/JDK | `17` | The tagged VS build compiles Java/Kotlin to JVM 17, and the official README instructs Java 17. |
| Mod loader | Fabric | Required by the project brief; VS 2.4.11 declares Fabric support on client and server. |
| Fabric Loader | `0.17.2` | Matches the tagged VS 2.4.11 build input. VS declares `>=0.14.25`; newer Loader 0.19.3 is an explicit test candidate, not the conservative pin. |
| Fabric API | `0.92.6+1.20.1` | Matches the tagged VS 2.4.11 build input. Newer `0.92.11+1.20.1` is an explicit test candidate. |
| Valkyrien Skies 2 | `2.4.11` | Latest tagged, non-prerelease public GitHub release found; published 2026-04-10 for the 1.20.1 line. |
| VS Core | `1.1.0+cf208d8b56` | Exact value in the VS 2.4.11 tag's `gradle.properties`. |
| Mappings | Mojang official mappings for `1.20.1` | Matches the tagged VS source namespace; Java facade and Kotlin Core probes compile under Loom remapping. Minecraft-typed VS facade calls stay in the Java adapter because published Kotlin metadata retains intermediary names. |
| Fabric Loom | `1.10.5` | Fabric-only harness passes on JDK 17; Loom 1.11 requires a Java 21 build JVM. |
| Gradle | `8.12` | Exact wrapper with distribution SHA-256 `7a00d51fb93147819aab76024feece20b6b84e420694101f276be952e08bef03`. |
| Physics backend | `KRUNCH_CLASSIC`, `KRUNCH_PHYSX`, and `KRUNCH_JOLT` are all supported on the qualified target; none is canonical | [ADR-0005](decisions/0005-vs-runtime-lifecycle-and-backend-support-policy.md): every backend booted, simulated, restarted, and shut down cleanly on both Loader/API pairs. [ADR-0011](decisions/0011-force-torque-cadence-and-backend-policy.md): force units, torque mapping, cadence, and CoM lever-arm were compared on all three; Jolt is more damped, none won, Classic stays the effective default because it is upstream's. |

This is deliberately the combination that the stable VS tag used, not the newest number available from each independent repository.

## Current-versus-tested distinction

As of the research date, official Fabric releases newer than the VS tag exist:

- Fabric Loader [`0.19.3`](https://github.com/FabricMC/fabric-loader/releases/tag/0.19.3), released 2026-06-01;
- Fabric API [`0.92.11+1.20.1`](https://github.com/FabricMC/fabric-api/releases/tag/0.92.11%2B1.20.1), released 2026-07-16.

They satisfy VS 2.4.11's declared Loader/API ranges. Issue #1 proved that both resolve and compile, but rejected the newer pair for baseline adoption: it was not the VS tag input, and Loader 0.19.3 selects external MixinExtras 0.5.4 while VS physically nests 0.5.0.

Issue #5 has now run that pair on a real dedicated server with two clients. It initialises MixinExtras 0.5.4 and completes the whole lifecycle — ship creation, physics, unload, reconnect, save and restart, shutdown — with no class-loading or mod-resolution failure. [ADR-0005](decisions/0005-vs-runtime-lifecycle-and-backend-support-policy.md) therefore reclassifies it from runtime-undetermined to runtime-qualified on Linux x86-64, and keeps the conservative pair as the baseline. Adopting the newer pair is still a separate issue under ADR-0001's upgrade policy; what changed is that the blocker is gone.

The VS Maven metadata can expose newer commit-suffixed development artifacts (and the `1.20.1/main` branch may report versions beyond 2.4.11). Those are not equivalent to a tagged public release. Voidcraft must not follow `latest` or an untagged branch implicitly.

An official `1.21.1/main` development branch exists, but research found no public VS release for Minecraft 1.21.1. It is not the initial target. Migration belongs in a separate compatibility issue after the 1.20.1 baseline is stable.

## Official evidence

### Valkyrien Skies release and build

- [VS 2.4.11 release](https://github.com/ValkyrienSkies/Valkyrien-Skies-2/releases/tag/release/2.4.11): tag `release/2.4.11`, commit `9a09dd2609d482948f261a02c8103c1ba44ba5c1`, published 2026-04-10.
- [Tagged `gradle.properties`](https://raw.githubusercontent.com/ValkyrienSkies/Valkyrien-Skies-2/9a09dd2609d482948f261a02c8103c1ba44ba5c1/gradle.properties): Minecraft 1.20.1, Loader 0.17.2, Fabric API 0.92.6+1.20.1, VS Core 1.1.0+cf208d8b56.
- [Tagged `fabric.mod.json`](https://raw.githubusercontent.com/ValkyrienSkies/Valkyrien-Skies-2/9a09dd2609d482948f261a02c8103c1ba44ba5c1/fabric/src/main/resources/fabric.mod.json): environment `*`, Minecraft exactly 1.20.1, Loader `>=0.14.25`, Fabric API required; declared incompatibilities include Sodium below 0.5.8, Create below 6.0.7, and ComputerCraft below 1.115.1.
- [Tagged root build](https://raw.githubusercontent.com/ValkyrienSkies/Valkyrien-Skies-2/9a09dd2609d482948f261a02c8103c1ba44ba5c1/build.gradle): Java release 17 and Kotlin JVM target 17.
- [Official repository README at the tag](https://raw.githubusercontent.com/ValkyrienSkies/Valkyrien-Skies-2/9a09dd2609d482948f261a02c8103c1ba44ba5c1/README.md): Java 17 development, VS Maven repository, and addon dependency guidance.
- [Official download page](https://www.valkyrienskies.org/download) and [official repository](https://github.com/ValkyrienSkies/Valkyrien-Skies-2).

### Official VS API guidance

- [What is new in VS 2.4](https://docs.valkyrienskies.org/what-s-new-in-vs-2-4.html): public API stability claim with `@VsBeta`/`@Experimental` exclusions.
- [Migration to VS 2.4](https://docs.valkyrienskies.org/how-to-migrate-to-vs-2-4.html): force API and listener changes; internal APIs have no compatibility guarantee.
- [Coordinate spaces](https://docs.valkyrienskies.org/coordinate-spaces.html): distinct WORLD, MODEL, and BODY semantics.
- [Physics-tick attachments](https://docs.valkyrienskies.org/how-to-use-a-physics-tick-attachment.html): listener thread differs from Minecraft; shared state must be thread-safe and a Minecraft `Level` must not be stored/used there.
- [Attachment system](https://docs.valkyrienskies.org/the-attachment-system-explained.html): attachment behavior and beta surface.
- [Coordinate transforms](https://docs.valkyrienskies.org/how-to-transform-coordinates-from-shipyard-to-world.html) and [ship lookup](https://docs.valkyrienskies.org/how-to-get-a-ship.html).

## Selected dependency shape

The stable Fabric coordinate is:

```text
org.valkyrienskies:valkyrienskies-120-fabric:2.4.11
```

with VS Core `api`, `internal`, `impl`, and `util` selected transitively at
`1.1.0+cf208d8b56`. Direct source use is limited to Core `api` and the mod's `api`,
apart from the named classes described below; the runtime presence of artifacts
named `internal`/`impl` does not authorize imports.

Issue #494's [ADR-0127](decisions/0127-canonical-vs-active-chunk-serialization.md) records one
adapter-scoped exception: a required common mixin registers canonical active-column serialization
in the pinned core's mapper before delta baselines are created. The wire schema and dependency
pins remain unchanged. Both peers require the fix; a pin update must requalify the hook and codec.

The curated repository set is:

```text
https://repo.maven.apache.org/maven2/
https://maven.fabricmc.net/
https://maven.valkyrienskies.org/
https://raw.githubusercontent.com/Fuzss/modresources/main/maven/
```

The stable tag publishes plain `2.4.11`; commit-suffixed versions are development publications. Exact group-wide exclusions remove Create, Registrate, both current and historical Flywheel groups, plus optional ModMenu, Forge Config Screens, and TeamReborn Energy roots. The published README's `com.simibubi`/empty-module example is not a wildcard and did not remove current `com.simibubi.create` artifacts.

The harness commits strict per-matrix locks, SHA-256 dependency verification with metadata verification enabled, the wrapper checksum, and original/remapped classpath manifests. Literal `+1.20.1` and `+cf...` suffixes are exact build metadata; dynamic versions remain prohibited.

Voidcraft gameplay may use only the approved public API exposed through its adapter. A dependency artifact named `internal` does not authorize domain code to rely on unstable internal symbols. Every required VS symbol must be inventoried as public, beta, experimental, or internal.

[ADR-0002](decisions/0002-boundaries-authority-tick-thread-model.md) turns that rule into a machine-readable module boundary: only `voidcraft-adapter-vs` and `voidcraft-adapter-vs-client` may name a Valkyrien Skies package, and by default only through `org.valkyrienskies.core.api` and `org.valkyrienskies.mod.api`. The four implementation package prefixes are forbidden everywhere, the adapters included, except for single classes named one by one in a `permit` or `permit-test` line of [`module-rules.txt`](../verification/issue-2-architecture/rules/module-rules.txt). Issue #4 wired that rule as two failing Gradle verification tasks: `checkArchitectureSources` runs the reviewed ADR-0002 engine over source, and `checkArchitectureBytecode` runs a new check over compiled classes as the authoritative gate ADR-0002 required. Both depend on the JDK alone and add nothing to the pinned dependency graph — the bytecode gate parses class files directly rather than taking a bytecode library.

## Required Phase 0/1 verification matrix

| Question | Evidence required |
|---|---|
| Do exact artifacts resolve reproducibly? | **Issue #1 passed on Linux x86-64/JDK 17:** empty-cache build, strict locks/checksums, dependency reports, artifact manifests, and offline replay. Other claimed native platforms must add evidence. |
| Do both Fabric combinations work? | **Both passed at runtime on Linux x86-64 ([ADR-0005](decisions/0005-vs-runtime-lifecycle-and-backend-support-policy.md)):** a headless dedicated server and two Xvfb clients completed the full lifecycle on each pair, with MixinExtras 0.5.4 initialising on the candidate. The conservative pair stays the baseline. |
| Which mapping/tooling stack works? | **Selected:** Mojang mappings, Fabric Loom 1.10.5, Gradle 8.12, JDK 17. Minecraft-typed VS calls use the Java adapter due published Kotlin metadata. |
| Which VS APIs are used? | **Inventoried and compile-probed in ADR-0001.** Stable, beta, experimental, internal, thread, and missing-lifecycle surfaces are explicit. |
| Are native physics backends deployable? | **Qualified on Linux x86-64 only ([ADR-0005](decisions/0005-vs-runtime-lifecycle-and-backend-support-policy.md)).** All three backends boot, simulate, and restart there. The backend matrix has not been run on Windows, macOS or AArch64. The game itself has been run on Windows, for example in [`verification/issue-870-luna-mars/`](../verification/issue-870-luna-mars/README.md). The negative experiments also show two ways a broken backend still starts a server, including a misspelt backend name silently falling back to Classic. |
| What do force methods mean? | **Measured by [ADR-0011](decisions/0011-force-torque-cadence-and-backend-policy.md).** A `Wrench` is newtons and newton-metres. `applyModelForce` at the centre of mass plus `applyModelTorque` agrees with `applyModelForce` at a point (same yaw sign, peaks within a factor of two). An off-centre force produces the expected torque; removing a pad moves CoM by 1.5 m and changes the lever arm. Horizontal force into a landed hull is not a units test — the body has to be airborne. `PhysShip.isSleeping` stayed false on this fixture; never-slept is recorded, not dressed as a wake. |
| How do threads communicate? | **Design approved by [ADR-0002](decisions/0002-boundaries-authority-tick-thread-model.md) and verified against an executable model:** a latest-wins actuator command slot published in phase P10, a bounded result ring drained in phase P1, an immutability gate on every cross-thread payload, seven named result-rejection rules, and epoch-scoped rejection instead of joining the VS physics thread. The model is single threaded, so it proves ordering and staleness but not the Java memory model; ADR-0002 specifies the required primitives and Issue #7 owns the concurrency tests. [ADR-0005](decisions/0005-vs-runtime-lifecycle-and-backend-support-policy.md) observed the split for real — force applied on `Physics thread`, samples written by `Server thread`, no sample ever produced on the wrong one — and found that `physTick`'s `delta`, documented as milliseconds, measures seconds. [ADR-0011](decisions/0011-force-torque-cadence-and-backend-policy.md) confirmed that delta is `1/60` s on every backend, ~3 physics steps per server tick, and that the held wrench is replace-per-step of the command (accumulated impulse over the tick). |
| How does lifecycle behave? | **States, transitions, epochs, and error classes approved by ADR-0002; the runtime observations behind them are now in [ADR-0005](decisions/0005-vs-runtime-lifecycle-and-backend-support-policy.md).** A ship keeps one id, one slug, and its persisted attachment across free fall, a force burst, every player leaving, a client reconnect, a server restart, and a shipyard edit. The server does not unload a ship on player distance in 2.4.11 — the client does — so ADR-0002's `SUSPENDED` state has no server-side trigger on this release. Cutting a ship in half changes its mass and nothing else: no second ship, no identity change, and no connectivity-graph reaction. |
| Does large-ship behavior remain viable? | Agreed fixture results for both candidate backends; no selection from anecdote. |

## Known integration cautions

- The 2.4.11 notes call the old air-pocket system buggy and disabled by default while a replacement is in progress. Voidcraft owns atmosphere topology and does not depend on that feature.
- Recent 2.4 releases changed connectivity, splitting, forces, and backend behavior. Smoke and contract tests must cover these surfaces before gameplay builds on them.
- Attachments apply to loaded server ships and much of that surface is beta. Stable Voidcraft identity/persistence cannot be a thin alias for a currently loaded attachment.
- Official force, assembly, and teleport documentation is incomplete in places. Executable spikes outrank guessed semantics.
- No `Level`, block entity, inventory, or mutable graph may cross into the VS physics listener thread.
- Issue #30's Minecraft entity lookup and mutation stay inside `voidcraft-adapter-vs`. The domain
  passes an immutable `ShipFrame`, ship-local aperture point/radius, entity key, and bounded
  ship-local velocity vector through the Voidcraft-owned decompression port; the adapter owns
  an abortable AABB entity-index query capped at one overflow candidate, raycasts, UUID resolution,
  effective-mass classification, and world/model rotation. The Fabric adapter owns the bounded
  `voidcraft:decompression_state` codec/transport; the client retains only newer server versions.
  See [ADR-0035](decisions/0035-decompression-effects-and-powered-automatic-bulkheads.md).

### Cross-dimension ship moves (Issue #39, ADR-0163)

Valkyrien Skies 2.4.11's only cross-dimension move is `vs teleport`: opaque, blocking (17-410 ms measured for a
119-block hull) and not atomic with Minecraft's or Voidcraft's saves. Measured live against the pinned jar: it builds
the destination body from a zero-velocity pose on a later game tick (repaired once by `VsTransferReload`), its entity
dragger applies a teleported hull's jump to whoever last stood on her (cleared by `VsEntityDragging`), it maps
shipyard entity queries onto the hull's world box, it loads a ship after a restart only near a player or while her own
chunks hold tickets, and the cleared source shipyard can reach disk before the destination unless the touched levels
are saved in the move's tick. Each is pinned by ADR-0163's live rig, and an upgrade must re-run it.

## Upgrade policy

Dependency upgrades are their own issues. An upgrade must cite official sources, update the API inventory, run the complete smoke/contract matrix, compare performance fixtures, test save migration, and record a rollback path. No agent may silently replace pinned versions while implementing an unrelated feature.
