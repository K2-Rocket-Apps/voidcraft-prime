package dev.voidcraft.adapter.fabric.tractor;

import net.fabricmc.fabric.api.item.v1.FabricItemSettings;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

/**
 * Registers ADR-0072's placeable tractor emitter block (issue #274).
 *
 * <p>Built like a weapon mount — the same strength and blast resistance as a beam mount, because it
 * is equipment of the same weight — and listed beside the mounts in vanilla's redstone tab as well as
 * in Voidcraft's own tab, which lists every registered Voidcraft item on its own. The rule that turns
 * a placed block into a component lives beside the type, in {@code TractorDiscoveryRules}.
 */
public final class TractorRegistrations {

    /** The standard tractor emitter block. */
    public static final Block TRACTOR_EMITTER_BLOCK = new TractorEmitterBlock(BlockBehaviour.Properties.of()
            .mapColor(MapColor.COLOR_LIGHT_BLUE)
            .strength(3.5f, 10.0f)
            .sound(SoundType.METAL)
            .requiresCorrectToolForDrops());

    private TractorRegistrations() {
    }

    /** Registers the block and its item exactly once at common initialization. */
    public static void registerAll() {
        Registry.register(BuiltInRegistries.BLOCK, TractorIds.TRACTOR_EMITTER, TRACTOR_EMITTER_BLOCK);
        Registry.register(BuiltInRegistries.ITEM, TractorIds.TRACTOR_EMITTER,
                new BlockItem(TRACTOR_EMITTER_BLOCK, new FabricItemSettings()));
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.REDSTONE_BLOCKS)
                .register(entries -> entries.accept(TRACTOR_EMITTER_BLOCK));
    }
}
