# Technology Baseline

Research date: **2026-08-10**. This document records the current official evidence and a conservative planning recommendation. It is not proof that the Voidcraft build resolves or runs; Issue #1 must produce that proof and update this file before the bootstrap issue begins.

## Recommended initial pins

| Component | Initial pin | Confidence and reason |
|---|---:|---|
| Minecraft Java Edition | `1.20.1` | VS 2.4.11 runtime metadata requires exactly 1.20.1, and the current public VS release line targets it. |
| Java/JDK | `17` | The tagged VS build compiles Java/Kotlin to JVM 17, and the official README instructs Java 17. |
| Mod loader | Fabric | Required by the project brief; VS 2.4.11 declares Fabric support on client and server. |
| Fabric Loader | `0.17.2` | Matches the tagged VS 2.4.11 build input. VS declares `>=0.14.25`; newer Loader 0.19.3 is an explicit test candidate, not the conservative pin. |
| Fabric API | `0.92.6+1.20.1` | Matches the tagged VS 2.4.11 build input. Newer `0.92.11+1.20.1` is an explicit test candidate. |
| Valkyrien Skies 2 | `2.4.11` | Latest tagged, non-prerelease public GitHub release found; published 2026-04-10 for the 1.20.1 line. |
| VS Core | `1.1.0+cf208d8b56` | Exact value in the VS 2.4.11 tag's `gradle.properties`. |
| Mappings | Unpinned pending Issue #1 | VS itself builds with Mojang mappings; Voidcraft must choose and prove a mapping/tooling combination rather than assume one. |
| Physics backend | Unpinned pending Issues #1/#5/#11 | VS 2.4 supports multiple backend behavior, including Jolt as an option; dedicated-server/native, force, and performance tests must drive policy. |

This is deliberately the combination that the stable VS tag used, not the newest number available from each independent repository.

## Current-versus-tested distinction

As of the research date, official Fabric releases newer than the VS tag exist:

- Fabric Loader [`0.19.3`](https://github.com/FabricMC/fabric-loader/releases/tag/0.19.3), released 2026-06-01;
- Fabric API [`0.92.11+1.20.1`](https://github.com/FabricMC/fabric-api/releases/tag/0.92.11%2B1.20.1), released 2026-07-16.

They satisfy VS 2.4.11's declared Loader/API ranges, but they were not the inputs pinned by the VS 2.4.11 tag. Issue #1 must resolve both the conservative combination and the newer candidate; Issue #5 must run client and dedicated-server smoke matrices. Adopt newer versions only if those tests pass and the decision is recorded.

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

## Planned dependency shape

The tagged README documents the VS Maven repository:

```text
https://maven.valkyrienskies.org
```

and a Fabric artifact family conceptually shaped as:

```text
org.valkyrienskies:valkyrienskies-120-fabric:<exact-version>
```

The stable tag publishes a plain `2.4.11` release version, while development builds use commit-suffixed versions. The README also shows VS Core `api`, `internal`, and `util` modules and dependency exclusions. Those examples are guidance, not a copy/paste contract for Voidcraft: Issue #1 must resolve the exact Fabric-only graph, inspect transitives, lock dependencies, and document why every direct VS Core module is needed.

Voidcraft gameplay may use only the approved public API exposed through its adapter. A dependency artifact named `internal` does not authorize domain code to rely on unstable internal symbols. Every required VS symbol must be inventoried as public, beta, experimental, or internal.

## Required Phase 0/1 verification matrix

| Question | Evidence required |
|---|---|
| Do exact artifacts resolve reproducibly? | Fresh-cache Gradle dependency report and lockfiles on supported development OSes. |
| Do both Fabric combinations work? | Client and dedicated-server boot for VS-tag pins and newer Loader/API candidate. |
| Which mapping/tooling stack works? | Compile, sources/navigation, test tooling, mixin/access needs, and documented rationale. |
| Which VS APIs are used? | Symbol inventory with stability annotation and owning adapter contract. |
| Are native physics backends deployable? | Dedicated-server matrix by supported OS/architecture, startup failure behavior, and packaging evidence. |
| What do force methods mean? | Executable tests for units, cadence, off-center torque, point/direction space, changing center of mass, and sleep/wake. |
| How do threads communicate? | Immutable/versioned game-thread ↔ physics-thread snapshots with unload/race tests. |
| How does lifecycle behave? | Assembly, disassembly, unload/reload, restart, reconnect, teleport, split, and merge observations. |
| Does large-ship behavior remain viable? | Agreed fixture results for both candidate backends; no selection from anecdote. |

## Known integration cautions

- The 2.4.11 notes call the old air-pocket system buggy and disabled by default while a replacement is in progress. Voidcraft owns atmosphere topology and does not depend on that feature.
- Recent 2.4 releases changed connectivity, splitting, forces, and backend behavior. Smoke and contract tests must cover these surfaces before gameplay builds on them.
- Attachments apply to loaded server ships and much of that surface is beta. Stable Voidcraft identity/persistence cannot be a thin alias for a currently loaded attachment.
- Official force, assembly, and teleport documentation is incomplete in places. Executable spikes outrank guessed semantics.
- No `Level`, block entity, inventory, or mutable graph may cross into the VS physics listener thread.

## Upgrade policy

Dependency upgrades are their own issues. An upgrade must cite official sources, update the API inventory, run the complete smoke/contract matrix, compare performance fixtures, test save migration, and record a rollback path. No agent may silently replace pinned versions while implementing an unrelated feature.

