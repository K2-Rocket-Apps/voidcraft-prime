package dev.voidcraft.domain.damage;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.MaterialId;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.damage.SecondaryBlast;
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
                "cobbled_deepslate", "deepslate_bricks", "deepslate_tiles"));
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
                "pointdefense_mount")) {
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
