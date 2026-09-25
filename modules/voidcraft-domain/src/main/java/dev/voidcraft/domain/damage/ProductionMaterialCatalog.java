package dev.voidcraft.domain.damage;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.MaterialId;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.damage.SecondaryBlast;
import java.util.List;

/** The small production material table chosen by Issue #24. Unknown blocks use structural steel. */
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
        registerVoidcraftSystems(catalog);
        return catalog;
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
