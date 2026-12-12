package dev.voidcraft.adapter.fabric.hull;

import net.fabricmc.fabric.api.item.v1.FabricItemSettings;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

/** Physical block and item registration; damage and sealing meaning live in domain catalogs. */
public final class HullRegistrations {

    public static final Block ABLATIVE_PLATE_BLOCK = block(MapColor.COLOR_LIGHT_GRAY, 4.0f, 10.0f);
    public static final Block SLAG_BLOCK = block(MapColor.COLOR_GRAY, 1.0f, 3.0f);
    public static final Block HULL_PLATE_BLOCK = block(MapColor.METAL, 5.0f, 12.0f);
    public static final Block BELT_ARMOR_BLOCK = block(MapColor.COLOR_GRAY, 12.0f, 24.0f);
    public static final Block SPALL_LINER_BLOCK = block(MapColor.COLOR_LIGHT_GRAY, 2.0f, 5.0f);
    public static final Block STRUCTURAL_RIB_BLOCK = block(MapColor.METAL, 7.0f, 14.0f, true);
    public static final Block REACTIVE_PLATE_BLOCK = block(MapColor.COLOR_ORANGE, 4.0f, 10.0f);
    public static final Block GRATE_BLOCK = block(MapColor.COLOR_GRAY, 2.0f, 4.0f, true);
    public static final Block CATWALK_BLOCK = block(MapColor.COLOR_LIGHT_GRAY, 2.0f, 4.0f, true);
    public static final Block WALL_PANEL_BLOCK = block(MapColor.COLOR_LIGHT_GRAY, 2.0f, 4.0f);
    public static final Block LIGHT_STRIP_BLOCK = new Block(BlockBehaviour.Properties.of()
            .mapColor(MapColor.COLOR_LIGHT_BLUE)
            .strength(2.0f, 4.0f)
            .sound(SoundType.METAL)
            .lightLevel(state -> 12)
            .requiresCorrectToolForDrops());

    /**
     * Issue #271's capital armour. Mining strength follows the damage material the way the rest of
     * this family does: capital armour is the hardest block here to cut out, a capital hull plate
     * sits between belt armour and hull plate.
     */
    public static final Block CAPITAL_ARMOR_BLOCK = block(MapColor.COLOR_GRAY, 18.0f, 36.0f);
    public static final Block CAPITAL_HULL_PLATE_BLOCK = block(MapColor.COLOR_LIGHT_GRAY, 8.0f, 18.0f);
    /** ADR-0174: harder to mine, as each is harder to cut. */
    public static final Block SUPERCAPITAL_ARMOR_BLOCK = block(MapColor.COLOR_GRAY, 24.0f, 48.0f);
    public static final Block SUPERCAPITAL_HULL_PLATE_BLOCK = block(MapColor.COLOR_LIGHT_GRAY, 11.0f, 24.0f);
    public static final Block STRATEGIC_ARMOR_BLOCK = block(MapColor.COLOR_BLACK, 32.0f, 64.0f);
    public static final Block STRATEGIC_HULL_PLATE_BLOCK = block(MapColor.COLOR_GRAY, 14.0f, 30.0f);

    /** Issue #271's lettering paint: {@code hull_plate}'s strength, near-black and off-white. */
    public static final Block HULL_MARKING_BLOCK = block(MapColor.COLOR_BLACK, 5.0f, 12.0f);
    public static final Block HULL_MARKING_LIGHT_BLOCK = block(MapColor.SNOW, 5.0f, 12.0f);

    private HullRegistrations() {
    }

    /** Register the material family and component-free interior details at common init. */
    public static void registerAll() {
        register(HullIds.ABLATIVE_PLATE, ABLATIVE_PLATE_BLOCK);
        register(HullIds.SLAG, SLAG_BLOCK);
        register(HullIds.HULL_PLATE, HULL_PLATE_BLOCK);
        register(HullIds.BELT_ARMOR, BELT_ARMOR_BLOCK);
        register(HullIds.SPALL_LINER, SPALL_LINER_BLOCK);
        register(HullIds.STRUCTURAL_RIB, STRUCTURAL_RIB_BLOCK);
        register(HullIds.REACTIVE_PLATE, REACTIVE_PLATE_BLOCK);
        register(HullIds.GRATE, GRATE_BLOCK);
        register(HullIds.CATWALK, CATWALK_BLOCK);
        register(HullIds.WALL_PANEL, WALL_PANEL_BLOCK);
        register(HullIds.LIGHT_STRIP, LIGHT_STRIP_BLOCK);
        register(HullIds.CAPITAL_ARMOR, CAPITAL_ARMOR_BLOCK);
        register(HullIds.CAPITAL_HULL_PLATE, CAPITAL_HULL_PLATE_BLOCK);
        register(HullIds.SUPERCAPITAL_ARMOR, SUPERCAPITAL_ARMOR_BLOCK);
        register(HullIds.SUPERCAPITAL_HULL_PLATE, SUPERCAPITAL_HULL_PLATE_BLOCK);
        register(HullIds.STRATEGIC_ARMOR, STRATEGIC_ARMOR_BLOCK);
        register(HullIds.STRATEGIC_HULL_PLATE, STRATEGIC_HULL_PLATE_BLOCK);
        register(HullIds.HULL_MARKING, HULL_MARKING_BLOCK);
        register(HullIds.HULL_MARKING_LIGHT, HULL_MARKING_LIGHT_BLOCK);
    }

    private static void register(ResourceLocation id, Block block) {
        Registry.register(BuiltInRegistries.BLOCK, id, block);
        Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, new FabricItemSettings()));
    }

    private static Block block(MapColor color, float strength, float resistance) {
        return block(color, strength, resistance, false);
    }

    private static Block block(MapColor color, float strength, float resistance, boolean openModel) {
        BlockBehaviour.Properties properties = BlockBehaviour.Properties.of()
                .mapColor(color)
                .strength(strength, resistance)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops();
        if (openModel) {
            properties.noOcclusion();
        }
        return new Block(properties);
    }
}
