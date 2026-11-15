# Voidcraft Prime — Bytecode Obfuscation Plan for the Public Alpha

**Status:** Research and planning only; reviewed and corrected on 2026-11-15. **No obfuscation
has been implemented.** This revision changes this Markdown plan only. Build scripts, workflows,
source code, artifacts, and runtime behavior remain unchanged. The sample ProGuard rules below
remain illustrative and require implementation-time audits.

**Scope:** How to make the *distributed* Voidcraft Prime mod JAR meaningfully harder to decompile
into understandable Java, while keeping every Minecraft/Fabric/Valkyrien Skies feature working, not
destabilising multiplayer, and not touching the normal development build or the existing quality
gates.

**Author's note on honesty (per `AGENTS.md`):** throughout, findings I actually verified against the
repository are marked **[Verified]**. Everything else is a **[Proposal]** — a design I am
recommending, not a fact about the code as it stands today. I have tried hard not to blur the two.

---

## 1. Executive summary and recommended approach

### 1.1 The one-paragraph answer

The realistic, stable way to protect Voidcraft Prime's JAR is **identifier renaming (name
obfuscation) with ProGuard, applied as a release-only post-processing step that runs *after* Fabric
Loom's `remapJar`, with shrinking and optimisation switched off and a carefully scoped set of
`-keep` rules that leaves the Fabric entrypoints, every Mixin, the Mixin refmap targets, and the
reflection-driven persistence/record types untouched.** This removes the single largest aid to a
reverse engineer — meaningful class/method/field names across the ~2,647 source files of business
logic — at near-zero runtime cost and with a retrace-able crash path. It is the "basic" tier below,
and it is the tier I recommend for the first public alpha.

String encryption and control-flow obfuscation ("intermediate" and "advanced" tiers) buy more
comprehension cost but carry materially higher breakage risk against Mixins, Valkyrien Skies physics
timing, and multiplayer determinism. They should not ship in the first alpha. They can be considered
later, incrementally, behind the same smoke-test matrix.

### 1.2 What obfuscation can and cannot do here (set expectations now)

- It **cannot** make the JAR un-decompilable. Vineflower/CFR/Fernflower will still produce readable
  Java. Renaming strips the *names*, which is the biggest single comprehension aid, but structure,
  strings, and control flow remain unless you pay for (and risk) the heavier tiers.
- It **cannot** protect gameplay integrity on its own. Voidcraft's architecture already does the
  important part: **[Verified]** `AGENTS.md`'s non-negotiable rules make critical simulation state
  *server-authoritative* ("Clients may predict, interpolate, cache, and render; they do not decide
  hits, damage, shield state, atmosphere, power, inventory cost, or ship-system outcomes"). The
  **single distributable JAR includes common/server code as well as client code**. Players who
  receive it can examine server-side algorithms even though clients cannot legitimately decide
  authoritative gameplay outcomes. Obfuscation raises the cost of reading both sides of the
  codebase; it is not a gameplay integrity boundary or an anti-cheat mechanism.
- It **can** make casual copying, re-skinning, and "learn the whole design by decompiling" much more
  tedious, and it signals intent consistent with your **[Verified]** `LICENSE` ("All rights
  reserved", closed source, ADR-0128).

### 1.3 Recommended decision

Ship the **basic (rename-only) tier** for the public alpha, delivered as a new, opt-in Gradle task
that the Release workflow invokes, producing a `-protected` JAR alongside today's artifact until a separately approved,
channel-specific cutover. **Do not silently change existing internal release channels or the
player-facing website delivery path.** Keep the full existing gate set exactly as it is for development builds. Treat the
ProGuard mapping file as a release secret so production crashes stay interpretable. Drive the actual
implementation through a GitHub issue and a small ADR, and have it independently reviewed, per the
repository's own process rules — this document is the input to that issue, not a substitute for it.

---

## 2. Findings from examining the actual repository

All items here are **[Verified]** by direct inspection unless noted.

### 2.1 Build system and toolchain

- **Fabric Loom `1.10.5`**, plugins `fabric-loom`, `java`, `jacoco` (`build.gradle` lines 3–7).
- **Java 17** toolchain project-wide; `options.release = 17`; `options.debug = true` is set
  deliberately because the architecture gate depends on debug attributes (`build.gradle` 23–41).
- **Minecraft `1.20.1`**, Fabric Loader `0.17.2`, Fabric API `0.92.6+1.20.1`, Valkyrien Skies
  `2.4.11`, VS Core `1.1.0+cf208d8b56` (`gradle.properties`). `mod_version=0.1.0`,
  `archives_base_name=voidcraft-prime`, `maven_group=dev.voidcraft`.
- **Mappings: official Mojang mappings** (`mappings(loom.officialMojangMappings())`, `build.gradle`
  351). This matters: the compiled/dev jar is in Mojang-named Minecraft; **Loom's `remapJar`
  remaps named → intermediary** for the production jar. Obfuscation has to be placed relative to that
  remap (see §5).
- **Split environment source sets** (`loom.splitEnvironmentSourceSets()`, `build.gradle` 207) — a
  `main` (server+common) and a `client` set. One Loom project, one remapped jar.
- **Strict dependency locking**, no Gradle caching, no daemon, no parallel (`gradle.properties`);
  `gradle.lockfile` and `gradle/verification-metadata.xml` are committed. `AGENTS.md` forbids
  `--write-locks`, `--refresh-dependencies`, `--write-verification-metadata` outside the deliberate
  update flow. **Any obfuscation tooling added as a dependency must be locked and checksummed through
  that flow, not bolted on.**

### 2.2 Module layout and what ships in the JAR

- **[Verified]** 14 ADR-0002 modules under `modules/`, plus `build-tools/` (build tooling, never
  shipped). Package roots (`verification/issue-2-architecture/rules/module-rules.txt`):

  | Module | Package root | Kind | References MC/Fabric/VS? |
  |---|---|---|---|
  | voidcraft-model | `dev.voidcraft.model` | inward, allowlist | No |
  | voidcraft-contract | `dev.voidcraft.contract` | inward, allowlist | No |
  | voidcraft-domain | `dev.voidcraft.domain` | inward, allowlist | No |
  | voidcraft-application | `dev.voidcraft.application` | inward, allowlist | No |
  | voidcraft-persistence | `dev.voidcraft.persistence` | inward, allowlist | No |
  | voidcraft-replication | `dev.voidcraft.replication` | inward, allowlist | No |
  | voidcraft-diagnostics | `dev.voidcraft.diagnostics` | inward, allowlist | No |
  | voidcraft-adapter-fake | `dev.voidcraft.adapter.fake` | inward, allowlist | No |
  | voidcraft-adapter-vs | `dev.voidcraft.adapter.vs` | platform, open | Yes (VS) |
  | voidcraft-adapter-vs-client | `dev.voidcraft.adapter.vs.client` | platform, open | Yes (VS, client) |
  | voidcraft-adapter-fabric | `dev.voidcraft.adapter.fabric` | platform, open | Yes (MC/Fabric) |
  | voidcraft-adapter-fabric-client | `dev.voidcraft.adapter.fabric.client` | platform, open | Yes (MC/Fabric, client) |
  | voidcraft-client | `dev.voidcraft.client` | platform, open | Yes (client) |
  | voidcraft-bootstrap | `dev.voidcraft.bootstrap` | platform, open | Yes |

- **[Verified]** The eight inward modules are **bundled unzipped into the mod jar**, not jar-in-jar
  (`configurations.voidcraftBundle` + the `jar` task `from(... zipTree ...)`, `build.gradle`
  339–431). The release workflow even asserts their presence by path: `unzip -l "$jar" | grep -q
  'dev/voidcraft/model/'` (`release.yml` 156). **Implication:** the inward modules are the cleanest
  rename targets (pure Java, no MC/Fabric/VS names, no Mixins, mostly value/logic types), and the
  release assertion that greps for `dev/voidcraft/model/` **will break** if their packages are
  renamed — it must be updated as part of the change (see §7, §9).
- **[Verified]** Scale: 2,647 `.java` files under `modules/**/src/main`, 3,941 including tests. The
  largest business-logic clusters are `bootstrap/scenario`, `domain/station`, `model/atmosphere`,
  `adapter/fabric/bridge`, `domain/atmosphere`, `model/power`, etc. This is a large, high-value
  codebase — exactly the case where renaming yields the most comprehension cost per unit of risk.

### 2.3 Fabric metadata, entrypoints, Mixins (the compatibility-critical surface)

- **[Verified]** `fabric.mod.json` (`modules/voidcraft-bootstrap/src/main/resources`) declares:
  - `main` entrypoint `dev.voidcraft.bootstrap.VoidcraftBootstrap`
  - `client` entrypoint `dev.voidcraft.adapter.fabric.client.VoidcraftClientBootstrap`
  - **8 Mixin configs**: `voidcraft.mixins.json`, `voidcraft.damage.mixins.json`,
    `voidcraft.space.mixins.json`, `voidcraft.match.mixins.json`, `voidcraft.seat.mixins.json`,
    `voidcraft.appearance.mixins.json`, and two client-only (`voidcraft.client.mixins.json`,
    `voidcraft.vs.client.mixins.json`).
  - `${...}` placeholders expanded at `processResources` time (`build.gradle` 399–411).
- **[Verified]** Each Mixin config declares a `package` and a flat list of Mixin class *simple
  names*, e.g. `voidcraft.mixins.json` → package `dev.voidcraft.adapter.vs.mixin` with 7 mixins
  (`LevelBlockChangeMixin`, `ServerPlayerVsIdentityMixin`, `VsShipDeltaFanOutMixin`, …);
  `voidcraft.client.mixins.json` → package `dev.voidcraft.adapter.fabric.client.mixin` with 29
  client mixins (renderer, gravity, seat, fighter-input, appearance). **~48 mixin classes / 49
  `*Mixin*.java` files; 59 files carry `@Mixin`/`IMixinConfigPlugin`.**
- **Why this is the #1 hazard:** the Fabric Mixin processor loads these classes **by name** from the
  JSON at launch, and applies them to Minecraft targets through a **refmap** (Loom-generated, stamped
  per source set — see the comment at `build.gradle` 239–247) that is keyed by the mixin class's
  internal name and maps named Minecraft references to intermediary. ProGuard/R8 are **not Mixin
  aware**. If renaming touches a mixin class, its members, its `package`, or the accessor/invoker
  methods it exposes, the JSON and the refmap no longer match the bytecode and the mod fails to apply
  injections (at best a hard `required=true` crash, at worst silent no-ops). **Decision: keep all
  mixin packages, classes, and members un-renamed** (see §4 and §6). Because they are kept, the JSON
  and refmap stay valid with no resource rewriting — this is the whole reason the keep strategy is
  shaped the way it is.

### 2.4 Reflection and dynamic behaviour (the #2 hazard)

Surveyed across `modules/**/src/main`: 2 `Class.forName`, 3 `getDeclaredField`, 1
`getDeclaredConstructor`, 43 `.getSimpleName()`, 119 `.getName()`, 17 `getClass().getName()`, 0
`ServiceLoader`, 0 dynamic `Proxy`. The ones that actually affect correctness under renaming:

- **[Verified] `voidcraft-persistence` `RecordCodec` is a reflection-based serializer — the decisive
  finding.** (`modules/voidcraft-persistence/src/main/java/dev/voidcraft/persistence/crew/RecordCodec.java`.)
  It is used by `CrewCodec`, `MatchRecordCodec`, and `MatchRecordStore` to persist crew boards and
  match records. Mechanics:
  - Records are written/read via `getRecordComponents()` + the **canonical constructor**
    (`raw.getDeclaredConstructor(types)` at line 233, `component.getAccessor().invoke(value)` at
    140). Component *values* are positional, which is safe, **but this requires the `Record`
    attribute and the record components to survive obfuscation**, or `getRecordComponents()` returns
    empty / the canonical constructor lookup fails.
  - **Sealed-type discriminator is the Java *simple class name*** written into the byte stream
    (`writeString(out, concrete.getSimpleName())`, line 152) and resolved on read by matching
    `getPermittedSubclasses()` against that simple name (`permitted(...)`, lines 241–247, 279–281).
    **If a permitted subtype is renamed, the on-disk discriminator changes.** Within a single
    obfuscated build this is self-consistent (write and read use the same obfuscated name), but a
    save written by one mapping cannot be read by a build with a different mapping, and a save from
    the current un-obfuscated dev jar cannot be read by an obfuscated release unless those names are
    preserved.
  - **Enums** are serialised by `name()` (lines 182–189) — ProGuard does not rename enum constant
    names by default, but the standard enum keep rule must be present.
  - **Additional verified legacy-data hazard:** during reads of schemas older than V3, `RecordCodec`
    tests `raw == HelmIntent.class && schema < 3 && components[index].getName().equals("handling")`.
    Renaming that record component prevents the legacy default and can misparse V1/V2 data.
  - **Implication (firm):** keep on-disk sealed discriminators stable and preserve `Record`,
    `PermittedSubclasses`, and `Signature` metadata, canonical record constructors, accessors, and
    every name-sensitive record component. **Explicitly keep `dev.voidcraft.model.helm.HelmIntent`
    and its members** until a narrower rule is empirically proven safe. Test V1/V2/V3 save fixtures,
    not just current-build round-trips; `-applymapping` is not a substitute for save compatibility.
- **[Verified] Reflection into *external* mods, by hard-coded external names:**
  - `VsShipHide` → `Class.forName("me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer")`
    then `getDeclaredField("renderSectionManager")` (Sodium).
  - `SpaceVisualSettings` → `Class.forName("net.irisshaders.iris.api.v0.IrisApi")` (Iris).
  - These name *external* classes, so renaming Voidcraft does not touch them. **But** they are string
    literals — a *string-encryption* pass (intermediate tier) must decrypt at use and must never
    corrupt them; ProGuard's core rename-only pass leaves string literals alone, so the basic tier is
    safe here.
- **[Verified] `VsDisabledDragQueue`** iterates `getDeclaredFields()` on a live Valkyrien Skies
  controller "by shape" (ADR-0082 D6 exception). It reflects over *VS* fields, not Voidcraft's, so
  renaming Voidcraft is safe; the VS jar is a `-libraryjars` input and is never obfuscated by us.
- **Note:** 43 `getSimpleName()` / 119 `getName()` / 17 `getClass().getName()` call sites exist; the
  grep showed the only ones feeding persisted/wire data are in `RecordCodec`/`CrewCodec`. The rest
  are overwhelmingly for diagnostics/exception messages (e.g. `ConsoleText` building an error
  string). Those degrade *readability of log messages* under renaming but do not affect correctness.
  This should be re-audited at implementation time (a cheap, bounded task) rather than trusted
  blanket-wise.

### 2.5 Networking, registries, assets, serialization keys (largely obfuscation-safe)

- **[Verified] Custom packets use string `ResourceLocation` channel IDs** like `new
  ResourceLocation("voidcraft", "tactical_picture")` across `TacticalPicturePacket`,
  `ScienceReportPacket`, `HullSilhouettePacket`, `CrewGravityPacket`, `AppearanceChannels`,
  `ProjectileEventPacket`, `ShipAlertPacket`, etc. Channel identity is a *string*, not a class name,
  and payloads are read/written with explicit buffer ops (not reflection). **Therefore the payload
  classes themselves can be renamed freely** and client↔server wire compatibility is unaffected — a
  protected client and a protected server (or a protected client and an un-protected dev server) still
  speak the same protocol. The sole exception is any payload whose body is encoded via `RecordCodec`
  (crew/match) — those follow §2.4's rule.
- **[Inferred, high confidence]** Blocks/items/sounds/registries are keyed by `voidcraft:` string
  IDs, and blockstates/models/lang live in `resources` keyed by those IDs and by texture paths — none
  of this is class-name based, so renaming does not disturb it. The committed
  `ClientAssetCompletenessTest` validates registration at *test* time, not via class names at
  runtime. (Worth a confirmatory pass at implementation time, but no risk surfaced.)

### 2.6 Existing release and CI pipeline

- **[Verified] Release** (`.github/workflows/release.yml`): on push to `main`/`develop`/`qa`, a
  self-hosted runner (`voidcraft-prime` pool) runs `./gradlew build --build-cache`, then publishes a
  **currently internal development-team** GitHub Release whose assets are:
  1. the remapped mod jar `build/libs/voidcraft-prime-0.1.0.jar`, **and**
  2. **the sources jar `voidcraft-prime-0.1.0-sources.jar`** (produced because `withSourcesJar()` is
     applied to every project, `build.gradle` 27).
  - It asserts the jar contains `fabric.mod.json`, `dev/voidcraft/model/`, and `META-INF/LICENSE`.
  - **[Critical finding]** Publishing the **sources jar completely defeats obfuscation** — it ships
    the original source. For any **player-facing** release or website download, the sources jar must
    not be provided. Existing GitHub Releases describe themselves as **internal**; the website's
    separate download/deploy path must be traced before assuming this workflow serves players.
    Change publishing only for the explicitly approved public-alpha channel, and record that split
    in an ADR (see §6, §7).
  - **[Finding]** the `dev/voidcraft/model/` path assertion (`release.yml` 156) encodes the current
    package layout and **will fail under package renaming**; it must be rewritten to assert a stable
    kept marker instead.
- **[Verified] CI** (`.github/workflows/ci.yml`): on PRs to `main`/`develop`/`qa`, a self-hosted
  chain `repository-integrity → build → dedicated-server-smoke → hull-client-evidence →
  shield-boundary-tnt-live`. `./gradlew build` runs the whole gate set. Reusable building blocks for
  testing a protected jar can be adapted from: `scripts/dedicated-server-smoke.sh`, `scripts/client-smoke.sh`,
  `scripts/shield-boundary-tnt-smoke.sh`, and the long list of live smokes in `AGENTS.md`.
  **But today the first two scripts call `./gradlew runServer` / `./gradlew runClient`** and thereby
  test the *development* classes, not an installed protected JAR. They need a separate, proven
  packaged-JAR test launcher or a deliberate artifact-path mode before they can be cited as
  evidence for obfuscation.
- **[Verified]** PR CI uses the `voidcraft-prime-shared-runner` concurrency group. **Release uses
  its own per-channel `voidcraft-prime-release-${{ github.ref_name }}` group**, by explicit design:
  sharing the group previously caused pending release and CI runs to cancel each other. Both still
  use the same self-hosted runner pool. Add protected-JAR verification within the existing PR CI
  chain, and public publication within the existing release/delivery path; **do not change or merge
  these groups or introduce another group to bypass queueing**.

### 2.7 Quality gates that interact with obfuscation

- **[Verified] `checkArchitectureBytecode`** (`gradle/architecture.gradle`) reads *compiled classes*
  and **attributes each class to a module by its package** (`dev.voidcraft.model.*` → voidcraft-model,
  etc.). It runs on the un-obfuscated compiled output during `build`. **As long as obfuscation is a
  post-`build` step on the remapped jar (see §5), this gate is unaffected** — it has already passed
  on the real classes before anything is renamed. The obfuscated jar no longer satisfies package-based
  module attribution, which is fine because the gate is not re-run on it.
- **[Verified] `checkFormat`** (`gradle/format.gradle`) and the many evidence gates
  (`lifecycle-evidence`, `force-evidence`, `conformance-evidence`, `identity-persistence-evidence`,
  `weapon-combat-evidence`, `dependency-pins`, `runtime-checks`) all operate on source/compiled
  classes/committed evidence, not on the final jar — all unaffected by a post-build rename step.
- **[Verified]** VS Core itself is already shipped obfuscated/minified — `module-rules.txt` permits
  references to `org.valkyrienskies.core.impl.shadow.Eh/Et/Fq/Fr/Fs/Es/Ft` (single/double-letter
  names). This is a useful real-world proof that an obfuscated artifact coexists happily in a Fabric
  runtime, **and** a caution: Voidcraft references those exact VS short names by string in mixin
  targets and architecture permits, so the VS jar must be treated as an immutable `-libraryjars`
  input and never obfuscated by us.

---

## 3. Comparison of suitable obfuscation tools

The question "ProGuard, R8, or other" has a Minecraft-specific answer that differs from generic Java
advice. The decisive constraints are: (a) output must be a **standard JVM `.jar`** (not Android
DEX); (b) the tool must tolerate a **Fabric mod jar containing intermediary-named Minecraft
references** as external library classes; (c) it must leave **Mixins and their refmap** intact; (d)
it must emit a **mapping file** for crash retracing; (e) it should be **free** and lockable into the
existing dependency-verification flow.

| Tool | Licence / cost | Output | Rename | Shrink | Optimise | String enc. | Control-flow | Mapping/retrace | Fabric-mod fit | Verdict |
|---|---|---|---|---|---|---|---|---|---|---|
| **ProGuard** | GPL-2.0-with-exception, free | JVM jar | Yes | Yes | Yes | No (core) | No | Yes (`mapping.txt` + ReTrace) | Good, with keep rules | **Recommended (basic tier)** |
| **R8** | Apache-2.0 (Google), free | **DEX-first**; class-file mode is Android-coupled | Yes | Yes (aggressive) | Yes | No | No | Yes | **Poor** — Android-oriented, no first-class desktop-jar workflow, aggressive shrink is hostile to Mixin/reflection | Not recommended |
| **yGuard** | Apache-2.0, free | JVM jar | Yes | Minimal | No | No | No | Yes (XML map) | Good — rename-only is inherently Mixin-friendly | **Strong safe alternative** |
| Skidfuscator / Radon / Bozar / BranchLock-OSS | OSS, free | JVM jar | Yes | Varies | Varies | Yes | Yes | Varies/none | Aggressive, largely unmaintained, high breakage vs Mixins/VS | Not for a stability-critical live mod |
| Zelix KlassMaster | Commercial | JVM jar | Yes | Yes | Yes | **Yes (strong)** | **Yes (flow)** | Yes | Mature; used by some mod authors | Out of scope (paid); revisit only if string/flow protection becomes a hard requirement |
| Allatori / Stringer | Commercial | JVM jar | Yes | Yes | Yes | **Yes** | Yes | Yes | Mature | Out of scope (paid) |

**Why ProGuard over R8:** R8 is Google's Android shrinker. Its native target is DEX; using it to emit
plain class files for a desktop Fabric mod is off the beaten path, poorly documented for this use,
and its default posture (aggressive shrinking/optimisation tied to Android assumptions) is exactly
what breaks reflection- and Mixin-driven code. For a Minecraft Fabric mod, **R8 is not the right
tool**, despite being free. ProGuard is the mature, documented, free JVM-bytecode choice with a
first-class mapping/ReTrace story.

**Why ProGuard over yGuard as the primary recommendation:** both are viable and both can be run
rename-only. ProGuard has the richer keep-rule language (important for the surgical mixin/record
keeps below), the better-known ReTrace tooling, and more community precedent. yGuard is an excellent
*fallback* precisely because it does rename-only and nothing else, which minimises surface area — if
ProGuard keep-rule tuning proves fiddly, yGuard is the lower-risk substitute. **[Proposal]** Prototype
with ProGuard; keep yGuard as a documented plan-B.

**On Gradle integration specifically:** there is a community `com.guardsquare.proguard` Gradle plugin
and ProGuard is also runnable as a plain Java process / Ant task from a custom Gradle task. Given this
repo's **[Verified]** strict dependency locking and checksum verification, I recommend invoking
ProGuard through a locked dependency (the ProGuard base artifact on Maven Central) from a hand-written
`JavaExec`/task rather than adding another Gradle plugin to `pluginManagement` — fewer moving parts to
pin, and it keeps obfuscation out of the plugin graph that every dev build resolves. (Final mechanism
to be decided during implementation; both are compatible with the lockfile flow if done through it.)

---

## 4. Proposed protection techniques and their tradeoffs

### 4.1 Class / package / method / field renaming — **recommended, basic tier**

- **What it protects:** removes all semantic identifiers from the renameable surface — the ~2,647
  business-logic classes lose their self-documenting names. This is the highest value-per-risk
  technique for this codebase.
- **Cost/complexity:** low runtime cost (renaming is free at runtime), moderate setup cost (keep
  rules). Zero performance impact.
- **Compatibility risk:** **low if and only if** the keep set (§4.3) is correct. The risks are
  entirely about *what you forget to keep* (a mixin, an entrypoint, a reflected record), not about
  renaming itself.
- **Recommendation:** rename the eight inward modules and the non-mixin, non-entrypoint, non-reflected
  platform classes. Keep everything in §4.3.

### 4.2 Metadata / debug-attribute stripping — **recommended, selective**

- **What it protects:** replacing the original `SourceFile` value and removing
  `LocalVariableTable`, `LocalVariableTypeTable`, and parameter-name tables denies the decompiler
  the original file names, local variable names, and parameter names — a real comprehension cost on top of renaming.
- **Tradeoff with crash reporting:** **keep `LineNumberTable`** (so stack traces still carry line
  numbers) and **keep/retain a renamed `SourceFile`**, but strip local-variable and parameter tables.
  With `LineNumberTable` + the ProGuard `mapping.txt`, ReTrace can fully reconstruct a human-readable
  stack trace from a player's crash report. Stripping line numbers too would maximise obscurity but
  make production crashes nearly uninterpretable — not worth it for an alpha you need to debug.
- **Attributes that must be *kept*** (non-negotiable): `Record` (record reflection),
  `PermittedSubclasses` (sealed hierarchy reflection), `Signature` (generic component types),
  `*Annotation*` (Mixin/Fabric annotations), `InnerClasses`, `EnclosingMethod`, `Exceptions`,
  `SourceFile`, and `LineNumberTable` (crash retracing). ProGuard's
  `-renamesourcefileattribute` only changes an existing `SourceFile`; it cannot recreate one that
  `-keepattributes` discarded. Check these names against the pinned ProGuard version.

### 4.3 The keep set (the heart of the basic tier) — **[Proposal]**

Conceptually (exact ProGuard syntax in §6):

1. **Fabric entrypoints** — keep `dev.voidcraft.bootstrap.VoidcraftBootstrap` and
   `dev.voidcraft.adapter.fabric.client.VoidcraftClientBootstrap` (class + members). They are named in
   `fabric.mod.json` and loaded by the Loader by name.
2. **Every Mixin and accessor/invoker** — keep the mixin packages whole
   (`dev.voidcraft.adapter.vs.mixin.**`, `dev.voidcraft.adapter.fabric.client.mixin.**`, and the
   packages backing the damage/space/match/seat/appearance configs — enumerate them from the eight
   `*.mixins.json` at implementation time), classes and all members. This keeps the JSON lists, the
   `package` declarations, the refmap keys, and the generated accessor method names all valid with
   **no resource rewriting**.
3. **Mixin config plugins** — keep any `IMixinConfigPlugin` implementations (59 files touch
   `@Mixin`/`IMixinConfigPlugin`; enumerate the plugin classes specifically).
4. **Reflection-reached persistence/record types** — `-keepnames` the sealed/record hierarchies
   reachable through `RecordCodec` (crew board graph in `dev.voidcraft.persistence.crew` and the
   `model`/`domain` record/sealed types it serialises; the match graph used by `MatchRecordCodec`).
   Keep `Record`, `PermittedSubclasses`, and `Signature` attributes, record-component accessors
   and canonical constructors. Preserve literal name-sensitive component names, especially
   `HelmIntent.handling` for schema V1/V2. Keep the standard enum `values()`/`valueOf()` members.
5. **External reflection strings** — no keep needed for the basic (rename-only) tier (ProGuard does
   not touch string literals); this becomes a hard constraint only if string encryption is added.
6. **Anything a confirmatory audit finds** that is loaded/looked-up by name at runtime (e.g. any
   `getName()`/`getSimpleName()` that feeds a lookup rather than a log). The §2.4 survey suggests this
   set is small and confined to persistence, but it must be verified, not assumed.

### 4.4 String obfuscation — **intermediate tier, not for first alpha**

- **What it protects:** encrypts string literals so decompiled output does not reveal IDs, messages,
  command names, URLs, keys. Meaningful because a lot of intent leaks through strings even after
  renaming.
- **Cost/risk:** ProGuard core does **not** do string encryption; it needs a different/added tool
  (commercial, or an OSS post-processor), which enlarges the trust/lock surface. Runtime cost is a
  small decrypt-at-use overhead. **Risk:** must *exclude* the external-class-name strings used by
  `VsShipHide`/`SpaceVisualSettings` and all `voidcraft:` `ResourceLocation` IDs and Mixin/ASM target
  descriptors — encrypting a channel ID or a registry ID or a mixin target string breaks the mod.
- **Recommendation:** defer. If adopted later, apply it **only to the inward business-logic modules**
  (`domain`/`application`/`model` algorithmic code), never to `adapter.*`, and with an explicit
  allowlist of strings to leave alone.

### 4.5 Control-flow obfuscation — **advanced tier, not recommended for a live multiplayer mod**

- **What it protects:** rewrites method bodies (opaque predicates, flow flattening) so decompilers
  emit tangled or invalid Java. Strongest comprehension barrier.
- **Cost/risk:** **highest breakage risk for this project specifically.** It interacts badly with (a)
  Mixin injection points that match on method structure, (b) Valkyrien Skies physics/tick timing
  where added branches cost real time per tick on capital hulls (the repo is already careful about
  per-tick budgets — see the capital-hull ADRs), (c) multiplayer determinism, and (d) JIT behaviour.
  It can also inflate method size past JVM limits.
- **Recommendation:** do not ship in the alpha. If ever considered, gate it behind the *entire* live
  smoke matrix (§9) plus capital-ship performance measurement, applied to a tiny, hand-picked set of
  genuinely sensitive algorithms only — not the mod as a whole.

### 4.6 Shrinking and optimisation — **disable for the alpha**

- ProGuard *can* shrink (remove unused code) and optimise (inline, merge, devirtualise). **Both are
  dangerous here:** shrinking removes code that is only reached reflectively or through Mixins unless
  every such entry is kept, and optimisation can defeat Mixin injection and change timing. For a mod,
  the standard safe posture is **`-dontshrink -dontoptimize`, rename-only.** This also keeps the diff
  between the dev jar and the protected jar minimal and auditable.

---

## 5. Minecraft-specific compatibility requirements

This section is the compatibility contract. All items are design constraints the implementation must
satisfy; the facts they rest on are **[Verified]** per §2.

1. **Obfuscate *after* Loom's `remapJar`, never before.** The dev/compiled jar is in Mojang names;
   Loom's `remapJar` produces the production jar in intermediary names. tiny-remapper must see real
   Minecraft references to remap them; if Voidcraft classes were renamed first, remapping and refmap
   generation would be corrupted. The obfuscation step therefore takes the *output* of `remapJar`
   (`build/libs/voidcraft-prime-<version>.jar`) as its input.
2. **Treat Minecraft (intermediary), Fabric Loader, Fabric API, Valkyrien Skies, VS Core, and the JDK
   as `-libraryjars` and never obfuscate them.** ProGuard needs them on the library path to resolve
   references but must not rename them. The exact artifacts are already resolved by Loom and pinned
   in `gradle.lockfile`/`verification-metadata.xml`; the obfuscation task must point at the same
   resolved files (ideally via Loom's own configurations so versions can never drift from the build).
3. **Keep all Mixins, accessors, invokers, mixin `package`s, and config plugins un-renamed** (§4.3).
   Do not rewrite `*.mixins.json` or the refmap — the keep rules make rewriting unnecessary, which is
   far safer than trying to post-process them.
4. **Keep both Fabric entrypoints un-renamed**, so `fabric.mod.json` stays valid without editing.
5. **Preserve `Record`, `PermittedSubclasses`, `Signature` and the record-reflection surface** for
   `RecordCodec`; **keep the simple names of persisted sealed subtypes and name-sensitive component
   names such as `HelmIntent.handling`**. Test old V1/V2/V3 on-disk fixtures, old plain-JAR saves,
   and new protected builds before declaring crew/match persistence compatible (§2.4).
6. **Access wideners:** **[Verified]** the repo currently ships **none** (`find … -name
   '*.accesswidener'` → empty; `fabric.mod.json` has no `accessWidener` key). If one is added later it
   would reference Minecraft members by intermediary name in a resource file — not a Voidcraft rename
   target — so it would be unaffected, but the plan should be re-checked if that changes.
7. **Networking:** no action needed beyond §4.4's string caveat — channel IDs are strings, payloads
   are buffer-coded (§2.5). Protected↔unprotected wire compatibility holds.
8. **Registries/assets:** string-keyed; unaffected. Re-confirm at implementation time.
9. **Client-only vs dedicated-server paths:** **[Verified]** split source sets control the
   dedicated-server runtime classpath and class loading; they do **not** establish that a shared
   distributable JAR contains only client code. The artifact contains common/server and client
   implementation classes. The obfuscation config must keep client mixins and client reflection working *and* must
   not assume server presence of client classes. Validate both environments separately (§9), as
   `AGENTS.md` already requires for anything touching rendering/networking/classloading.
10. **One jar, two roles:** **[Verified]** the release notes state "The same jar runs on a client and
    on a dedicated server." The protected jar must preserve this — a single artifact, both
    entrypoints kept, both mixin sets intact.

---

## 6. Detailed proposed build and release architecture

### 6.1 Where the step lives (dev builds untouched)

**[Proposal]** Add a new, **opt-in** Gradle include, e.g. `gradle/obfuscation.gradle`, applied from
`build.gradle` only when a release property is present (e.g. `-Pvoidcraft.release`), or simply define
the task unconditionally but **never wire it into `build`/`check`/`assemble`**. The normal
`./gradlew build` that every developer and every CI PR runs must produce exactly today's artifacts
with zero behaviour change. This satisfies `AGENTS.md`'s "normal development builds unaffected"
requirement and keeps the gate set pristine.

### 6.2 The task graph

```
compile → gates (format, architecture src+bytecode, evidence, tests) → jar (bundle inward modules
        + expand fabric.mod.json) → remapJar  →  [build/libs/voidcraft-prime-<version>.jar]
                                                            │
                                     (release-only, opt-in) ▼
                                                   proguardReleaseJar
                                                            │
                                   [build/libs/voidcraft-prime-<version>-protected.jar]
                                   [build/obfuscation/<version>-mapping.txt]  (secret, not committed)
```

- `proguardReleaseJar` (**[Proposal]** `JavaExec` or ProGuard Gradle task) depends on `remapJar`.
- **Inputs:** the remapped jar; the resolved Minecraft(intermediary)/Fabric/FAPI/VS/VS-Core/JDK
  library jars (pulled from Loom's own configurations so they cannot drift from the build); a
  committed, reviewed `voidcraft.pro` keep-rule file.
- **Outputs:** `…-protected.jar` and a `mapping.txt`. The mapping goes to a path that is
  `.gitignore`d and is **never** an uploaded public artifact.
- **Config knobs:** `-dontshrink -dontoptimize`, rename-only, the keep set (§4.3), the attribute
  policy (§4.2).

### 6.3 Keep-rule file sketch (`voidcraft.pro`) — **[Proposal], illustrative not final**

```proguard
# ---- Posture: rename only, no shrink, no optimise ----
-dontshrink
-dontoptimize
# NO blanket -dontwarn or -ignorewarnings; investigate unresolved class references first.
# Exception filters, if required, must be specific and justified in the implementation PR.
-keepattributes Record,PermittedSubclasses,Signature,*Annotation*,InnerClasses,EnclosingMethod,Exceptions,SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
-printmapping build/obfuscation/mapping.txt  # Gradle must declare/archive this exact output

# ---- Fabric entrypoints (named in fabric.mod.json) ----
-keep class dev.voidcraft.bootstrap.VoidcraftBootstrap { *; }
-keep class dev.voidcraft.adapter.fabric.client.VoidcraftClientBootstrap { *; }

# ---- Every Mixin, accessor, invoker, and config plugin (names + members + refmap stability) ----
-keep class dev.voidcraft.adapter.vs.mixin.** { *; }
-keep class dev.voidcraft.adapter.fabric.client.mixin.** { *; }
# …plus the packages backing voidcraft.damage/space/match/seat/appearance and vs.client mixin configs
-keep @org.spongepowered.asm.mixin.Mixin class * { *; }
-keep class * implements org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin { *; }

# ---- RecordCodec-reachable persistence: keep names so saved data stays loadable ----
-keepnames class dev.voidcraft.persistence.crew.** { *; }
-keep class dev.voidcraft.model.helm.HelmIntent { *; } # includes legacy component "handling"
# …plus ALL reachable model/domain record/sealed classes, components and canonical constructors
# mechanically enumerated from the codec's complete type graph; do not leave this as an ellipsis.
-keepclassmembers enum * { public static **[] values(); public static ** valueOf(java.lang.String); }

# ---- Library jars (never obfuscated): Minecraft(intermediary), Fabric, FAPI, VS, VS Core, JDK ----
# -libraryjars supplied by the Gradle task from Loom's resolved configurations.
```

This is a sketch to convey shape and intent. The real file must be derived mechanically from the
eight mixin configs and a `RecordCodec`-reachability audit, then reviewed. Also audit
Voidcraft-owned targets referenced by mixin annotations, string descriptors, and refmaps: keeping
a mixin class alone does not protect an obfuscated *target* referenced by literal name. Validate
the full classfile/JAR output before adopting the illustrative rules.

### 6.4 Artifact naming and the sources jar

- **[Proposal]** Produce `voidcraft-prime-<version>-protected.jar`. For the public alpha channel,
  publish *only* the protected jar and **stop attaching the sources jar** (§2.6). For internal
  channels, you may choose to keep the current behaviour; this is an ADR-0128 decision.
- Keep `withSourcesJar()` for local development (IDE navigation), but ensure the sources jar is never
  an asset on a player-facing release.

---

## 7. GitHub Actions integration

**[Verified] baseline:** CI = PR gate chain using `voidcraft-prime-shared-runner`;
Release = build + internal publish on push to `main`/`develop`/`qa`, using its **different**
per-channel release concurrency group. Both run on the self-hosted runner pool. Releases attach
jar + sources jar and assert package paths. The tester website is a separate delivery path whose
actual artifact provenance must be audited before it changes.

**[Proposal] changes (minimal, additive; preserve both existing concurrency groups):**

1. **Release workflow** (`release.yml`):
   - **First** determine whether the public-alpha website publishes from this workflow at all;
     do not modify another website/repo or internal releases without explicit approval.
   - For an approved protected channel only, after existing `./gradlew build` add
     `./gradlew proguardReleaseJar -Pvoidcraft.release` and verify the protected artifact.
   - Point the public-channel `jar=` selection at `…-protected.jar` only after the protected
     integration gates pass; preserve current internal artifact behavior unless the ADR explicitly
     changes it.
   - **Rewrite the jar-content assertions:** the current `grep -q 'dev/voidcraft/model/'` will fail
     under renaming. Replace with assertions on *stable kept markers*: `fabric.mod.json` present,
     the kept entrypoint class path `dev/voidcraft/bootstrap/VoidcraftBootstrap.class` present, the
     kept mixin packages present, and `META-INF/LICENSE` present. Add a positive assertion that the
     jar **does not** contain original inward-module source/debug give-aways (a sanity check that
     obfuscation actually ran).
   - **Remove the sources jar from all player-facing assets**, including the website's actual
     delivery chain. Keep internal developer sources available only on appropriately restricted
     internal channels.
   - **Archive the `mapping.txt` as a restricted artifact** (see §10) — *not* on the public Release,
     but as a retained, access-controlled store keyed by the release tag.
2. **CI workflow** (`ci.yml`):
   - Add a **protected-jar smoke job** that runs *after* `build`, inside the existing dependency
     chain (not a new concurrency group): build the protected jar, then run
     **new packaged-JAR** server/client tests (or adapted existing scripts with a verified
     artifact-path mode) **against the actual protected jar**, plus old-fixture persistence (§9).
     Do not claim the existing Gradle `runServer`/`runClient` smoke scripts test the release jar. Keep it behind the same `head.repo == repository`
     fork guard the other jobs use.
   - Because obfuscation is opt-in and off by default, every *existing* job keeps testing the plain
     dev jar exactly as today — the protected path is an *addition*, so a regression in obfuscation
     can never silently degrade the normal gate signal.
3. **Runner/cache:** reuse the bounded `~/.gradle` cache pattern already in both workflows; the
   ProGuard dependency is cached like any other and discarded with the cache when it exceeds the MiB
   limit. No new secrets beyond the mapping-archive destination.

---

## 8. Step-by-step implementation phases (proposal, do not execute)

Each phase ends at a **truthful, buildable state** and is independently reviewable, per `AGENTS.md`.
Nothing here is to be done as part of this research task.

### Phase 0 — Issue + ADR (process gate)
- Open a GitHub implementation issue (context/goal/scope/non-goals/prereqs/invariants/acceptance/tests,
  per the Issue contract) and a small ADR superseding/amending ADR-0128 for: public-alpha channel,
  obfuscated artifact, no sources jar on public releases, mapping-file handling.
- **Invariant to record:** development builds and the full gate set are unchanged; obfuscation is
  release-only and opt-in.

### Phase 1 — Exact keep-set derivation (no build changes yet)
- Mechanically enumerate: all 8 mixin configs → their `package`s and class lists; all
  `IMixinConfigPlugin` implementors; the full `RecordCodec`-reachable type graph (crew + match),
  including every sealed subtype whose simple name is a persisted discriminator and every record type.
- Re-audit the 43 `getSimpleName()` / 119 `getName()` / 17 `getClass().getName()` call sites to
  confirm none outside persistence feeds a by-name lookup.
- Deliverable: a reviewed `voidcraft.pro` and a written reachability list. **No runtime change.**

### Phase 2 — Opt-in Gradle task (dev builds provably unchanged)
- Add `gradle/obfuscation.gradle` + `proguardReleaseJar`, wired after `remapJar`, **not** into
  `build`/`check`. Pin ProGuard through the dependency-lock/verification flow.
- Prove `./gradlew build` retains the same task graph, gate verdicts, and relevant output content.
  **Do not demand byte-for-byte identity across independent builds:** `processResources` currently
  writes randomized UUID-derived `fabric.mod.json` version metadata. Compare a controlled build
  baseline or normalized artifact contents, explicitly excluding intentionally variable metadata.

### Phase 3 — Functional bring-up on the protected jar
- Iterate keep rules until the protected jar: loads on a client, loads on a dedicated server, applies
  every mixin (do not assume `required=true` detects every silent injection miss), and passes
  **packaged-JAR** dedicated-server and client startup tests. A test that only invokes Gradle
  `runServer` or `runClient` is insufficient.

### Phase 4 — Persistence and multiplayer correctness
- Crew/match `RecordCodec` round-trip within the protected build **and actual reads of older
  pre-obfuscation V1/V2/V3 crew and match fixtures**, including `HelmIntent.handling` migration.
  Demonstrate protected-client↔protected-server and protected-client↔dev-server multiplayer wire
  compatibility. Treat name-stability keep rules as requirements, not merely an optional
  mapping-scoped compatibility policy.

### Phase 5 — Live smoke matrix + performance
- Run the relevant live smokes from `AGENTS.md` against the protected jar (shield-boundary TNT,
  combat scenario, a capital-hull spawn for timing). Confirm no per-tick regression from the (rename-
  only) transform — expected to be nil, but measured, not assumed.

### Phase 6 — Crash-retrace pipeline
- Stand up ReTrace: `mapping.txt` archived per release; a documented `retrace` procedure; verify a
  deliberately-thrown obfuscated stack trace deobfuscates cleanly.

### Phase 7 — CI/Release wiring + ADR close-out
- Add the protected-jar CI job; update `release.yml` assertions and asset list; flip the public
  channel to the protected jar; update `README.md`/`VISION.md`/`docs` as the change makes them stale
  (per `AGENTS.md`'s documentation rules); close the issue only when every acceptance criterion and
  required test is green.

---

## 9. Testing procedures and acceptance criteria

**Reuse what exists** (**[Verified]** scripts) and run them against the *protected* jar.

| Test | Mechanism (existing) | Acceptance criterion |
|---|---|---|
| Client startup | **New packaged-Fabric-client test** under Xvfb (may reuse existing assertions, not `runClient`) | Install and launch the exact protected JAR; no missing-mixin/classload errors |
| Dedicated server startup | **New packaged-Fabric-server test** (may reuse existing assertions, not `runServer`) | Install and launch the exact protected JAR; boots and shuts down cleanly |
| Mixin application | `required=true` configs + a positive assertion in logs | Every one of the ~48 mixins applies; no silent no-op |
| Rendering / client-only paths | `hull-client-evidence`, Sodium/Iris reflection (`VsShipHide`, `SpaceVisualSettings`) | Hull renders; Sodium hide path and Iris detection still work |
| Ship systems / combat | `scripts/shield-boundary-tnt-smoke.sh`, `scripts/combat-scenario-smoke.sh` | Same PASS/FAIL verdicts as the dev jar |
| Persistence migration | V1/V2/V3 **pre-obfuscation** crew fixtures, match records, plus protected write/read | Old bytes load correctly; new bytes re-read; `HelmIntent.handling` survives and old/new mappings remain compatible |
| Multiplayer wire | protected↔protected and protected↔dev | Connect, spawn ships, sync; `multiplayer-ship-sync`/`-columns` smokes pass |
| Capital-hull performance | spawn Cosco/Tempest, read tick stats | No per-tick regression vs dev jar |
| Crash retrace | throw+ReTrace with `mapping.txt` | Obfuscated trace → original names/lines |
| VS coexistence | load beside the obfuscated VS jar | No conflict; VS short-name references intact |
| Reverse-engineering sanity | Decompile **the exact protected artifact** with CFR/Vineflower, inspect class/member names and resources | Significant semantic identifiers are renamed, original sources absent, and no private mapping/sources jar ships publicly |
| Artifact provenance | Hash and inspect the actual website/downloaded JAR, compare to CI-verified protected artifact | Public asset matches a tested protected JAR by SHA-256; no sources, mappings or accidental plain-JAR fallback |

**Global acceptance:** in-game behaviour is indistinguishable from the dev jar across all of the
above, on vanilla + Sodium + Sodium/Iris; the protected jar is a single client+server artifact; the
full existing gate set remains green on dev builds; and every production crash is retrace-able.

---

## 10. Crash reporting — preserving the mapping

- ProGuard emits `mapping.txt` (original ↔ obfuscated). **[Proposal]**
  - Produce one mapping **per released build**, named by the release tag.
  - **Never** publish it on the public Release or commit it (add its path to `.gitignore`). Store it
    in an access-controlled location (a restricted GitHub Actions artifact with short public-facing
    retention but a separate durable private copy, or a private bucket). Treat it as
    **access-controlled diagnostic metadata, not a cryptographic signing key**: anyone holding it
    can translate the renamed classes/members in crash reports.
  - Keep `LineNumberTable` and a renamed `SourceFile` in the jar (§4.2) so traces carry line numbers.
  - Developer workflow: `retrace mapping-<tag>.txt player-crash.txt` → readable trace.
- **Mapping stability option (consider):** ProGuard's `-applymapping` can reuse a prior mapping for
  stable obfuscated names; it may ease diffing and crash triage. **It is not a safe substitute for
  `RecordCodec` keep rules or schema migration tests**: previous files contain names and component
  shapes from older builds, and a changed mapping cannot repair schema changes. Prefer explicit
  stable persisted names and old-file tests first; decide separately whether incremental mapping
  is useful for non-persisted classes.

---

## 11. Security limitations (what a determined developer still recovers)

Be honest with yourself and with players:

- **Decompilation still works.** After rename-only obfuscation, Vineflower/CFR produce compilable-ish
  Java with names like `a.b.c()`. Structure, call graphs, and control flow are intact.
- **Strings leak intent** unless encrypted (intermediate tier). Registry IDs, command names, chat
  text, and log messages remain readable and are strong navigation aids for a reverse engineer.
- **Kept surfaces are fully readable by necessity.** Entrypoints, all Mixins, and the persistence
  record/sealed types are kept un-renamed — these are among the most structurally informative parts of
  the mod, and they *cannot* be renamed without breaking the mod. An attacker reads the mixin set and
  the save format in the clear.
- **Algorithms are recoverable with effort.** A skilled Java developer can reconstruct any specific
  system given time; obfuscation raises the hours required, it does not create a wall.
- **What actually protects gameplay** is the **[Verified]** server-authoritative architecture, not the
  obfuscator: hits, damage, shields, power, atmosphere, and ship-system outcomes are decided on the
  server. The player-distributed JAR includes client **and common/server implementation classes**. Players
  can study server algorithms offline even when server-authoritative rules prevent cheating. That
  distinction is why code obfuscation is relevant for IP deterrence, but cannot replace runtime
  validation. This is the strongest point in your favour and should anchor expectations.
- **Obfuscation is not anti-cheat and not licensing enforcement.** It does not stop modified clients,
  memory inspection, or packet tampering (those are addressed by server-side validation, which you
  already do).

**Techniques that give *meaningful* protection here, ranked:** (1) renaming the large inward
business-logic surface — real, cheap, safe; (2) selective debug-metadata stripping — real, cheap,
mind the retrace tradeoff; (3) string encryption of inward modules — real but costlier and riskier;
(4) control-flow obfuscation — strongest on paper, but the risk/benefit is poor for a live physics
multiplayer mod and I do not recommend it for the alpha. Everything beyond (1)+(2) is
"make the file more complicated" with rising chances of destabilising Minecraft.

---

## 12. Risks, limitations, and long-term maintenance

### 12.1 Top risks and mitigations

| Risk | Likelihood | Impact | Mitigation |
|---|---|---|---|
| A mixin gets renamed → injections fail | Med if keep rules wrong | High (crash or silent no-op) | Keep whole mixin packages; `required=true` surfaces failures loudly in smoke |
| `RecordCodec` save corruption across mappings | Med | High (lost crew/match data) | Keep persisted sealed names and `HelmIntent.handling`, retain `PermittedSubclasses`/`Record`/`Signature`, and test old V1/V2/V3 fixtures; never rely on `-applymapping` alone |
| Shrinking/optimisation removes/relocates reflectively-reached code | High if enabled | High | `-dontshrink -dontoptimize` for the alpha |
| Obfuscating before remap corrupts refmap | High if mis-ordered | High | Task depends on `remapJar`; obfuscate its output only |
| Sources jar published alongside | **Already true today** | **Total defeat** | Remove sources jar from public assets |
| Release jar-content assertion breaks under renaming | High | Med (release fails) | Rewrite assertions to stable kept markers |
| External-mod reflection strings broken by future string-enc | Only if §4.4 adopted | High | Allowlist external strings; keep basic tier string-clean |
| Capital-hull per-tick regression | Low (rename-only) | High if present | Measure with existing capital smokes before shipping |
| Harder debugging of production crashes | Med | Med | Keep line numbers; archive mapping; ReTrace |
| Dependency-lock/checksum drift from adding ProGuard | Med | Med (CI red) | Add ProGuard through the deliberate lock/verification flow only |

### 12.2 Long-term maintenance

- **Minecraft / Loom / Fabric updates:** change the remapped library jars and possibly intermediary
  names. The obfuscation task must always pull `-libraryjars` from Loom's *resolved* configurations
  (not hard-coded paths) so it tracks the build automatically. Mixin/FAPI version bumps may add
  reflective needs → keep the annotation-retention attributes.
- **Valkyrien Skies updates:** VS ships its own obfuscated jar with volatile short names
  (`…shadow.Eh` etc.). Those are library inputs; a VS bump just means a new library jar. The
  `by-shape` reflection in `VsDisabledDragQueue` is already designed to survive VS renames and is
  unaffected by *our* obfuscation.
- **New Voidcraft features:** new mixins are covered automatically by the package-wildcard keeps (no
  per-class maintenance) **provided** they live in the existing mixin packages. New persisted record/
  sealed types must be added to the `-keepnames` set — make this a checklist item in the PR template
  or a tiny build-time assertion that every `RecordCodec`-reachable type is covered by a keep rule.
- **Gradle upgrades:** keep the task independent of any ProGuard *plugin* where practical (invoke the
  pinned artifact) to reduce exposure to plugin-API churn.
- **Mapping lifecycle:** decide whether to stabilize non-persisted class names across releases with
  `-applymapping`; archived per-release mappings remain necessary for crash retrace. Save compatibility
  is controlled independently by kept persisted names and tested codecs, not this optional switch.

---

## 13. Final recommendations

### 13.1 For the public alpha (now)

1. **Adopt the basic tier: ProGuard, rename-only, `-dontshrink -dontoptimize`,** applied after
   `remapJar` as an opt-in release task; dev builds and the gate set untouched.
2. **Keep** entrypoints, all mixins/accessors/config-plugins, and the `RecordCodec`-reachable
   record/sealed types (names plus `Record`/`PermittedSubclasses`/`Signature` attributes) and
   `HelmIntent.handling`. Keep line numbers and renamed source filenames; strip locals/parameters.
3. **Fix the two release-pipeline issues regardless of anything else:** stop publishing the sources
   jar on player-facing releases, and rewrite the `dev/voidcraft/model/` path assertion.
4. **Archive the mapping file as a secret** and wire ReTrace, so you can still debug the alpha.
5. **Validate the actual protected-JAR build** using adapted packaged-Fabric launchers, old-save
   fixtures, mixin checks, combat, shields, persistence, multiplayer and capital-hull timing on
   vanilla + Sodium + Iris before any public distribution.
6. **Do it through an issue + ADR + independent review**, per the repository's own process — this
   document is the research input to that, not a replacement for it.

### 13.2 For future versions

- Consider `-applymapping` only to stabilise non-persisted names for easier crash comparison; do
  not claim it guarantees persisted-save compatibility.
- Consider **string encryption of the inward modules only** once the basic tier is proven stable,
  with a strict external-string allowlist.
- Keep **control-flow obfuscation off** unless a specific, small, genuinely sensitive algorithm
  justifies it and can pass the full live + performance matrix — and even then, scope it to that
  algorithm, never the whole mod.
- Lean on the **server-authoritative architecture** as the real protection for anything that matters;
  treat obfuscation as defence-in-depth and deterrence, not as a security boundary.

---

### 13.3 Implementation-review acceptance blockers (2026-11-15)

**No code changes or release-channel switches are authorized by this plan revision.** An implementing
issue/ADR/PR must close the following before publishing an obfuscated build:

1. Build a complete machine-checked **reflection and Mixin target reachability inventory**, including
   Voidcraft-owned targets specified via literal descriptors and name-sensitive record components.
2. Confirm the protected artifact is derived from Loom's **production intermediary** JAR and that
   ProGuard's library classpath has the same runtime namespace and resolved dependency set.
3. Retain `Record`, `PermittedSubclasses`, `Signature`, `SourceFile`, and `LineNumberTable` as shown
   in §6.3, use an explicit `-printmapping` output, and reject blanket `-dontwarn`.
4. Launch a packaged client and server from the **exact protected JAR**, not `runClient`/`runServer`.
   Run positive mixin application/injection assertions, Sodium/Iris, combat, and multiplayer paths.
5. Load **pre-obfuscation** persisted V1/V2/V3 crew/match fixtures, not just protected round-trips.
   Pin the `HelmIntent.handling` legacy name and persisted sealed discriminators.
6. Audit the website's real file-delivery chain. Separate internal `develop`/`qa`/`main` releases
   from player-facing artifacts and do not add the website repo to this implementation scope.
7. Compare normalized build outputs rather than random-UUID-bearing `fabric.mod.json` bytes across
   independent builds. Hash the protected JAR and check the player-download hash against it.
8. Decompile a protected sample using CFR/Vineflower and inspect what is still exposed. Keep the
   mapping private for ReTrace and keep sources off player-facing downloads.

**Primary tool references:** [ProGuard attributes](https://github.com/Guardsquare/proguard/blob/master/docs/md/manual/configuration/attributes.md)
and [ProGuard usage/keep rules](https://github.com/Guardsquare/proguard/blob/master/docs/md/manual/configuration/usage.md).

---

### Appendix A — Verified facts this plan rests on

- Loom 1.10.5, Java 17, MC 1.20.1, Mojang mappings, split env source sets, `remapJar` production jar.
- 8 inward modules bundled unzipped into the jar; 6 platform modules; package roots per
  `module-rules.txt`.
- Entrypoints: `dev.voidcraft.bootstrap.VoidcraftBootstrap`,
  `dev.voidcraft.adapter.fabric.client.VoidcraftClientBootstrap`.
- 8 mixin configs, ~48 mixin classes; mixins loaded by name + refmap.
- `RecordCodec` (persistence) serialises records via canonical constructor and sealed subtypes via
  `getSimpleName()`; used by crew and match persistence.
- Reflection into Sodium/Iris by external class-name strings; VS field reflection by shape.
- Packets use string `ResourceLocation` channel IDs; payloads buffer-coded.
- Architecture **bytecode** gate attributes classes by package on compiled output (pre-obfuscation).
- Release publishes mod jar **and sources jar**; asserts `dev/voidcraft/model/` by path.
- No access widener present; strict dependency locking + checksum verification; single shared runner
  concurrency group.
- `LICENSE`: all rights reserved, closed source (ADR-0128).

### Appendix B — Things to verify at implementation time (not yet confirmed)

- The exact set of `RecordCodec`-reachable sealed subtypes and record types across `model`/`domain`.
- That no `getName()`/`getSimpleName()` outside persistence feeds a by-name runtime lookup.
- That registry/asset loading is entirely string/resource keyed (no class-name coupling).
- The precise packages backing the damage/space/match/seat/appearance mixin configs (enumerate from
  the eight JSONs).
- Whether to stabilise mappings with `-applymapping` from the first release.

---

*This document is a research deliverable only. No code was written or modified, no build or workflow
was changed, and no commit, branch push, or pull request was created in producing it.*
