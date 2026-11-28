package dev.voidcraft.adapter.fabric.warp;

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

/** Registers the three warp coil blocks (Issue #43, ADR-0171 D2), their items and their creative-tab entries. */
public final class WarpRegistrations {

    /** The light coil. */
    public static final Block WARP_COIL_LIGHT_BLOCK = new WarpCoilBlock(properties(2.5f, 7.5f),
            ComponentClassStats.warpCoil(ComponentGrade.LIGHT));

    /** The standard coil. */
    public static final Block WARP_COIL_BLOCK = new WarpCoilBlock(properties(3.0f, 9.0f),
            ComponentClassStats.warpCoil(ComponentGrade.STANDARD));

    /** The capital coil. */
    public static final Block WARP_COIL_CAPITAL_BLOCK = new WarpCoilBlock(properties(4.5f, 13.5f),
            ComponentClassStats.warpCoil(ComponentGrade.CAPITAL));
    public static final Block WARP_COIL_SUPERCAPITAL_BLOCK = new WarpCoilBlock(properties(4.5f, 13.5f),
            ComponentClassStats.warpCoil(ComponentGrade.SUPERCAPITAL));
    public static final Block WARP_COIL_STRATEGIC_BLOCK = new WarpCoilBlock(properties(4.5f, 13.5f),
            ComponentClassStats.warpCoil(ComponentGrade.STRATEGIC));

    private WarpRegistrations() {
    }

    /** Registers every coil block, its item and its creative-tab entry, once. */
    public static void registerAll() {
        register(WarpIds.WARP_COIL_LIGHT, WARP_COIL_LIGHT_BLOCK);
        register(WarpIds.WARP_COIL, WARP_COIL_BLOCK);
        register(WarpIds.WARP_COIL_CAPITAL, WARP_COIL_CAPITAL_BLOCK);
        register(WarpIds.WARP_COIL_SUPERCAPITAL, WARP_COIL_SUPERCAPITAL_BLOCK);
        register(WarpIds.WARP_COIL_STRATEGIC, WARP_COIL_STRATEGIC_BLOCK);
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS).register(entries -> {
            entries.accept(WARP_COIL_LIGHT_BLOCK);
            entries.accept(WARP_COIL_BLOCK);
            entries.accept(WARP_COIL_CAPITAL_BLOCK);
            entries.accept(WARP_COIL_SUPERCAPITAL_BLOCK);
            entries.accept(WARP_COIL_STRATEGIC_BLOCK);
        });
    }

    private static void register(ResourceLocation id, Block block) {
        Registry.register(BuiltInRegistries.BLOCK, id, block);
        Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, new FabricItemSettings()));
    }

    private static BlockBehaviour.Properties properties(float strength, float resistance) {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.COLOR_LIGHT_BLUE)
                .strength(strength, resistance)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops();
    }
}
