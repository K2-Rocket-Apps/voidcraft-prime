package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.OpenCells;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Minecraft's own blocks that let air past in every state they have: none of them can close a one-block hole in a
 * wall, a floor or a ceiling. Plants, signs, redstone dust, chests, fences, water, lava and fire are among them.
 *
 * <p>A block that closes its cell in some states and not in others is not here: stairs, slabs, doors, trapdoors, panes,
 * walls, snow layers, carpets and the like. The table is asked by block type alone, so those seal until the ship says
 * which state a block is in.
 *
 * <p>The list is not a matter of taste. {@code VanillaFittingSealTest} reads every vanilla block's real shapes and
 * fails when one is missing here or does not belong.
 */
final class OpenFittings {

    /** Lights, rails and other small fittings. */
    private static final String SMALL_FITTINGS = """
            torch wall_torch soul_torch soul_wall_torch redstone_torch redstone_wall_torch lantern
            soul_lantern lever ladder rail powered_rail detector_rail activator_rail iron_bars chain
            end_rod candle candle_cake light lightning_rod redstone_wire tripwire tripwire_hook
            stone_button polished_blackstone_button stone_pressure_plate
            polished_blackstone_pressure_plate light_weighted_pressure_plate
            heavy_weighted_pressure_plate nether_brick_fence
            """;

    /** Furniture that stands clear of the cell's sides. */
    private static final String FURNITURE = """
            chest trapped_chest ender_chest brewing_stand grindstone anvil chipped_anvil
            damaged_anvil conduit decorated_pot flower_pot cake dragon_egg sniffer_egg turtle_egg
            frogspawn cobweb pointed_dripstone amethyst_cluster large_amethyst_bud
            medium_amethyst_bud small_amethyst_bud
            """;

    /** Plants. */
    private static final String PLANTS = """
            acacia_sapling allium attached_melon_stem attached_pumpkin_stem azure_bluet bamboo
            bamboo_sapling beetroots big_dripleaf_stem birch_sapling blue_orchid brown_mushroom
            cactus carrots cave_vines cave_vines_plant cherry_sapling chorus_plant cocoa cornflower
            crimson_fungus crimson_roots dandelion dark_oak_sapling dead_bush fern glow_lichen grass
            hanging_roots jungle_sapling kelp kelp_plant large_fern lilac lily_of_the_valley
            lily_pad mangrove_propagule melon_stem nether_sprouts nether_wart oak_sapling
            orange_tulip oxeye_daisy peony pink_petals pink_tulip pitcher_crop pitcher_plant poppy
            potatoes pumpkin_stem red_mushroom red_tulip rose_bush sculk_vein sea_pickle seagrass
            small_dripleaf spore_blossom spruce_sapling sugar_cane sunflower sweet_berry_bush
            tall_grass tall_seagrass torchflower torchflower_crop twisting_vines
            twisting_vines_plant vine warped_fungus warped_roots weeping_vines weeping_vines_plant
            wheat white_tulip wither_rose
            """;

    /** No matter in the cell at all. */
    private static final String NOTHING_THERE = """
            nether_portal end_portal end_gateway structure_void
            """;

    /** What stands in a flower pot. */
    private static final String POTTED = """
            acacia_sapling allium azalea_bush azure_bluet bamboo birch_sapling blue_orchid
            brown_mushroom cactus cherry_sapling cornflower crimson_fungus crimson_roots dandelion
            dark_oak_sapling dead_bush fern flowering_azalea_bush jungle_sapling lily_of_the_valley
            mangrove_propagule oak_sapling orange_tulip oxeye_daisy pink_tulip poppy red_mushroom
            red_tulip spruce_sapling torchflower warped_fungus warped_roots white_tulip wither_rose
            """;

    private static final String WOODS = "oak spruce birch jungle acacia dark_oak mangrove cherry bamboo crimson warped";

    private static final String COLOURS = """
            white orange magenta light_blue yellow lime pink gray light_gray cyan purple blue brown
            green red black
            """;

    private OpenFittings() {
    }

    /** Every vanilla block type that never closes its cell. */
    static Set<BlockTypeId> types() {
        Set<BlockTypeId> open = new LinkedHashSet<>(OpenCells.FILLINGS);
        for (String names : List.of(SMALL_FITTINGS, FURNITURE, PLANTS, NOTHING_THERE)) {
            add(open, "", names, "");
        }
        add(open, "potted_", POTTED, "");
        for (String made : List.of("_button", "_fence", "_fence_gate", "_pressure_plate", "_sign", "_wall_sign",
                "_hanging_sign", "_wall_hanging_sign")) {
            add(open, "", WOODS, made);
        }
        for (String made : List.of("_banner", "_wall_banner", "_candle", "_candle_cake")) {
            add(open, "", COLOURS, made);
        }
        for (String made : List.of("_coral", "_coral_fan", "_coral_wall_fan")) {
            add(open, "", "tube brain bubble fire horn", made);
            add(open, "dead_", "tube brain bubble fire horn", made);
        }
        for (String made : List.of("_head", "_wall_head")) {
            add(open, "", "creeper dragon piglin player zombie", made);
        }
        for (String made : List.of("_skull", "_wall_skull")) {
            add(open, "", "skeleton wither_skeleton", made);
        }
        return open;
    }

    private static void add(Set<BlockTypeId> open, String before, String names, String after) {
        for (String name : names.strip().split("\\s+")) {
            open.add(new BlockTypeId("minecraft", before + name + after));
        }
    }
}
