# Contributing to Voidcraft Prime

Read [`AGENTS.md`](AGENTS.md) and [`VISION.md`](VISION.md) first. This file covers
only the mechanical part: how to build, run, verify, and update the project.

Every command below is exact. If a command in a pull request description does not
appear here or in a script under `scripts/`, say why.

> **Engine note (2026-12-22).** The build still needs Valkyrien Skies 2.4.11, which
> moves every ship. The owner has approved replacing it with Voidcraft's own ship
> engine. Valkyrien Skies leaves the build only in Phase 8 of that work, so every
> Valkyrien Skies step below still applies.

## Prerequisites

| Requirement | Value | Why |
|---|---|---|
| JDK | **17** | ADR-0001. Fabric Loom 1.10.5 needs a Java 17 build JVM; Loom 1.11+ would need 21. |
| Gradle | none installed | Use the committed wrapper. It pins Gradle 8.12 and verifies the distribution SHA-256. |
| Disk | ~4 GiB free | Minecraft, mappings, Fabric API, and Valkyrien Skies, plus remapped copies. |
| Network | first build only | Later builds resolve from the Gradle cache; every artifact is checksum-verified. |

Nothing else is installed by any script in this repository. If a script needs a
system package, that is a bug in the script.

Point `JAVA_HOME` at a JDK 17 installation:

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64   # adjust to your machine
java -version                                          # must report 17
```

## Build and verify

```bash
./gradlew build
```

That single command is the gate. It compiles every module, runs the unit tests,
and runs all of the checks below that are not marked as outside `build`. CI runs it
too, and then the live runs listed under [Continuous integration](#continuous-integration).

| Command | What it enforces |
|---|---|
| `./gradlew build` | everything below, plus compilation and the mod jar |
| `./gradlew check` | every verification task without producing artifacts |
| `./gradlew test` | unit tests, including `ClientAssetCompletenessTest`: every `voidcraft:` block/item actually registered has a resolvable blockstate/model and lang key, and every `CombatCue` has a registered sound event, `sounds.json` entry, subtitle, and valid mono Ogg files |
| `./gradlew checkFormat` | no CRLF, trailing whitespace, tab indentation, BOM, missing final newline, or code line over 120 columns |
| `./gradlew checkArchitectureSources` | ADR-0002 boundary rules over source (fast, gives `file:line`) |
| `./gradlew checkArchitectureBytecode` | ADR-0002 boundary rules over compiled classes (authoritative) |
| `./gradlew verifySelectedPins` | the resolved graph still matches the ADR-0001 pins |
| `./gradlew verifyClientOnlyPackaging` | the built jar keeps client-only classes off the dedicated server |
| `./gradlew checkLifecycleEvidence` | the committed Issue #5 Valkyrien Skies runtime evidence still satisfies its acceptance criteria |
| `./gradlew checkForceEvidence` | the committed Issue #11 force/torque/backend evidence still satisfies its acceptance criteria |
| `./gradlew writeResolutionManifest` | records server/client classpaths with SHA-256 |
| `./gradlew :voidcraft-build-tools:jacocoTestCoverageVerification` | coverage floor on the build tooling |
| `./gradlew registryTest` | part of `build` (`check` depends on it): the `@Tag("registry")` tests, in a JVM of their own because they reopen Minecraft's built-in registries and run the production `BridgeRegistrations.registerAll()` into them — today `ConsoleBlockEntityRegistrationTest`, which makes every bridge console's block entity exactly as placing the block does (the scenario harness binds consoles without one, which is how a Computer Station no registration could place passed `test`); `./gradlew test` excludes the tag |
| `./gradlew crashLabTest` | *not part of `build`*: the long runs of the crash lab, `@Tag("crashlab")`, in a JVM of their own with a 4 GB heap. A small sample of the same tests runs in `./gradlew test`. `./gradlew crashLabPrint` prints what the ships weigh and stand on ([`docs/crash-lab.md`](docs/crash-lab.md)) |
| `./gradlew capitalScenarioTest` | *not part of `build`*: the `@Tag("capital")` tests, in a JVM of their own with a 4 GB heap — today `SandboxCoscoIntegrationTest`, `FleetCoscoIntegrationTest`, `CoscoSteadyStateTest` and `CoscoTickCostTest` over both capital hulls, the million-block USS Cosco and the 244,000-block USS Tempest streamed, fitted and boarded in-process ([`docs/uss-cosco.md`](docs/uss-cosco.md), [`docs/uss-tempest.md`](docs/uss-tempest.md)); `./gradlew test` excludes the tag |

Reports land under `build/reports/` and `build/subprojects/<module>/reports/`. CI
retains them as artifacts for 14 days.

Never pass `--write-locks`, `--refresh-dependencies`, or
`--write-verification-metadata` in CI or in a routine build. Those flags rewrite
the very state the gates exist to protect. Use them only in the deliberate update
flow below.

## Run the game

```bash
./gradlew runClient                     # development client
./gradlew runServer                     # dedicated server, interactive
```

Automated equivalents, which assert on the result instead of asking you to read
the log:

```bash
scripts/dedicated-server-smoke.sh       # boots headless, stops with a console command, asserts a clean run
scripts/client-smoke.sh                 # launches under Xvfb, asserts startup completed without errors
```

The dedicated-server smoke accepts the Minecraft EULA in its own `run/` directory
and picks a free loopback port, so it does not collide with anything else on the
machine. Both run in CI, the client smoke under Xvfb.

Further runtime smokes exist for claims no unit test can settle.
[`AGENTS.md`](AGENTS.md) describes more of them. Each of those below boots a real
dedicated server for a few minutes and is run by hand rather than on every build:

```bash
scripts/dev-ship-spawn-smoke.sh         # /voidcraftdev ship spawnfixture really assembles a VS ship
scripts/station-binding-smoke.sh        # a console block placed on that ship really binds its station
scripts/helm-flight-smoke.sh            # the rig is rated to fly the hull it is installed on, and a
                                        # maneuver reaches the engine intact on an unpinned body
scripts/block-built-flight-smoke.sh     # a thruster a player placed becomes a commandable actuator
                                        # on the axis its block faces, with no fixture in the path
scripts/block-built-shield-smoke.sh     # a shield emitter a player placed associates with the
                                        # region its position implies, with no fixture in the path
scripts/power-block-flight-smoke.sh     # a power trunk a player placed feeds a placed thruster, and
                                        # a placed breaker opens to isolate the network, closes to re-merge it
```

`block-built-flight-smoke.sh` is the runtime half of
[ADR-0046](docs/decisions/0046-placed-thruster-orientation-and-discovery-refusal.md), and it is
deliberately the one runtime smoke that never installs a fixture — it asserts that it did not,
because a run that quietly installed one would be measuring the fixture rig instead of the
placement path, which is exactly how the placement path stayed absent while every gate was green.
`block-built-shield-smoke.sh` is the same shape for
[ADR-0048](docs/decisions/0048-shield-emitter-block-placement-and-region-association.md)'s shield
emitter block.

`power-block-flight-smoke.sh` is the runtime half of
[ADR-0047](docs/decisions/0047-placed-power-blocks-and-the-reactor-core.md): it builds the power
trunk `docs/dev-commands.md`'s "Building a powered trunk by hand" table describes beside a placed
thruster, and — like its propulsion counterpart — never installs a fixture and asserts that it did
not.

`station-binding-smoke.sh` is the runtime half of
[ADR-0026](docs/decisions/0026-placed-block-ship-ownership.md): it places a
`voidcraft:helm_console` and a `voidcraft:engineering_console` at the ship's own
shipyard coordinates — tens of millions of blocks from where the ship is
rendered — and asserts that `/voidcraftdev inspect station` reports both bound at
their own ship-local cells.

## Prove the gates still bite

```bash
JAVA_HOME=/path/to/jdk-17 scripts/gate-failure-experiments.sh
```

Seeds one defect per gate — bad formatting, a compiler warning, a failing test, a
forbidden import, a `var`-inferred boundary leak, a Ship API port naming a
Valkyrien Skies package, an adapter returning a raw Valkyrien Skies object, an
inward module reaching an adapter module, client-only classes reaching the
server, a corrupted dependency checksum, an unapproved version change,
committed Issue #5 evidence that no longer shows a clean shutdown, committed
Issue #8 evidence whose post-restart ShipKey no longer matches its pre-restart
one, committed Issue #11 evidence whose through-CoM force added yaw, committed
Issue #25 evidence whose refused fire attempt was edited to accepted, and a
`voidcraft:` block missing its blockstate (Issue #126) — and requires each gate
to fail for the right reason. Twenty experiments, plus live ones that boot real
servers when `VOIDCRAFT_LIVE_GATE_EXPERIMENTS=1` is set; the Ship API ones
were added by Issue #6 and are described in
[`verification/issue-6-ship-api/README.md`](verification/issue-6-ship-api/README.md),
the identity persistence one was added by Issue #8 and is described in
[`verification/issue-8-ship-identity/README.md`](verification/issue-8-ship-identity/README.md),
the force-evidence one was added by Issue #11 and is described in
[`verification/issue-11-force-backends/README.md`](verification/issue-11-force-backends/README.md),
and the client asset-completeness one was added by Issue #126 and asserts
`ClientAssetCompletenessTest` (`./gradlew test`) fails when a registered
block's blockstate goes missing. Issue #168 extends that gate to sounds: it fails
when a `CombatCue`'s sample or `sounds.json` entry goes missing.
It works on a throwaway copy of the tree, so your working directory is
never modified. Run it after changing a gate.

## Re-run the Valkyrien Skies runtime matrix

Issue #5's evidence — two clients plus a dedicated server, every physics
backend, both Loader/Fabric-API matrices, and the negative native cases — is
committed under `verification/issue-5-vs-lifecycle/evidence/` and re-judged by
`./gradlew checkLifecycleEvidence` on every build. Producing it again takes
about an hour, a display, and a JDK 17:

```bash
cd verification/issue-5-vs-lifecycle
JAVA_HOME=/path/to/jdk-17 scripts/run-issue5-matrix.sh
```

That harness is a separate Gradle build with its own lockfiles and verification
metadata, because it resolves both Loader/Fabric-API matrices and the root build
is pinned to one of them. See its
[`README.md`](verification/issue-5-vs-lifecycle/README.md).

## Re-run the force, torque, and backend matrix

Issue #11's evidence — wrenches through `ShipPhysicsPort` on a dedicated server
with two clients, every physics backend — is committed under
`verification/issue-11-force-backends/evidence/` and re-judged by
`./gradlew checkForceEvidence` on every build. Producing it again takes a
display, two Minecraft clients, and about ten minutes per backend:

```bash
cd verification/issue-11-force-backends
JAVA_HOME=/path/to/jdk-17 bash scripts/run-force-matrix.sh
```

See its [`README.md`](verification/issue-11-force-backends/README.md) and
[ADR-0011](docs/decisions/0011-force-torque-cadence-and-backend-policy.md).

## Import into an IDE

**IntelliJ IDEA**: *Open* the repository root and let it import the Gradle build.
Set the Gradle JVM to JDK 17 (*Settings → Build Tools → Gradle*). Run
configurations for `runClient` and `runServer` are generated by Loom; use
`./gradlew ideaSyncTask` if Loom assets look stale.

**VS Code / Eclipse**: `./gradlew eclipse` then import as an existing Gradle
project, with the project JDK set to 17.

Do not commit IDE files. `.gitignore` already excludes them.

## Module layout

ADR-0002 Decision D1 approves fourteen modules. Each has a directory under
`modules/` named exactly for its module id, and a `README.md` stating what it
owns and what it may depend on. The authoritative, machine-readable form is
[`verification/issue-2-architecture/rules/module-rules.txt`](verification/issue-2-architecture/rules/module-rules.txt);
both architecture gates read that file.

The eight inward modules — `model`, `contract`, `domain`, `application`,
`persistence`, `replication`, `diagnostics`, `adapter-fake` — are ordinary Java
subprojects with no Minecraft on their classpath. Their approved dependency edges
are their Gradle `api` dependencies, so the compiler rejects a forbidden edge
before any checker runs, and they are unit-testable without a game runtime.

The six platform modules — `adapter-vs`, `adapter-vs-client`, `adapter-fabric`,
`adapter-fabric-client`, `client`, `bootstrap` — are source roots of the single
Fabric Loom project at the repository root, because one Loom project produces one
remapped mod jar and six would produce six. Server-side modules are in the `main`
source set and client-side modules in the `client` source set, so Loom keeps
client-only classes off the dedicated server. Their boundaries are enforced by the
architecture gates rather than by the classpath; that split is deliberate and
ADR-0002 anticipated it when it made the rule engine authoritative.

Adding a module means editing `module-rules.txt`, `settings.gradle` or the root
source sets, and creating `modules/<id>/`. The CI job `repository-integrity` fails
if the directories on disk and the declared module set ever disagree.

### Where client asset files live

Every Minecraft client resource file for `voidcraft:` content — blockstates,
block and item models, textures, and `lang/en_us.json` — lives under
`modules/voidcraft-client/src/main/resources/assets/voidcraft/`, regardless of
which module actually registers the corresponding block or item in code. Issue
#19's console blocks are registered from `voidcraft-adapter-fabric` and Issue
#33/#126's repair blocks and items are too, yet both sets of assets live in
`voidcraft-client`. This is deliberate, not an accident of where Issue #19
happened to start: `voidcraft-client` is the one module ADR-0002 D1 keeps off
the dedicated server's classpath (`server-type-forbidden`), so putting every
client resource there — rather than splitting them across whichever module
registered the content — keeps "client assets are client-only" a property of
one directory instead of something every future content issue has to
re-derive. `ClientAssetCompletenessTest` (see the command table above) enforces
that every registered `voidcraft:` id actually has its assets there.

**That check enumerates ids via `RepairIds`/`BridgeIds` and `RepairRegistrations`/
`BridgeRegistrations` by name, not by scanning the live block/item registries.**
A future issue that adds a new registered-content class pair (a new `*Ids`/
`*Registrations` class, not just new constants on an existing one) must add it
to `ClientAssetCompletenessTest`'s `ID_CLASSES`/`REGISTRATION_CLASSES` arrays or
its ids are silently excluded from the gate — a false-green result rather than
a caught defect. See that class's javadoc for why it can't bootstrap the real
registries instead.

**Sounds follow the same convention** (Issue #168): `assets/voidcraft/sounds.json`
and the `.ogg` files under `assets/voidcraft/sounds/` live in `voidcraft-client`
too. Sound events are enumerated from the `CombatCue` enum rather than by class
name, so a new cue needs only its enum member, its `sounds.json` entry, its
subtitle lang key, and its files — the gate then demands each. The samples are
generated by `scripts/render-combat-sounds.py` (needs `pip install numpy soundfile` and an ffmpeg with
libvorbis; not part of `./gradlew build`); see
[`docs/combat-audio.md`](docs/combat-audio.md) for the cue table, the budgets,
and the checklist for adding a cue.

## Changing dependencies

Dependency upgrades are their own issue (ADR-0001 upgrade policy). No agent may
silently change a pin while implementing an unrelated feature. When an approved
issue does change one:

```bash
# 1. Edit the pin in gradle.properties.
# 2. Regenerate lock state and checksums together.
./gradlew build writeResolutionManifest resolveAllConfigurations \
    --write-locks --write-verification-metadata sha256

# 3. Re-apply the trust exceptions for locally generated archives if the
#    Minecraft split-jar hash changed, then confirm a clean run:
./gradlew clean build
```

`resolveAllConfigurations` exists because a module with no sources never resolves
its classpath, so without it `--write-locks` would leave that module unlocked and
the first commit adding a source file would fail strict locking in CI instead of
on your machine.

`gradle/verification-metadata.xml` trusts four locally generated artifact
patterns: Loom's `loom:mappings`, the selected
`loom_mappings_1_20_1_layered_hash_2198_v2.*` remapped mods, and the two split
Minecraft archives. Those are produced on your machine from checksum-verified
inputs and their ZIP metadata is not byte-reproducible. Minecraft itself is
downloaded and hash-checked by Loom against Mojang's published manifest rather
than through Gradle's dependency verification, which is the same posture ADR-0001
accepted.

## Troubleshooting

| Symptom | Cause and fix |
|---|---|
| `./gradlew: cannot execute: required file not found` | The wrapper has CRLF line endings. `.gitattributes` forces LF; re-clone, or run `sed -i 's/\r$//' gradlew`. |
| `Locking strict mode: Configuration ':x' is locked but does not have lock state` | A configuration resolved that was never locked. Run the update flow above; do not delete the lockfile. |
| `Dependency verification failed` | An artifact's checksum changed. Treat it as a supply-chain event first: confirm the version is the approved one before regenerating anything. |
| `Dependency verification failed` for `lwjgl-*-natives-windows*.jar` or `natives-macos*` on `runClient` | The pins were first written on Linux, so only the Linux natives were listed. The Windows (x64, x86, arm64) and macOS (x64, arm64) natives for LWJGL 3.3.1 are now pinned by hand. Each jar's SHA-1 was checked against Minecraft 1.20.1's own version manifest and against Maven Central before its SHA-256 was recorded. If another platform's native fails, add it the same way. Do not regenerate the file. |
| `Loom 1.11 requires Java 21` or a toolchain error | You are on the wrong JDK. Loom 1.10.5 needs a Java 17 build JVM. |
| `FAILED TO BIND TO PORT` from `runServer` | Something already holds 25565. The smoke script picks a free port; for a manual run, set `server-port` in `run/server.properties`. |
| Architecture check reports `PACKAGE_OUTSIDE_MODULE` | The file's declared package does not match the module directory it lives in. Move the file or fix the package. |
| Architecture bytecode check fails but the source check passes | Working as designed — the reference exists only after compilation, for example a type inferred through `var`. Read `build/reports/architecture/bytecode-boundary.txt`. |
| `Found existing cache lock file ... rebuilding loom cache` | A previous Gradle run was killed. Harmless; Loom rebuilds it. |

## Continuous integration

`.github/workflows/ci.yml` runs on pull requests and by hand, not on pushes. It runs
repository integrity, the full build, and the dedicated-server smoke on the
self-hosted pool. Internal pull requests and an authorized manual workflow dispatch
then run, in sequence, the client smoke and real-client hull evidence, Issue #267's
live two-ship TNT shield-boundary acceptance, the live collision diagnostics, and the
protected-jar checks. The TNT run retains its server, client, visual, and accounting
evidence as `issue-267-shield-boundary-tnt`.

Fork pull requests do not run on this pool, no job uses a repository secret, and
every job wipes its workspace and its job-local Gradle home before and after
running. See [`docs/RUNNERS.md`](docs/RUNNERS.md) for the isolation model and its
limits.

## Licensing

Voidcraft Prime is free to play, closed source and all rights reserved under the
root [`LICENSE`](LICENSE); see
[`docs/decisions/0128-licence-distribution-and-release-channels.md`](docs/decisions/0128-licence-distribution-and-release-channels.md).
Only the owner and the project's development team and agents may contribute, and
their contributions are licensed to the owner under those terms. A contribution
from anyone else must not be merged without a new decision. Do not add a
dependency whose licence would constrain these terms without raising it in an
issue first, and never bundle (`include`) Valkyrien Skies.
