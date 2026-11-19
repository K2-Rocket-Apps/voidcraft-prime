# ADR-0001: Minecraft, Fabric, Valkyrien Skies, and physics baseline

- **Status:** Accepted
- **Decision date:** 2026-08-10
- **Owner:** [Issue #1](https://github.com/CrazyMan28/voidcraft-prime/issues/1)
- **Verification harness:** [`verification/issue-1-dependency-matrix`](../../verification/issue-1-dependency-matrix/README.md)

## Context

Voidcraft needs a reproducible Fabric/Valkyrien Skies baseline before it can
define its Ship API or bootstrap the gameplay mod. Version numbers from separate
projects cannot be mixed merely because they are individually current. This
decision therefore starts from the exact stable VS release, resolves the full
graph from empty caches, compiles the public boundary, and keeps runtime and
physics claims separate from build compatibility.

This record deliberately labels **facts**, **measurements**, **inferences**, and
**policies/decisions**. A successful dependency build is not treated as a
successful Minecraft client, dedicated server, or physics simulation.

## Decision

### Selected build baseline

| Component | Exact selection | Role |
|---|---:|---|
| Minecraft Java Edition | `1.20.1` | Game/runtime target |
| Java source, bytecode, toolchain, and Gradle daemon | `17` | Required JDK feature version |
| Mod loader | Fabric | Project loader |
| Fabric Loader | `0.17.2` | Selected conservative runtime pin |
| Fabric API | `0.92.6+1.20.1` | Selected conservative API pin |
| Mappings | Mojang official mappings for `1.20.1` | Source namespace |
| Fabric Loom | `1.10.5` | Fabric-only build/remap plugin |
| Gradle wrapper | `8.12` | Build runner |
| VS Fabric | `org.valkyrienskies:valkyrienskies-120-fabric:2.4.11` | Moving structure/physics integration |
| VS Core | `1.1.0+cf208d8b56` | Exact Core line selected by VS 2.4.11 |
| Fabric Language Kotlin nested by VS | `1.11.0+kotlin.2.0.0` | VS runtime language adapter |
| Kotlin Gradle plugin in this verification build | `2.0.0` | Opt-in/thread-contract compile probes only |
| Krunch JNI | `org.valkyrienskies:physics_api_krunch:1.0.0+69647b99c1` | Physics/native payload embedded by Core/VS |
| Krunch API | `org.valkyrienskies:physics_api:1.0.0+e0c015f294` | Physics API embedded by the pinned stack |

The Fabric mod metadata declares the selected Fabric API and VS versions exactly,
and the build checks those declarations against `gradle.properties`. Because
Fabric's version comparison ignores SemVer build metadata, startup also compares
the installed versions literally, including the Fabric API `+1.20.1` suffix.
These checks enforce the baseline; they do not qualify a client platform or a
particular release candidate.

The Krunch rows are embedded-payload audit pins, not direct Gradle declarations
or lockfile entries. Their original published JARs were fetched and hashed
separately; the resolved classpath authenticates the enclosing VS/Core
artifacts. The remaining rows are direct or transitively resolved build pins.

The Kotlin Gradle plugin is a verification-harness pin, not a decision that all
Voidcraft gameplay must be written in Kotlin. Issue #4 must preserve the
verified Java adapter path described below.

The official Mojang mapping files selected through
`loom.officialMojangMappings()` have these upstream SHA-1 values:

- client mappings: `6c48521eed01fe2e8ecdadbd5ae348415f3c47da`;
- server mappings: `0b4dba049482496c507b2387a73a913230ebbd76`.

The Gradle 8.12 binary distribution is pinned by
`distributionSha256Sum=7a00d51fb93147819aab76024feece20b6b84e420694101f276be952e08bef03`.

### Compatibility matrix disposition

| Matrix | Loader | Fabric API | Resolution | Public probes | Main/client classpaths | Decision |
|---|---:|---:|---|---|---|---|
| Conservative | `0.17.2` | `0.92.6+1.20.1` | Pass | Pass | Pass | **Selected** |
| Upgrade candidate | `0.19.3` | `0.92.11+1.20.1` | Pass | Pass | Pass | **Rejected for adoption now** |

The candidate is not declared incompatible. It is rejected as the baseline
because it was not the tagged VS build input and dependency resolution selects
MixinExtras `0.5.4` while the VS JAR physically nests `0.5.0`. Only clean client
and dedicated-server boots can establish loader deduplication/classloading
behavior. Issue #5 owns those runtime experiments. Until they pass, adopting the
candidate would turn an unresolved runtime risk into the project baseline.

### Repositories

The dependency build declares only this curated repository set:

| Repository | URL | Permitted content |
|---|---|---|
| Maven Central | `https://repo.maven.apache.org/maven2/` | General Java dependencies |
| Fabric Maven | `https://maven.fabricmc.net/` | `net.fabricmc` and `net.fabricmc.fabric-api` |
| Valkyrien Skies Maven | `https://maven.valkyrienskies.org/` | `org.valkyrienskies`, `org.valkyrienskies.core`, and `com.github.Rubydesic` |
| Forge Config API Port Maven | `https://raw.githubusercontent.com/Fuzss/modresources/main/maven/` | `fuzs.forgeconfigapiport` |

Plugin management additionally uses the Gradle Plugin Portal, Fabric Maven, and
Maven Central. Loom supplies its Minecraft/mapping repositories as part of its
tooling. Modrinth, Create, Registrate, and Flywheel repositories are not needed
by the selected baseline.

The VS repository must admit `com.github.Rubydesic`: version `1.2.0` of
`jackson-kotlin-dsl` returned 404 from Maven Central and 200 from VS Maven during
the repository-provenance check.

### Dependency exclusions

The published VS Gradle module contains development and optional compatibility
roots that are not required by its `fabric.mod.json`. Voidcraft excludes:

```groovy
exclude group: "com.simibubi.create"
exclude group: "com.tterrag.registrate_fabric"
exclude group: "dev.engine-room.flywheel"
exclude group: "com.jozufozu.flywheel"
exclude group: "maven.modrinth", module: "modmenu"
exclude group: "maven.modrinth", module: "forge-config-screens"
exclude group: "teamreborn", module: "energy"
```

Gradle group matching is exact. The tagged README examples using group
`com.simibubi` and `module: ''` do not match the current
`com.simibubi.create:create-fabric` coordinate and do not mean “all modules.”
The incorrect exclusion produced Create/Porting-Lib/Ponder/Registrate/Flywheel
resolution and duplicate Flywheel-class warnings. The corrected group-wide set
resolves without those artifacts. `com.jozufozu.flywheel` is a defensive
historical family and is not present in the 2.4.11 graph.

ModMenu, Forge Config Screens, and TeamReborn Energy are also compatibility/UI
roots rather than required runtime dependencies: the exact VS `fabric.mod.json`
requires only Loader `>=0.14.25`, Minecraft `1.20.1`, and Fabric API. Issue #4
may add an optional integration deliberately, with its own tests; it must not
arrive accidentally through VS Maven metadata.

### Lock and checksum policy

The verification build and Issue #4 bootstrap must preserve all of these:

1. committed Gradle wrapper scripts/JAR/properties and the Gradle distribution
   SHA-256;
2. strict, separate `gradle.lockfile` files for conservative and candidate
   profiles;
3. committed `gradle/verification-metadata.xml` with SHA-256 verification and
   `<verify-metadata>true>`;
4. exact declarations only—no `latest`, `SNAPSHOT`, ranges, or terminal `+`;
5. generated coordinate/file/size/SHA-256 manifests for original and
   Loom-remapped artifacts;
6. a clean-cache online build followed by an offline, task-rerun replay.

Fabric Loom locally generates the virtual `loom:mappings`, the selected
`loom_mappings_1_20_1_layered_hash_2198_v2.*` remapped archives, and four exact
matrix-specific `net.minecraft:minecraft-{common,clientOnly}-*` virtual
coordinates from already checksum-verified inputs. Their ZIP timestamps make
raw archive SHA-256 values vary across empty project caches, so only the named
mapping artifact, that exact Minecraft/mapping-layer prefix, and the four exact
virtual Minecraft coordinates are explicitly trusted in verification metadata.
The downloaded `com.mojang:minecraft:1.20.1` inputs and every other downloaded
coordinate remain checksum-enforced. The archived
manifests include a second SHA-256 over sorted archive entry names and contents,
excluding ZIP metadata, so generated-content reproducibility is still visible.

Literal `+1.20.1`, `+cf208d8b56`, and similar suffixes are exact SemVer build
metadata, not Gradle dynamic versions. Gradle 8.12 rejects combining dependency
locking with `failOnDynamicVersions()`/non-reproducible-resolution mode, so the
build audits declared and selected versions explicitly instead.

Locks select versions; verification metadata authenticates bytes. Neither is a
substitute for the other. When another supported OS/architecture introduces a
different resolved native artifact, its independently verified checksums must
be merged intentionally.

## Public VS API boundary

Module ownership in the tables is explicit:

- **VS Fabric facade** means
  `org.valkyrienskies:valkyrienskies-120-fabric:2.4.11`, principally the
  `org.valkyrienskies.mod.api` package.
- **VS Core API** means
  `org.valkyrienskies.core:api:1.1.0+cf208d8b56`, principally the
  `org.valkyrienskies.core.api` package.

The facade often accepts or returns Core API types; those rows name both
modules. Runtime artifacts `org.valkyrienskies.core:internal` and `impl` are not
approved source modules.

### Stable, approved adapter inputs

These symbols compiled against both matrices and may inform the Voidcraft Ship
API. They still belong behind the VS adapter; gameplay code must not import them.

| Capability | Owning module | Exact public surface | Stability/thread notes |
|---|---|---|---|
| API entry | VS Fabric facade | `ValkyrienSkies.api()` / `VsApi` | Public stable |
| World access | VS Fabric facade + VS Core API | `VsApi.getServerShipWorld(MinecraftServer)`, `ServerShipWorld` | Stable; game-thread access |
| Ship collections | VS Core API | `loadedShips`, `allShips`, `QueryableShipData.getById`, `getByChunkPos`, `getIntersecting` | Stable; distinguish loaded from persisted/all ships |
| Minecraft lookup | VS Fabric facade + VS Core API | `getShipManagingBlock`, `getShipManagingChunk`, `getShipsIntersecting`, `getShipById` | Stable; managing-block/chunk means shipyard chunk ownership, not confirmed occupied block |
| Ship identity/state | VS Core API | `Ship`, `ServerShip`, `LoadedShip`, `LoadedServerShip`, `id`, `slug`, chunk claim/dimension, AABBs, active chunks | Stable; loaded-only access is game-tick-only |
| Transform | VS Core API | `BodyTransform`, `position`, `positionInModel`, `rotation`, `scaling`, `toWorld`, `toModel`; `Ship.transform`, `prevTickTransform`, `shipToWorld`, `worldToShip` | Stable; conversions are named and tested at the boundary |
| Transform facade | VS Fabric facade + VS Core API | `positionToWorld`, `positionToShip`, JOML `transformPosition`/`transformDirection` | Stable; never infer a coordinate space from an unlabelled vector |
| Motion | VS Core API | `Ship.velocity`, `Ship.angularVelocity` | Stable snapshots; no implied timestamp/version |
| Server inertia | VS Core API | `ServerShip.inertiaData`, `BodyInertia` mass/center/tensor | Getter is stable but its binary return `ShipInertiaData` is deprecated; upcast immediately |
| Physics mass/inertia | VS Core API | `PhysShip.mass`, `PhysShip.momentOfInertia` | Stable, `@PhysTickOnly` |
| Force/torque | VS Core API | eight methods listed below | Stable, `@PhysTickOnly`; semantic units still require Issue #11 |

The stable `PhysShip` force surface is exactly:

```text
applyWorldForce(force, positionInWorld)
applyWorldTorque(torqueInWorld)
applyModelForce(forceInModel, positionInModel)
applyModelTorque(torqueInModel)
applyWorldForceToModelPos(forceInWorld, positionInModel)
applyBodyForce(forceInBody, offsetInBody)
applyBodyTorque(torqueInBody)
applyWorldForceToBodyPos(forceInWorld, offsetInBody)
```

There is no public force-space enum. `WORLD`, `MODEL`, and `BODY` are encoded in
method names. The compile probe proves signatures, not units, cadence, force
accumulation, wake behavior, or torque semantics.

### Beta or experimental adapter-only inputs

| Surface | Owning module | Classification | Rule |
|---|---|---|---|
| `Ship.kinematics`, `BodyKinematics`, Core builders | VS Core API | `@VsBeta` | Adapter-only; explicit narrow Kotlin opt-in |
| `VsApi` kinematics/transform factories | VS Fabric facade + VS Core API | `@VsBeta` | Adapter-only; explicit narrow Kotlin opt-in |
| `ShipPhysicsListener` | VS Core API | Listener type stable; `PhysLevel` parameter `@VsBeta` | Physics-thread adapter only; immutable/versioned handoff to game thread |
| attachment registration and attachment holder methods | VS Fabric facade + VS Core API | `@VsBeta` | Cannot define stable Voidcraft identity/persistence by itself |
| server `ShipLoadEvent`; client load/unload events | VS Fabric facade + VS Core API | `@VsBeta` | Do not infer missing server lifecycle events |
| `PhysTickEvent` | VS Fabric facade + VS Core API | `@VsBeta` | Physics thread only; delta semantics require measurement |
| `ServerShip.unsafeSetTransform(BodyTransform)` | VS Core API | JetBrains `@Experimental` | Not an approved teleport contract |
| `PhysShip.centerOfMass`, sleep, liquid overlap, buoyancy/fluid drag | VS Core API | JetBrains `@Experimental` | Issue #11 measurement only |
| connectivity queries/events | VS Fabric facade + VS Core API | beta/experimental depending on symbol | Connectivity components are not ship lifecycle |

`ApiStatus.Experimental` is not a Kotlin `@RequiresOptIn` annotation. The probe
therefore isolates it with narrow `UnstableApiUsage` suppression instead of a
false `@OptIn` claim.

### Unsupported or prohibited assumptions

- There is no public server ship-unload event in the audited release.
- Public `SplitEvent` and `MergeEvent` describe connectivity-graph component
  changes, not ship split/merge identity or lifecycle.
- There is no supported public assembly, disassembly, ship create/delete, or
  semantic teleport API in the audited release.
- `unsafeSetTransform` does not supply a safe teleport transaction.
- Assembly/disassembly code under `org.valkyrienskies.mod.common.assembly` and
  create/delete/teleport implementation APIs are internal.
- A JOML read-only interface prevents mutation through that reference; it does
  not guarantee an immutable snapshot, ownership, or a tick/version stamp.
- No Minecraft `Level`, block entity, inventory, or mutable Voidcraft graph may
  be retained or used from a physics listener.

[Issue #2](https://github.com/CrazyMan28/voidcraft-prime/issues/2) must define
authoritative lifecycle and thread/event semantics without assuming any of the
missing server unload, assembly, disassembly, identity split/merge, or teleport
contracts above. Issue #6 may expose only behavior that a supported adapter can
actually provide or an explicitly owned Voidcraft contract can implement.

Imports with these prefixes are prohibited outside the adapter and are rejected
by the verification boundary check:

```text
org.valkyrienskies.core.internal
org.valkyrienskies.core.impl
org.valkyrienskies.mod.common
org.valkyrienskies.mod.api_impl
```

The presence of published Core artifacts named `internal` and `impl` is a
runtime packaging fact, not permission for gameplay or adapter source to call
their symbols.

> **One recorded exception** ([ADR-0082](0082-capital-hulls-fly-without-valkyrien-skies-aerodynamics.md) Amendment 2
> D6, Issue #338). The VS adapter reads one private field of the pinned drag controller's instances by reflection,
> without naming the class, to keep a disabled controller's block-change queue from growing for the life of a
> capital ship; and `module-rules.txt` carries one `permit-test` for the controller's class, so that a single test
> can build it. The permit applies only to `voidcraft-adapter-vs/src/test`; production source and bytecode naming
> that class fail the architecture gates. The requester confirmed this narrow exception during Issue #390's landing.
> The prohibition above is otherwise unchanged.

### Mapping and language constraint

**Measurement:** Loom remaps the release JAR's JVM descriptors to Mojang names;
`javap` sees `net.minecraft.world.level.Level`, `BlockPos`, and `ChunkPos`.
However, Kotlin metadata in the same release JAR retains intermediary names such
as `net.minecraft.class_1937`. Direct Kotlin calls to Minecraft-typed VS facade
methods consequently fail with a Mojang-type/intermediary-type mismatch.

**Decision:** Keep Minecraft-typed VS facade calls in a small Java adapter. Use
Kotlin for Core contracts only where metadata has no Minecraft-type mismatch.
This preserves official Mojang mappings, matches the tagged upstream source
namespace, and makes the limitation explicit. A later tooling/artifact change
may remove this constraint only after the same compile probes pass without the
Java bridge. Switching to Yarn would not by itself repair metadata that contains
intermediary names and was rejected as unnecessary churn.

The overloaded `ValkyrienSkies.getShipWorld(...)` facade also exposes a client
`Minecraft` overload. The main/dedicated-safe probe uses
`VsApi.getServerShipWorld` directly; the client overload is compiled only in the
client source set.

## Physics backends and native constraints

### Facts from exact published artifacts

The backend selector is not a public adapter API. It is the implementation
enum `org.valkyrienskies.core.impl.api_impl.config.ConfigPhysicsBackendType`,
published in Maven module
`org.valkyrienskies.core:internal:1.1.0+cf208d8b56`; its owning configuration is
`org.valkyrienskies.core.impl.config.PhysicsConfig` in the same module. The
audited enum exposes three backend names:

- `KRUNCH_CLASSIC`;
- `KRUNCH_PHYSX`;
- `KRUNCH_JOLT`.

`KRUNCH_CLASSIC` is the upstream configuration default. That is not evidence of
a canonical, safest, fastest, or most correct backend. Official VS 2.4 material
describes modified PhysX 5.1 as an option, and the 2.4.10 release introduced
Jolt as an option. No primary source names a winner.

The single unclassified Krunch JAR is 14,644,939 bytes with SHA-256
`e137e48eeb18638c08ddfec17e946a42ae1935011ae67d041e9504e6c7f7563a`.
It contains exactly these root native libraries:

| OS/architecture | Packaged file | Packaged by upstream | Voidcraft runtime-qualified |
|---|---|---|---|
| Windows x86-64 | `KrunchJni64.dll` | Yes | No |
| Linux x86-64 | `libKrunchJni64.so` | Yes | Bare JNI load only; no server qualification |
| Linux AArch64 | `libKrunchJniarm64.so` | Yes | No |
| macOS x86-64 | `libKrunchJni64.dylib` | Yes | No |
| macOS ARM64 | `libKrunchJniarm64.dylib` | Yes | No |
| Windows ARM64, 32-bit, musl/other Unix | None | No | Unsupported by this artifact |

Both Linux binaries are glibc-linked and require symbols through `GLIBC_2.17`.
Alpine/musl is not directly supported. The loader needs a writable and
executable extraction location; it tries temporary storage, user home, a
relative `.temp`, then `java.library.path`. Read-only or `noexec` deployments
must be negative-tested.

### Measurements

- Exact VS Fabric JAR: 33,767,879 bytes, SHA-256
  `5854dc163849f010e57a2b01e94c4c67127df07668bfb647735e07bc7e4c45d4`.
- Exact VS sources JAR SHA-256:
  `1e2a03619cefae3f73fc2e68b13fc291aaade0f67915dfca9a8f0999ef3d87e2`.
- Exact VS Gradle module metadata SHA-256:
  `30c5bb5088fab39385dbe03cc0ad43a8ab8e3b25c1710a923245c2f154926132`.
- Exact VS POM SHA-256:
  `86906997923c1897eb004b12ad700e51b4a2fa478b448296637611239af2777c`.
- Exact Core impl JAR SHA-256:
  `10f3b920cfc7f4f016c79d7df7ecc6a54d58d88064ef920f6340299dc3e2afe9`.
- Bare Krunch JNI load passed on Ubuntu 24.04 x86-64, glibc 2.39,
  OpenJDK `17.0.19`. This did not start Minecraft or a dedicated server.
- Simulating unsupported `os.arch=x86` requested an absent native and failed
  extraction/loading as expected.

Published Core behavior catches native-load failure, can install dummy physics,
and exposes `isUsingDummyPhysics()`. VS can remain running and only warn joining
players. Therefore “the process opened a port” is not a physics pass.

### Policy and deferred selection

All three backends remain named candidates. **No canonical Voidcraft backend is
selected by Issue #1.** A backend decision requires Issue #5 deployment smoke
and Issue #11 semantic/performance evidence.

Voidcraft's bootstrap must fail before accepting players when dummy physics is
active, with the attempted backend, OS, architecture, extraction paths, native
error, and exact artifact hashes in diagnostics. Silent degraded physics is not
an acceptable fallback. Each backend test uses a fresh JVM and cloned/backup
world; the `/vs backend` command's config value is not proof of the active
pipeline and is not a production hot-switch guarantee.

Initial qualification targets are:

- Linux x86-64, glibc `>=2.17`, JDK 17 for dedicated server and CI;
- Windows x86-64, JDK 17 for client/development, and dedicated server only if
  Issue #5 explicitly qualifies it;
- Linux AArch64 and both packaged macOS targets only after hardware-backed
  non-dummy server/client evidence.

Issue #5 must test all three engines, both Loader/API matrices, two clients plus
a dedicated server, actual-backend/non-dummy assertions, controlled ship motion,
reconnect, unload/reload, save/restart, split/merge observations, shutdown, and
negative native extraction/corruption/noexec cases. Issue #11 owns force units,
cadence, off-center torque, changing center of mass, sleep/wake, collision/joint
correctness, and comparable performance fixtures.

## Facts, inferences, and consequences

### Primary-source facts

- VS release `2.4.11` is tag `release/2.4.11`, commit
  `9a09dd2609d482948f261a02c8103c1ba44ba5c1`.
- The tag pins Minecraft 1.20.1, Loader 0.17.2, Fabric API
  0.92.6+1.20.1, Core 1.1.0+cf208d8b56, Java/Kotlin target 17,
  Architectury Loom 1.3.355, and Gradle 8.3.
- The stable Maven publication is plain `2.4.11`; commit-suffixed
  `2.4.11+9a09dd2609` is a development publication and is not selected.
- VS documents public API stability excluding `@VsBeta`, experimental, and
  internal APIs.
- VS documents distinct WORLD, MODEL, and BODY coordinate spaces and a physics
  listener thread separate from the Minecraft thread.

### Reproducible measurements

- The final canonical empty-cache `verifyMatrix` completed successfully in
  4m10s; the forced offline `--rerun-tasks` replay completed in 41s. Both executed 14
  tasks. These are build observations, not performance targets.
- Build fixture: Ubuntu 24.04.4 KVM guest, Linux 6.8.0-136, x86-64 Common KVM
  processor, 4 vCPUs, 31 GiB RAM, no swap, glibc 2.39, OpenJDK 17.0.19.
- Fabric Loom 1.10.5 on Gradle 8.12/JDK 17 resolves both curated matrices.
- Both matrices compile stable, beta, experimental, main, and client probes.
- Strict locks select each matrix's intended Loader/API versions and the same
  exact VS/Core versions.
- Corrected exclusions remove all observed Create/Flywheel/UI/compat roots.
- Artifact manifests record original and Loom-remapped hashes; dependency
  reports and insight output are archived by the fresh-cache script.
- The candidate changes Loader/mixin/ASM dependencies and selects external
  MixinExtras 0.5.4 beside VS's nested 0.5.0.

### Inferences

- The conservative matrix has lower compatibility uncertainty because it is the
  tagged VS input, not because an older number is inherently better.
- The candidate is build-compatible but runtime-undetermined.
- A packaged native indicates upstream intent, not support on Voidcraft's
  deployment image or hardware.
- A configuration default indicates upstream behavior, not a backend winner.

### Consequences

- Issue #4 can bootstrap from exact, authenticated inputs instead of repeating
  dependency research.
- Gameplay remains insulated from VS movement/API churn through the Voidcraft
  Ship API and Java VS adapter.
- The project accepts staying on Minecraft 1.20.1 until a separate migration
  issue proves another stable VS line.
- Native/server and force/performance claims remain honestly blocked on Issues
  #5 and #11 rather than being inferred from compilation.

## Rejected options

| Option | Reason rejected |
|---|---|
| Loader 0.19.3 / Fabric API 0.92.11 as baseline | Compiles but was not the VS tag input; runtime nested-library behavior unproven |
| VS `2.4.11+9a09dd2609` or `latest` | Development/dynamic publication instead of the stable release coordinate |
| Minecraft 1.21.1 | No matching stable public VS release was established |
| Yarn `1.20.1+build.10:v2` | Upstream tag uses Mojang mappings; changing namespace does not fix intermediary Kotlin metadata |
| Architectury Loom 1.3.355 / Gradle 8.3 | Upstream multi-loader build input, but unnecessary for Voidcraft's Fabric-only harness; Fabric Loom 1.10.5/Gradle 8.12 passed on JDK 17 |
| Fabric Loom 1.11.x | Requires a Java 21 build JVM, conflicting with the selected Java 17 baseline |
| Copying README exclusions verbatim | Exact Gradle groups differ; the copied form left Create/Flywheel and duplicate classes |
| Selecting Classic because it is default | Default is not correctness/performance evidence |
| Treating successful JNI load or server port as runtime proof | Does not prove active non-dummy physics, clients, saves, or lifecycle |
| Depending on VS internals for missing lifecycle/create APIs | Violates the adapter boundary and has no compatibility guarantee |

## Rollback and upgrade procedure

Rollback means restoring the committed wrapper, verification metadata,
conservative lockfile, Loader `0.17.2`, Fabric API `0.92.6+1.20.1`, VS `2.4.11`,
Core `1.1.0+cf208d8b56`, Krunch `1.0.0+69647b99c1`, Krunch API
`1.0.0+e0c015f294`, Java 17, and the backed-up/cloned world used before an
upgrade. `KRUNCH_CLASSIC` is only the upstream default and is not declared a
validated rollback engine.

An upgrade is a dedicated issue. It must update the API inventory and hashes,
regenerate/diff locks and verification metadata, repeat fresh-cache and offline
builds, run Issue #5 runtime/lifecycle matrices, run Issue #11 semantic and
performance fixtures when physics changes, test save migration, and document a
world-safe rollback.

## Verification commands

The canonical clean-cache command on the Linux VM is:

```bash
cd /home/ubuntu/minecrtaft_mod/verification/issue-1-dependency-matrix
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 \
  ./scripts/run-fresh-cache-verification.sh linux-x86_64-jdk17
```

The script records the empty Gradle/project cache, executes `verifyMatrix`,
reruns it offline with `--rerun-tasks`, and archives dependency reports,
dependency insight, classpath manifests, hashes, environment, and logs under
`evidence/linux-x86_64-jdk17/`.

The archived [published API/native audit transcript](../../verification/issue-1-dependency-matrix/evidence/published-api-native-audit.md)
records the exact artifact URLs, commands, environment, hashes, native entries,
ABI observations, JNI positive/negative probes, and source/bytecode inspection
used for the API/backend findings. That work ran in a validated temporary
directory on the Linux VM and removed the downloaded copies afterward.

## Review

A read-only independent Codex audit first checked every acceptance criterion and
identified four documentation/evidence blockers; all four were resolved. A
separate read-only Claude Opus container review then returned `NO BLOCKERS` and
an exit status of zero. Its verbatim
[report](../../verification/issue-1-dependency-matrix/evidence/claude-cross-model-review.txt)
and the [finding disposition](../../verification/issue-1-dependency-matrix/evidence/review-disposition.md)
are committed with the build evidence. The final empty-cache/offline run also
validates the two non-blocking hardening changes taken from that review.

## Primary sources

- [VS 2.4.11 release](https://github.com/ValkyrienSkies/Valkyrien-Skies-2/releases/tag/release/2.4.11)
- [VS tagged properties](https://raw.githubusercontent.com/ValkyrienSkies/Valkyrien-Skies-2/9a09dd2609d482948f261a02c8103c1ba44ba5c1/gradle.properties)
- [VS tagged root build](https://raw.githubusercontent.com/ValkyrienSkies/Valkyrien-Skies-2/9a09dd2609d482948f261a02c8103c1ba44ba5c1/build.gradle)
- [VS tagged Fabric metadata](https://raw.githubusercontent.com/ValkyrienSkies/Valkyrien-Skies-2/9a09dd2609d482948f261a02c8103c1ba44ba5c1/fabric/src/main/resources/fabric.mod.json)
- [VS tagged README](https://raw.githubusercontent.com/ValkyrienSkies/Valkyrien-Skies-2/9a09dd2609d482948f261a02c8103c1ba44ba5c1/README.md)
- [VS published Gradle module metadata](https://maven.valkyrienskies.org/org/valkyrienskies/valkyrienskies-120-fabric/2.4.11/valkyrienskies-120-fabric-2.4.11.module)
- [VS Core public API sources](https://maven.valkyrienskies.org/org/valkyrienskies/core/api/1.1.0+cf208d8b56/api-1.1.0+cf208d8b56-sources.jar)
- [VS Core internal sources used only for audit](https://maven.valkyrienskies.org/org/valkyrienskies/core/internal/1.1.0+cf208d8b56/internal-1.1.0+cf208d8b56-sources.jar)
- [Krunch module metadata](https://maven.valkyrienskies.org/org/valkyrienskies/physics_api_krunch/1.0.0+69647b99c1/physics_api_krunch-1.0.0+69647b99c1.module)
- [VS 2.4 API/backend notes](https://docs.valkyrienskies.org/what-s-new-in-vs-2-4.html)
- [VS 2.4 migration guide](https://docs.valkyrienskies.org/how-to-migrate-to-vs-2-4.html)
- [VS coordinate spaces](https://docs.valkyrienskies.org/coordinate-spaces.html)
- [VS physics listener guidance](https://docs.valkyrienskies.org/how-to-use-a-physics-tick-attachment.html)
- [Fabric Loader 0.19.3 release](https://github.com/FabricMC/fabric-loader/releases/tag/0.19.3)
- [Fabric API 0.92.11 release](https://github.com/FabricMC/fabric-api/releases/tag/0.92.11%2B1.20.1)
- [Gradle dependency locking](https://docs.gradle.org/8.12/userguide/dependency_locking.html)
- [Gradle dependency verification](https://docs.gradle.org/8.12/userguide/dependency_verification.html)
