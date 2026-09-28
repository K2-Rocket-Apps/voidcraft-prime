package dev.voidcraft.adapter.fabric.gravity;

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

    /** The generator's id: {@code voidcraft:gravity_generator}. */
    public static final ResourceLocation GRAVITY_GENERATOR = new ResourceLocation("voidcraft", "gravity_generator");

    /** The generator block. */
    public static final Block GRAVITY_GENERATOR_BLOCK = new Block(BlockBehaviour.Properties.of()
            .mapColor(MapColor.COLOR_PURPLE)
            .strength(3.0f, 9.0f)
            .sound(SoundType.METAL)
            .lightLevel(state -> 5)
            .requiresCorrectToolForDrops());

    private GravityRegistrations() {
    }

    /** Registers the block, its item and its creative-tab entry, once. */
    public static void registerAll() {
        Registry.register(BuiltInRegistries.BLOCK, GRAVITY_GENERATOR, GRAVITY_GENERATOR_BLOCK);
        Registry.register(BuiltInRegistries.ITEM, GRAVITY_GENERATOR,
                new BlockItem(GRAVITY_GENERATOR_BLOCK, new FabricItemSettings()));
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS)
                .register(entries -> entries.accept(GRAVITY_GENERATOR_BLOCK));
    }
}
