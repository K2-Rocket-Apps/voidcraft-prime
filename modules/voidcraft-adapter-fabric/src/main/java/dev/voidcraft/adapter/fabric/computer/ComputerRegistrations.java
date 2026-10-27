package dev.voidcraft.adapter.fabric.computer;

import dev.voidcraft.adapter.fabric.bridge.BridgeRegistrations;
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
 * Registers the ship computer core block (ADR-0136 D2) and puts it, with the Computer Station, in the Functional
 * Blocks tab, so any crew can fit or retrofit a computer into a ship they built.
 */
public final class ComputerRegistrations {

    /** The core block. */
    public static final Block COMPUTER_CORE_BLOCK = new ComputerCoreBlock(BlockBehaviour.Properties.of()
            .mapColor(MapColor.COLOR_CYAN)
            .strength(3.0f, 9.0f)
            .sound(SoundType.METAL)
            .lightLevel(state -> 6)
            .noOcclusion()
            .requiresCorrectToolForDrops());

    private ComputerRegistrations() {
    }

    /** Registers the core block, its item and the creative-tab entries, once. */
    public static void registerAll() {
        Registry.register(BuiltInRegistries.BLOCK, ComputerIds.COMPUTER_CORE, COMPUTER_CORE_BLOCK);
        Registry.register(BuiltInRegistries.ITEM, ComputerIds.COMPUTER_CORE,
                new BlockItem(COMPUTER_CORE_BLOCK, new FabricItemSettings()));
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS).register(entries -> {
            entries.accept(COMPUTER_CORE_BLOCK);
            entries.accept(BridgeRegistrations.COMPUTER_STATION_BLOCK);
        });
    }
}
