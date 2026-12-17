# Environmental engine phases

GitHub issue creation from this environment was refused (`GraphQL: Resource not accessible by integration`). These are the issues to open against `develop` when a token can create them. Phase 1 is the stellar delivery. Phase 2 stays blocked on Phase 1 and is not implemented by pretending a source exists.

Parent: `[Epic] Dynamic environmental simulation engine`. Related, not replaced: #909 (per-world player hazards and suit modules) and #997 (LOD; do not add a render pass here).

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

**Status:** the budgeted book and the versioned codec are on `cursor/environment-ship-book-e277`. Sampling the celestial registry, the world file, the inspect command and the kill switch are not.

`ShipEnvironmentBook` walks active ship keys from a rotating cursor and integrates at most `shipsPerTick` ships whose last sample is at least `sampleIntervalTicks` behind. Elapsed ticks become seconds, so a ship sampled every second matches one long step. `EnvironmentStateCodec` writes version 1: ship key, hull and interior millidegrees Celsius, and the representative dose. A newer version is refused. The bytes are not yet a file.

Acceptance so far:

- [x] A fleet of four with a budget of two rotates instead of always sampling the lowest keys.
- [x] Twenty one-second samples match one 20-second step. After 120 seconds at 6.7 solar the hull is WARNING.
- [x] Leaving the star sheds the stored heat back to comfort.
- [x] A save round-trips. Version 2 is refused.
- [ ] Active ships in `voidcraft:space` sampled from `CelestialRegistry`.
- [ ] `ship-<key>.dat` under `<world>/voidcraft/environment/`, atomic and Windows-safe.
- [ ] `/voidcraftdev inspect environment <ship>`.
- [ ] `-Dvoidcraft.environment=off` leaves the book idle.
- [ ] A restart restores temperatures. Ships outside space shed heat at zero stellar flux.

Tests: `ShipEnvironmentBookTest`, 4 tests, all successful under the same `javac` and JUnit console run as ENV-1.

## ENV-3 — Shield protection

Raised, uncollapsed faces with served power set the thermal and radiation permille, scaled by served/demanded watts. Reserve that watt cost with `PowerAllocationSystem.reserveTransient` on shield emitters. A collapsed or unpowered bank blocks nothing and costs nothing. Starved power lowers the block in the same tick the demand was short.

## ENV-4 — Harm

Apply `ThermalHarm` through `ComponentRegistry` on a budget (sensors, then computers, then life support, then other components). Damage-band hull energy goes through `DamageTickDriver` as one small request per interval, not a per-block scan. Crew aboard accumulate dose; acute and harm bands use the vacuum-damage cadence in `CrewLifeSupportHook` with the environment's own damage type. If `ReactorMath` can take an ambient heat term without changing its conservation tests, a hot interior adds it; otherwise the reactor is left alone and the issue says so.

## ENV-5 — Consoles and Lumen

Engineering status words and the Captain `ship_systems` feed show external radiation, hull temperature, interior temperature, shield block and the band. Alerts use `BridgeAlertSystem` / `ShipAlertBook`. Lumen gets one read tool, `environment_status`, showing the same fields the console shows, plus a `voidcraft_manual` topic. No new tool per key.

## ENV-6 — Proof

Integration on an Endeavour-scale fixture: shielded and unshielded approach, prolonged warning, shield failure, crew dose, retreat, cooling, two viewers seeing one snapshot, restart. Benchmark the server step for 1, 8 and 32 active ships and record the numbers from that run. No client render pass, so no FPS claim. Independent review of the branch, fixes re-run.

## Phase 2

Each item is a new `Environment` source or a multiplier. None is a second heat ledger.

- ENV-F1 Solar flares and coronal mass ejections: a time-bounded multiplier on a star's radiation index and luminosity, warned before it peaks.
- ENV-F2 Planetary radiation belts: a data region around a body, sampled with the stars.
- ENV-F3 Atmospheric re-entry heating: flux from speed and a published atmospheric density, only while a planet transition says the ship is in air.
- ENV-F4 Planetary temperatures: an ambient equilibrium per body, used when stellar flux is not the dominant term.
- ENV-F5 Compartment conduction: interior temperature becomes a budgeted compartment step on the existing topology, still not a per-block walk.
- ENV-F6 Directional exposure and shadow: face weights from the ship frame, and a planet disc that can occult a star.
- ENV-F7 Hull materials: attenuation from the existing material catalog instead of one hull permille.
- ENV-F8 Radiators: only if a real component already rejects heat; otherwise the issue stays open rather than inventing a block.
- ENV-F9 Sensors: a science readout of the sample the ship already stores. No fake telemetry.
