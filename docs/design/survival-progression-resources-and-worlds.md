# Voidcraft Prime — Survival Progression: Resources, Refining, Worlds and Star Systems

> **Status:** Owner-approved planning draft (2026-11-28). It is a plan, not a claim that anything here exists or an
> authorization to build it. Each part is built from its own issue under roadmap
> [#810](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/810).
>
> **Mode:** Survival. **Owning issue:** DOC1 [#866](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/866).
>
> **Names:** every ore, material, machine, world and system name here is a placeholder the owner may rename.
>
> **Companions:** [manual shipbuilding](survival-manual-shipbuilding-and-assembly.md),
> [shipyards](survival-shipyards-fabrication-and-hangars.md), [five classes](five-class-expansion-plan.md) and
> [ADR-0176](../decisions/0176-planet-surface-generation-from-real-data.md) (planet generation). The tables below are
> generated from the same data as the owner's interactive plan page, so the two agree.

## 1. Owner decisions this plan records

- **Survival first, one server first** (2026-11-27).
- **Fuel style B:** normal flight is free; warp burns fuel.
- **Overworld and Nether alone** build a first ship that reaches space and carries one light weapon. The End adds more
  light weapons and nice-to-haves. Other light systems are spread across inner-Sol worlds. Standard needs several
  worlds per part, including near star systems. Capital, supercapital and strategic each need a farther ring of systems.
- **Several routes:** build everything yourself, or farm and sell to the server for credits and buy ships, or mine,
  salvage and haul.
- **The real Sol:** Sol bodies use real NASA data at Earth's 1:44 scale; fictional systems are procedural.
- **Gravity differs by world** for ships and players, with jump caps.

## 2. The tier ladder

| Step | Materials come from | Target time |
|---|---|---|
| First ship | Overworld + Nether: everything to reach space, plus the light phaser array | 2.5–4 h |
| Light | End (more light weapons, light warp coil, cosmetics) + inner Sol (Luna, Mercury, Venus, Mars, the Belt) | 10–15 h for a full kit |
| Standard | Outer Sol (Jupiter, Saturn and Uranus moons, Triton, Pluto) + Centauri and Barnard; 3–4 worlds per part | 25–50 h |
| Capital | Vael, Sereth, Ondra (Barnard) | ~100 h solo |
| Supercapital | Nyx Reach, Aurex Cluster | ~200 h, a crew of players |
| Strategic | Kharon Deep, Erebus Rift | a fleet or server project |

Structural blocks, consoles and seats have one class ("base"). The warp coil built at one step reaches the worlds that
hold the next step's materials.

## 3. Ways to play

| Route | How | Issues |
|---|---|---|
| Builder | Mine, refine, craft; assemble with the Ship Assembly Core | #811 |
| Farmer / trader | Sell crops, mob drops and goods to the server for credits; buy at a shipyard | #381, #956, #812 |
| Miner | Sell rare off-world ores to stations or players | #395, #959 |
| Salvager | Strip wrecks; recycle slag | #397 |
| Hauler / bounty hunter | Contracts | #402 |

Proposed catalog: light and standard ships sold complete, capital as a bare hull, supercapital and strategic built only
(open question, #958).

## 4. The first ship (Overworld + Nether)

Hull and frame (Aluminum, Titanium), canopy (glass, Aluminum), light lift and main engines and thrusters (Cobalt magnet
coils, Titanium, Graphite nozzle, Sulfur), light reactor (Emberheart core, Titanium, Graphite rods, circuit), light power
storage (Lithium cells), power conduit, light life support (circuit, power cell, Emberheart), conn seat or helm
(circuits), Ship Assembly Core, and the light phaser array (focusing lens from Nether quartz, power cell, circuit).

Path: 0–1 h surface ores and the Arc Refinery and Circuit Press; 1–2 h deep ores, the Titanium Drill and the suit;
2–3 h the Nether (Sulfur, quartz, Emberheart, which drops only to the Titanium Drill); 3–4 h build, assemble, launch.

## 5. Planet generation and gravity

See [ADR-0176](../decisions/0176-planet-surface-generation-from-real-data.md). In short: Earth's 1:44 scale for width
and height; NASA MOLA (Mars) and LOLA (Moon) data reprojected by `tools/planet-terrain` onto ADR-0163's six faces;
one data-driven generator with procedural craters and roughness on top; server-only terrain data; per-planet flight
bands; real gravity for ships and players with jump caps (Luna 3 blocks, Mars 2) and fall damage scaled by gravity.
Mars and Luna come first; Mercury, Venus and Ceres next; outer moons from mosaics; fictional worlds procedural.

Face edges: version 1 is a soft border ("take off to land elsewhere"); a seamless crossing comes later (#873).

## 6. Teaching

A Field Guide tablet with pages that unlock on discovery, "Used in" tooltips, an advancement path from First Ore to
Strategic, recipe-viewer support (EMI, REI, JEI), and the Ship Assembly screen naming what is missing and where it
comes from (epic #932).

## 7. Problems found while filing (to resolve before building)

The issue-filing review of this plan found these. Each is an owner question in the named issue.

- **Dependency loops:** the Fusion Forge is built from Ferrocite steel, which only the Fusion Forge makes (#884);
  Ondrium plate needs Sunforge, which needs the Ondrium Drill, which needs Ondrium plate (#865); Thermal Weave needs
  Solarite from Mercury's day side, which needs Thermal Weave; the Gravity Anchor boots and Grounding Harness need
  materials found only on the worlds they protect you on (#909, #929).
- **Tier leaks:** Venus's Acid Seal needs Titan's polymer seal (standard); the light cloak needs Barnard (#937).
- **Ground power:** the power network exists only on ships (`PowerNetworkSystem` is keyed by ship), so machines on the
  ground need a decision (#868).
- **Warp:** the coil "ratings" are charge watts, not reach; no reach or fuel rule exists yet (#938).
- **Space scale:** at the pack's 100 km per world metre, the outer planets fall outside the tracked sector envelope; a
  placement decision is needed (#877).
- **Counts:** 39 resources in all: 10 in the home dimensions and 29 off-world.
- **Repair parts:** `RepairMaterialCatalog` already charges plain component parts for supercapital and strategic
  repairs; the plan's new component-parts items need reconciling (#925, #928).

## 8. Open owner questions

Names; whether Luna is reachable without warp; what the shipyard sells by class; the light cloak's source; strategic
as a group goal; computer-core classes (five-class OD-5); how many worlds at launch; difficulty multipliers; developer
blocks staying out of Survival recipes; a Cargo Hold; the time targets; real or shortened day lengths.

## Worlds

### Home dimensions

| World | Class | Access | Hazard | Resources | Unlocks | Reach |
|---|---|---|---|---|---|---|
| Overworld | base | Earth's surface | None | Bauxite, Titanium, Cobalt, Silicon sand, Lithium clay, Graphite | Hull, frame, circuits, coils, power cells, suit, drill | Start here |
| Nether | base | Vanilla portal | Vanilla | Sulfur (common), Emberheart (rare), Nether quartz | Reactor, life support, propellant, warp fuel, the first weapon's lens | Nether portal |
| The End | light | Vanilla portal | Vanilla | Void Crystal (main island), Resonite (outer islands, after the Dragon) | More light weapons, the light warp coil, breach field, cosmetics | Stronghold |

### The Sol system

| Body | Class | Gravity | Air | Hazard | Resources | Unlocks | Gear | Reach | Notes |
|---|---|---|---|---|---|---|---|---|---|
| Mercury | light | 0.38 g | None | Day-side heat, solar radiation | Solarite (sun-glass crystal) | Light shields, computer core, standard capacitors | Thermal Weave | Light ship | in pack |
| Venus | light | 0.9 g | Crushing, acid | Acid rain, extreme heat | Corrodium | Ablative plate, standard engine nozzles | Acid Seal + Thermal Weave | Light ship | in pack |
| Luna | light | 0.17 g | None | Vacuum | Helium-3 (from regolith), Lunar regolith | Light transporter, computer core, science console, fusion cells | Base space suit | First ship (question 2) | in pack |
| Mars | light | 0.38 g | Thin, cold | Dust storms, cold | Ferrocite, Perchlorate salt | Blast door, light tractor and transporter, standard alloy (Ferrocite steel) | Base space suit | Light ship | in pack |
| Asteroid Belt (Ceres) | light | micro | None | Drifting rocks, collisions | Iridium, Nickel-iron | Light sensors, jammers, decoys, hull field emitter, drone bays | Mining Laser (ship) | Light ship; belt regions a–h exist | in pack |
| Jupiter | standard | gas giant | — | Radiation belts, storms | Jovian Deuterium (skimmed) | Standard-grade warp fuel | Gas Skimmer (ship) | Light warp coil | no landing |
| Io | standard | 0.18 g | None | Volcanism, heavy radiation | Pyroclast | Standard engines, thrusters, flak, torpedoes | Rad Shield + Thermal Weave | Light warp coil |  |
| Europa | standard | 0.13 g | None | Extreme cold, ice shelves | Cryonite (under the ice) | Superconducting coils, standard shields | Cryo Heater | Light warp coil |  |
| Ganymede | standard | 0.15 g | None | Cold, magnetic storms | Gauss Magnetite | Superconducting coils, tractor, gravity, transporter, lift engines | Cryo Heater | Light warp coil |  |
| Callisto | standard | 0.13 g | None | Cold, ancient craters | Archive Quartz | Advanced circuits, pattern buffer, holo projector, standard warp coil | Cryo Heater | Light warp coil |  |
| Saturn | standard | gas giant | — | Ring debris | Ring Ice (skimmed), Jovian Deuterium | Standard reactor coolant, decoys | Gas Skimmer (ship) | Light warp coil | no landing |
| Titan | standard | 0.14 g | Thick, methane | Cold methane lakes | Tholin resin | Polymer seals: standard life support, survey arrays, fuel tanks | Cryo Heater | Light warp coil |  |
| Enceladus | standard | 0.01 g | None | Geysers, ice | Geyser Brine | Standard and higher life support | Cryo Heater | Light warp coil |  |
| Uranus | standard | gas giant | — | Extreme cold, sideways spin | Pressure Diamond (diamond rain) | Diamond lenses, spinal mount, capital warp coil | Gas Skimmer | Light warp coil | no landing |
| Neptune | standard | gas giant | — | Supersonic winds | Scenic for now | Reserved for a later resource | — | Light warp coil | no landing |
| Triton | standard | 0.08 g | Trace | Nitrogen geysers, −235 °C | Nitrogen Frost | Standard jammers, decoys, launchers, cloak | Cryo Heater | Light warp coil |  |
| Pluto | standard | 0.06 g | Trace | Deep cold, darkness | Kuiper Dark Ice | The standard warp coil (the gate out of Sol), standard Nullstar | Cryo Heater | Light warp coil, a long trip |  |

### Other star systems

| World | Class | Ring | Gravity | Air | Hazard | Resources | Unlocks | Gear | Reach |
|---|---|---|---|---|---|---|---|---|---|
| Tessaly · Centauri | standard | Ring 1 | 1.1 g | Breathable, dense | Dense jungle, hostile fauna | Tessalite (living crystal) | Standard shields and transporter; capital seals | None (breathable) | Standard warp coil |
| Corvane · Centauri | standard | Ring 1 | 1.3 g | Thin | Tidally locked: burning day side, frozen night side | Corvane Starsteel | Standard belt and reactive armor, spinal mount | Thermal Weave + Cryo Heater | Standard warp coil |
| Kesh · Barnard | standard | Ring 1 | 0.7 g | None | Frozen dust storms, darkness | Kesh Frostglass | Cloaking devices | Cryo Heater | Standard warp coil |
| Ondra · Barnard | capital | Ring 1 | 1.6 g | None | Heavy gravity, iron storms | Ondrium | Capital alloy, capital hull plate, the Ondrium Drill | Gravity Anchor boots | Standard warp coil |
| Vael Prime · Vael | capital | Ring 2 | 0.9 g | Thin, charged | Crystal resonance storms that drain power | Vaelite | Capital circuits, coils, lenses, warp coil and fuel | Rad Shield | Standard warp coil + Jovian Deuterium |
| Sereth II · Sereth | capital | Ring 2 | 1.4 g | Toxic | Binary-star heat, lava seas | Sunforge ore | Capital reactor cores, engines, flak, heavy torpedoes | Thermal Weave (capital) | Capital warp coil |
| Nyx · Nyx Reach | supercapital | Ring 3 | 1.0 g | None | Pulsar radiation sweeps | Nyxium | Supercapital lenses, field matrices, reactor cores | Rad Shield (supercapital) | Capital warp coil + Vaelite fuel |
| Aurex Verge · Aurex Cluster | supercapital | Ring 3 | 1.2 g | Ionised | Induced-current lightning; metal gear overheats | Aurexite (natural superconductor) | Supercapital coils, capacitors, circuits, alloy | Grounding Harness | Capital warp coil + Vaelite fuel |
| Kharon Debris · Kharon Deep | strategic | Ring 4 | varies | — | Black-hole tides, time-slip, crushing gravity | Kharon Shard (exotic matter) | Strategic coils, capacitors, cores; strategic warp coil | Gravity Anchor + Rift Ward | Supercapital warp coil + Aurex plasma |
| Erebus Gate · Erebus Rift | strategic | Ring 4 | 0.8 g, shifting | Unstable | Reality tears that teleport and damage; hostile rift storms | Riftheart | Strategic circuits, lenses, field matrices, Riftsteel | Rift Ward | Supercapital warp coil + Aurex plasma |

## Ores and resources

| Resource | Class | World | Where / how | Rarity | Tool | Becomes | Used for |
|---|---|---|---|---|---|---|---|
| Bauxite | base | Overworld | Surface hills and badlands | Common | Stone pick | Aluminum ingot (Arc Refinery 2×, furnace 1×) | Light hull plating, frames, canopy frames, power cells |
| Titanium ore | base | Overworld | Deep caves, near diamond depth | Medium | Iron pick | Titanium ingot | Hull plate, ribs, casings, the Titanium Drill, the Assembly Core |
| Cobalt ore | base | Overworld | Mid depth, in veins | Medium | Iron pick | Cobalt ingot → magnet coil | Thrusters, engines, lift engines, tractor, warp coil |
| Silicon sand | base | Overworld | Deserts and beaches | Common | Shovel | Silicon wafer (Arc Refinery only) | Every circuit, so every console and seat |
| Lithium clay | base | Overworld | Clay beds near rivers and swamps | Medium | Shovel | Lithium dust → power cell | Power storage, phaser cells, suit power, Warp Plasma |
| Graphite | base | Overworld | Deep, near coal and diamonds | Medium | Iron pick | Graphite rods | Reactor control rods, engine nozzles, power breakers |
| Sulfur | base | Nether | Netherrack near lava lakes | Common | Iron pick | Sulfur crystal | Propellant, Warp Plasma, missiles, flak shells, decoys |
| Emberheart shard | light | Nether | Deep Nether near lava, as rare as Ancient Debris | Rare | Titanium Drill | Emberheart core (Arc Refinery) | The last piece: reactor core, life support, Cryo Heater |
| Void Crystal | light | End | Main End island (no Dragon needed) | Medium | Titanium Drill | Void Crystal, void lens | Light weapons, light warp coil, breach field, cosmetics |
| Resonite | light | End | Outer End islands, after the Dragon | Uncommon | Titanium Drill | Resonite shard | Light flak fuses, every Nullstar launcher |
| Solarite | light | Mercury | Sun-baked crust on the day side | Medium | Titanium Drill | Solarite crystal | Light field matrix, computer core, solar capacitors |
| Corrodium | light | Venus | Acid-etched plateaus | Medium | Titanium Drill | Corrodium plate (Fusion Forge) | Ablative plate, engine nozzles, Acid Seal |
| Helium-3 | light | Luna | Regolith, extracted by the Cryo Separator | Common | Shovel | He-3 canister | Fusion cells, light transporter, light tractor |
| Lunar regolith | light | Luna | Everywhere on Luna | Common | Shovel | Regolith glass, lunar ceramic | Science console, survey array, computer core, standard armor |
| Ferrocite | light | Mars | Red iron-oxide veins | Common | Titanium Drill | Ferrocite steel (Fusion Forge) | Standard alloy, blast door, light tractor and transporter |
| Perchlorate salt | light | Mars | Dry lake beds | Medium | Shovel | Oxidizer | Standard life support, Cryo Heater |
| Iridium | light | Asteroid Belt | Metallic asteroids | Medium | Mining Laser | Iridium ingot | Sensors, jammers, decoys, hull fields, advanced circuits |
| Nickel-iron | light | Asteroid Belt | Most asteroids | Common | Mining Laser | Nickel-iron ingot | Magazines, drone bays, bulk structure |
| Jovian Deuterium | standard | Jupiter | Skimmed from Jupiter or Saturn | Plentiful | Gas Skimmer | Deuterium canister | Standard-grade warp fuel |
| Pyroclast | standard | Io | Fresh lava flows | Medium | Ferrocite Drill | Pyroclast ingot | Standard propellant, flak, torpedo warheads |
| Cryonite | standard | Europa | Under the ice shelves | Medium | Ferrocite Drill | Cryonite crystal (Cryo Separator) | Superconducting coils, standard field matrix |
| Gauss Magnetite | standard | Ganymede | Magnetic stone fields | Medium | Ferrocite Drill | Gauss magnet | Superconducting coils, tractor, gravity, transporter, lift engines |
| Archive Quartz | standard | Callisto | Ancient crater walls | Uncommon | Ferrocite Drill | Archive crystal | Advanced circuits, pattern buffers, standard warp coil |
| Ring Ice | standard | Saturn | Skimmed from the rings | Plentiful | Gas Skimmer | Ring coolant | Standard reactor coolant, decoys |
| Tholin resin | standard | Titan | Methane lake shores | Common | Shovel | Polymer seal (Fusion Forge) | Standard seals: life support, survey, fuel tanks |
| Geyser Brine | standard | Enceladus | Around geyser vents | Medium | Cryo Separator | Brine crystal | Life support, standard and up |
| Pressure Diamond | standard | Uranus | Skimmed deep (diamond rain) | Uncommon | Gas Skimmer | Diamond lens (Lens Grinder) | Standard lenses, spinal mount, capital warp coil |
| Nitrogen Frost | standard | Triton | Geyser fields | Medium | Ferrocite Drill | Cryo-nitrogen | Standard stealth: jammer, decoy, cloak; launchers |
| Kuiper Dark Ice | standard | Pluto | Dark plains, rare deposits | Uncommon | Ferrocite Drill | Dark ice core | Standard warp coil, standard Nullstar |
| Tessalite | standard | Tessaly (Centauri) | Living crystal groves | Uncommon | Ferrocite Drill | Tessalite matrix | Standard field matrix, transporter; capital seals |
| Corvane Starsteel | standard | Corvane (Centauri) | Along the day/night line | Uncommon | Ferrocite Drill | Starsteel plate | Standard belt and reactive armor, spinal mount |
| Kesh Frostglass | standard | Kesh (Barnard) | Frozen dust dunes | Rare | Ferrocite Drill | Frostglass optic | Cloaking devices (every class) |
| Ondrium | capital | Ondra (Barnard) | Heavy iron cliffs | Uncommon | Ferrocite Drill | Ondrium plate (Fusion Forge) | Capital alloy, capital hull plate, the Ondrium Drill |
| Vaelite | capital | Vael Prime (Vael) | Resonant crystal spires | Rare | Ondrium Drill | Vaelite (Exotic Matter Crucible) | Capital circuits, coils, lenses, warp coil, fuel |
| Sunforge ore | capital | Sereth II (Sereth) | Lava-sea shores | Rare | Ondrium Drill | Sunforge core (Exotic Matter Crucible) | Capital reactor cores, propellant, heavy torpedoes |
| Nyxium | supercapital | Nyx (Nyx Reach) | Pulsar-scorched craters | Rare | Ondrium Drill | Nyxium lens and matrix (Stellar Foundry) | Supercapital lenses, field matrices, reactor cores |
| Aurexite | supercapital | Aurex Verge (Aurex Cluster) | Lightning-struck crystal plains | Rare | Ondrium Drill | Aurex lattice (Stellar Foundry) | Supercapital coils, capacitors, circuits, alloy, fuel |
| Kharon Shard | strategic | Kharon Debris (Kharon Deep) | Drifting debris at the event horizon | Very rare | Mining Laser (supercapital) | Exotic matter (Singularity Forge) | Strategic coils, capacitors, reactor cores, warp coil |
| Riftheart | strategic | Erebus Gate (Erebus Rift) | Inside rift tears, which close on a timer | Very rare | Aurex Drill | Rift essence (Singularity Forge) | Strategic circuits, lenses, field matrices, Riftsteel |

## Machines

| Machine | Class | Built from | Power | Does |
|---|---|---|---|---|
| Arc Refinery | base | Blast furnace, copper, Cobalt ingots | Furnace fuel or ship power | Ore → ingots and crystals at 2×; recycles slag. The only way to process Silicon, Sulfur and Emberheart. |
| Circuit Press | base | Iron, Aluminum, redstone, piston | Furnace fuel or ship power | Silicon wafer + copper → circuit board |
| Component Bench | base | Titanium, crafting table, circuit | None | Crafts every ship block from parts; cuts slopes and panels |
| Cryo Separator | light | Power cells, Aluminum, magnet coils | Base or ship power | He-3 from regolith; Cryonite, brine, nitrogen, deuterium |
| Fusion Forge | standard | Emberheart cores, Ferrocite steel, Graphite | High | Alloys: Ferrocite steel, Corrodium plate, polymer seal, Starsteel, Ondrium plate |
| Lens Grinder | standard | Ferrocite steel, Pressure Diamond, circuit | Medium | Diamond, Vaelite and higher lenses |
| Exotic Matter Crucible | capital | Superconducting coils, solar capacitors, Ondrium | Very high (capital reactor) | Contains and refines Vaelite and Sunforge |
| Quantum Fabricator | capital | Advanced circuits, Vaelite, Ondrium | Very high | Quantum circuits, Vaelite capacitors |
| Stellar Foundry | supercapital | Ondrium plate, Vaelite capacitors, Sunforge cores | Supercapital reactor | Nyxium and Aurexite: lattice circuits, Aurex coils, Nyx cores, Aurex-Ondrium plate, supercapital component parts |
| Singularity Forge | strategic | Aurex coils, Nyx cores, Aurex-Ondrium plate | Strategic reactor | Kharon Shard and Riftheart: rift circuits, exotic coils, singularity cores, Riftsteel, strategic component parts |

## Parts layer

| Family | Light | Standard | Capital | Supercapital | Strategic |
|---|---|---|---|---|---|
| Circuits | Circuit board: silicon wafer ×2, copper, redstone | Advanced circuit: circuits ×2, Archive Quartz, Iridium | Quantum circuit: advanced ×2, Vaelite | Lattice circuit: quantum ×2, Aurexite, Nyxium | Rift circuit: lattice ×2, Riftheart, Kharon Shard |
| Coils | Magnet coil: Cobalt ×3, copper | Superconducting coil: magnet coil, Cryonite, Gauss Magnetite | Resonant coil: SC coil, Vaelite | Aurex coil: resonant coil, Aurexite ×2 | Exotic field coil: Aurex coil, Kharon Shard |
| Energy storage | Power cell: Lithium ×2, Aluminum, copper | Solar capacitor: power cell, Solarite, Iridium | Vaelite capacitor: solar capacitor, Vaelite | Aurex capacitor: Vaelite capacitor, Aurexite, Nyxium | Singularity capacitor: Aurex capacitor, Kharon Shard |
| Reactor cores | Emberheart core: Emberheart, Graphite rods, Titanium | Fusion cell: He-3, Ferrocite steel, Emberheart | Sunforge core: Sunforge, Vaelite, fusion cells ×2 | Nyx core: Nyxium, Sunforge cores ×2 | Singularity core: Kharon Shard, Riftheart, Nyx cores ×2 |
| Lenses | Focusing lens: Nether quartz, glass, Aluminum (Void lens: + Void Crystal) | Diamond lens: Pressure Diamond, Solarite | Vaelite lens: diamond lens, Vaelite | Nyxium lens: Vaelite lens, Nyxium | Rift lens: Nyxium lens, Riftheart |
| Field matrix | Light field matrix: Void Crystal, Solarite | Standard field matrix: Cryonite, Tessalite | Resonant matrix: Vaelite, Ondrium | Nyx matrix: Nyxium, Aurex coil | Rift matrix: Riftheart, Kharon Shard |
| Structural alloy | Titanium casing: Titanium, Aluminum | Ferrocite steel: Ferrocite, Titanium | Ondrium plate: Ondrium, Sunforge | Aurex-Ondrium plate: Ondrium plate, Aurexite | Riftsteel: Aurex-Ondrium plate, Riftheart, Kharon Shard |
| Seals | Kelp seal: kelp or slime, Aluminum | Polymer seal: Tholin resin | Tessalite seal: Tessalite, polymer seal | Aurex seal: Aurexite, Tessalite seal | Rift seal: Riftheart, Aurex seal |

## Warp and fuel

| Coil | Charge rating (W) | Reaches | Gate material | Fuel grade | Fuel made from |
|---|---|---|---|---|---|
| light | 50 | All of Sol | Void Crystal (End) | Warp Plasma | Sulfur + Lithium, Arc Refinery |
| standard | 100 | Ring 1: Centauri, Barnard · Ring 2: Vael | Kuiper Dark Ice (Pluto), Archive Quartz (Callisto) | Jovian Deuterium | Gas Skimmer at Jupiter or Saturn |
| capital | 400 | Ring 2: Sereth · Ring 3: Nyx Reach, Aurex Cluster | Vaelite (Vael), Pressure Diamond (Uranus) | Vaelite fuel rod | Vaelite, Exotic Matter Crucible |
| supercapital | 1,600 | Ring 4: Kharon Deep, Erebus Rift | Aurexite (Aurex), Nyxium (Nyx) | Aurex plasma | Aurexite + deuterium, Stellar Foundry |
| strategic | 6,400 | Everywhere, in the fewest and longest jumps | Kharon Shard, Riftheart | Singularity fuel cell | Kharon Shard, Singularity Forge |

## Suits, drills and ship tools

| Suit module | Protects against | Made from |
|---|---|---|
| Base space suit | Vacuum: Luna, Mars, the Belt | Aluminum, Titanium, glass, power cell (exists; re-cost) |
| Thermal Weave | Heat: Mercury, Venus, Io, Corvane day, Sereth | Solarite, Graphite, Lithium cell |
| Acid Seal | Venus acid | Corrodium, polymer seal |
| Cryo Heater | Deep cold: outer Sol moons, Pluto, Kesh | Emberheart, Perchlorate (Mars), power cell |
| Rad Shield | Radiation: Io, Jupiter orbit, Vael, Nyx | Iridium, Graphite, Ferrocite steel |
| Gravity Anchor boots | Heavy gravity: Ondra, Kharon | Gauss Magnetite, Ondrium, SC coil |
| Grounding Harness | Induced lightning: Aurex Verge | Aurexite, polymer seal, Graphite |
| Rift Ward | Reality tears: Erebus, Kharon | Aurex coil, Nyx matrix, Vaelite |

| Tool | Mines | Made from |
|---|---|---|
| Titanium Drill | Emberheart, End ores, inner-Sol ores | Titanium ×3, magnet coil, power cell |
| Ferrocite Drill | Outer Sol and Ring 1 ores, including Ondrium | Ferrocite steel, SC coil, solar capacitor |
| Ondrium Drill | Vaelite, Sunforge, Nyxium, Aurexite | Ondrium plate, resonant coil, fusion cell |
| Aurex Drill | Riftheart | Aurex-Ondrium plate, Aurex coil, Nyx core |
| Mining Laser (ship, 5 classes) | Asteroids; Kharon debris needs supercapital | Lens, coil and cell of its class |
| Gas Skimmer (ship, S/C) | Deuterium, Ring Ice, Pressure Diamond | Coil, alloy and seal of its class |

## Every block and item

273 rows: 229 existing blocks and items, plus planned and new ones. **First ship** marks the parts needed for the first ship.

| Id | Name | Category | Class | Made from | Worlds | Machine | Notes |
|---|---|---|---|---|---|---|---|
| `hull_plate` | Hull plate | Structure | base | Aluminum ×4, Titanium → 8 | Overworld | Component Bench | **First ship** |
| `hull_plating` | Hull plating | Structure | base | Aluminum ×2, iron nugget → 8 | Overworld | Component Bench | **First ship** |
| `hull_slope` | Hull slope | Structure | base | Cut from hull plate | Overworld | Component Bench |  |
| `hull_slope_inverted` | Hull slope (inverted) | Structure | base | Cut from hull plate | Overworld | Component Bench |  |
| `bulkhead_plating` | Bulkhead plating | Structure | base | Titanium ×2, hull plate | Overworld | Component Bench |  |
| `structural_rib` | Structural rib | Structure | base | Titanium ×3 | Overworld | Component Bench | **First ship** |
| `catwalk` | Catwalk | Structure | base | Aluminum, iron bars | Overworld | Component Bench |  |
| `grate` | Grate | Structure | base | Aluminum, iron bars | Overworld | Component Bench |  |
| `wall_panel` | Wall panel | Structure | base | Aluminum, any dye | Overworld | Component Bench |  |
| `light_strip` | Light strip | Structure | base | Aluminum, glowstone dust | Overworld, Nether | Component Bench |  |
| `canopy_glass` | Canopy glass | Structure | base | Glass ×4, Aluminum | Overworld | Component Bench | **First ship** |
| `canopy_slope` | Canopy slope | Structure | base | Cut from canopy glass | Overworld | Component Bench |  |
| `viewport` | Viewport | Structure | base | Glass, Titanium frame | Overworld | Component Bench |  |
| `viewport_panel` | Viewport panel | Structure | base | Glass, Titanium frame | Overworld | Component Bench |  |
| `turbolift` | Turbolift | Structure | base | Magnet coil, Titanium, circuit | Overworld | Component Bench |  |
| `hull_marking_light` | Hull marking (light) | Cosmetic | light | Aluminum, dyes | Overworld | Component Bench |  |
| `hull_marking` | Hull marking | Cosmetic | standard | Aluminum, dyes, Void Crystal glow | Overworld, End | Component Bench |  |
| `spall_liner` | Spall liner | Armor | base | Aluminum mesh, string | Overworld | Component Bench |  |
| `ablative_plate` | Ablative plate | Armor | light | Corrodium plate, Graphite, Titanium | Venus, Overworld | Component Bench |  |
| `reactive_plate` | Reactive plate | Armor | standard | Ferrocite steel, Corvane Starsteel, Sulfur charges | Mars, Corvane (Centauri), Nether | Component Bench |  |
| `belt_armor` | Belt armor | Armor | standard | Ferrocite steel, lunar ceramic, Corvane Starsteel, Iridium | Mars, Luna, Corvane (Centauri), Asteroid Belt | Component Bench |  |
| `capital_hull_plate` | Capital hull plate | Armor | capital | Ondrium plate, Ferrocite steel | Ondra (Barnard), Mars | Component Bench |  |
| `capital_armor` | Capital armor | Armor | capital | Ondrium plate ×2, Sunforge, resonant matrix | Ondra (Barnard), Sereth II (Sereth), Vael Prime (Vael) | Component Bench |  |
| `supercapital_hull_plate` | Supercapital hull plate | Armor | supercapital | Aurex-Ondrium plate, Ondrium plate | Aurex Verge (Aurex Cluster), Ondra (Barnard) | Stellar Foundry + Component Bench |  |
| `supercapital_armor` | Supercapital armor | Armor | supercapital | Aurex-Ondrium plate ×2, Nyx matrix | Aurex Verge (Aurex Cluster), Ondra (Barnard), Nyx (Nyx Reach) | Stellar Foundry + Component Bench |  |
| `strategic_hull_plate` | Strategic hull plate | Armor | strategic | Riftsteel, Aurex-Ondrium plate | Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep), Aurex Verge (Aurex Cluster) | Singularity Forge + Component Bench |  |
| `strategic_armor` | Strategic armor | Armor | strategic | Riftsteel ×2, Rift matrix, Kharon Shard | Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep) | Singularity Forge + Component Bench |  |
| `pressure_door` | Pressure door | Atmosphere | base | Titanium, circuit, kelp seal | Overworld | Component Bench |  |
| `blast_door` | Blast door | Atmosphere | light | Ferrocite steel ×4, Titanium, circuit | Mars, Overworld | Component Bench |  |
| `airlock_controller` | Airlock controller | Atmosphere | base | Circuits ×2, Titanium | Overworld | Component Bench |  |
| `atmosphere_vent` | Atmosphere vent | Atmosphere | base | Aluminum, magnet coil | Overworld | Component Bench | **First ship** |
| `breach_field` | Breach field | Atmosphere | light | Void Crystal, circuit, power cell | End, Overworld | Component Bench |  |
| `life_support_unit_light` | Life support (light) | Life support | light | Circuit, power cell, Emberheart shard, atmosphere vent | Overworld, Nether | Component Bench | **First ship** |
| `life_support_unit` | Life support | Life support | standard | Polymer seal, Advanced circuit, Perchlorate, Geyser Brine | Titan, Callisto, Asteroid Belt, Mars, Enceladus | Component Bench |  |
| `life_support_unit_capital` | Life support (capital) | Life support | capital | Tessalite seal, Quantum circuit, Geyser Brine ×4 | Tessaly (Centauri), Vael Prime (Vael), Callisto, Enceladus | Component Bench |  |
| `life_support_unit_supercapital` | Life support (supercapital) | Life support | supercapital | Aurex seal, Lattice circuit, Geyser Brine ×8 | Aurex Verge (Aurex Cluster), Nyx (Nyx Reach), Enceladus | Stellar Foundry + Component Bench |  |
| `life_support_unit_strategic` | Life support (strategic) | Life support | strategic | Rift seal, Rift circuit, Geyser Brine ×16 | Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep), Enceladus | Singularity Forge + Component Bench |  |
| `gravity_generator` | Artificial gravity | Life support | standard | Superconducting coil, Fusion cell, Gauss Magnetite ×2 | Europa, Ganymede, Luna, Mars, Nether | Component Bench |  |
| `gravity_generator_capital` | Artificial gravity (capital) | Life support | capital | Resonant coil, Sunforge core, Gauss Magnetite ×4 | Vael Prime (Vael), Europa, Sereth II (Sereth), Ganymede | Component Bench |  |
| `gravity_generator_supercapital` | Artificial gravity (supercapital) | Life support | supercapital | Aurex coil, Nyx core, Gauss Magnetite ×6 | Aurex Verge (Aurex Cluster), Nyx (Nyx Reach), Sereth II (Sereth), Ganymede | Stellar Foundry + Component Bench |  |
| `gravity_generator_strategic` | Artificial gravity (strategic) | Life support | strategic | Exotic field coil, Singularity core, Gauss Magnetite ×8 | Kharon Debris (Kharon Deep), Erebus Gate (Erebus Rift), Ganymede | Singularity Forge + Component Bench |  |
| `reactor_core_light` | Reactor core (light) | Power | light | Emberheart core, Titanium casing ×4, Graphite rods ×2, circuit | Overworld, Nether | Component Bench | **First ship** |
| `reactor_core` | Reactor core | Power | standard | Fusion cell, Ferrocite steel, Advanced circuit, Ring Ice coolant | Luna, Mars, Nether, Callisto, Asteroid Belt, Saturn | Component Bench |  |
| `reactor_core_capital` | Reactor core (capital) | Power | capital | Sunforge core, Ondrium plate, Quantum circuit, Cryonite coolant | Sereth II (Sereth), Vael Prime (Vael), Ondra (Barnard), Callisto, Europa | Component Bench |  |
| `reactor_core_supercapital` | Reactor core (supercapital) | Power | supercapital | Nyx core, Aurex-Ondrium plate, Lattice circuit, Aurex coolant lattice | Nyx (Nyx Reach), Sereth II (Sereth), Aurex Verge (Aurex Cluster), Ondra (Barnard) | Stellar Foundry + Component Bench |  |
| `reactor_core_strategic` | Reactor core (strategic) | Power | strategic | Singularity core, Riftsteel, Rift circuit, Aurex coolant lattice | Kharon Debris (Kharon Deep), Erebus Gate (Erebus Rift), Aurex Verge (Aurex Cluster) | Singularity Forge + Component Bench |  |
| `power_storage_light` | Power storage (light) | Power | light | Power cells ×2, Aluminum | Overworld | Component Bench | **First ship** |
| `power_storage` | Power storage | Power | standard | Solar capacitor ×2, Ferrocite steel | Mercury, Asteroid Belt, Mars | Component Bench |  |
| `power_storage_capital` | Power storage (capital) | Power | capital | Vaelite capacitor ×2, Ondrium plate | Vael Prime (Vael), Ondra (Barnard) | Component Bench |  |
| `power_storage_supercapital` | Power storage (supercapital) | Power | supercapital | Aurex capacitor ×2, Aurex-Ondrium plate | Aurex Verge (Aurex Cluster), Nyx (Nyx Reach), Ondra (Barnard) | Stellar Foundry + Component Bench |  |
| `power_storage_strategic` | Power storage (strategic) | Power | strategic | Singularity capacitor ×2, Riftsteel | Kharon Debris (Kharon Deep), Erebus Gate (Erebus Rift) | Singularity Forge + Component Bench |  |
| `power_conduit` | Power conduit | Power | base | Copper, Aluminum → 8 | Overworld | Component Bench | **First ship** |
| `power_conduit_supercapital` | Power conduit (supercapital) | Power | supercapital | Aurex coil, Aurex-Ondrium plate → 4 | Aurex Verge (Aurex Cluster), Ondra (Barnard) | Stellar Foundry + Component Bench |  |
| `power_conduit_strategic` | Power conduit (strategic) | Power | strategic | Exotic field coil, Riftsteel → 4 | Kharon Debris (Kharon Deep), Erebus Gate (Erebus Rift) | Singularity Forge + Component Bench |  |
| `power_breaker` | Power breaker | Power | base | Copper, circuit, Graphite | Overworld | Component Bench |  |
| `power_breaker_supercapital` | Power breaker (supercapital) | Planned · five-class | supercapital | Lattice circuit, Aurex coil, Aurex-Ondrium plate (planned W2, not in the game yet) | Aurex Verge (Aurex Cluster), Nyx (Nyx Reach), Ondra (Barnard) | Stellar Foundry + Component Bench | planned |
| `power_breaker_strategic` | Power breaker (strategic) | Planned · five-class | strategic | Rift circuit, exotic field coil, Riftsteel (planned W2, not in the game yet) | Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep) | Singularity Forge + Component Bench | planned |
| `coolant_conduit` | Coolant conduit | Power | base | Aluminum, copper, water bucket | Overworld | Component Bench |  |
| `emergency_cable` | Emergency cable | Power | base | Copper ×3, Lithium | Overworld | Component Bench |  |
| `power_generator` | Power generator | Developer | not craftable | Developer or test block; not in Survival recipes (confirm) |  | — |  |
| `power_consumer` | Power consumer | Developer | not craftable | Developer or test block; not in Survival recipes (confirm) |  | — |  |
| `slag` | Slag | Salvage | not craftable | Left by damage; recycle in the Arc Refinery for scrap metal |  | Arc Refinery (recycle) |  |
| `thruster_light` | Thruster (light) | Propulsion | light | Magnet coil, Titanium, Sulfur | Overworld, Nether | Component Bench | **First ship** |
| `thruster` | Thruster | Propulsion | standard | Superconducting coil, Ferrocite steel, Pyroclast | Europa, Ganymede, Mars, Io | Component Bench |  |
| `thruster_capital` | Thruster (capital) | Propulsion | capital | Resonant coil, Ondrium plate, Sunforge | Vael Prime (Vael), Europa, Ondra (Barnard), Sereth II (Sereth) | Component Bench |  |
| `thruster_supercapital` | Thruster (supercapital) | Propulsion | supercapital | Aurex coil, Aurex-Ondrium plate, Nyxium | Aurex Verge (Aurex Cluster), Ondra (Barnard), Nyx (Nyx Reach) | Stellar Foundry + Component Bench |  |
| `thruster_strategic` | Thruster (strategic) | Propulsion | strategic | Exotic field coil, Riftsteel, Riftheart | Kharon Debris (Kharon Deep), Erebus Gate (Erebus Rift) | Singularity Forge + Component Bench |  |
| `main_engine_light` | Main engine (light) | Propulsion | light | Magnet coils ×2, Titanium, Graphite nozzle, Sulfur | Overworld, Nether | Component Bench | **First ship** |
| `main_engine` | Main engine | Propulsion | standard | Superconducting coil ×2, Ferrocite steel, Pyroclast, Corrodium nozzle | Europa, Ganymede, Mars, Io, Venus | Component Bench |  |
| `main_engine_capital` | Main engine (capital) | Propulsion | capital | Resonant coil ×2, Ondrium plate, Sunforge, Sunforge core | Vael Prime (Vael), Europa, Ondra (Barnard), Sereth II (Sereth) | Component Bench |  |
| `main_engine_supercapital` | Main engine (supercapital) | Propulsion | supercapital | Aurex coil ×2, Aurex-Ondrium plate, Nyxium, Nyx core | Aurex Verge (Aurex Cluster), Ondra (Barnard), Nyx (Nyx Reach), Sereth II (Sereth) | Stellar Foundry + Component Bench |  |
| `main_engine_strategic` | Main engine (strategic) | Propulsion | strategic | Exotic field coil ×2, Riftsteel, Riftheart, Singularity core | Kharon Debris (Kharon Deep), Erebus Gate (Erebus Rift) | Singularity Forge + Component Bench |  |
| `lift_engine_light` | Lift engine (light) | Propulsion | light | Magnet coil, Aluminum, Sulfur | Overworld, Nether | Component Bench | **First ship** |
| `lift_engine` | Lift engine | Propulsion | standard | Superconducting coil, Ferrocite steel, Gauss Magnetite | Europa, Ganymede, Mars | Component Bench |  |
| `lift_engine_capital` | Lift engine (capital) | Propulsion | capital | Resonant coil, Ondrium plate, Gauss Magnetite | Vael Prime (Vael), Europa, Ondra (Barnard), Ganymede | Component Bench |  |
| `lift_engine_supercapital` | Lift engine (supercapital) | Propulsion | supercapital | Aurex coil, Aurex-Ondrium plate, Gauss Magnetite | Aurex Verge (Aurex Cluster), Ondra (Barnard), Ganymede | Stellar Foundry + Component Bench |  |
| `lift_engine_strategic` | Lift engine (strategic) | Propulsion | strategic | Exotic field coil, Riftsteel, Gauss Magnetite | Kharon Debris (Kharon Deep), Erebus Gate (Erebus Rift), Ganymede | Singularity Forge + Component Bench |  |
| `warp_coil_light` | Warp coil (light) | Propulsion | light | Magnet coils ×4, Void Crystal, power cell | Overworld, End | Component Bench |  |
| `warp_coil` | Warp coil | Propulsion | standard | Superconducting coil ×4, Kuiper Dark Ice, Archive Quartz, Ferrocite steel | Europa, Ganymede, Pluto, Callisto, Mars | Component Bench |  |
| `warp_coil_capital` | Warp coil (capital) | Propulsion | capital | Resonant coil ×4, Vaelite, Pressure Diamond, Ondrium plate | Vael Prime (Vael), Europa, Uranus, Ondra (Barnard) | Component Bench |  |
| `warp_coil_supercapital` | Warp coil (supercapital) | Propulsion | supercapital | Aurex coil ×4, Aurexite, Nyxium, Aurex-Ondrium plate | Aurex Verge (Aurex Cluster), Nyx (Nyx Reach), Ondra (Barnard) | Stellar Foundry + Component Bench |  |
| `warp_coil_strategic` | Warp coil (strategic) | Propulsion | strategic | Exotic field coil ×4, Kharon Shard, Riftheart, Riftsteel | Kharon Debris (Kharon Deep), Erebus Gate (Erebus Rift) | Singularity Forge + Component Bench |  |
| `ship_assembly_core` | Ship Assembly Core | Command | base | Titanium ×4, circuit, redstone (exists today with iron, copper, redstone; re-cost) | Overworld | Crafting table | **First ship** |
| `conn_seat` | Conn seat | Command | base | Circuits ×2, Aluminum, wool | Overworld | Component Bench | **First ship** |
| `conn_seat_back` | Conn seat back | Command | base | Part of the conn seat | Overworld | Component Bench |  |
| `helm_console` | Helm console | Command | base | Circuits ×2, Aluminum, glass | Overworld | Component Bench | **First ship** |
| `command_chair` | Command chair | Command | base | Titanium, wool, circuits ×2 | Overworld | Component Bench |  |
| `command_chair_back` | Command chair back | Command | base | Part of the command chair | Overworld | Component Bench |  |
| `captain_console` | Captain console | Command | base | Circuits ×3, Titanium | Overworld | Component Bench |  |
| `tactical_console` | Tactical console | Command | base | Circuits ×2, focusing lens | Overworld, Nether | Component Bench |  |
| `engineering_console` | Engineering console | Command | base | Circuits ×2, power cell | Overworld | Component Bench |  |
| `damage_control_console` | Damage control console | Command | base | Circuit, Titanium | Overworld | Component Bench |  |
| `operations_console` | Operations console | Command | base | Circuits ×2 | Overworld | Component Bench |  |
| `science_console` | Science console | Command | light | Circuit, silicon wafer, regolith glass | Overworld, Luna | Component Bench |  |
| `defense_console` | Defense console | Command | light | Circuit, Void Crystal | Overworld, End | Component Bench |  |
| `transporter_console` | Transporter console | Command | light | Circuits ×2, regolith glass | Overworld, Luna | Component Bench |  |
| `hangar_console` | Hangar console | Command | base | Circuit, Titanium | Overworld | Component Bench |  |
| `automation_console` | Automation console | Command | light | Circuits ×4, Iridium | Overworld, Asteroid Belt | Component Bench |  |
| `viewscreen` | Viewscreen | Command | base | Silicon panel, glowstone, circuit | Overworld, Nether | Component Bench |  |
| `viewscreen_console` | Viewscreen console | Command | base | Silicon panel, glowstone, circuits ×2 | Overworld, Nether | Component Bench |  |
| `hull_camera` | Hull camera | Command | base | Focusing lens, circuit | Overworld, Nether | Component Bench |  |
| `computer_core` | Computer core (Lumen) | Command | light | Circuits ×4, Solarite, regolith glass (five classes if OD-5 says yes) | Overworld, Mercury, Luna | Component Bench |  |
| `computer_station` | Computer station | Command | base | Circuit, glass, Aluminum (needs a computer core aboard) | Overworld | Component Bench |  |
| `holo_projector` | Holo projector | Command | standard | Diamond lens, Advanced circuit ×2 | Uranus, Mercury, Callisto, Asteroid Belt | Component Bench |  |
| `holo_projector_capital` | Holo projector (capital) | Command | capital | Vaelite lens, Quantum circuit ×2 | Vael Prime (Vael), Uranus, Callisto | Component Bench |  |
| `holo_projector_supercapital` | Holo projector (supercapital) | Command | supercapital | Nyxium lens, Lattice circuit ×2 | Nyx (Nyx Reach), Aurex Verge (Aurex Cluster) | Stellar Foundry + Component Bench |  |
| `holo_projector_strategic` | Holo projector (strategic) | Command | strategic | Rift lens, Rift circuit ×2 | Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep) | Singularity Forge + Component Bench |  |
| `phaser_array_light` | Phaser array (light) | Weapons | light | Focusing lens, power cell, circuit, Titanium | Overworld, Nether | Component Bench | **First ship** |
| `phaser_array` | Phaser array | Weapons | standard | Diamond lens, Solar capacitor, Advanced circuit | Uranus, Mercury, Asteroid Belt, Callisto | Component Bench |  |
| `phaser_array_capital` | Phaser array (capital) | Weapons | capital | Vaelite lens, Vaelite capacitor, Quantum circuit | Vael Prime (Vael), Uranus, Callisto | Component Bench |  |
| `phaser_array_supercapital` | Phaser array (supercapital) | Weapons | supercapital | Nyxium lens, Aurex capacitor, Lattice circuit | Nyx (Nyx Reach), Aurex Verge (Aurex Cluster) | Stellar Foundry + Component Bench |  |
| `phaser_array_strategic` | Phaser array (strategic) | Weapons | strategic | Rift lens, Singularity capacitor, Rift circuit | Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep) | Singularity Forge + Component Bench |  |
| `beam_mount_light` | Beam mount (light) | Weapons | light | Void lens, power cell | End, Overworld | Component Bench |  |
| `beam_mount` | Beam mount | Weapons | standard | Diamond lens ×2, Superconducting coil | Uranus, Mercury, Europa, Ganymede | Component Bench |  |
| `beam_mount_capital` | Beam mount (capital) | Weapons | capital | Vaelite lens ×2, Resonant coil | Vael Prime (Vael), Uranus, Europa | Component Bench |  |
| `beam_mount_supercapital` | Beam mount (supercapital) | Weapons | supercapital | Nyxium lens ×2, Aurex coil | Nyx (Nyx Reach), Aurex Verge (Aurex Cluster) | Stellar Foundry + Component Bench |  |
| `beam_mount_strategic` | Beam mount (strategic) | Weapons | strategic | Rift lens ×2, Exotic field coil | Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep) | Singularity Forge + Component Bench |  |
| `flak_cannon_light` | Flak cannon (light) | Weapons | light | Titanium barrel, Sulfur, Resonite fuse | Overworld, Nether, End | Component Bench |  |
| `flak_cannon` | Flak cannon | Weapons | standard | Ferrocite steel, Pyroclast, Iridium | Mars, Io, Asteroid Belt | Component Bench |  |
| `flak_cannon_capital` | Flak cannon (capital) | Weapons | capital | Ondrium plate, Sunforge, Quantum circuit | Ondra (Barnard), Sereth II (Sereth), Vael Prime (Vael), Callisto | Component Bench |  |
| `flak_cannon_supercapital` | Flak cannon (supercapital) | Weapons | supercapital | Aurex-Ondrium plate, Nyxium, Lattice circuit | Aurex Verge (Aurex Cluster), Ondra (Barnard), Nyx (Nyx Reach) | Stellar Foundry + Component Bench |  |
| `flak_cannon_strategic` | Flak cannon (strategic) | Weapons | strategic | Riftsteel, Riftheart, Rift circuit | Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep) | Singularity Forge + Component Bench |  |
| `launcher_mount_light` | Launcher (light) | Weapons | light | Titanium, circuit, Void Crystal guidance | Overworld, End | Component Bench |  |
| `launcher_mount` | Launcher | Weapons | standard | Ferrocite steel, Advanced circuit, Nitrogen Frost | Mars, Callisto, Asteroid Belt, Triton | Component Bench |  |
| `launcher_mount_capital` | Launcher (capital) | Weapons | capital | Ondrium plate, Quantum circuit, Resonant coil | Ondra (Barnard), Vael Prime (Vael), Callisto, Europa | Component Bench |  |
| `launcher_mount_supercapital` | Launcher (supercapital) | Weapons | supercapital | Aurex-Ondrium plate, Lattice circuit, Aurex coil | Aurex Verge (Aurex Cluster), Ondra (Barnard), Nyx (Nyx Reach) | Stellar Foundry + Component Bench |  |
| `launcher_mount_strategic` | Launcher (strategic) | Weapons | strategic | Riftsteel, Rift circuit, Exotic field coil | Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep) | Singularity Forge + Component Bench |  |
| `launcher_magazine_light` | Magazine (light) | Weapons | light | Titanium ×4 | Overworld | Component Bench |  |
| `launcher_magazine` | Magazine | Weapons | standard | Ferrocite steel ×4 | Mars | Component Bench |  |
| `launcher_magazine_capital` | Magazine (capital) | Weapons | capital | Ondrium plate ×4 | Ondra (Barnard) | Component Bench |  |
| `launcher_magazine_supercapital` | Magazine (supercapital) | Weapons | supercapital | Aurex-Ondrium plate ×4 | Aurex Verge (Aurex Cluster), Ondra (Barnard) | Stellar Foundry + Component Bench |  |
| `launcher_magazine_strategic` | Magazine (strategic) | Weapons | strategic | Riftsteel ×4 | Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep) | Singularity Forge + Component Bench |  |
| `pointdefense_mount_light` | Point defense (light) | Weapons | light | Void lens, magnet coil | End, Overworld | Component Bench |  |
| `pointdefense_mount` | Point defense | Weapons | standard | Diamond lens, Iridium | Uranus, Mercury, Asteroid Belt | Component Bench |  |
| `pointdefense_mount_capital` | Point defense (capital) | Weapons | capital | Vaelite lens, Quantum circuit | Vael Prime (Vael), Uranus, Callisto | Component Bench |  |
| `pointdefense_mount_supercapital` | Point defense (supercapital) | Weapons | supercapital | Nyxium lens, Lattice circuit | Nyx (Nyx Reach), Aurex Verge (Aurex Cluster) | Stellar Foundry + Component Bench |  |
| `pointdefense_mount_strategic` | Point defense (strategic) | Weapons | strategic | Rift lens, Rift circuit | Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep) | Singularity Forge + Component Bench |  |
| `nullstar_launcher_light` | Nullstar launcher (light) | Weapons | light | Resonite, Void Crystal ×4 | End | Component Bench |  |
| `nullstar_launcher` | Nullstar launcher | Weapons | standard | Kuiper Dark Ice, Resonite, Superconducting coil | Pluto, End, Europa, Ganymede | Component Bench |  |
| `nullstar_launcher_capital` | Nullstar launcher (capital) | Weapons | capital | Vaelite, Resonite, Resonant coil | Vael Prime (Vael), End, Europa | Component Bench |  |
| `nullstar_launcher_supercapital` | Nullstar launcher (supercapital) | Weapons | supercapital | Nyxium, Resonite ×4, Aurex coil | Nyx (Nyx Reach), End, Aurex Verge (Aurex Cluster) | Stellar Foundry + Component Bench |  |
| `nullstar_launcher_strategic` | Nullstar launcher (strategic) | Weapons | strategic | Kharon Shard, Resonite ×8, Exotic field coil | Kharon Debris (Kharon Deep), End | Singularity Forge + Component Bench |  |
| `spinal_mount` | Spinal mount | Weapons | standard | Diamond lens ×4, Fusion cell, Superconducting coil ×4, Corvane Starsteel | Uranus, Mercury, Luna, Mars, Nether, Europa, Ganymede, Corvane (Centauri) | Component Bench |  |
| `spinal_mount_capital` | Spinal mount (capital) | Weapons | capital | Vaelite lens ×4, Sunforge core, Resonant coil ×4, Ondrium plate | Vael Prime (Vael), Uranus, Sereth II (Sereth), Europa, Ondra (Barnard) | Component Bench |  |
| `spinal_mount_supercapital` | Spinal mount (supercapital) | Weapons | supercapital | Nyxium lens ×4, Nyx core, Aurex coil ×4, Aurex-Ondrium plate | Nyx (Nyx Reach), Sereth II (Sereth), Aurex Verge (Aurex Cluster), Ondra (Barnard) | Stellar Foundry + Component Bench |  |
| `spinal_mount_strategic` | Spinal mount (strategic) | Weapons | strategic | Rift lens ×4, Singularity core, Exotic field coil ×4, Riftsteel | Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep) | Singularity Forge + Component Bench |  |
| `shield_emitter_light` | Shield emitter (light) | Defense | light | Light field matrix, circuit | End, Mercury, Overworld | Component Bench |  |
| `shield_emitter` | Shield emitter | Defense | standard | Standard field matrix, Superconducting coil | Europa, Tessaly (Centauri), Ganymede | Component Bench |  |
| `shield_emitter_capital` | Shield emitter (capital) | Defense | capital | Resonant matrix, Resonant coil | Vael Prime (Vael), Ondra (Barnard), Europa | Component Bench |  |
| `shield_emitter_supercapital` | Shield emitter (supercapital) | Defense | supercapital | Nyx matrix, Aurex coil | Nyx (Nyx Reach), Aurex Verge (Aurex Cluster) | Stellar Foundry + Component Bench |  |
| `shield_emitter_strategic` | Shield emitter (strategic) | Defense | strategic | Rift matrix, Exotic field coil | Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep) | Singularity Forge + Component Bench |  |
| `hull_field_emitter_light` | Hull field emitter (light) | Defense | light | Iridium, light field matrix | Asteroid Belt, End, Mercury | Component Bench |  |
| `hull_field_emitter` | Hull field emitter | Defense | standard | Standard field matrix, Ferrocite steel | Europa, Tessaly (Centauri), Mars | Component Bench |  |
| `hull_field_emitter_capital` | Hull field emitter (capital) | Defense | capital | Resonant matrix, Ondrium plate | Vael Prime (Vael), Ondra (Barnard) | Component Bench |  |
| `hull_field_emitter_supercapital` | Hull field emitter (supercapital) | Defense | supercapital | Nyx matrix, Aurex-Ondrium plate | Nyx (Nyx Reach), Aurex Verge (Aurex Cluster), Ondra (Barnard) | Stellar Foundry + Component Bench |  |
| `hull_field_emitter_strategic` | Hull field emitter (strategic) | Defense | strategic | Rift matrix, Riftsteel | Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep) | Singularity Forge + Component Bench |  |
| `cloaking_device_light` | Cloaking device (light) | Stealth | light | Kesh Frostglass, Void Crystal, circuit (question 4) | Kesh (Barnard), End | Component Bench |  |
| `cloaking_device` | Cloaking device | Stealth | standard | Kesh Frostglass ×2, Nitrogen Frost, Advanced circuit | Kesh (Barnard), Triton, Callisto, Asteroid Belt | Component Bench |  |
| `cloaking_device_capital` | Cloaking device (capital) | Stealth | capital | Kesh Frostglass ×3, Vaelite, Quantum circuit | Kesh (Barnard), Vael Prime (Vael), Callisto | Component Bench |  |
| `cloaking_device_supercapital` | Cloaking device (supercapital) | Stealth | supercapital | Kesh Frostglass ×4, Aurexite, Lattice circuit | Kesh (Barnard), Aurex Verge (Aurex Cluster), Nyx (Nyx Reach) | Stellar Foundry + Component Bench |  |
| `cloaking_device_strategic` | Cloaking device (strategic) | Stealth | strategic | Kesh Frostglass ×5, Riftheart, Rift circuit | Kesh (Barnard), Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep) | Singularity Forge + Component Bench |  |
| `jammer_array_light` | Jammer (light) | Stealth | light | Iridium, circuit | Asteroid Belt, Overworld | Component Bench |  |
| `jammer_array` | Jammer | Stealth | standard | Nitrogen Frost, Advanced circuit | Triton, Callisto, Asteroid Belt | Component Bench |  |
| `jammer_array_capital` | Jammer (capital) | Stealth | capital | Vaelite, Quantum circuit | Vael Prime (Vael), Callisto | Component Bench |  |
| `jammer_array_supercapital` | Jammer (supercapital) | Stealth | supercapital | Aurexite, Lattice circuit | Aurex Verge (Aurex Cluster), Nyx (Nyx Reach) | Stellar Foundry + Component Bench |  |
| `jammer_array_strategic` | Jammer (strategic) | Stealth | strategic | Riftheart, Rift circuit | Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep) | Singularity Forge + Component Bench |  |
| `decoy_launcher_light` | Decoy launcher (light) | Stealth | light | Iridium, Sulfur | Asteroid Belt, Nether | Component Bench |  |
| `decoy_launcher` | Decoy launcher | Stealth | standard | Nitrogen Frost, Ring Ice | Triton, Saturn | Component Bench |  |
| `decoy_launcher_capital` | Decoy launcher (capital) | Stealth | capital | Vaelite, Vaelite capacitor | Vael Prime (Vael) | Component Bench |  |
| `decoy_launcher_supercapital` | Decoy launcher (supercapital) | Stealth | supercapital | Aurexite, Aurex capacitor | Aurex Verge (Aurex Cluster), Nyx (Nyx Reach) | Stellar Foundry + Component Bench |  |
| `decoy_launcher_strategic` | Decoy launcher (strategic) | Stealth | strategic | Riftheart, Singularity capacitor | Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep) | Singularity Forge + Component Bench |  |
| `brig_field` | Brig field | Defense | light | Light field matrix, Titanium | End, Mercury, Overworld | Component Bench |  |
| `brig_receiver` | Brig receiver | Defense | light | Light field matrix, circuit | End, Mercury, Overworld | Component Bench |  |
| `search_array_light` | Search array (light) | Sensors | light | Iridium, focusing lens, circuit | Asteroid Belt, Overworld, Nether | Component Bench |  |
| `search_array` | Search array | Sensors | standard | Diamond lens, Advanced circuit | Uranus, Mercury, Callisto, Asteroid Belt | Component Bench |  |
| `search_array_capital` | Search array (capital) | Sensors | capital | Vaelite lens, Quantum circuit | Vael Prime (Vael), Uranus, Callisto | Component Bench |  |
| `search_array_supercapital` | Search array (supercapital) | Sensors | supercapital | Nyxium lens, Lattice circuit | Nyx (Nyx Reach), Aurex Verge (Aurex Cluster) | Stellar Foundry + Component Bench |  |
| `search_array_strategic` | Search array (strategic) | Sensors | strategic | Rift lens, Rift circuit | Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep) | Singularity Forge + Component Bench |  |
| `survey_array_light` | Survey array (light) | Sensors | light | Regolith glass, Iridium | Luna, Asteroid Belt | Component Bench |  |
| `survey_array` | Survey array | Sensors | standard | Advanced circuit, Polymer seal, Archive Quartz | Callisto, Asteroid Belt, Titan | Component Bench |  |
| `survey_array_capital` | Survey array (capital) | Sensors | capital | Quantum circuit, Tessalite seal, Vaelite lens | Vael Prime (Vael), Callisto, Tessaly (Centauri), Uranus | Component Bench |  |
| `survey_array_supercapital` | Survey array (supercapital) | Sensors | supercapital | Lattice circuit, Aurex seal, Nyxium lens | Aurex Verge (Aurex Cluster), Nyx (Nyx Reach) | Stellar Foundry + Component Bench |  |
| `survey_array_strategic` | Survey array (strategic) | Sensors | strategic | Rift circuit, Rift seal, Rift lens | Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep) | Singularity Forge + Component Bench |  |
| `tractor_emitter_light` | Tractor emitter (light) | Utility | light | Magnet coils ×2, Ferrocite steel, He-3 | Overworld, Mars, Luna | Component Bench |  |
| `tractor_emitter` | Tractor emitter | Utility | standard | Superconducting coil ×2, Gauss Magnetite | Europa, Ganymede | Component Bench |  |
| `tractor_emitter_capital` | Tractor emitter (capital) | Utility | capital | Resonant coil ×2, Ondrium plate | Vael Prime (Vael), Europa, Ondra (Barnard) | Component Bench |  |
| `tractor_emitter_supercapital` | Tractor emitter (supercapital) | Utility | supercapital | Aurex coil ×2, Aurex-Ondrium plate | Aurex Verge (Aurex Cluster), Ondra (Barnard) | Stellar Foundry + Component Bench |  |
| `tractor_emitter_strategic` | Tractor emitter (strategic) | Utility | strategic | Exotic field coil ×2, Riftsteel | Kharon Debris (Kharon Deep), Erebus Gate (Erebus Rift) | Singularity Forge + Component Bench |  |
| `transporter_core_light` | Transporter core (light) | Transporters | light | He-3, Ferrocite steel, Void Crystal, Solarite | Luna, Mars, End, Mercury | Component Bench |  |
| `transporter_core` | Transporter core | Transporters | standard | Tessalite, Gauss Magnetite, Archive Quartz, Superconducting coil | Tessaly (Centauri), Ganymede, Callisto, Europa | Component Bench |  |
| `transporter_core_capital` | Transporter core (capital) | Transporters | capital | Resonant matrix, Quantum circuit, Resonant coil | Vael Prime (Vael), Ondra (Barnard), Callisto, Europa | Component Bench |  |
| `transporter_core_supercapital` | Transporter core (supercapital) | Transporters | supercapital | Nyx matrix, Lattice circuit, Aurex coil | Nyx (Nyx Reach), Aurex Verge (Aurex Cluster) | Stellar Foundry + Component Bench |  |
| `transporter_core_strategic` | Transporter core (strategic) | Transporters | strategic | Rift matrix, Rift circuit, Exotic field coil | Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep) | Singularity Forge + Component Bench |  |
| `transporter_inhibitor_light` | Transport inhibitor (light) | Transporters | light | Ferrocite steel, Void Crystal | Mars, End | Component Bench |  |
| `transporter_inhibitor` | Transport inhibitor | Transporters | standard | Standard field matrix, Gauss Magnetite | Europa, Tessaly (Centauri), Ganymede | Component Bench |  |
| `transporter_inhibitor_capital` | Transport inhibitor (capital) | Transporters | capital | Resonant matrix, Resonant coil | Vael Prime (Vael), Ondra (Barnard), Europa | Component Bench |  |
| `transporter_inhibitor_supercapital` | Transport inhibitor (supercapital) | Transporters | supercapital | Nyx matrix, Aurex coil | Nyx (Nyx Reach), Aurex Verge (Aurex Cluster) | Stellar Foundry + Component Bench |  |
| `transporter_inhibitor_strategic` | Transport inhibitor (strategic) | Transporters | strategic | Rift matrix, Exotic field coil | Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep) | Singularity Forge + Component Bench |  |
| `pattern_buffer` | Pattern buffer | Transporters | standard | Advanced circuit ×4, Archive Quartz | Callisto, Asteroid Belt | Component Bench |  |
| `pattern_buffer_capital` | Pattern buffer (capital) | Transporters | capital | Quantum circuit ×4, Vaelite capacitor | Vael Prime (Vael), Callisto | Component Bench |  |
| `pattern_buffer_supercapital` | Pattern buffer (supercapital) | Transporters | supercapital | Lattice circuit ×4, Aurex capacitor | Aurex Verge (Aurex Cluster), Nyx (Nyx Reach) | Stellar Foundry + Component Bench |  |
| `pattern_buffer_strategic` | Pattern buffer (strategic) | Transporters | strategic | Rift circuit ×4, Singularity capacitor | Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep) | Singularity Forge + Component Bench |  |
| `transporter_pad` | Transporter pad | Transporters | base | Titanium, Aluminum, circuit | Overworld | Component Bench |  |
| `transporter_emitter` | Transporter emitter | Transporters | base | Focusing lens, circuit | Overworld, Nether | Component Bench |  |
| `transport_beacon` | Transport beacon | Transporters | base | Circuit, power cell, copper (recipe exists; re-cost) | Overworld | Component Bench |  |
| `drone_bay_controller` | Drone bay controller | Drones | light | Iridium, circuits ×2 (recipe exists; re-cost) | Asteroid Belt, Overworld | Component Bench |  |
| `drone_bay_feed` | Drone bay feed | Drones | light | Nickel-iron, magnet coil (recipe exists; re-cost) | Asteroid Belt, Overworld | Component Bench |  |
| `drone_bay_leaf` | Drone bay leaf | Drones | light | Nickel-iron, Aluminum (recipe exists; re-cost) | Asteroid Belt, Overworld | Component Bench |  |
| `repair_drone_poc` | Repair drone (prototype) | Developer | not craftable | Proof-of-concept block; not in Survival recipes (confirm) |  | — |  |
| `phaser_armory` | Phaser armory | Equipment | base | Titanium, circuit, power cells (recipe exists; re-cost) | Overworld | Component Bench |  |
| `hull_sealer` | Hull sealer (tool) | Tools | base | Aluminum, kelp seal, power cell | Overworld | Crafting table |  |
| `conduit_splicer` | Conduit splicer (tool) | Tools | base | Copper, circuit | Overworld | Crafting table |  |
| `coolant_patch` | Coolant patch | Tools | base | Aluminum, ice | Overworld | Crafting table |  |
| `fire_suppressant` | Fire suppressant | Tools | base | Snowball, Lithium dust | Overworld | Crafting table |  |
| `fire_suppression` | Fire suppression | Tools | base | Fire suppressant ×4, Aluminum canister | Overworld | Crafting table |  |
| `cable_spool` | Cable spool | Tools | base | Copper ×8 | Overworld | Crafting table |  |
| `appearance_tool` | Appearance tool | Cosmetic | light | Void Crystal, circuit, dyes | End, Overworld | Crafting table |  |
| `component_parts` | Component parts | Repair kits | base | Titanium, circuit (light / standard / capital repairs use 1 / 2 / 4 per destroyed part) | Overworld | Component Bench |  |
| `supercapital_component_parts` | Supercapital component parts | Planned · five-class | supercapital | Component parts ×4, Aurex-Ondrium plate, lattice circuit (8 per destroyed part) | Aurex Verge (Aurex Cluster), Ondra (Barnard), Nyx (Nyx Reach) | Stellar Foundry + Component Bench | planned |
| `strategic_component_parts` | Strategic component parts | Planned · five-class | strategic | Supercapital parts ×2, Riftsteel, rift circuit (16 per destroyed part) | Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep) | Singularity Forge + Component Bench | planned |
| `component_kit` | Component kit | Repair kits | base | Component parts ×4, Aluminum | Overworld | Component Bench |  |
| `console_parts` | Console parts | Repair kits | base | Circuits ×2, silicon wafer | Overworld | Component Bench |  |
| `console_kit` | Console kit | Repair kits | base | Console parts ×4, Aluminum | Overworld | Component Bench |  |
| `space_helmet` | Space helmet | Suit | base | Glass, Aluminum, Titanium, power cell (recipe exists; re-cost) | Overworld | Crafting table |  |
| `space_suit` | Space suit | Suit | base | Aluminum ×5, Titanium ×2, power cell (recipe exists; re-cost) | Overworld | Crafting table |  |
| `space_leggings` | Space leggings | Suit | base | Aluminum ×5, Titanium ×2 (recipe exists; re-cost) | Overworld | Crafting table |  |
| `space_boots` | Space boots | Suit | base | Aluminum ×3, Titanium (recipe exists; re-cost) | Overworld | Crafting table |  |
| `phaser_cell` | Phaser cell | Handheld | base | Lithium, copper, Nether quartz (recipe exists; re-cost) | Overworld, Nether | Crafting table |  |
| `phaser_power_pack` | Phaser power pack | Handheld | base | Power cells ×2, Aluminum (recipe exists; re-cost) | Overworld | Crafting table |  |
| `phaser_pistol` | Phaser pistol | Handheld | base | Focusing lens, phaser cell, Aluminum (recipe exists; re-cost) | Overworld, Nether | Crafting table |  |
| `phaser_rifle` | Phaser rifle | Handheld | light | Void lens, phaser power pack, Titanium (recipe exists; re-cost) | End, Overworld | Crafting table |  |
| `communicator` | Communicator | Handheld | base | Circuit, copper (recipe exists; re-cost) | Overworld | Crafting table |  |
| `personal_scrambler` | Personal scrambler | Handheld | light | Void Crystal, circuit (recipe exists; re-cost) | End, Overworld | Crafting table |  |
| `fuel_tank_light` | Fuel tank (light) | New · ship | light | Titanium, Aluminum, Lithium | Overworld | Component Bench | new |
| `fuel_tank` | Fuel tank | New · ship | standard | Ferrocite steel ×2, Polymer seal | Mars, Titan | Component Bench | new |
| `fuel_tank_capital` | Fuel tank (capital) | New · ship | capital | Ondrium plate ×2, Tessalite seal | Ondra (Barnard), Tessaly (Centauri) | Component Bench | new |
| `fuel_tank_supercapital` | Fuel tank (supercapital) | New · ship | supercapital | Aurex-Ondrium plate ×2, Aurex seal | Aurex Verge (Aurex Cluster), Ondra (Barnard) | Stellar Foundry + Component Bench | new |
| `fuel_tank_strategic` | Fuel tank (strategic) | New · ship | strategic | Riftsteel ×2, Rift seal | Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep) | Singularity Forge + Component Bench | new |
| `mining_laser_light` | Mining laser (light) | New · ship | light | Focusing lens, magnet coil, power cell | Overworld, Nether | Component Bench | new |
| `mining_laser` | Mining laser | New · ship | standard | Diamond lens, Superconducting coil, Solar capacitor | Uranus, Mercury, Europa, Ganymede, Asteroid Belt | Component Bench | new |
| `mining_laser_capital` | Mining laser (capital) | New · ship | capital | Vaelite lens, Resonant coil, Vaelite capacitor | Vael Prime (Vael), Uranus, Europa | Component Bench | new |
| `mining_laser_supercapital` | Mining laser (supercapital) | New · ship | supercapital | Nyxium lens, Aurex coil, Aurex capacitor | Nyx (Nyx Reach), Aurex Verge (Aurex Cluster) | Stellar Foundry + Component Bench | new |
| `mining_laser_strategic` | Mining laser (strategic) | New · ship | strategic | Rift lens, Exotic field coil, Singularity capacitor | Erebus Gate (Erebus Rift), Kharon Debris (Kharon Deep) | Singularity Forge + Component Bench | new |
| `gas_skimmer` | Gas skimmer | New · ship | standard | Superconducting coil, Ferrocite steel, Polymer seal | Europa, Ganymede, Mars, Titan | Component Bench | new |
| `gas_skimmer_capital` | Gas skimmer (capital) | New · ship | capital | Resonant coil, Ondrium plate, Tessalite seal | Vael Prime (Vael), Europa, Ondra (Barnard), Tessaly (Centauri) | Component Bench | new |
| `cargo_hold` | Cargo hold (proposed) | New · ship | base | Aluminum, Titanium, chest | Overworld | Component Bench | new |
| `arc_refinery` | Arc Refinery | New · machine | base | Blast furnace, copper, Cobalt ingots | Overworld | Crafting table | **First ship**, new |
| `circuit_press` | Circuit Press | New · machine | base | Iron, Aluminum, redstone, piston | Overworld | Crafting table | **First ship**, new |
| `component_bench` | Component Bench | New · machine | base | Titanium, crafting table, circuit | Overworld | Crafting table | **First ship**, new |
| `cryo_separator` | Cryo Separator | New · machine | light | Power cells, Aluminum, magnet coils | Overworld | Component Bench | new |
| `fusion_forge` | Fusion Forge | New · machine | standard | Emberheart cores, Ferrocite steel, Graphite | Nether, Mars, Overworld | Component Bench | new |
| `lens_grinder` | Lens Grinder | New · machine | standard | Ferrocite steel, Pressure Diamond, circuit | Mars, Uranus | Component Bench | new |
| `exotic_matter_crucible` | Exotic Matter Crucible | New · machine | capital | Superconducting coils, solar capacitors, Ondrium | Europa, Ganymede, Mercury, Ondra (Barnard) | Component Bench | new |
| `quantum_fabricator` | Quantum Fabricator | New · machine | capital | Advanced circuits, Vaelite, Ondrium | Callisto, Asteroid Belt, Vael Prime (Vael), Ondra (Barnard) | Component Bench | new |
| `stellar_foundry` | Stellar Foundry | New · machine | supercapital | Ondrium plate, Vaelite capacitors, Sunforge cores | Ondra (Barnard), Vael Prime (Vael), Sereth II (Sereth) | Component Bench | new |
| `singularity_forge` | Singularity Forge | New · machine | strategic | Aurex coils, Nyx cores, Aurex-Ondrium plate | Aurex Verge (Aurex Cluster), Nyx (Nyx Reach), Ondra (Barnard) | Component Bench | new |
| `titanium_drill` | Titanium Drill | New · tool | base | Titanium ×3, magnet coil, power cell | Overworld | Crafting table | **First ship**, new |
| `ferrocite_drill` | Ferrocite Drill | New · tool | standard | Ferrocite steel, SC coil, solar capacitor | Mars, Europa, Ganymede, Mercury | Component Bench | new |
| `ondrium_drill` | Ondrium Drill | New · tool | capital | Ondrium plate, resonant coil, fusion cell | Ondra (Barnard), Vael Prime (Vael), Luna | Component Bench | new |
| `aurex_drill` | Aurex Drill | New · tool | supercapital | Aurex-Ondrium plate, Aurex coil, Nyx core | Aurex Verge (Aurex Cluster), Nyx (Nyx Reach) | Stellar Foundry + Component Bench | new |
| `field_guide` | Field Guide | New · tool | base | Book, circuit | Overworld | Crafting table | new |
| `warp_plasma` | Warp Plasma (fuel) | New · fuel | light | Sulfur, Lithium | Nether, Overworld | Arc Refinery | new |
| `jovian_deuterium` | Jovian Deuterium (fuel) | New · fuel | standard | Skimmed at Jupiter or Saturn | Jupiter, Saturn | Cryo Separator | new |
| `vaelite_fuel_rod` | Vaelite fuel rod (fuel) | New · fuel | capital | Vaelite, Ondrium casing | Vael Prime (Vael), Ondra (Barnard) | Exotic Matter Crucible | new |
| `aurex_plasma` | Aurex plasma (fuel) | New · fuel | supercapital | Aurexite, deuterium | Aurex Verge (Aurex Cluster), Jupiter | Stellar Foundry | new |
| `singularity_cell` | Singularity fuel cell (fuel) | New · fuel | strategic | Kharon Shard, Riftsteel casing | Kharon Debris (Kharon Deep), Erebus Gate (Erebus Rift) | Singularity Forge | new |
| `missile` | Missile (ammo) | New · ammo | light | Sulfur, Cobalt, circuit | Nether, Overworld | Component Bench | new |
| `flak_shell` | Flak shell (ammo) | New · ammo | light | Sulfur, Titanium | Nether, Overworld | Component Bench | new |
| `nullstar_warhead` | Nullstar warhead (ammo) | New · ammo | light | Resonite, Void Crystal | End | Component Bench | new |
| `torpedo` | Torpedo (ammo) | New · ammo | standard | Pyroclast warhead, advanced circuit | Io, Callisto, Asteroid Belt | Component Bench | new |
| `heavy_torpedo` | Heavy torpedo (ammo) | New · ammo | capital | Sunforge warhead, quantum circuit | Sereth II (Sereth), Vael Prime (Vael) | Component Bench | new |
| `siege_torpedo` | Siege torpedo (ammo) | New · ammo | supercapital | Nyx core warhead, lattice circuit | Nyx (Nyx Reach), Aurex Verge (Aurex Cluster) | Component Bench | new |
| `strategic_torpedo` | Strategic torpedo (ammo) | New · ammo | strategic | Singularity core warhead, rift circuit | Kharon Debris (Kharon Deep), Erebus Gate (Erebus Rift) | Component Bench | new |
