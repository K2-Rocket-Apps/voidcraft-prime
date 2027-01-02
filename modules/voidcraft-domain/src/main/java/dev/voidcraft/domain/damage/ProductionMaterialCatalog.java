package dev.voidcraft.domain.damage;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.OpenCells;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.MaterialId;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.damage.SecondaryBlast;
import java.util.ArrayList;
import java.util.List;

/** Production damage materials. Unknown blocks use the bounded structural default. */
public final class ProductionMaterialCatalog {

    private ProductionMaterialCatalog() {
    }

    public static MaterialCatalog create() {
        MaterialProfile unknown = inert("structural", 6, 2, 3);
        MaterialCatalog catalog = new MaterialCatalog(unknown);
        register(catalog, inert("fragile", 1, 1, 0), List.of(
                "glass", "glass_pane", "tinted_glass", "glowstone"));
        register(catalog, inert("wood", 3, 1, 0), List.of(
                "oak_planks", "spruce_planks", "birch_planks", "jungle_planks",
                "acacia_planks", "dark_oak_planks", "mangrove_planks", "cherry_planks"));
        register(catalog, inert("masonry", 5, 2, 2), List.of(
                "stone", "cobblestone", "stone_bricks", "bricks", "deepslate",
                "cobbled_deepslate", "deepslate_bricks", "deepslate_tiles",
                "sandstone", "red_sandstone", "terracotta", "andesite", "diorite", "granite",
                "tuff", "calcite", "mossy_cobblestone"));
        // Ordinary terrain (ADR-0149 Amendment 3): without rows of its own, soil, logs and concrete fell to the
        // structural default (cost 15), harder than stone, so no handheld pistol setting could break dirt. Soft ground
        // costs 2 (any shot), leaves 1, netherrack 4, logs 5 (a pistol's standard), concrete and terracotta stone's 12.
        register(catalog, inert("soil", 1, 2, 0), List.of(
                "dirt", "grass_block", "coarse_dirt", "rooted_dirt", "podzol", "mycelium", "mud",
                "muddy_mangrove_roots", "farmland", "dirt_path", "sand", "red_sand", "gravel", "clay",
                "snow_block", "snow", "soul_sand", "soul_soil", "moss_block"));
        register(catalog, inert("foliage", 1, 1, 0), List.of(
                "oak_leaves", "spruce_leaves", "birch_leaves", "jungle_leaves", "acacia_leaves",
                "dark_oak_leaves", "mangrove_leaves", "cherry_leaves", "azalea_leaves",
                "flowering_azalea_leaves", "hay_block", "white_wool"));
        register(catalog, inert("soft_rock", 3, 1, 1), List.of("netherrack"));
        List<String> timber = new ArrayList<>();
        for (String wood : List.of("oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "mangrove", "cherry")) {
            timber.add(wood + "_log");
            timber.add(wood + "_wood");
            timber.add("stripped_" + wood + "_log");
            timber.add("stripped_" + wood + "_wood");
        }
        register(catalog, inert("timber", 4, 1, 1), timber);
        List<String> cast = new ArrayList<>();
        for (String colour : List.of("white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
                "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black")) {
            cast.add(colour + "_concrete");
            cast.add(colour + "_terracotta");
        }
        register(catalog, inert("cast_masonry", 5, 2, 2), cast);
        register(catalog, inert("metal", 8, 3, 6), List.of(
                "iron_block", "copper_block", "cut_copper", "gold_block",
                "netherite_block"));
        register(catalog, inert("ceramic_armor", 16, 4, 16), List.of(
                "reinforced_deepslate", "crying_obsidian"));
        register(catalog, inert("obsidian", 24, 6, 24), List.of("obsidian"));
        catalog.register(
                new BlockTypeId("minecraft", "tnt"),
                new MaterialProfile(
                        new MaterialId("voidcraft", "volatile_ordnance"),
                        1,
                        1,
                        0,
                        BlockTypeId.AIR,
                        new SecondaryBlast(4, 64)));
        registerVoidcraftHull(catalog);
        registerVoidcraftSystems(catalog);
        return catalog;
    }

    /**
     * Issue #134's layered hull. Armour is paid once per cell; a surviving cell absorbs the rest.
     * The outside-in warship stack is ablative_plate (4/6/24, cost 48), hull_plate (12/5/12,
     * cost 72), belt_armor (40/12/40, cost 520), then spall_liner (6/2/0, cost 12).
     *
     * <p>At 204 energy the first two cells die, leaving 156 then 84; the belt removes 3 integrity
     * and stops 8 energy. At the merged beam's real 250 energy, they leave 202 then 130; the belt
     * removes 7 and stops 6. At 32 energy the skin loses one integrity and stops 2; at 22 it
     * bounces with zero damage. A defeated ablative cell becomes slag (2/3/4, cost 10), so the
     * next shot must still clear that cell. A reactive plate's 33-cost defeat proposes a bounded
     * radius-1, energy-40 next-tick blast instead of silently amplifying the current plan.
     */
    private static void registerVoidcraftHull(MaterialCatalog catalog) {
        BlockTypeId slag = new BlockTypeId("voidcraft", "slag");
        registerVoidcraft(catalog, "ablative_plate", new MaterialProfile(
                new MaterialId("voidcraft", "ablative_plate"), 4, 6, 24, slag));
        registerVoidcraft(catalog, "slag", inert("slag", 2, 3, 4));
        MaterialProfile hull = inert("hull_plate", 12, 5, 12);
        registerVoidcraft(catalog, "hull_plate", hull);
        registerVoidcraft(catalog, "hull_plating", hull);
        registerVoidcraft(catalog, "hull_slope", hull);
        registerVoidcraft(catalog, "hull_slope_inverted", hull);
        // Canopy glass is the hull's weak skin: a beam that a plate stops goes through it.
        MaterialProfile canopy = inert("canopy_glass", 6, 3, 6);
        registerVoidcraft(catalog, "canopy_glass", canopy);
        registerVoidcraft(catalog, "canopy_slope", canopy);
        registerVoidcraft(catalog, "belt_armor", inert("belt_armor", 40, 12, 40));
        registerVoidcraft(catalog, "spall_liner", inert("spall_liner", 6, 2, 0));
        registerVoidcraft(catalog, "structural_rib", inert("structural_rib", 20, 4, 8));
        registerVoidcraft(catalog, "reactive_plate", new MaterialProfile(
                new MaterialId("voidcraft", "reactive_plate"), 1, 1, 32,
                BlockTypeId.AIR, new SecondaryBlast(1, 40)));
        MaterialProfile trim = inert("interior_trim", 2, 1, 0);
        for (String path : List.of("grate", "catwalk", "wall_panel", "light_strip")) {
            registerVoidcraft(catalog, path, trim);
        }
        registerCapitalArmour(catalog, slag, hull);
    }

    /**
     * Issue #271's capital armour, extending ADR-0054's layered doctrine rather than replacing it.
     *
     * <p>{@code capital_armor} (96/24/64, destroy cost 2,368) is a belt no turret and no standard
     * torpedo cuts through in one hit: the merged beam's 250 energy spends 64 on its armour and
     * removes 7 of 96 integrity before it stops, a capital beam's 625 removes 23, and a standard
     * torpedo's 2,000 removes 80 and leaves 16. A heavy torpedo's 3,200 and a spinal mount's 4,000
     * defeat a fresh cell in one strike: the weapons built to open a capital hull. A defeated cell
     * leaves slag, exactly like an ablative plate, so a breach must still clear that cell.
     * {@code capital_hull_plate} (24/8/20, destroy cost 212) is the skin of a capital hull: about
     * three times a hull plate's 72, still cut by one standard beam shot with 38 to spare, cheap
     * enough to be the outer layer of a whole ship. The worked numbers are
     * {@code CapitalArmourMaterialTest}'s. {@code hull_marking} and {@code hull_marking_light} are
     * hull plate painted for lettering: the same material, a different colour.
     */
    private static void registerCapitalArmour(MaterialCatalog catalog, BlockTypeId slag, MaterialProfile hull) {
        registerVoidcraft(catalog, "capital_armor", new MaterialProfile(
                new MaterialId("voidcraft", "capital_armor"), 96, 24, 64, slag));
        registerVoidcraft(catalog, "capital_hull_plate", inert("capital_hull_plate", 24, 8, 20));
        registerVoidcraft(catalog, "hull_marking", hull);
        registerVoidcraft(catalog, "hull_marking_light", hull);
        // ADR-0174: the supercapital and strategic hull materials. Armour defeats leave slag, plate defeats leave air,
        // as at capital. Destroy costs (armour + toughness x integrity): 9,376 and 816 supercapital, 37,264 and 3,192
        // strategic; StrategicArmourMaterialTest holds them against the shipped weapon tuning.
        registerVoidcraft(catalog, "supercapital_armor", new MaterialProfile(
                new MaterialId("voidcraft", "supercapital_armor"), 192, 48, 160, slag));
        registerVoidcraft(catalog, "supercapital_hull_plate", inert("supercapital_hull_plate", 48, 16, 48));
        registerVoidcraft(catalog, "strategic_armor", new MaterialProfile(
                new MaterialId("voidcraft", "strategic_armor"), 384, 96, 400, slag));
        registerVoidcraft(catalog, "strategic_hull_plate", inert("strategic_hull_plate", 96, 32, 120));
    }

    private static void registerVoidcraft(MaterialCatalog catalog, String path, MaterialProfile profile) {
        catalog.register(new BlockTypeId("voidcraft", path), profile);
    }

    private static void registerVoidcraftSystems(MaterialCatalog catalog) {
        MaterialProfile system = inert("ship_system", 8, 3, 4);
        for (String path : List.of(
                "power_conduit",
                "power_breaker",
                "power_generator",
                "power_storage",
                "power_consumer",
                "reactor_core",
                "shield_emitter",
                "search_array",
                "survey_array",
                "thruster",
                "main_engine",
                "lift_engine",
                "swivel_engine",
                "reaction_wheel",
                "bridge_station",
                "helm_console",
                "engineering_console",
                "tactical_console",
                // Issue #132: weapon/launcher/point-defense mounts and the magazine. Same
                // ship_system profile as every other component block above rather than a more
                // volatile ordnance-specific one: the only existing "ordnance" material
                // (voidcraft:volatile_ordnance) is hand-registered for minecraft:tnt with its own
                // real SecondaryBlast payload, and nothing in the merged weapon/launcher domain
                // code models a magazine cooking off when hit, so pricing one as more fragile than
                // its neighbours would assert damage behaviour this issue's non-goals (no changes
                // to fire resolution or damage admission) explicitly put out of scope.
                "beam_mount",
                "spinal_mount",
                "launcher_mount",
                "launcher_magazine",
                "pointdefense_mount",
                // ADR-0072: the tractor emitter is equipment like a weapon mount, priced the same.
                "tractor_emitter",
                // Issue #271's class variants of every family above. A variant is the same
                // machine built smaller or larger, so its block takes the material its standard
                // block does: the class shows up in the component's hit points, not in the block
                // cell a beam has to cut through. Families whose standard block is not listed
                // here (life support, jammer, decoy launcher) keep the structural default for
                // their variants too, for the same reason.
                "power_storage_light",
                "power_storage_capital",
                "reactor_core_light",
                "reactor_core_capital",
                "shield_emitter_light",
                "shield_emitter_capital",
                "search_array_light",
                "search_array_capital",
                "survey_array_light",
                "survey_array_capital",
                "thruster_light",
                "thruster_capital",
                "main_engine_light",
                "main_engine_capital",
                "lift_engine_light",
                "lift_engine_capital",
                "beam_mount_light",
                "beam_mount_capital",
                "spinal_mount_capital",
                "launcher_mount_light",
                "launcher_mount_capital",
                "launcher_magazine_light",
                "launcher_magazine_capital",
                "pointdefense_mount_light",
                "pointdefense_mount_capital",
                // Issue #272's phaser array, in all three classes: a weapon mount like its
                // neighbours, priced as one.
                "phaser_array",
                "phaser_array_light",
                "phaser_array_capital",
                // ADR-0151: Nullstar launcher, priced as a weapon mount.
                "nullstar_launcher",
                "nullstar_launcher_light",
                "nullstar_launcher_capital",
                // Issue #716: the flak cannon, priced as a weapon mount.
                "flak_cannon",
                "flak_cannon_light",
                "flak_cannon_capital",
                // ADR-0081 D1: the light and capital tractor emitters, priced as the standard one.
                "tractor_emitter_light",
                "tractor_emitter_capital")) {
            catalog.register(new BlockTypeId("voidcraft", path), system);
        }
        // A hull camera carries a 100-point component health record and remains physically
        // present while a real damage plan lowers that record through the viewscreen's 50% signal
        // threshold. Giving it the generic eight-point system row would destroy the block before
        // component damage could reach DEGRADED, turning every authentic partial hit into
        // NO_SIGNAL on the next discovery pass.
        catalog.register(
                new BlockTypeId("voidcraft", "hull_camera"),
                inert("viewscreen_camera", 100, 1, 0));
        // Issue #281: a turbolift pad is a ship fitting like any console, and damage that breaks
        // it takes its stop out of service (ADR-0075).
        catalog.register(new BlockTypeId("voidcraft", "turbolift"), system);
        // ADR-0079: a gravity generator is a ship system like any other, and losing it to a hit is
        // how a crew loses the deck.
        catalog.register(new BlockTypeId("voidcraft", "gravity_generator"), system);
        // Its capital class (Issue #279) is priced like it, as every class variant is its family's.
        catalog.register(new BlockTypeId("voidcraft", "gravity_generator_capital"), system);
        // ADR-0171: a warp coil is a ship system; a hit that takes one out drops her out of warp.
        catalog.register(new BlockTypeId("voidcraft", "warp_coil_light"), system);
        catalog.register(new BlockTypeId("voidcraft", "warp_coil"), system);
        catalog.register(new BlockTypeId("voidcraft", "warp_coil_capital"), system);
        // ADR-0185: a Transwarp or Riptide core is a ship system too, in all five classes; a hit that takes one out
        // stands her chosen drive down, or drops her out of a warp it carries.
        for (String core : List.of("transwarp_core", "riptide_core")) {
            for (String suffix : List.of("_light", "", "_capital", "_supercapital", "_strategic")) {
                catalog.register(new BlockTypeId("voidcraft", core + suffix), system);
            }
        }
        // ADR-0186: a warp scanner is ship equipment in all five classes, priced like every other sensor; a hit that
        // takes it out leaves her blind to forming warp fields.
        for (String suffix : List.of("_light", "", "_capital", "_supercapital", "_strategic")) {
            catalog.register(new BlockTypeId("voidcraft", "warp_scanner" + suffix), system);
        }
        // ADR-0076: a hangar console is a bridge fitting like any other console.
        catalog.register(new BlockTypeId("voidcraft", "hangar_console"), system);
        // ADR-0136: a computer core carries a 100-point health record, like the hull camera, so a hit can leave it
        // damaged and still running rather than taking it straight from whole to gone; enough hits destroy it, and
        // with it the ship's computer.
        catalog.register(new BlockTypeId("voidcraft", "computer_core"), inert("computer_core", 100, 1, 0));
        // A Computer Station is a bridge console like any other.
        catalog.register(new BlockTypeId("voidcraft", "computer_station"), system);
        // ADR-0149: a phaser armory rack is a ship fitting like any other, priced like one.
        catalog.register(new BlockTypeId("voidcraft", "phaser_armory"), system);
        // ADR-0147: an Automation Console is a bridge console like any other.
        catalog.register(new BlockTypeId("voidcraft", "automation_console"), system);
        // ADR-0148: hull field emitters and cloaking devices are ship equipment in all three classes, priced like
        // every other component block; the Defense console is a bridge console like any other.
        for (String path : List.of(
                "hull_field_emitter", "hull_field_emitter_light", "hull_field_emitter_capital",
                "cloaking_device", "cloaking_device_light", "cloaking_device_capital",
                "defense_console")) {
            catalog.register(new BlockTypeId("voidcraft", path), system);
        }
        // ADR-0152: the transporter's machinery is ship equipment priced like every other component block. A pad set
        // into a deck still seals its cell (an unknown solid block seals, ProductionSealCatalog), so destroying it
        // opens the deck as destroying any deck cell would.
        for (String path : List.of(
                "transporter_core", "transporter_core_light", "transporter_core_capital",
                "transporter_pad", "transporter_emitter", "pattern_buffer", "pattern_buffer_capital",
                "transporter_inhibitor", "transporter_inhibitor_light", "transporter_inhibitor_capital",
                "holo_projector", "holo_projector_capital",
                // ADR-0184: the long-range array and the survey instruments, priced as every array is.
                "long_range_array", "long_range_array_light", "long_range_array_capital",
                "planet_scanner", "planet_scanner_light", "planet_scanner_capital",
                "deep_planet_scanner", "deep_planet_scanner_light", "deep_planet_scanner_capital",
                "stellar_scanner", "stellar_scanner_light", "stellar_scanner_capital",
                "space_sensor", "space_sensor_light", "space_sensor_capital",
                // ADR-0192: the fire-control array is a sensor dish like the search and survey arrays.
                "fire_control_array", "fire_control_array_light", "fire_control_array_capital",
                "structural_scanner", "structural_scanner_light", "structural_scanner_capital")) {
            catalog.register(new BlockTypeId("voidcraft", path), system);
        }
        // ADR-0174: the supercapital and strategic variants of every family priced above, and the heavy power trunk,
        // take the same ship_system row their standard block does, as Issue #271's variants do. The class shows in
        // the component's hit points (600 and 1,500), not in the block cell a beam has to cut through.
        for (String family : List.of(
                "power_conduit", "power_storage", "reactor_core", "shield_emitter", "search_array", "survey_array",
                "thruster", "main_engine", "lift_engine", "beam_mount", "spinal_mount", "launcher_mount",
                "launcher_magazine", "pointdefense_mount", "phaser_array", "nullstar_launcher", "flak_cannon",
                "tractor_emitter", "gravity_generator", "warp_coil", "hull_field_emitter", "cloaking_device",
                "transporter_core", "pattern_buffer", "transporter_inhibitor", "holo_projector", "long_range_array",
                "planet_scanner", "deep_planet_scanner", "stellar_scanner", "space_sensor",
                "fire_control_array", "structural_scanner")) {
            catalog.register(new BlockTypeId("voidcraft", family + "_supercapital"), system);
            catalog.register(new BlockTypeId("voidcraft", family + "_strategic"), system);
        }
        // An emergency breach field is not a material at all: a hit on it is taken from the field's own integrity
        // before the walk, which then passes through its cells as the hole they are.
        catalog.registerPassThrough(new BlockTypeId("voidcraft", "breach_field"));
        // Water, lava or fire that got into a hole takes nothing from a hit: the cell is as open as it was.
        OpenCells.FILLINGS.forEach(catalog::registerPassThrough);
    }

    private static void register(
            MaterialCatalog catalog, MaterialProfile profile, List<String> minecraftPaths) {
        for (String path : minecraftPaths) {
            catalog.register(new BlockTypeId("minecraft", path), profile);
        }
    }

    private static MaterialProfile inert(
            String name, int integrity, int toughness, int armorClass) {
        return new MaterialProfile(
                new MaterialId("voidcraft", name),
                integrity,
                toughness,
                armorClass,
                BlockTypeId.AIR);
    }
}
