# ADR-0180 — Environmental simulation engine

Status: accepted for the stellar heat and radiation delivery. Builds on ADR-0025 (celestial registry and the metres-per-world-metre compression), ADR-0017 (integer thermal stocks), ADR-0020 / ADR-0022 (shield power and faces), ADR-0034 (compartment atmosphere; temperature there stays the gas-law constant), ADR-0068 (component health and ship condition) and ADR-0107 (crew harm on the server).

## Context

Stars in the registry have a radius and a position. Reactor heat, shield heat and weapon impacts are ship systems. None of them is the sunlight and ionizing radiation outside the hull. Issue #909 owns Survival's per-world player hazards and suit modules. This engine is the ship-level field those hazards can sample later. It does not add a render pass, so the LOD work under epic #997 is left alone.

A real hull's thermal mass would ignore a flyby. The flux law stays physical. The time constant is gameplay data.

## Decision

1. **Sources, not a stellar special case.** A sample is a bolometric solar multiple and a radiation index at a world point. `StellarFlux` is the first contributor. Flares, belts, re-entry, planetary temperature and shadow implement the same sample. They do not edit the integrator.
2. **Inverse square in registry metres.** Distance is world metres times the system's `metresPerWorldMetre`. Flux is `L / (4 π r²)` with the IAU solar luminosity, so one astronomical unit at one solar luminosity is the solar constant (about 1361 W/m²). Inside the photosphere the distance is the stellar radius. Built-in luminosities for Sol, Centauri, Barnard and Vael are chosen so the packed planet orbits sit in the comfortable-to-warm band. The falloff is not scaled.
3. **One temperature pair per ship.** Hull and interior are integer millidegrees Celsius above 0 °C. The hull approaches `comfort + degreesPerSolar × unblocked solar multiples` with a configured time constant (40 s). The interior follows the hull (25 s). There is no per-block temperature and no per-tick scan. Compartment conduction is a later source of an interior gradient.
4. **Shields are a block and a power cost.** Thermal block and radiation block are separate permille. Game watts are `shieldWattsAtOneSolar × solar multiples × thermal block`. The shield adapter (a following change) fills the permille from raised faces and served power, and reserves the watts on existing shield consumers. A bare hull blocks nothing.
5. **Harm is an intent.** Warning, strain and damage name a health strike and, for damage, a small damage-pipeline energy, on a configured interval. Nominal and warm do not. The server applies the intent through the component registry and the existing damage budget. Dose is nanogray per crew member. The hull attenuates crew inside. Acute is a rate, so a sudden approach hurts before the integral fills.
6. **Authority, budget, config.** The server owns every sample. Clients display it. At most `shipsPerTick` ships are sampled in a tick, and a ship is not sampled more often than `sampleIntervalTicks`; the integrator takes the elapsed time, so a skipped sample is still exact. `-Dvoidcraft.environment=off` and a missing, unknown or newer `config/voidcraft-environment.properties` leave the engine off. The parser refuses the file by name and does not clamp.

## What this record does not decide

Directional faces, planetary shadow, flares, radiation belts, re-entry, planetary ambient temperature, compartment conduction, hull-material attenuation beyond the single hull permille, dedicated radiator blocks, and environmental sensor items. Each is a later source or a later multiplier on this sample.

## Verification

`StellarExposureTest` pins the solar constant, the inverse square, the four stellar profiles, Earth's packed orbit (warm, no harm), Mercury's packed orbit (warning unshielded, held with the default shield block), cooling back to comfort, dose with and without shields, Vael's radiation index, config refusal, and 64 ships across 200 one-second steps. That budget loop measured 6912 microseconds on OpenJDK 21.0.13 on 2026-12-17. Gradle could not configure because a republished Fabric jar no longer matches `gradle/verification-metadata.xml`; the tests were run with `javac --release 17` and JUnit Platform Console 1.11.4. No server MSPT, heap, or client frame time is claimed.
