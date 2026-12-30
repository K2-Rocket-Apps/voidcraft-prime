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
6. **Authority, budget, config.** The server owns every sample. Clients display it. At most `shipsPerTick` ships are sampled in a tick, and a ship is not sampled more often than `sampleIntervalTicks`; the integrator takes the elapsed time, so a skipped sample is still exact. `-Dvoidcraft.environment=off` and an unreadable, unknown-key or newer `config/voidcraft-environment.properties` leave the engine off; a missing file means the defaults, which are on. The parser refuses the file by name and does not clamp.

## What this record does not decide

Directional faces, planetary shadow, flares, radiation belts, re-entry, planetary ambient temperature, compartment conduction, hull-material attenuation beyond the single hull permille, dedicated radiator blocks, and environmental sensor items. Each is a later source or a later multiplier on this sample.

## Verification

`StellarExposureTest` pins the solar constant, the inverse square, the four stellar profiles, Earth's packed orbit (warm, no harm), Mercury's packed orbit (warning unshielded, held with the default shield block), cooling back to comfort, dose with and without shields, Vael's radiation index, config refusal, and 64 ships across 200 one-second steps. That budget loop measured 6912 microseconds on OpenJDK 21.0.13 on 2026-12-17. Gradle could not configure because a republished Fabric jar no longer matches `gradle/verification-metadata.xml`; the tests were run with `javac --release 17` and JUnit Platform Console 1.11.4. No server MSPT, heap, or client frame time is claimed.

## Amendment 1 — sheltered zones, per-person dose and simulation time

Sol sits at the world origin and the default pack compresses 100000 to 1, so the Fleet Battle arena (about 57 km) and the Cradle with the default arrivals (about 150 km) receive about 700 and 99 solar constants. Under Decision 2 they cook every ship; the repair-drone smoke failed on exactly this.

7. **Shelters screen; stars are unchanged.** A data-driven zone (jar plus world overlay, and one derived from the configured match arena) caps the flux reaching ships inside it, easing geometrically between its inner and outer radius. It is an `ExposureAttenuator`; planetary shadow and station screening are later attenuators on the same seam. Every sample records the zone, its coverage and the unscreened flux, so a crew can see why exposure changed. The hazard stays on by default everywhere else.
8. **Each person keeps their own dose.** It accumulates while the transmitted rate is at or above a recovery threshold and halves every half-life below it. Strain and harm bands hurt only while still exposed; acute always hurts. Death clears it.
9. **Heat follows simulation time.** Sampling, harm intervals and dose use the simulation tick, so slow motion slows them; the sky's clock only places stars. A restored ship resumes with one interval.

Rejected: scaling Sol's flux down to fit the map (it would take Mercury's danger with it) and leaving harm off by default (the hazard is a core mechanic).

## Amendment 2 — review findings

10. **Retirement forgets.** A retired ship leaves the book and her file is deleted; a ship merely absent keeps her temperatures, and her return integrates one interval. A ship with no current sample takes no harm.
11. **Warnings never hold a warp.** HULL_HEAT and RADIATION_EXPOSURE do not count toward the warp drive's critical-damage refusal: they are why a ship flees.
12. **The ship's dose is a dosimeter.** The console and Lumen show the ship's representative dose; each person's own dose decides what hurts them.

## Amendment 3 — environmental hull damage

Damage-band heat is a real damage kind, `ENVIRONMENT`, with its own ingress. The kind is appended so persisted ordinals stay valid. It walks a ray and proposes no secondary blast. The ingress skips the weapon shield boundary because the thermal model already applied the shield's block; asking again would let a raised bubble erase hull damage the heat had already earned. Polarization still applies. Default energy is 30 so ablative plate loses one integrity per interval. The ray is one walk per ship per damage interval, not a block scan.

## Amendment 4 — reactor ambient heat

A hull above the warm band adds heat to `ReactorMath` as an explicit `heatIn` term. The five-argument tick stays at zero so the conservation tests keep their inputs. Cooling already on the reactor rejects the added heat; no radiator block is invented. The thermal step runs before the sample, so the term uses the previous sample.

## Amendment 5 — the later sources

16. **One sample carries them.** Flares scale a star; shadow scales its light by disc coverage; belts add an external particle rate; air sets the base temperature and re-entry adds heat. Planet data, flares, re-entry and cooling come from one data file with a world overlay.
17. **Cooling is the reactor loop's spare capacity**, read without consuming coolant, so reactor conservation is unchanged. No radiator block was added.
18. **Compartment temperatures are derived** on the published topology, bounded and unsaved. Harm still follows the hull temperature.

## Amendment 6 — review of the finished engine

19. **Reactors feel heat from the warning line, once per ship.** Amendment 4 charged every reactor the hull's degrees above the warm band (28 C). At Mercury's orbit an unshielded auxiliary reactor, which sheds 24 a tick, took 52 and scrammed within seconds, although that band is documented as slow system wear. The term is now the degrees above the warning line (75 C), shared among the ship's reactors.
20. **Rooms are the interior.** Where compartments are published, their volume-weighted temperature is the ship's interior temperature; breached rooms settle to the uncooled hull. Harm still follows the hull (Amendment 5 #18).
21. **Heat is not hostile fire.** An `ENVIRONMENT` hit does not hold back repair drones.

## Amendment 7 — the ship's own systems decide (issue #1055)

The shortcuts of Decisions 4 and 5 are gone. A face holding or failing, and what a ship loses, are now what her own equipment does with the energy that reaches it.

22. **Energy, by face, by size, by attitude.** A bounded face survey (`HullFaceSurvey`, at most `survey_reads_per_tick` cells a tick across every ship, again every 600 ticks or when her extent changes) records how much hull each of her six faces shows the sky and the material layers behind it. Each sample delivers `energy per cell × solar constants × exposed cells × cos(face, source)` to each face, heat and ionizing parts separately (`EnvironmentLoad`). A larger ship takes more; turning her moves it to another face. Re-entry heat arrives from the direction of travel.
23. **Shield faces, then polarization, then plating.** In P8, after the shields commit, each face's energy is spent against that face's own shield charge (`ShieldPowerSystem.absorbEnvironment`): the face meets it as an unmatched weapon (no frequency bypass), takes what its charge holds, and collapses by Issue #21's rule when it cannot. Its emitters recharge it through their own demand, so how long it holds is its emitters' count, class (`ShieldEmitterSupport` weights), served power and pips against the load. No impact event, hit alert or flash is published; a collapse is published as the failure it is. What passes meets the polarized section behind that face (`HullFieldSystem.absorbEnvironment`), which takes what its charge holds and heats its emitters by their class, without the regeneration pause a hit starts. The thermal and radiation block the next sample integrates is the share they actually took. The flat 850/700 permille, the first-emitter billing and the transient watt reservation are removed.
24. **Damage only through the damage pipeline.** What reaches the plating is struck in P7 onto real sunlit hull cells: a ray from the source's side onto each surveyed patch, at most once an exposure window (`exposure_window_seconds`, 30) and at most `rays_per_sample` a sample, carrying one window's energy per cell (`thermal_energy_per_cell_solar_second × solar × window`). Armour, toughness, integrity and the components in each cell decide the outcome; a strike that cannot beat the patch's surveyed armour is not sent. Equipment in a room above `damage_celsius` takes a point strike of `room_energy_per_degree` per degree over it. The component order (`ThermalStrikeOrder`), the one-component interval, the health ladder and the fixed hull energy of 30 are removed; the temperature bands only warn. On a hull whose lit faces have more patches than the ray budget reaches in one window, each patch is struck less often than once a window; damage then spreads over the face more slowly than on a small hull. This is the bound's price and is named in the inspect line (`strikes=`, `patches=`).
25. **Environmental strikes pass the shield and the polarization by.** They carry only what those already passed in the ledger, so `DamageEngine` plans neither for `DamageIngress.ENVIRONMENT`. They carry `DamageProvenance.environment()`: an unclaimed ship takes them (unclaimed ships are open by default); a claimed ship takes them only when her claim names the environmental actor. Sandbox ships name it; combat scenario and match ships do not.
26. **Cooling is what the loops rejected.** The share of the interior's heat carried away is the reactors' `heatRemoved / heatIn` (with the hull's load in `heatIn`, Amendment 6). A scrammed, damaged or boiled-dry loop removes less, and with no reactor nothing is carried away. The `cooling` section of `worlds.json` is no longer read.
27. **Radiation through real layers.** Each surveyed ray's layers stop the ionizing flux by their material, half per `radiation_halving_cost` (98) of destroy cost; the lit faces' stops, weighted by how squarely each meets the source, are the hull's attenuation for crew. A crew member outside every sealed room, or in a breached one, has only the shields and the polarization between them and the sky.
28. **Config schema 2.** The retired keys of schema 1 (`shield_*`, `*_interval_ticks`, `*_health`, `strikes_per_interval`, `hull_energy`) are accepted only in a schema 1 file and ignored, with a warning naming them.
29. **What is shown.** `voidcraft:environment_look` (every ten ticks, players within 512 m who her stealth does not hide them from) carries each face's plating temperature, the re-entry sheath and the scorch list (only when it changed for that player); `voidcraft:environment_crew` carries the dose rate and the flare to the one player they reach. Clients draw heat glow, haze, scorch, the sheath and flare glare on the hull fields' own exterior skin, and the dose and flare on the player's screen, never faster than 2 Hz and held steady with reduced flashing. `-Dvoidcraft.environmentVfx=off` draws none of it.

Rejected: keeping a configured shield block and scaling it by emitter count (it would still not drain or collapse a face); applying heat to components by a list (it ignores where they are and what protects them); one ray per ship per interval scaled by ship size (it would make a large ship's strikes heavier against the same armour).
