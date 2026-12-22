# Environmental engine phases

Epic #1024. Issues: ENV-1 #1025, ENV-2 #1026, ENV-3 #1027, ENV-4 #1028, defect fixes #1029, sheltered zones #1030, ENV-5 #1031, ENV-6 #1032, ENV-F1 #1033 to ENV-F9 #1041. Phase 1 is the stellar delivery. Phase 2 builds on Phase 1 and is not implemented by pretending a source exists.

Parent: `[Epic] Dynamic environmental simulation engine` (#1024). Related, not replaced: #909 (per-world player hazards and suit modules) and #997 (LOD; do not add a render pass here).

## ENV-1 — Stellar exposure law

**Status:** implemented on `cursor/environment-stellar-kernel-e277`.

Pure inverse-square flux, built-in stellar profiles, ship heat, crew dose, harm intents and `voidcraft-environment.properties`. No world sampling yet.

Acceptance:

- [x] Sol at 1 AU is one solar constant, about 1361 W/m², from the luminosity and the sphere.
- [x] Two AU is a quarter. Inside the photosphere uses the radius.
- [x] Sol, Centauri, Barnard and Vael differ in luminosity and radiation index.
- [x] Earth's packed orbit is warm and does not harm. Mercury's warns unshielded and is held by the default shield block.
- [x] Heat sheds back to comfort. Dose is cut by hull attenuation and by radiation block. Acute can lead the integral.
- [x] A bad config is refused by name. 64 analytic ship steps finish well under half a second.
- [ ] Server wiring, shields, harm application, consoles, persistence: later phases.

Tests: `StellarExposureTest`, 13 tests, all successful under `javac --release 17` and `junit-platform-console-standalone` 1.11.4. `./gradlew :voidcraft-model:test` could not configure; see `docs/environment.md`.

## ENV-2 — Server runtime

**Status:** the book, codec, stellar field, file store and runtime are on `cursor/environment-ship-book-e277`. The server hook, world directory and inspect command are on `cursor/environment-server-tick-e277`. Shield block is still `NONE`.

`StellarField` projects every admitted star through `CelestialRegistry` and skips planets. `EnvironmentRuntime.tick` samples due ships; a pose with `inSpace` false is zero flux and sheds heat. `FileEnvironmentStore` writes `ship-<key>.dat` through `FileReplace` and leaves a newer-version file byte for byte. `EnvironmentSwitch` recognises `-Dvoidcraft.environment=off`. `EnvironmentReport` formats the line the inspect command will print.

Acceptance so far:

- [x] A fleet of four with a budget of two rotates instead of always sampling the lowest keys.
- [x] Twenty one-second samples match one 20-second step. After 120 seconds at 6.7 solar the hull is WARNING.
- [x] Leaving the star sheds the stored heat back to comfort.
- [x] A save round-trips. Version 2 is refused and the file is left byte for byte. A refused replace leaves the previous file.
- [x] Earth's packed distance from an admitted Sol is one solar constant. A planet adds nothing. Standing on the star is the photosphere.
- [x] A ship outside space sheds. The kill switch and `enabled=false` sample nothing.
- [x] The server tick calls `EnvironmentRuntime` for active ships, and only those in `voidcraft:space` are marked in space.
- [x] The world directory is `<world>/voidcraft/environment/`, saved with the book and restored on boot.
- [x] `/voidcraftdev inspect environment <ship>` prints `EnvironmentReport`.
- [x] Shield protection is ENV-3, on branch `cursor/environment-shield-block-e277`.

Tests that passed on the server-tick branch: `ShipEnvironmentBookTest`, `StellarFieldTest`, `EnvironmentRuntimeTest`, `FileEnvironmentStoreTest` (4), `StellarExposureTest`, and `EnvironmentHostTest` (2) under `junit-platform-console-standalone` 1.11.4. The Fabric pin on that branch lets Gradle configure. The root `:test` task still fails to resolve `org.lwjgl` 3.3.1 against a requested 3.3.2, so `EnvironmentHostTest` was not executed by Gradle.

## ENV-3 — Shield protection

Raised, uncollapsed faces with charge and an emitter set the thermal and radiation permille, scaled by how many faces are up and by served/demanded watts on the billed emitter. `EnvironmentHost.reserve` calls `PowerAllocationSystem.reserveTransient` in P3, before the solve, using the previous sample's solar multiples. A collapsed, empty, emitter-less, or starved bank blocks nothing and costs nothing.

Acceptance:

- [x] One raised face at one solar bills 2 W and, fully served, blocks one sixth of the tuning permille.
- [x] A served share of zero blocks nothing. A bank with no emitter costs nothing. Zero flux costs nothing.
- [ ] A live Endeavour with its bubble up stays cooler than the same hull with the bubble down. That is ENV-6.

## ENV-4 — Harm

On branch `cursor/environment-harm-e277`. A due warning, strain, or damage band strikes component health through `ComponentRegistry.update` in P8, cause `DAMAGE`, in order sensors, computers, life support, then the rest. The walk keeps at most `strikes` candidates of each rank. The first time a band is seen, the interval waits. Crew in strain, harm, or acute take 1, 2, or 4 hit points once a second, from the ship's transmitted rate and accumulated dose. Notice does not hurt.

- [x] A dead component is skipped. Two strikes prefer a sensor and a computer over a thruster and life support.
- [x] Strain is 1 hit point, acute is 4, notice is 0.
- [x] Hull energy is submitted as `DamageKind.ENVIRONMENT` with ingress `ENVIRONMENT`, one ray per damage interval, default energy 30.
- [x] Reactor ambient heat is an explicit `ReactorMath` term. Above the warning line the previous sample's hull degrees over it enter `heatIn`, shared among the ship's reactors, and the existing cooling loop rejects them.
- [ ] A live Endeavour losing a sensor under a warning band is ENV-6.

## ENV-4b and ENV-S — Fixes and sheltered zones

Reviewing the stack found that a restored ship integrated the whole world age, old dose hurt forever, only one person aboard was harmed, heat ignored slow motion and struck parts stayed operational (#1029). Sheltered zones keep the Cradle, default arrivals and match arenas playable without weakening Sol (#1030, ADR-0180 Amendment 1).

## ENV-5 — Consoles and Lumen

Engineering status words and the Captain `ship_systems` feed show external radiation, hull temperature, interior temperature, shield block and the band. Alerts use `BridgeAlertSystem` / `ShipAlertBook`. Lumen reads it as `ship_system_status` system `environment`, the same fields the console shows, plus a `voidcraft_manual` topic. No new tool per key.

## ENV-6 — Proof

Done in `EnvironmentEndeavourIntegrationTest` (the sandbox Endeavour through the production power, shield, component and condition systems) and `EnvironmentStepBenchmarkTest`. A live dedicated-server run and two real client viewers are still not recorded.

Integration on an Endeavour-scale fixture: shielded and unshielded approach, prolonged warning, shield failure, crew dose, retreat, cooling, two viewers seeing one snapshot, restart. Benchmark the server step for 1, 8 and 32 active ships and record the numbers from that run. No client render pass, so no FPS claim. Independent review of the branch, fixes re-run.

## Phase 2

Each item is a new source or multiplier on the one sample. None is a second heat ledger. **All nine are implemented** (#1033 to #1041), each with a red commit before its green one; see `docs/environment.md` ("Beyond starlight"). No live server or client run of them is recorded.

- ENV-F1 Solar flares and coronal mass ejections: a time-bounded multiplier on a star's radiation index and luminosity, warned before it peaks.
- ENV-F2 Planetary radiation belts: a data region around a body, sampled with the stars.
- ENV-F3 Atmospheric re-entry heating: flux from speed and a published atmospheric density, only while a planet transition says the ship is in air.
- ENV-F4 Planetary temperatures: an ambient equilibrium per body, used when stellar flux is not the dominant term.
- ENV-F5 Compartment conduction: interior temperature becomes a budgeted compartment step on the existing topology, still not a per-block walk.
- ENV-F6 Directional exposure and shadow: face weights from the ship frame, and a planet disc that can occult a star.
- ENV-F7 Hull materials: attenuation from the existing material catalog instead of one hull permille.
- ENV-F8 Radiators: the real component is the reactor coolant loop, whose spare capacity cools the interior. No block was invented.
- ENV-F9 Sensors: a science readout of the sample the ship already stores. No fake telemetry.
