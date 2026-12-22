# Environmental simulation

The engine samples heat and ionizing radiation for a ship as one pair of temperatures and a dose rate. The first source is stars. Later sources (flares, belts, re-entry, planetary temperature, shadow) add to the same sample. ADR-0180 is the decision.

**The full hazard is on by default**: heat, radiation, component damage and crew harm. Nothing needs configuring.

## What a crew feels

Distances are the celestial registry's metres: world metres times the system's `metres_per_world_metre` (100000 in the default pack). Sol sits at the world origin. The hull settles at comfort plus 9 °C per unblocked solar constant, over about 40 seconds. The interior follows the hull.

| Place | Distance from Sol, world | Unshielded hull | Raised shields (85% thermal block) |
|---|---|---|---|
| Earth orbit | about 1,496 km | about 29 °C, warm, no wear | about 21 °C |
| Mercury orbit | about 579 km | about 80 °C, warning, slow system wear | under the warning line |
| Inside about 0.27 AU | under about 410 km | damage | climbs on deep approaches |
| Cradle Field, default arrivals, match arena | sheltered | as at Earth orbit | as at Earth orbit |

Outside the sheltered zones, space near Sol is as dangerous as the inverse square says. Leaving the Cradle's screen sunward or sideways means flying through real heat: raise shields first, and keep the stay short.

Vael is brighter and more ionizing than Sol. Barnard is dim. Centauri is dim enough that Tessaly's packed orbit stays warm rather than damaging. The falloff with distance is the physical inverse square and is not scaled.

## Dose and recovery

Dose is in nanogray. The hull stops 40% for crew inside. Shields stop a further 70% of what remains when they are powered and raised. Every person keeps their own dose.

- While the transmitted rate is at or above `recovery_below_nanogray_per_second` (100), the dose accumulates, and the strain, harm and acute bands hurt once a second (half a heart, one heart, two hearts). An acute rate hurts within a second, whatever the accumulated dose. The dose shown on consoles and Lumen is the ship's own dosimeter; each person's own dose decides what hurts them.
- Below that rate, the body heals: the dose halves every `dose_recovery_half_life_seconds` (1200) and an old dose no longer hurts.
- Death gives a new body with no dose. Crew doses are saved in `<world>/voidcraft/environment/crew.dat`.

## Sheltered zones

A shelter caps the flux that reaches ships inside it. It never changes a star. It is full inside `inner_radius_m`, gone outside `outer_radius_m`, and eases smoothly between: at coverage `w` the flux is `solar^(1-w) × cap^w`, so half coverage halves the orders of magnitude. Where zones overlap, the lowest flux wins.

The jar ships `data/voidcraft/environment/shelters.json`:

| Id | Centre | Full to | Gone by | Cap |
|---|---|---|---|---|
| `voidcraft:cradle_field` | 150000, 128, 0 | 6 km | 30 km | 1 solar |
| `voidcraft:match_arena` | the configured arena | across the play volume + 256 m | + 2 km | 1 solar |

An operator overlay at `<world>/voidcraft/environment-shelters.json` uses the same schema. An entry with a jar id replaces it, `{"id": "...", "enabled": false}` removes it, and new ids add zones (`kind` is `field`, `station` or `shadow`). A file that will not parse is refused and the built-in zones stand. `shelters_enabled=false` turns every zone off.

```json
{"schema": 1, "shelters": [
  {"id": "server:hub", "label": "Hub screen", "kind": "station", "centre": [9000, 128, 9000],
   "inner_radius_m": 500, "outer_radius_m": 2000, "cap_solar": 1.0}
]}
```

The inspect line names the zone, its coverage in permille and the flux without it: `shelter=voidcraft:cradle_field:1000 unsheltered=99.3`.

A shelter is one `ExposureAttenuator`. Planetary shadow and station screening are further attenuators on the same seam.

## Beyond starlight

Data is `data/voidcraft/environment/worlds.json`, with an operator overlay at `<world>/voidcraft/environment-worlds.json` (same schema; an entry for the same body or star replaces the jar's, `enabled: false` removes it, a file that will not parse is refused whole).

- **Solar flares.** Sol erupts every 144,000 ticks (2 h), first about 37 minutes in. It is warned 2 minutes ahead (`SOLAR FLARE`), lasts 3 minutes, and at its peak gives 1.5x light and 4x radiation. The schedule is a function of the sky's clock, so restarts keep it.
- **Radiation belts.** Earth has one 210 to 260 km out (world metres), clear of the 200 km arrival radius and below Luna, peaking at 2,500 nGy/s outside the hull. Crossing it is harmless; loitering unshielded accumulates.
- **Planetary shadow.** A planet or moon between a ship and a star blocks its light and radiation, with a soft edge. The disc is the one players see, not the physical radius.
- **Directional shields.** Each face counts by how squarely it faces the brightest star, so the faces turned toward it do the blocking.
- **Air temperature.** In a world's surface dimension the hull settles to that world's air (Earth 15 C, Mars 0 C, the engine's floor) instead of 20 C.
- **Re-entry heating.** In air, speed above 100 m/s heats the hull: at 200 m/s in Earth's air, about 5.6 solar constants. Shields block it.
- **Compartments.** Room temperatures follow the hull through their walls, share through open doors, and are exposed when breached. At most 64 rooms and 256 connections per ship; not saved. Their volume-weighted temperature is the ship's interior, and the consoles and Lumen name the hottest room when it is warmer than that.
- **Hull material.** Once a minute a bounded survey reads the outer blocks; armour from the material catalog adds 5 permille of radiation attenuation per armour class, up to 900.
- **Cooling.** The reactor loops' spare capacity takes up to 20 C off the interior; a damaged or scrammed loop removes less.
- **Science.** The Science console shows the sample while a sensor array works.

## Config

`config/voidcraft-environment.properties`, schema `version=1`. An unknown key or a newer version refuses the file and leaves the engine off. `-Dvoidcraft.environment=off` is the kill switch. Omitted keys use `EnvironmentTuning.defaults()`.

The shield watts, block permille, dose rate, recovery, band temperatures, harm intervals, shelters and the per-tick ship budget are all keys in that file. See `EnvironmentTuningParser` for the names.

## What is wired

The server tick samples active ships through `EnvironmentHost`. Heat, dose and harm are paced by the simulation tick, so `/voidcraftdev timescale` slows them with everything else; stars are placed by the overworld game time the sky uses. A ship in `voidcraft:space` takes stellar flux, screened by any shelter. A ship in any other dimension is sampled at zero flux and sheds heat. The book is restored from `<world>/voidcraft/environment/ship-<key>.dat` at boot, written every 600 simulation ticks, and written again on shutdown; a restored or returning ship resumes with one sample interval, not the time spent away. A retired ship is forgotten and her file deleted. `-Dvoidcraft.environment=off` and a config file that will not parse leave those files untouched. `/voidcraftdev inspect environment <ship>` prints `EnvironmentReport`.

A raised, charged, uncollapsed shield face with a working emitter reserves environmental watts on the first working emitter in P3, before the allocation solve, at least one watt under any flux. Six faces at full served power are the tuning's thermal and radiation permille, one face is a sixth, and a starved emitter scales the block down. The watt cost uses the previous sample's solar multiples, so the first interval is unprotected. A warning, strain, or damage hull takes health from sensors, then computers, then life support, on that band's interval, through `ComponentRegistry` with cause `DAMAGE`; a struck component is `DEGRADED`, and `DESTROYED` at zero. A damage-band interval also submits one `DamageKind.ENVIRONMENT` ray through `DamageTickDriver` in P7, before the queue resolves. The ray starts 4096 m outside the world anchor and walks 8192 cells. Default hull energy is 30, which chips one integrity from ablative plate (armor 24, toughness 6). The ingress is `ENVIRONMENT`, so the weapon shield is not asked again: the heat that produced the band already passed the thermal block. Hull-field polarization still applies. The hit proposes no secondary blast and does not ignite. Before the reactor thermal step, a hull above the warning line adds its degrees over that line as one load shared among the ship's reactors' `heatIn`. The existing cooling loop, coolant boil, and auto-scram reject that heat. There is no separate radiator block. Re-entry and air temperature need a ship in a bound planet's surface dimension.

Local rigs that build hulls beside Sol to measure flight, gravity or terrain (`space-hold-smoke.sh`, `crew-speed-smoke.sh`, `planet-surface-smoke.py`) run with the kill switch.

The bridge warns with HULL HEAT and RADIATION (console lights, HUD, automation triggers); they never refuse a warp. Engineering, the Captain's display and Lumen's `ship_system_status` system `environment` show the readings.

## Performance

A sample is one analytic step per ship, not a block walk, plus one distance check per shelter. `StellarExposureTest` integrates 64 ships for 200 one-second steps. On 2026-12-17, OpenJDK 21.0.13, that loop took 6912 microseconds and stayed under the test's half-second ceiling. There is no client render pass, so this change does not move client frame time.

`EnvironmentStepBenchmarkTest` times the sample step of one server tick (all four jar stars' math for one Sol, two shelters). On an AMD Ryzen 7 8845HS, JDK 17, Windows: 1 ship 3.9 µs, 8 ships 5.2 µs, 32 ships 27.6 µs (32 ships are spread over ticks by `ships_per_tick`). That is the sample step only, not shield billing, harm or persistence, and not a live server MSPT.

`EnvironmentHostStepBenchmarkTest` times the whole host path of one tick on fake ship ports (hull survey, pose, sample with its periodic save, harm interval, one crew member a ship) with no shield bank. On 2026-12-22, same machine, JDK 17: 1 ship 5.7 µs, 8 ships 52 µs, 32 ships 174 µs, which is under 0.4% of a 50 ms tick. Shield billing and a real Valkyrien Skies hull are not in the figure.

The 31 Fabric module jars that failed dependency verification were republished with a new signature only. Every class byte matches the copy nested in the still-pinned `fabric-api-0.92.6+1.20.1` bundle. `gradle/verification-metadata.xml` now trusts the new digest as primary and keeps the previous digest. Verification was not disabled.
