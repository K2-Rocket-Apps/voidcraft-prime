package dev.voidcraft.adapter.fabric.tractor;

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
 * Registers ADR-0072's placeable tractor emitter block (issue #274), in its three classes (ADR-0081 D1).
 *
 * <p>Built like a weapon mount — the same strength and blast resistance as a beam mount of its class,
 * because it is equipment of the same weight — and listed beside the mounts in vanilla's redstone tab as
 * well as in Voidcraft's own tab, which lists every registered Voidcraft item on its own. The rule that
 * turns a placed block into a component lives beside the type, in {@code TractorDiscoveryRules}; which
 * class it is, is decided there from the block's id, and the tooltip quotes that class's model tuning.
 */
public final class TractorRegistrations {

    /** The standard tractor emitter block. */
    public static final Block TRACTOR_EMITTER_BLOCK = emitter(3.5f, 10.0f, ComponentGrade.STANDARD);

    /** The light tractor emitter block, softer to break like a light mount. */
    public static final Block TRACTOR_EMITTER_LIGHT_BLOCK = emitter(2.5f, 8.0f, ComponentGrade.LIGHT);

    /** The capital tractor emitter block, harder to break like a capital mount. */
    public static final Block TRACTOR_EMITTER_CAPITAL_BLOCK = emitter(5.0f, 15.0f, ComponentGrade.CAPITAL);
    public static final Block TRACTOR_EMITTER_SUPERCAPITAL_BLOCK = emitter(5.0f, 15.0f, ComponentGrade.SUPERCAPITAL);
    public static final Block TRACTOR_EMITTER_STRATEGIC_BLOCK = emitter(5.0f, 15.0f, ComponentGrade.STRATEGIC);

    private TractorRegistrations() {
    }

    /** Registers the blocks and their items exactly once at common initialization. */
    public static void registerAll() {
        Registry.register(BuiltInRegistries.BLOCK, TractorIds.TRACTOR_EMITTER, TRACTOR_EMITTER_BLOCK);
        registerItem(TractorIds.TRACTOR_EMITTER, TRACTOR_EMITTER_BLOCK);
        Registry.register(BuiltInRegistries.BLOCK, TractorIds.TRACTOR_EMITTER_LIGHT, TRACTOR_EMITTER_LIGHT_BLOCK);
        registerItem(TractorIds.TRACTOR_EMITTER_LIGHT, TRACTOR_EMITTER_LIGHT_BLOCK);
        Registry.register(BuiltInRegistries.BLOCK, TractorIds.TRACTOR_EMITTER_CAPITAL, TRACTOR_EMITTER_CAPITAL_BLOCK);
        Registry.register(BuiltInRegistries.BLOCK, TractorIds.TRACTOR_EMITTER_SUPERCAPITAL,
                TRACTOR_EMITTER_SUPERCAPITAL_BLOCK);
        Registry.register(BuiltInRegistries.BLOCK, TractorIds.TRACTOR_EMITTER_STRATEGIC,
                TRACTOR_EMITTER_STRATEGIC_BLOCK);
        registerItem(TractorIds.TRACTOR_EMITTER_CAPITAL, TRACTOR_EMITTER_CAPITAL_BLOCK);
        registerItem(TractorIds.TRACTOR_EMITTER_SUPERCAPITAL, TRACTOR_EMITTER_SUPERCAPITAL_BLOCK);
        registerItem(TractorIds.TRACTOR_EMITTER_STRATEGIC, TRACTOR_EMITTER_STRATEGIC_BLOCK);
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.REDSTONE_BLOCKS).register(entries -> {
            entries.accept(TRACTOR_EMITTER_LIGHT_BLOCK);
            entries.accept(TRACTOR_EMITTER_BLOCK);
            entries.accept(TRACTOR_EMITTER_CAPITAL_BLOCK);
            entries.accept(TRACTOR_EMITTER_SUPERCAPITAL_BLOCK);
            entries.accept(TRACTOR_EMITTER_STRATEGIC_BLOCK);
        });
    }

    private static void registerItem(ResourceLocation id, Block block) {
        Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, new FabricItemSettings()));
    }

    private static TractorEmitterBlock emitter(float strength, float resistance, ComponentGrade grade) {
        return new TractorEmitterBlock(BlockBehaviour.Properties.of()
                .mapColor(MapColor.COLOR_LIGHT_BLUE)
                .strength(strength, resistance)
                .sound(SoundType.METAL)
                // Its block is a plate under what TractorLook draws, so the hull beside it has to be drawn too. Light
                // goes into its cell for the same reason: in the dark, the hull round a narrow foot would be black.
                .noOcclusion()
                .requiresCorrectToolForDrops(), ComponentClassStats.tractorEmitter(grade));
    }
}
