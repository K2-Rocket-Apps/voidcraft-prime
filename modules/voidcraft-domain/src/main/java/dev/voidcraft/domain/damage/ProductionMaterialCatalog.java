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
                "thruster",
                "main_engine",
                "reaction_wheel",
                "bridge_station",
                "helm_console",
                "engineering_console",
                "tactical_console")) {
            catalog.register(new BlockTypeId("voidcraft", path), system);
        }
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
