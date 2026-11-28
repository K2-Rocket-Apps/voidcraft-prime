package dev.voidcraft.adapter.fabric.gravity;

import dev.voidcraft.adapter.fabric.content.ComponentClassBlock;
import dev.voidcraft.adapter.fabric.content.ComponentClassStats;
import dev.voidcraft.model.component.ComponentGrade;
import net.fabricmc.fabric.api.item.v1.FabricItemSettings;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

/**
 * Registers the artificial-gravity generator block (ADR-0079). The block is a plain block: what it
 * does is the component discovery authors from it, and the field that component projects while it
 * is served power.
 */
public final class GravityRegistrations {

    /** The generator block. */
    public static final Block GRAVITY_GENERATOR_BLOCK = new ComponentClassBlock(properties(3.0f, 9.0f),
            ComponentClassStats.gravityGenerator(ComponentGrade.STANDARD));

    /** The capital generator (ADR-0070): twice the reach for four times the watts. */
    public static final Block GRAVITY_GENERATOR_CAPITAL_BLOCK = new ComponentClassBlock(properties(4.5f, 13.5f),
            ComponentClassStats.gravityGenerator(ComponentGrade.CAPITAL));
    public static final Block GRAVITY_GENERATOR_SUPERCAPITAL_BLOCK = new ComponentClassBlock(properties(4.5f, 13.5f),
            ComponentClassStats.gravityGenerator(ComponentGrade.SUPERCAPITAL));
    public static final Block GRAVITY_GENERATOR_STRATEGIC_BLOCK = new ComponentClassBlock(properties(4.5f, 13.5f),
            ComponentClassStats.gravityGenerator(ComponentGrade.STRATEGIC));

    private GravityRegistrations() {
    }

    /** Registers both blocks, their items and their creative-tab entries, once. */
    public static void registerAll() {
        register(GravityIds.GRAVITY_GENERATOR, GRAVITY_GENERATOR_BLOCK);
        register(GravityIds.GRAVITY_GENERATOR_CAPITAL, GRAVITY_GENERATOR_CAPITAL_BLOCK);
        register(GravityIds.GRAVITY_GENERATOR_SUPERCAPITAL, GRAVITY_GENERATOR_SUPERCAPITAL_BLOCK);
        register(GravityIds.GRAVITY_GENERATOR_STRATEGIC, GRAVITY_GENERATOR_STRATEGIC_BLOCK);
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS).register(entries -> {
            entries.accept(GRAVITY_GENERATOR_BLOCK);
            entries.accept(GRAVITY_GENERATOR_CAPITAL_BLOCK);
            entries.accept(GRAVITY_GENERATOR_SUPERCAPITAL_BLOCK);
            entries.accept(GRAVITY_GENERATOR_STRATEGIC_BLOCK);
        });
    }

    private static void register(ResourceLocation id, Block block) {
        Registry.register(BuiltInRegistries.BLOCK, id, block);
        Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, new FabricItemSettings()));
    }

    private static BlockBehaviour.Properties properties(float strength, float resistance) {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.COLOR_PURPLE)
                .strength(strength, resistance)
                .sound(SoundType.METAL)
                .lightLevel(state -> 5)
                .requiresCorrectToolForDrops();
    }
}
