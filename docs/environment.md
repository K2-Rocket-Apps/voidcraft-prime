# Environmental simulation

The engine samples heat and ionizing radiation for a ship as one pair of temperatures and a dose rate. The first source is stars. Later sources (flares, belts, re-entry, planetary temperature, shadow) add to the same sample. ADR-0180 is the decision.

**The full hazard is on by default**: heat, radiation, component damage and crew harm. Nothing needs configuring.

## What a crew feels

Distances are the celestial registry's metres: world metres times the system's `metres_per_world_metre` (100000 in the default pack). Sol sits at the world origin. The hull settles at comfort plus 9 °C per solar constant that reaches it, over about 40 seconds.

**No distance decides harm (issue #1055).** Each sample delivers energy to each face of a ship: `0.0175 × solar constants × the face's exposed hull cells × how squarely it meets the star` of heat, and `0.005 ×` the same times the radiation index of ionizing energy. A larger ship takes more; turning her moves it to another face.

1. The shield face on that side spends its own charge on it. It holds while its emitters recharge what arrives: a standard emitter recharges 80 a second, a light one 40, a capital one 320, a supercapital 1,280 and a strategic 6,000, scaled by the power they are served and the Helm's shields pip. When the face cannot hold the energy it collapses, by the same rule a weapon hit follows, and recovers when its recovery ends.
2. What passes meets the polarized hull section on that side, which takes what its charge holds.
3. What is left reaches the plating. It heats the hull, and it is struck onto the lit side's real cells through the damage pipeline (below).

A face showing the sky about 330 cells (an Endeavour's beam) takes about 7 energy a second at Earth orbit and about 50 at Mercury's: one standard emitter holds Mercury, one light emitter does not. The same beam takes about 100 a second inside 0.27 AU (past one standard emitter), about 410 at 200 km (past one capital emitter's 320) and about 2,000 at a 90 km dive.

| Place | Distance from Sol, world | Unshielded hull | Strike per cell (30 s window) |
|---|---|---|---|
| Earth orbit | about 1,496 km | about 29 °C | 0.5: nothing |
| Mercury orbit | about 579 km | about 80 °C, warning | 3.5: nothing, even on exposed machinery (armour 4) |
| about 200 km | | about 520 °C | 29: hull plate and ablative skin lose integrity; capital plate barely |
| about 100 km | | at the clamp | 115: capital plate cut through; supercapital plate marked; strategic plate holds |
| Cradle Field, default arrivals, match arena | sheltered | as at Earth orbit | as at Earth orbit |

Outside the sheltered zones, space near Sol is as dangerous as the inverse square says. Leaving the Cradle's screen sunward or sideways means flying through real heat: raise shields with enough emitters on the side you show the star, and turn a fresh face to it when one runs low.

Vael is brighter and more ionizing than Sol. Barnard is dim. Centauri is dim enough that Tessaly's packed orbit stays warm rather than damaging. The falloff with distance is the physical inverse square and is not scaled.

## Damage

Harm reaches a ship only through the damage pipeline:

- **Hull.** At most once every `exposure_window_seconds` (30), each surveyed patch of a lit face is struck by a ray from the star's side, carrying one window's energy per cell after the shield and the polarization. The ray meets whatever shades that cell first, then the plating's armour, toughness and integrity, and the components in each cell, exactly as a weapon's would. A strike that cannot beat the patch's surveyed armour is not sent. At most `rays_per_sample` (24) strikes a ship a sample; on a capital hull whose lit faces have more patches than that reaches in one window, each patch is struck less often, so its plating burns through more slowly than a small hull's would.
- **Rooms.** A room hotter than `damage_celsius` (140) damages the equipment in it: a point strike of `room_energy_per_degree` (0.25) per degree over the line on the component's own cell.
- Nothing is chosen by a list. Sensor arrays, emitters and mounts on the lit skin are struck because they are there.
- Damaged cells on the lit plating are remembered as scorch marks (at most 4,096 a ship), drawn by clients until the block is replaced.
- Environmental strikes carry the server-world environmental actor. An unclaimed ship takes them. A claimed ship takes them only when her claim names that actor: sandbox ships do; combat scenario and match ships do not.

## Cooling

The reactors carry the hull's heat once it is above the warning line (its degrees over 75 °C, shared among them). The share of the interior's heat carried away is what their loops removed of the heat they were given: a healthy loop keeps the rooms at comfort, a scrammed, damaged or boiled-dry loop lets them follow the hull. With no reactor nothing is carried away.

## Dose and recovery

Dose is in nanogray. What reaches the crew is the ionizing flux after the shield faces and the polarized hull (what they actually absorbed), and after the lit side's armour: each surveyed layer stops half of what reaches it for every 98 of its destroy cost, so one hull plate stops about 40% and strategic armour nearly all of it. A crew member outside every sealed room, or in a breached one, has only the shields and polarization. Every person keeps their own dose.

- While the transmitted rate is at or above `recovery_below_nanogray_per_second` (100), the dose accumulates, and the strain, harm and acute bands hurt once a second (half a heart, one heart, two hearts). An acute rate hurts within a second, whatever the accumulated dose. The dose shown on consoles and Lumen is the ship's own dosimeter; each person's own dose decides what hurts them.
- Below that rate, the body heals: the dose halves every `dose_recovery_half_life_seconds` (1200) and an old dose no longer hurts.
- Death gives a new body with no dose. Crew doses are saved in `<world>/voidcraft/environment/crew.dat`.

## What players see

Every ten ticks the server sends `voidcraft:environment_look` for each ship with hot plating, a re-entry sheath or scorch marks to players within 512 m whom her stealth does not hide her from, and `voidcraft:environment_crew` to each player with their own dose rate and the flare in their sky. The client draws, on the hull fields' own exterior skin (so within 192 m):

- **Heat glow**: each face glows as its plating's temperature: nothing below 400 °C, dull red, orange, yellow, white from 1,800 °C. The lit side glows, the far side does not.
- **Heat haze**: a faint, slowly drifting warm shimmer off plating above 120 °C.
- **Scorch**: a dark, uneven burn on every cell an environmental strike damaged.
- **Re-entry sheath**: pink-orange to white light on the faces driving into air, with flames streaming back.
- **Flare glare**: a soft glare toward an erupting star, and on the player's screen a white surge that fades over two seconds and a warm cast while it lasts.
- **Radiation**: film grain and a darkening at the screen's edges, from the healing line (100 nGy/s) to full at the acute line (2,000 nGy/s).

Nothing pulses faster than 2 Hz; with reduced flashing the grain and the sheath hold still and the surge is faint; with reduced motion the haze does not drift. `-Dvoidcraft.environmentVfx=off` (client) draws none of it. At most 60,000 quads are drawn a frame.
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
- **Directional faces.** Each face takes the energy by how squarely it faces the source and how much hull it shows; its own shield face and polarized section take what they can.
- **Air temperature.** In a world's surface dimension the hull settles to that world's air (Earth 15 C, Mars 0 C, the engine's floor) instead of 20 C.
- **Re-entry heating.** In air, speed above 100 m/s heats the hull: at 200 m/s in Earth's air, about 5.6 solar constants. It arrives from the direction of travel, so the bow's shield face takes it.
- **Compartments.** Room temperatures follow the hull through their walls, share through open doors, and are exposed when breached. At most 64 rooms and 256 connections per ship; not saved. Their volume-weighted temperature is the ship's interior, and the consoles and Lumen name the hottest room when it is warmer than that.
- **Hull material.** A bounded survey reads each face's hull from outside, up to four layers deep; each layer's material stops its share of the ionizing flux (see Dose).
- **Cooling.** What the reactor loops reject of the heat they carry (see Cooling).
- **Science.** The Science console shows the sample while a sensor array works.

## Config

`config/voidcraft-environment.properties`, schema `version=1`. An unknown key or a newer version refuses the file and leaves the engine off. `-Dvoidcraft.environment=off` is the kill switch. Omitted keys use `EnvironmentTuning.defaults()`.

The energy per cell, the exposure window, the strike and survey budgets, the dose rate, recovery, band temperatures, shelters and the per-tick ship budget are all keys in that file (schema 2). See `EnvironmentTuningParser` for the names. A schema 1 file still loads: its shield block, harm interval, health and hull energy keys no longer exist, and the log names them as ignored.

## What is wired

The server tick samples active ships through `EnvironmentHost`. Heat, dose and harm are paced by the simulation tick, so `/voidcraftdev timescale` slows them with everything else; stars are placed by the overworld game time the sky uses. A ship in `voidcraft:space` takes stellar flux, screened by any shelter. A ship in any other dimension is sampled at zero flux and sheds heat. The book is restored from `<world>/voidcraft/environment/ship-<key>.dat` at boot, written every 600 simulation ticks, and written again on shutdown; a restored or returning ship resumes with one sample interval, not the time spent away. A retired ship is forgotten and her file deleted. `-Dvoidcraft.environment=off` and a config file that will not parse leave those files untouched. `/voidcraftdev inspect environment <ship>` prints `EnvironmentReport`.

The tick order: P5, the reactors take the hull's load (its degrees over the warning line) as `heatIn`, and their loops reject it or not. P6, `surveyHull` advances a ship's face survey within the tick's read budget, `measure` gives her pose (with the block her equipment achieved last sample, her lit side's armour stop and the share of her interior's heat her loops rejected), and `sample` integrates due ships. P7, before the damage queue resolves, `submitStrikes` sends her hull and room strikes through `DamageTickDriver`. P8, after the shields commit, `absorb` spends the sample's energy against her shield faces and polarized sections. A damage commit observer keeps the scorch marks. Re-entry and air temperature need a ship in a bound planet's surface dimension.

`/voidcraftdev inspect environment <ship>` prints, after the temperatures and dose, each lit face's energy a second and the permille its shield face, its polarized section and its plating took (`faces=[STARBOARD:100/s:shield1000:field0:hull0]`), whether and how often her faces were surveyed, the patches, the lit side's ionizing stop, the strikes submitted this run, the scorch marks, the hottest room, and the last reason a strike was not sent or was refused (`lastRefusal=ARMOUR_HOLDS`, `UNSURVEYED`, `NO_DIRECTION`, `NO_BOUND_FRAME`, or a damage fault).
Local rigs that build hulls beside Sol to measure flight, gravity or terrain (`space-hold-smoke.sh`, `crew-speed-smoke.sh`, `planet-surface-smoke.py`) run with the kill switch.

The bridge warns with HULL HEAT and RADIATION (console lights, HUD, automation triggers); they never refuse a warp. Engineering, the Captain's display and Lumen's `ship_system_status` system `environment` show the readings.

## Performance

A sample is one analytic step per ship, not a block walk, plus one distance check per shelter. `StellarExposureTest` integrates 64 ships for 200 one-second steps. On 2026-12-17, OpenJDK 21.0.13, that loop took 6912 microseconds and stayed under the test's half-second ceiling. There is no client render pass, so this change does not move client frame time.

`EnvironmentStepBenchmarkTest` times the sample step of one server tick (all four jar stars' math for one Sol, two shelters). On an AMD Ryzen 7 8845HS, JDK 17, Windows: 1 ship 3.9 µs, 8 ships 5.2 µs, 32 ships 27.6 µs (32 ships are spread over ticks by `ships_per_tick`). That is the sample step only, not shield billing, harm or persistence, and not a live server MSPT.

`EnvironmentHostStepBenchmarkTest` times the whole host path of one tick on fake ship ports (hull survey, pose, sample with its periodic save, harm interval, one crew member a ship) with no shield bank. On 2026-12-22, same machine, JDK 17: 1 ship 5.7 µs, 8 ships 52 µs, 32 ships 174 µs, which is under 0.4% of a 50 ms tick. Shield billing and a real Valkyrien Skies hull are not in the figure.

The 31 Fabric module jars that failed dependency verification were republished with a new signature only. Every class byte matches the copy nested in the still-pinned `fabric-api-0.92.6+1.20.1` bundle. `gradle/verification-metadata.xml` now trusts the new digest as primary and keeps the previous digest. Verification was not disabled.
