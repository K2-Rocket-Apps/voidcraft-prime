# Issue #778 — GeckoLib 4 external dependency and PoC gate (evidence)

Epic #777, Stage 2. ADR-0173 (GeckoLib 4 as an external runtime animation dependency).

## 1. Dependency (done)

| Check | Command | Result (2026-11-23) |
|---|---|---|
| Pin resolves exactly | `./gradlew verifySelectedPins` | `verifySelectedPins: 8 pinned coordinates resolved exactly.` (now includes `software.bernie.geckolib:geckolib-fabric-1.20.1:4.8.4`) |
| Checksum | `gradle/verification-metadata.xml` | jar SHA-256 `e2a8ef67d37cddaf0296dc873fa64cf7753399a5830ca30a25a5ee18ad11bd7a` (matches ADR-0173) |
| Not bundled | `./gradlew checkNoBundledGeckoLib` (part of `check`) | `voidcraft-prime-0.1.0.jar contains no GeckoLib classes or nested jars.`; `jar tf` finds 0 `software/bernie/**` / `com/eliotlash/**` entries and no `META-INF/jars/` |
| Declared | `fabric.mod.json` in the built jar | `"geckolib": ">=4.8.4"` beside `"valkyrienskies": ">=2.4.11"` |
| Boundary | `./gradlew checkArchitecture` | `CLEAN` (sources and bytecode); new rules: `forbid * software.bernie.geckolib GECKOLIB_OUTSIDE_FABRIC_ADAPTER`, permitted only in `voidcraft-adapter-fabric` and `voidcraft-adapter-fabric-client`, and GeckoLib `renderer` / `model` packages forbidden in the server adapter |
| Packaging | `scripts/package-dedicated-server.sh` | `MANIFEST.txt` lists `mods/geckolib-fabric-1.20.1-4.8.4.jar` beside Fabric API and Valkyrien Skies |
| Production client | `runProductionClient` | installs GeckoLib from the verified cache; `-Pvoidcraft.productionOmitGeckoLib=true` leaves it out to record the error below |

Adding GeckoLib to the mod classpath changes Loom's split Minecraft jar hash, so the two trusted split-jar entries in `verification-metadata.xml` moved from `0db8a19e63` to `a987a870dc`, as
CONTRIBUTING.md's update flow describes.

## 2. Missing GeckoLib is refused clearly (done)

Both runs use the jars the build verified, with `geckolib-fabric-1.20.1-4.8.4.jar` removed from `mods/`.

- Dedicated server (`scripts/package-dedicated-server.sh` output, `java -jar fabric-server-launch.jar nogui`):
  [`dedicated-server-missing-geckolib.log`](dedicated-server-missing-geckolib.log) — Fabric Loader stops before
  Voidcraft loads: *"Install geckolib, version 4.8.4 or later."* / *"Mod 'Voidcraft Prime' (voidcraft) ...
  requires version 4.8.4 or later of geckolib, which is missing!"*
- Client (`./gradlew runProductionClient -Pvoidcraft.productionOmitGeckoLib=true`, Xvfb):
  [`client-missing-geckolib.log`](client-missing-geckolib.log) and the "Incompatible mods found!" window,
  [`minecraft-client-missing-geckolib-dialog.png`](minecraft-client-missing-geckolib-dialog.png).

## 3. Boots with GeckoLib present (done)

- `scripts/dedicated-server-smoke.sh` — PASS (GeckoLib 4.8.4 among the loaded mods, clean boot and shutdown).
- `scripts/client-smoke.sh` — PASS (`geckolib 4.8.4` loaded, resource reload includes the `geckolib` pack, no
  missing-texture warning for a `voidcraft:` model).

## 4. PoC gate (passed, 2026-11-23)

The drone was authored in Blockbench 5.2.2 through the Blockbench MCP (GeckoLib Models & Animations plugin,
`geckolib_model` format) with its modelling, UV, texturing, rig-check and animation tools; no hand-written or
scripted placeholder geometry. Source: [`art/blockbench/repair_drone_poc/repair_drone_poc.bbmodel`](../../art/blockbench/repair_drone_poc/repair_drone_poc.bbmodel).

- Model: 19 bones, 182 cubes. Armoured hull with bevel strips, seams and panel lines, hazard-striped nose and
  battery, side intakes, rear fins; four gimballed thruster pods (octagonal body, nozzle ring, glowing exhaust);
  two articulated arms (shoulder, upper, elbow, wrist, tool) carrying a welder and a diagnostic probe; a sensor
  head with lens, hood and antenna. `check_rig`: ready to animate (the only notes are the intentionally
  different tool heads).
- Texture: 512 x 512 painted over a 128 x 128 UV space (4 px per model pixel); glowmask
  `repair_drone_poc_glowmask.png` covers the lens, status lights, antenna tip, headlights, light bar, thruster
  exhaust, reactor core, welder tip and scanner lens.
- Animation `animation.repair_drone_poc.hover` (4 s loop, catmull-rom, closed loop): hover bob and attitude
  stabilisation, thruster gimbal, sensor head scan sweep with lens tilt, right arm reach, weld jitter and tool
  roll with the welder extending and retracting, and the left arm's later reach with a probe scan sweep.
  `analyze_animation`: no issues, loop gap 0.
- Exports: `assets/voidcraft/geo/block/repair_drone_poc.geo.json` (`geometry.repair_drone_poc`, format 1.12.0),
  `assets/voidcraft/animations/block/repair_drone_poc.animation.json`,
  `assets/voidcraft/textures/block/repair_drone_poc.png` and `repair_drone_poc_glowmask.png`.

Real client (dev dedicated server + dev client with GeckoLib 4.8.4, Xvfb on the build box): the drone renders
lit and textured, its joints move, and the glowmask parts glow at night. Previews (not committed) are kept under
`previews/stage2/blockbench/` and `previews/stage2/minecraft/` on the build box.

Finding: with the Blockbench glowmask, GeckoLib 4.8.4's `AutoGlowingGeoLayer` cut the glowing pixels out of the
base texture and drew them **black** (its emissive pass uses `LightTexture.FULL_SKY`). `RepairDronePocRenderer`
now redraws the model once with the glowmask itself as an additive, full-bright `RenderType.eyes` pass and leaves
the base texture untouched; it still skips the pass when no glowmask exists.

## 5. GeckoLib pipeline smoke on the box (not the drone, not committed)

To shake out the renderer wiring before the Blockbench drone exists, a dedicated dev server and one dev client
(Xvfb, `--quickPlayMultiplayer`) ran the PoC stand with a **hand-written fixture resource pack** that lives only
on the build box (five cubes, a two-segment arm, a spinning thruster). It is deliberately not committed and is not
a preview of the drone.

- GeckoLib 4.8.4 loaded the geo and animation from the resource pack, and the arm and thruster animated in a
  real client.
- Finding: with no `repair_drone_poc_glowmask.png`, GeckoLib 4.8.4's `AutoGlowingGeoLayer` still draws its
  emissive pass with a texture that never uploaded, and the whole model renders **solid black**. With a glowmask
  it renders lit and textured. `RepairDronePocRenderer` runs its glow pass only when the glowmask exists
  (checked once per renderer; block entity renderers are rebuilt on resource reload).
