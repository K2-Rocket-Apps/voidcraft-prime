# ADR-0173: GeckoLib 4 as an external runtime animation dependency

- Status: Proposed (Stage 1 of the repair drone epic); accepted with the Stage 2 PoC gate's evidence.
- Date: 2026-11-23.
- Owning issue: #778 (epic #777).
- Amends: [ADR-0001](0001-toolchain-vs-physics-baseline.md)'s exact dependency pins (one new pinned mod).
- Consumer: [ADR-0172](0172-repair-drone-system.md) (drones and their bays).

## Context

The repair drones need detailed skeletal animation: articulated three-segment arms, gimballed thrusters, retractable
tools, clamps, segmented doors, blended transitions and triggered sequences, authored in Blockbench (through the
Blockbench MCP server). The owner chose GeckoLib 4 over a custom skeletal renderer (2026-11-23) and then required it
to be a **normal external Fabric mod dependency, like Valkyrien Skies — no Jar-in-Jar bundling, not inside
Voidcraft's jar**, declared in `fabric.mod.json`, pinned, with a clear error when it is missing.

Checked on 2026-11-23 against the Cloudsmith Maven (`dl.cloudsmith.io/public/geckolib3/geckolib/maven`):

| Version | Published | `fabric.mod.json` depends | POM runtime deps |
|---|---|---|---|
| 4.8.4 | 2026-06-20 | fabricloader >=0.15, fabric-api >=0.92.0+1.20.1, minecraft >=1.20.1, java >=17; breaks geckoanimfix | fabric-loader 0.17.2, fabric-api 0.92.6+1.20.1, mclib 20, jsr305 3.0.1 |
| 4.8.5 | 2026-11-21 | same | same |

Voidcraft pins `loader_version=0.17.2`, `fabric_api_version=0.92.6+1.20.1`, `minecraft_version=1.20.1`, Java 17: an
exact match. Both jars nest only `mclib-20` (GeckoLib's own Jar-in-Jar, which Fabric Loader handles; Voidcraft nests
nothing of GeckoLib's). SHA-256: 4.8.4 `e2a8ef67d37cddaf0296dc873fa64cf7753399a5830ca30a25a5ee18ad11bd7a`, 4.8.5
`8a3a7a129d29203d111808545639b06057f2f39ffe39c5cec208f61803cb4a32`. The jar provides `GeoBlockEntity`, `GeoEntity`,
`GeoBlockRenderer`, `GeoEntityRenderer` and `GeoObjectRenderer`.

## Decision

1. **Pin `software.bernie.geckolib:geckolib-fabric-1.20.1:4.8.4`** (`geckolib_version=4.8.4` in
   `gradle.properties`): five months of field use, published against our exact loader and Fabric API. 4.8.5 is two
   days old; moving to it is a later, deliberate pin change.
2. **External, not bundled.** `modImplementation(...)` only; never `include(...)`. The distributed Voidcraft jar
   contains no GeckoLib class. Servers and clients install `geckolib-fabric-1.20.1-4.8.4.jar` beside Valkyrien Skies
   and Fabric API; `scripts/package-dedicated-server.sh` and `runProductionClient` list it with them.
3. **Declared:** `fabric.mod.json` `depends` gains `"geckolib": ">=${geckolib_version}"` (expanded like
   `vs_version`). A missing or older GeckoLib is refused by Fabric Loader before Voidcraft loads, with its standard
   "requires geckolib" message; Stage 2 records that screen (client) and log line (dedicated server) as evidence and
   the install guide names the jar.
4. **Resolution is exact and verified:** an `exclusiveContent` Cloudsmith repository for groups
   `software.bernie.geckolib` and `com.eliotlash.mclib`; `gradle.lockfile` and `gradle/verification-metadata.xml`
   updated; `verifySelectedPins` asserts `software.bernie.geckolib:geckolib-fabric-1.20.1` resolves to exactly the
   pinned version.
5. **Obfuscation:** GeckoLib jars reach ProGuard as library jars through the existing mod classpath (`modJars`), so
   rename-only obfuscation (ADR-0162) never renames GeckoLib API it calls; Voidcraft's GeckoLib-facing classes
   (`GeoModel` / renderer subclasses) are checked against `compatibility-inventory.pro` in Stage 2, and asset
   `ResourceLocation`s are strings, unaffected by renaming.
6. **Boundary:** GeckoLib types appear only in `voidcraft-adapter-fabric` (bay `GeoBlockEntity`) and
   `voidcraft-adapter-fabric-client` (renderers, models). Domain, model, contract, application, persistence and
   replication never see them; `checkArchitectureSources` / `checkArchitectureBytecode` gain that rule.
7. **Gate:** no further drone art or rendering lands until the Stage 2 proof of concept shows one Blockbench-authored,
   GeckoLib-animated drone playing smoothly in a real client, with screenshots and video. If it fails, work stops and
   the blocker is reported.

## Consequences

- One more required mod for players and server operators, like Valkyrien Skies; release notes and the install guide
  say so. Open PR #736 (client onboarding, which touches ADR-0001) should list GeckoLib if it lands after this.
- The existing Blender / `.vmesh` pipeline (ADR-0118 and the asset pipeline) is unaffected.
- Rejected: Jar-in-Jar bundling (owner); a custom skeletal runtime (owner; duplicates GeckoLib's controllers,
  blending and keyframes); 4.8.5 (too new for a pin).

## Stage 2 implementation record (Issue #778, 2026-11-23)

Decisions 1-7 are implemented. The PoC gate passed on 2026-11-23: the Blockbench-authored drone
(`art/blockbench/repair_drone_poc/repair_drone_poc.bbmodel`) animates, lit and textured with glowing emissives,
in a real client with GeckoLib 4.8.4. Evidence: [`verification/repair-drone-geckolib-poc/`](../../verification/repair-drone-geckolib-poc/README.md).

- `gradle.properties` `geckolib_version=4.8.4`; `build.gradle` adds the `exclusiveContent` GeckoLib repository
  (`software.bernie.geckolib`, `com.eliotlash.mclib`) and `modImplementation` only; `gradle.lockfile` and
  `gradle/verification-metadata.xml` record GeckoLib 4.8.4 (SHA-256 above), mclib 20 and the jsr305 3.0.1 POM.
  GeckoLib on the mod classpath changes Loom's split Minecraft jar hash, so the two trusted split-jar entries
  moved from `0db8a19e63` to `a987a870dc` (CONTRIBUTING.md's update flow, step 3).
- `verifySelectedPins` asserts `software.bernie.geckolib:geckolib-fabric-1.20.1` resolves to exactly
  `geckolib_version` (8 coordinates). A new `checkNoBundledGeckoLib` (part of `check`) fails the build if the
  remapped jar holds any `software/bernie/**` or `com/eliotlash/**` entry or a nested GeckoLib/mclib jar.
- `fabric.mod.json` depends on `"geckolib": ">=${geckolib_version}"`. Without GeckoLib, Fabric Loader 0.17.2
  refuses both sides before Voidcraft loads: "Install geckolib, version 4.8.4 or later." (dedicated server log and
  the client's "Incompatible mods found!" window are recorded).
- `scripts/package-dedicated-server.sh` copies the verified GeckoLib jar into `mods/` and lists it in
  `MANIFEST.txt`; `runProductionClient` installs it too, and `-Pvoidcraft.productionOmitGeckoLib=true` leaves it
  out to reproduce the missing-dependency screen. The release notes' install table and README name it.
- Boundary: `module-rules.txt` forbids `software.bernie.geckolib` and `com.eliotlash.mclib` everywhere except
  `voidcraft-adapter-fabric` and `voidcraft-adapter-fabric-client` (`GECKOLIB_OUTSIDE_FABRIC_ADAPTER`), and forbids
  GeckoLib's client-only `renderer` and `model` packages in the server adapter (`CLIENT_TYPE_ON_SERVER`).
- Obfuscation: the protected jar is built and checked (`verifyProtectedJar`: 0 failures), contains no GeckoLib
  class, and the packaged dedicated server boots with it and GeckoLib 4.8.4 installed.
- PoC stand: `voidcraft:repair_drone_poc` (block, `GeoBlockEntity` with one `drone` controller looping
  `animation.repair_drone_poc.hover`, `DefaultedBlockGeoModel`, `GeoBlockRenderer` plus a full-bright
  `RenderType.eyes` glowmask pass). It is not in a creative tab. Assets: `geo/block/repair_drone_poc.geo.json`,
  `animations/block/repair_drone_poc.animation.json`, `textures/block/repair_drone_poc.png` and
  `repair_drone_poc_glowmask.png`, exported from the Blockbench source. GeckoLib 4.8.4's `AutoGlowingGeoLayer`
  is not used: it painted the model black without a glowmask and the glowing parts black with one.
