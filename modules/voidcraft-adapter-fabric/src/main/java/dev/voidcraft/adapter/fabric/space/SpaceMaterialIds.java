package dev.voidcraft.adapter.fabric.space;

import dev.voidcraft.model.content.SpaceMaterial;

/**
 * Which block each abstract {@link SpaceMaterial} is (ADR-0109 D7), as registry ids.
 *
 * <p>Rock and ore are vanilla blocks, dark and plain, which is what an asteroid is. A structure is built of the
 * mod's own hull palette ({@code HullRegistrations}, {@code AtmosphereRegistrations}): plain blocks with no block
 * entity and no behaviour, so placing one in the world beside no ship starts nothing. The only block entity is
 * the chest. A table of ids, not of blocks, so a test can pin it without a game.
 */
final class SpaceMaterialIds {

    private SpaceMaterialIds() {
    }

    /**
     * @param material what a blueprint says a cell is made of
     * @return the registry id of the block that is placed
     */
    static String of(SpaceMaterial material) {
        return switch (material) {
            case ROCK_STONE -> "minecraft:stone";
            case ROCK_DEEP -> "minecraft:deepslate";
            case ROCK_TUFF -> "minecraft:tuff";
            case ORE_IRON -> "minecraft:deepslate_iron_ore";
            case ORE_COPPER -> "minecraft:deepslate_copper_ore";
            case HULL_PLATE -> "voidcraft:hull_plate";
            case HULL_RIB -> "voidcraft:structural_rib";
            case HULL_PANEL -> "voidcraft:wall_panel";
            case HULL_WINDOW -> "voidcraft:viewport_panel";
            case HULL_LIGHT -> "voidcraft:light_strip";
            case WALKWAY -> "voidcraft:catwalk";
            case GRATING -> "voidcraft:grate";
            case SLAG -> "voidcraft:slag";
            case LOOT_CHEST -> "minecraft:chest";
        };
    }
}
