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

The server tick samples active ships through `EnvironmentHost`. A ship in `voidcraft:space` takes stellar flux from `CelestialRegistry` at the overworld game time the sky uses. A ship in any other dimension is sampled at zero flux and sheds heat. The book is restored from `<world>/voidcraft/environment/ship-<key>.dat` at boot, written every 600 celestial ticks, and written again on shutdown. `-Dvoidcraft.environment=off` and a config file that will not parse leave those files untouched. `/voidcraftdev inspect environment <ship>` prints `EnvironmentReport` from the last sample, or from the restored temperatures when this boot has not sampled the ship yet.

A raised, charged, uncollapsed shield face reserves its environmental watts on its first emitter in P3, before the allocation solve. The sample uses the block those watts bought: six faces at full served power are the tuning's thermal and radiation permille, one face is a sixth of that, and a starved emitter (served below demand) scales the block down. A collapsed face, an empty capacitor, a face with no emitter, or a reservation the power system refused blocks nothing and costs nothing. The watt cost uses the previous sample's solar multiples, so the first interval is free. A warning, strain, or damage hull takes health from sensors, then computers, then life support, on that band's interval, through `ComponentRegistry` with cause `DAMAGE`. The first time a band is seen, the interval waits. Strain, harm, and acute radiation hurt people standing on the ship once a second (half a heart, one heart, two hearts). Notice does not. Hull block energy is not sent: the damage kinds are ray, blast, and contact, and none of them means stellar heat. Reactor heat is left to the reactor's own ledger. Consoles and Lumen are not applied. GitHub issue creation was refused by the integration token (`Resource not accessible by integration`); the phase list lives in `docs/environment-epic.md` until an issue can be opened.

## Performance

A sample is one analytic step per ship, not a block walk. `StellarExposureTest` integrates 64 ships for 200 one-second steps. On 2026-12-17, OpenJDK 21.0.13, that loop took 6912 microseconds and stayed under the test's half-second ceiling. There is no client render pass, so this change does not move client frame time. No server MSPT or heap number is claimed for the live tick yet.

The 31 Fabric module jars that failed dependency verification were republished with a new signature only. Every class byte matches the copy nested in the still-pinned `fabric-api-0.92.6+1.20.1` bundle. `gradle/verification-metadata.xml` now trusts the new digest as primary and keeps the previous digest. Verification was not disabled.
