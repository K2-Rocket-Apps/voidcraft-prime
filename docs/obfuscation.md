# Obfuscation of the distributed jar

Issue [#702](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/702),
[ADR-0162](decisions/0162-rename-only-obfuscation-of-the-distributed-jar.md). The research and its reasoning are in
[`VOIDCRAFT_PRIME_OBFUSCATION_PLAN.md`](../VOIDCRAFT_PRIME_OBFUSCATION_PLAN.md).

The protected jar is the production jar with Voidcraft's own classes, methods and fields renamed by ProGuard. Nothing
is shrunk, optimised or encrypted. The development build is unchanged: `./gradlew build` never runs ProGuard.

## Files

| File | What it is |
|---|---|
| `obfuscation/voidcraft.pro` | Hand-reviewed posture: rename only, kept attributes, the package prefix, enum and backstop rules |
| `obfuscation/compatibility-inventory.pro` | **Generated** list of every class kept by name, with the reason per section |
| `modules/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/obfuscation/ObfuscationInventory.java` | Writes the inventory by reading the code |
| `.../ObfuscationInventoryTest.java` | Part of `./gradlew build`: fails when the committed inventory is stale, when the generator finds something it cannot account for, or when the posture loses a required rule or gains a forbidden one |

## Building and checking the protected jar

```bash
./gradlew protectedJar        # build/libs/voidcraft-prime-<version>-protected.jar and build/obfuscation/mapping.txt
./gradlew verifyProtectedJar  # protectedJar, the checker's own tests, then scripts/protected-jar-check.py
```

Neither is part of `build`, `check` or `assemble`. With them added, `./gradlew build --dry-run` lists the same 160
tasks as before, `assemble` the same 67 and `check` the same 128. The development jar is entry-for-entry identical
apart from `fabric.mod.json`'s random build number.

What `protectedJar` does:

1. **`remapJar`** builds the production jar, as always. ProGuard's input is that jar, in Minecraft's intermediary
   names, never the development classes.
2. **`extractNestedLibraryJars`** unpacks the jars nested in the mod dependencies (Fabric's jar-in-jar,
   `META-INF/jars/`). Fabric Loader puts their classes on the runtime classpath, so ProGuard needs them as library
   classes.
3. **`widenMinecraftJars`** copies Loom's intermediary Minecraft jars and applies every access widener the mod
   dependencies declare (34, from Fabric API and Valkyrien Skies, on 272 classes). It uses Fabric's own
   `access-widener` library, as Fabric Loader does at run time. Voidcraft calls members that are private in the
   unwidened jar, such as `CreativeModeTabs`' keys, `MenuScreens.register` and `RenderType.create`. ProGuard
   resolves only members it sees as accessible, so without this step it reports them unresolved.
   `build/obfuscation/widened-minecraft/applied-access-wideners.txt` lists what was applied.
4. **`protectedJar`** writes `build/obfuscation/proguard-task.pro` (the jars and outputs for this run) and runs
   ProGuard 7.10.0 from the locked `proguard` configuration, with `obfuscation/voidcraft.pro` and the inventory
   included. Its library path, in order:
   - the toolchain's `jmods`;
   - the widened Minecraft;
   - `minecraftClientLibraries`;
   - `loaderLibraries` (Mixin, MixinExtras, ASM);
   - `modCompileClasspath` (the original, intermediary-named mod jars);
   - the nested jars.

   ProGuard keeps the first copy of a duplicated library class, so Minecraft's own libraries come before a mod's
   older copy (fastutil 8.5.9 before 8.2.1), as at run time.
5. **The manifest's client entry list is rewritten.** Loom writes `Fabric-Loom-Client-Only-Entries`: every client
   source-set entry by path, which Loom's `JarSplitter` reads when another project depends on the jar. Fabric
   Loader never reads it. ProGuard renames those classes but cannot edit the list, which would then name 1,304
   original classes that no longer exist in the jar. `protectedJar` rewrites the list through the mapping after
   ProGuard runs. Stage 3's decompilation found this leak.

ProGuard reports **no warnings** on this library path. Its notes are duplicate library classes only. A warning fails
the task: nothing suppresses one.

Outputs, all under the ignored `build/` directory:

| File | What it is | Where it may go |
|---|---|---|
| `build/libs/<name>-protected.jar` | The protected jar | Wherever the jar may go |
| `build/obfuscation/mapping.txt` | Original ↔ renamed names, with line ranges | **Private.** Never committed, never on a player-facing download (ADR-0162 D4) |
| `build/obfuscation/seeds.txt` | Every class and member kept by a rule | Private, for review |
| `build/obfuscation/configuration.txt` | The whole configuration ProGuard ran with | Private, for review |
| `build/reports/obfuscation/protected-jar-check.txt` | The checker's PASS/FAIL report and the jar's SHA-256 | Evidence |

Two builds of the same commit produce protected jars that differ only in `fabric.mod.json`'s random build number,
and byte-identical mappings.

### What `verifyProtectedJar` decides

`scripts/protected-jar-check.py` compares the protected jar with its input, using the mapping and the inventory, and
prints PASS or FAIL for each check:

- the same resources, byte for byte, and the same classes, each the renaming of one input class (the manifest
  is the input's, with its client entry list rewritten through the mapping);
- no resource names a renamed class;
- every `-keep` class keeps its name and every member name;
- every `-keepclassmembernames` record keeps its member names;
- every `-keepnames` class keeps its name;
- at least 85% of Voidcraft's classes and 60% of the methods in the mapping are renamed;
- every class stays under `dev.voidcraft`;
- no local variable or parameter tables remain, and line numbers are kept;
- `SourceFile` reads `SourceFile`;
- `Record`, `PermittedSubclasses`, `NestHost`, `NestMembers` and `Signature` are kept wherever the input had them;
- no `.java` file or mapping is in the jar.

Its seeded-defect tests (`./gradlew testProtectedJarCheck`) build small jars with `javac` and show that each of
these failures is caught. On 2026-11-15 the real jar passed 25 of 25 checks:

- 5,072 of 5,365 classes renamed (94.5%);
- 33,151 of 42,250 methods renamed (78.5%);
- 217 classes kept whole, 73 records kept their member names, and 50 classes kept their names;
- `Record` kept on 1,973 classes and `PermittedSubclasses` on 54.

Passing this check does **not** show that the mod runs. That is the next section.

## Running the protected jar

`scripts/protected-jar-live.py` runs the protected jar the way a player or operator runs a jar, never through
`./gradlew runServer` or `runClient` (which run this checkout's development classes). Servers are packaged by
`scripts/package-dedicated-server.sh` with exactly the jar named (Fabric's server launcher, the pinned Fabric API
and Valkyrien Skies, `java -jar`). Clients are Loom's own production client run (`./gradlew runProductionClient`:
the real game jar, Knot and intermediary mappings, a mods directory of exactly the jars given) under Xvfb. Every
phase runs the unprotected jar of the same build beside the protected one, so a difference only obfuscation could
cause is visible.

```bash
./gradlew verifyProtectedJar                        # build the protected jar and mapping first
python3 scripts/protected-jar-live.py               # all phases
python3 scripts/protected-jar-live.py --phases server,persistence
```

| Phase | What it runs | What it decides |
|---|---|---|
| `server` | A packaged dedicated server of each jar, developer commands on: a VS fixture plate assembled and fitted, then power, reactor, shield, propulsion and flight inspected, flown forward, and hit on its shield | The network forms and generates, the reactor runs, all six shield faces report, propulsion allocates, the physics thread applies a frame, the hull moves under thrust (>120 m/s), the shield resolves and records the hit and a face's charge drops, and nothing in `dev.voidcraft` fails to link |
| `multiplayer` | Three pairings — protected server + protected client, unprotected server + protected client, unprotected server + unprotected client — each joining and fighting `scenario dogfight` to its outcome, with Mixin's class export on | Each client joins over TCP, the scenario reaches `COMPLETED`, the client draws the scene, no packet or connection failure; and the protected jar's mixins were applied to **exactly** the targets the unprotected jar's were |
| `renderers` | The protected client with Sodium, and with Sodium and Iris (shaders off), joining the protected server and seeing a ship spawned | Sodium (and Iris) load and the world and ship draw, with no crash, mixin or linkage error |
| `persistence` | `verification/protected-jar/CrewFixtureCheck.java` on the V1, V2 and V3 crew fixtures, then `retraceProtected` | The protected jar decodes each pre-obfuscation fixture to the same value (including `HelmIntent.handling`), both jars write the same bytes, and ReTrace turns a protected stack trace back into the unprotected jar's classes, methods, files and lines |
| `decompile` | Vineflower (the version Loom pins) on the protected jar | Every top-level class decompiles, most have renamed short names, and the renamed class names are gone from the source |
| `perf` | The USS Tempest spawned on a packaged server of each jar; `space stats` whole-tick percentiles | Three windows read, and the protected jar's p50 whole tick within 25% of the unprotected jar's on the same hull and host |

Sodium 0.5.13 and Iris 1.7.6 for 1.20.1 are downloaded from Modrinth into `build/protected-live/` and checked
against SHA-512 values pinned in the script; a mismatch refuses the download. The two crew fixtures the repository
freezes (V1, V2) are reused; the V3 fixture is written once by the **unprotected** writer from the V2 fixture
(`CrewFixtureCheck write-v3`) and committed under `verification/protected-jar/fixtures/`.

Evidence is written under `build/reports/protected-jar/`. The mapping never leaves `build/obfuscation/`.

### The 2026-11-15 run (this container, 4 vCPU, software rendering)

- **server**: both jars passed every assertion. The hull reached about 136 m/s under thrust; the shield hit
  classified `DORSAL` and dropped that face's charge. The only differences between the two runs' command replies are
  physics values that vary run to run, and `ModelPoint` printing as its renamed short name in the protected run.
- **multiplayer**: all three pairings reached `COMPLETED` with no packet, crash, mixin or linkage error. The
  protected jar's mixins were applied to exactly the unprotected jar's targets: 31 server pairs (25 mixins) and 78
  client pairs (66 mixins), with no mixin applied in one run and not the other. 70 of the 72 mixins were exercised;
  the two that were not (`ExplosionAccessor`, `ExplosionFinalizeMixin`) have targets nothing in a dogfight loads.
- **renderers**: 28 of 28. The protected client loaded Sodium, and Sodium with Iris, joined the protected server,
  and drew the world and a spawned ship, with no crash, mixin or linkage error — the same as the unprotected client.
- **persistence**: 21 of 21, including `HelmIntent.handling` on the schema-1 and schema-2 fixtures, and a ReTrace
  that reproduced the unprotected jar's eight-frame stack trace exactly.
- **decompile**: Vineflower produced 3,000 sources for 3,000 top-level classes; 2,810 have renamed short names;
  of 400 sampled renamed class names, 2 still appear as text (inside a kept class's string literal, by design).
- **perf**: the USS Tempest (243,709 blocks) was built and stood on a packaged server of each jar, with the Minecraft
  watchdog off for the build (as the reference capital-measurement scripts set it). With the hull standing, the
  median p50 whole tick was 12.50 ms unprotected and 11.82 ms protected — the protected jar is within noise, well
  inside the 25% bound. This is a 4 vCPU, software-rendering container, **not** the R710 the real capital numbers
  are taken on.

## When the inventory test fails

Run `./gradlew writeObfuscationInventory`, read the diff of `obfuscation/compatibility-inventory.pro`, and commit it
with the change that caused it. The diff is the review: a class that appears there keeps its name in the protected
jar.

The test also fails, with a message naming the class, when:

- a class carries `@Mixin` but no mixin config lists it, or a mixin config is on disk but not in `fabric.mod.json`;
- a mixin extends a Voidcraft class (not handled);
- `RecordCodec`'s crew graph reaches a type that is not a record, sealed type or enum;
- `RecordJson`'s walk reaches an `Object`, a type variable, or an open interface or abstract class. Its runtime
  records cannot be listed, so follow it by hand and add it to `RECORD_JSON_OPEN_TYPES` with the reason;
- a public `SeatProjections` accessor or a `ReadTools` constructor function hands over a type not in
  `RECORD_JSON_ROOTS`, or `RecordJson.render` is called from anywhere but `ReadTools`.

## What is kept, and why

Counts are from the inventory as generated on 2026-11-15.

| # | Surface | Rule | Count | Why |
|---|---|---|---|---|
| 1 | Fabric entrypoints | `-keep … { *; }` | 2 | `fabric.mod.json` names `VoidcraftBootstrap` and `VoidcraftClientBootstrap`; Loader loads them by name |
| 2 | Mixin classes | `-keep … { *; }` | 72 in 8 configs | Mixin loads each by `package` + simple name from its config, and Loom's refmap is keyed by the mixin's name. Keeping them means no resource is rewritten. No config declares a `plugin` or a hand-written `refmap` |
| 3 | Interfaces mixins implement | `-keep … { *; }` | 2 | `VsPlayerContinuity.Link` (on VS's `MinecraftPlayer`) and `AppearanceRegion` are copied onto classes ProGuard never sees implementing them, so their method names must match the mixin's |
| 4 | `RecordCodec` crew graph | `-keep … { *; }` | 141 | Crew files (`<world>/voidcraft/crew/`) store sealed variants by `getSimpleName()`, rebuild records by component order through the canonical constructor, and read crew schemas 1 and 2 by matching the component named `handling` on `HelmIntent` |
| 5 | Records `RecordJson` renders | `-keepclassmembernames` | 73 | Lumen's read tools send records as JSON whose keys are the component names. A renamed class is fine; a renamed component is a different key for the model |
| 6 | Screens and container menus | `-keepnames` | 50 | The Bug Recorder writes their simple names into a recording, and replay waits for a screen of that name |
| – | `dev.voidcraft` package name | `-keeppackagenames` | – | `BugRecorderLogTap.rootPackage()` takes its own package's first two names to decide which screens and loggers are Voidcraft's |
| – | Enums | `values()`, `valueOf` | all | `Class.getEnumConstants()` and `Enum.valueOf` call `values()` by name. Constant names come from `name()`, which renaming does not change |

### Attributes

Kept: `Record`, `PermittedSubclasses`, `Signature`, `*Annotation*`, `InnerClasses`, `EnclosingMethod`, `NestHost`,
`NestMembers`, `Exceptions`, `SourceFile` (its value renamed to `SourceFile`) and `LineNumberTable`. Dropped:
`LocalVariableTable`, `LocalVariableTypeTable` and `MethodParameters`. Stack traces keep line numbers. The private
mapping turns the renamed class and method names back.

## The audit behind the inventory

Every reflective or name-reading call site in `modules/*/src/main/java`, checked on 2026-11-15 against `develop` at
`b5827fef`.

| Site | Reads | Verdict |
|---|---|---|
| `persistence/crew/RecordCodec` | record components, canonical constructors, `getPermittedSubclasses`, `getSimpleName`, `getEnumConstants`, component name `handling` | Name-sensitive: section 4 |
| `persistence/match/MatchRecordCodec`, `MatchRecordStore` | hand-built JSON with literal keys; `getSimpleName` of an exception in a message | Not name-sensitive. The plan said match records used `RecordCodec`; they do not |
| `bootstrap/computer/RecordJson` | record component names as JSON keys | Name-sensitive: section 5 |
| `adapter/fabric/bugreport/BugRecorderLogTap.rootPackage`, `adapter/fabric/client/bugreport/BugRecorderClient` (`voidcraftScreen`, `name`, `menuId`), `BugReplayRunner` | own package name; screen and menu class names, matched on replay | Name-sensitive: section 6 and the package prefix |
| `contract/automation/AutomationCodec`, `adapter/fabric/atmosphere/DecompressionStatePacket`, `adapter/fabric/bridge/BridgeReadoutPacket`, `client/lumen/settings/LumenSettingsStore` | `Enum.valueOf`, `getEnumConstants` | Covered by the enum rule |
| `adapter/vs-client/defense/VsShipHide` | `Class.forName` of Sodium's renderer and a Valkyrien Skies-added method, by literal name | External names: unaffected. A string-encryption pass would break it |
| `adapter/fabric-client/space/SpaceVisualSettings` | `Class.forName` of Iris's API by literal name | External: unaffected |
| `adapter/fabric-client/transporter/RenderTypeTextures` | Minecraft classes and members by the names Fabric's mapping resolver gives | External: unaffected |
| `adapter/vs/VsDisabledDragQueue` | fields of a Valkyrien Skies class, by shape | External: unaffected |
| `bootstrap/scenario/BastionHull`, `bootstrap/space/VesselTemplateFiles`, `SpaceContentFiles` | `getResourceAsStream` | All paths are absolute (`/voidcraft/...`, `/data/...`), so a renamed package cannot move them |
| Every other `getName()` / `getSimpleName()` / `getTypeName()` use, all in messages, logs or exceptions (`ScenarioRun`, `ActivationManager`, the `*ExtensionCodec` refusals, Lumen voice errors, and others) | class names in text | Messages only. They name renamed classes in a protected build; the mapping reads them |
| Six `getLogger(X.class)` loggers | class name as logger name | Stay under `dev.voidcraft.` because of the package prefix, so the Bug Recorder still treats them as Voidcraft's |

Not present anywhere in the main sources: Java serialization, `ServiceLoader`, dynamic proxies, `MethodHandles`
lookups by name, native methods, Log4j plugins, access wideners, and `META-INF/services`. The only resources that
name a Voidcraft class are `fabric.mod.json` (the entrypoints) and the mixin configs, and both name kept classes.

Networking is not on the list: every channel is a `ResourceLocation` string and every payload is written field by
field. Registries, block states, models, sounds and language keys are keyed by `voidcraft:` strings.

## What stays readable

Everything above that is kept, every string literal (commands, registry ids, log and chat text), and the structure of
every method. See ADR-0162's Consequences and the plan's section 11.

## Releasing it

How the protected jar reaches CI and a release, and the still-disabled procedure for serving it to players, is in
[`docs/obfuscation-release.md`](obfuscation-release.md). The short version: CI checks it on every pull request; a
manual Release run produces it and archives its mapping privately; the website keeps serving the unprotected jar to
players until ADR-0162 D6 is approved.
