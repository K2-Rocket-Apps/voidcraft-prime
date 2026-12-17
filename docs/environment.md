# Environmental simulation

The engine samples heat and ionizing radiation for a ship as one pair of temperatures and a dose rate. The first source is stars. Later sources (flares, belts, re-entry, planetary temperature, shadow) add to the same sample. ADR-0180 is the decision.

## What a crew feels

Distances are the celestial registry's metres: world metres times the system's `metres_per_world_metre` (100000 in the default pack). Sol at Earth's packed orbit is one solar constant. The hull settles at comfort plus 9 °C per unblocked solar constant, over about 40 seconds. The interior follows the hull.

| Place | Unshielded hull | Raised shields (default 85% thermal block) |
|---|---|---|
| Earth orbit | about 29 °C, warm, no wear | about 21 °C |
| Mercury orbit | about 80 °C, warning, slow system wear | under the warning line |
| Inside about 0.27 AU of Sol | damage, including a small hull-energy intent | depends on how close; deep approaches still climb |
| Free space, or after leaving | sheds back to 20 °C | sheds back to 20 °C |

Vael is brighter and more ionizing than Sol. Barnard is dim. Centauri is dim enough that Tessaly's packed orbit stays warm rather than damaging. Those luminosities are on the profiles. The falloff with distance is the physical inverse square.

Dose is in nanogray. The hull stops 40% for crew inside. Shields stop a further 70% of what remains when they are powered and raised. A close approach can be acute from the rate alone.

None of this is tedious on a charted transit. It shows up when a ship loiters near a star or dives at one.

## Config

`config/voidcraft-environment.properties`, schema `version=1`. An unknown key or a newer version refuses the file and leaves the engine off. `-Dvoidcraft.environment=off` is the kill switch. Omitted keys use `EnvironmentTuning.defaults()`.

The shield watts, block permille, dose rate, band temperatures, harm intervals and the per-tick ship budget are all keys in that file. See `EnvironmentTuningParser` for the names.

## What is wired

This document starts with the pure law and the in-memory book (`ShipEnvironmentBook`, `EnvironmentStateCodec`). The book is not yet asked for ship positions, and the codec is not yet a world file. Shield power, harm, consoles and Lumen follow in their own changes and are named here when they land. GitHub issue creation was refused by the integration token (`Resource not accessible by integration`); the phase list lives in `docs/environment-epic.md` until an issue can be opened.

## Performance

A sample is one analytic step per ship, not a block walk. `StellarExposureTest` integrates 64 ships for 200 one-second steps. On 2026-12-17, OpenJDK 21.0.13, that loop took 6912 microseconds and stayed under the test's half-second ceiling. There is no client render pass in the law, so this change does not move client frame time. `./gradlew :voidcraft-model:test --tests dev.voidcraft.model.environment.StellarExposureTest` could not configure on this machine: Fabric republished `fabric-api-base` `0.4.32+1802ada577` and the downloaded jar's SHA-256 (`1555c972…`) does not match `gradle/verification-metadata.xml` (`e64f2139…`). The tests above were compiled with `javac --release 17` and run with `junit-platform-console-standalone` 1.11.4. The verification metadata was not rewritten.
