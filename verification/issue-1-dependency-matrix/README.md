# Issue #1 dependency and API verification

This isolated Gradle build is executable evidence for
[`CrazyMan28/voidcraft-prime#1`](https://github.com/CrazyMan28/voidcraft-prime/issues/1).
It is not the gameplay-mod bootstrap from Issue #4.

The two subprojects resolve and compile the same Minecraft, mappings, VS, and
VS Core pins while varying only Fabric Loader and Fabric API:

| Profile | Fabric Loader | Fabric API | Disposition |
|---|---:|---:|---|
| `conservative` | `0.17.2` | `0.92.6+1.20.1` | Selected baseline |
| `candidate` | `0.19.3` | `0.92.11+1.20.1` | Build-compatible, rejected for adoption until Issue #5 runtime smoke |

Both profiles use Minecraft `1.20.1`, Java `17`, Mojang official mappings,
Fabric Loom `1.10.5`, Gradle `8.12`, VS Fabric `2.4.11`, and VS Core
`1.1.0+cf208d8b56`.

## What the probe enforces

- strict per-profile dependency locks and SHA-256 dependency verification;
- exact selected Loader, Fabric API, VS, and VS Core versions;
- absence of Create, Flywheel, Registrate, Ponder, Porting-Lib, ModMenu,
  Forge Config Screens, and TeamReborn Energy compatibility roots;
- separate main/dedicated-safe and client compile/classpath resolution;
- compilation of the stable public transform, lookup, rigid-body, inertia,
  velocity, and all eight force/torque methods;
- explicit, narrow use of beta and experimental symbols at the adapter boundary;
- rejection of imports from VS Core implementation/internal packages and the
  VS mod's common/implementation packages.

Downloaded artifacts and metadata are checksum-enforced. Trust exceptions are
limited to Loom's named local `loom:mappings` artifact, the exact selected
`loom_mappings_1_20_1_layered_hash_2198_v2.*` prefix, and four exact
matrix-specific split-Minecraft virtual coordinates. ZIP timestamps make those
generated archives' raw bytes differ between empty caches; the downloaded
`com.mojang:minecraft:1.20.1` inputs remain verified. Classpath manifests record
both raw SHA-256 and a normalized SHA-256 over sorted archive entry names and
contents.

The Java facade probe is intentional. Loom correctly remaps the VS release
JAR's JVM descriptors to Mojang names, but its Kotlin metadata retains
intermediary Minecraft class names. Direct Kotlin calls to Minecraft-typed VS
facade methods therefore fail type checking under Mojang mappings. Voidcraft's
VS adapter must keep those calls in Java unless a later verified artifact or
tooling change fixes metadata remapping. Core APIs without Minecraft types are
still probed in Kotlin so `@VsBeta`, `@GameTickOnly`, and `@PhysTickOnly`
contracts remain compiler-visible.

## Reproduce from an empty cache

On a Linux x86-64 glibc host with JDK 17 installed:

```bash
cd verification/issue-1-dependency-matrix
JAVA_HOME=/path/to/jdk-17 ./scripts/run-fresh-cache-verification.sh
```

The script creates empty temporary Gradle and project caches, verifies both
profiles, repeats the build offline with tasks rerun, archives Gradle dependency
and dependency-insight reports plus artifact hashes, and deletes only its
validated `mktemp` directory. It does not install system packages.

For a quick locked/checksummed replay using an existing cache:

```bash
JAVA_HOME=/path/to/jdk-17 ./gradlew verifyMatrix --no-daemon --console=plain
```

## Archived evidence

[`evidence/linux-x86_64-jdk17`](evidence/linux-x86_64-jdk17) contains the
empty-cache and forced-offline build logs, the exact host/JDK fixture,
per-profile dependency and dependency-insight reports, server/client/mod
classpath manifests, raw and normalized archive hashes, and SHA-256 values for
every verification input. The separate
[`published-api-native-audit.md`](evidence/published-api-native-audit.md)
records exact published-artifact URLs, commands, outputs, ABI inspection, and
positive/negative JNI probes. The cross-model review is archived alongside
those files after all blocking findings are resolved.

See [ADR-0001](../../docs/decisions/0001-toolchain-vs-physics-baseline.md)
for decisions, rejected options, API stability, native constraints, and the
exact boundary between Issue #1 evidence and Issues #5/#11 runtime work.
