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
