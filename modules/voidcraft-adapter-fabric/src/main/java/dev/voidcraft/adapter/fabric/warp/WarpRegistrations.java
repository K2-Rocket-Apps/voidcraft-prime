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

/**
 * Registers the warp coil blocks (Issue #43, ADR-0171 D2), the Transwarp and Riptide cores (ADR-0185) and the warp
 * scanners (ADR-0186), their items and their creative-tab entries.
 */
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

    /** The Transwarp cores (ADR-0185), light to strategic. */
    public static final Block TRANSWARP_CORE_LIGHT_BLOCK = new WarpDriveCoreBlock(properties(2.5f, 7.5f),
            ComponentClassStats.driveCore(ComponentGrade.LIGHT));
    public static final Block TRANSWARP_CORE_BLOCK = new WarpDriveCoreBlock(properties(3.0f, 9.0f),
            ComponentClassStats.driveCore(ComponentGrade.STANDARD));
    public static final Block TRANSWARP_CORE_CAPITAL_BLOCK = new WarpDriveCoreBlock(properties(4.5f, 13.5f),
            ComponentClassStats.driveCore(ComponentGrade.CAPITAL));
    public static final Block TRANSWARP_CORE_SUPERCAPITAL_BLOCK = new WarpDriveCoreBlock(properties(4.5f, 13.5f),
            ComponentClassStats.driveCore(ComponentGrade.SUPERCAPITAL));
    public static final Block TRANSWARP_CORE_STRATEGIC_BLOCK = new WarpDriveCoreBlock(properties(4.5f, 13.5f),
            ComponentClassStats.driveCore(ComponentGrade.STRATEGIC));

    /** The Riptide cores (ADR-0185), light to strategic. */
    public static final Block RIPTIDE_CORE_LIGHT_BLOCK = new WarpDriveCoreBlock(properties(2.5f, 7.5f),
            ComponentClassStats.driveCore(ComponentGrade.LIGHT));
    public static final Block RIPTIDE_CORE_BLOCK = new WarpDriveCoreBlock(properties(3.0f, 9.0f),
            ComponentClassStats.driveCore(ComponentGrade.STANDARD));
    public static final Block RIPTIDE_CORE_CAPITAL_BLOCK = new WarpDriveCoreBlock(properties(4.5f, 13.5f),
            ComponentClassStats.driveCore(ComponentGrade.CAPITAL));
    public static final Block RIPTIDE_CORE_SUPERCAPITAL_BLOCK = new WarpDriveCoreBlock(properties(4.5f, 13.5f),
            ComponentClassStats.driveCore(ComponentGrade.SUPERCAPITAL));
    public static final Block RIPTIDE_CORE_STRATEGIC_BLOCK = new WarpDriveCoreBlock(properties(4.5f, 13.5f),
            ComponentClassStats.driveCore(ComponentGrade.STRATEGIC));

    /** The warp scanners (ADR-0186), light to strategic. */
    public static final Block WARP_SCANNER_LIGHT_BLOCK = new WarpScannerBlock(properties(2.5f, 7.5f),
            ComponentClassStats.warpScanner(ComponentGrade.LIGHT));
    public static final Block WARP_SCANNER_BLOCK = new WarpScannerBlock(properties(3.0f, 9.0f),
            ComponentClassStats.warpScanner(ComponentGrade.STANDARD));
    public static final Block WARP_SCANNER_CAPITAL_BLOCK = new WarpScannerBlock(properties(4.5f, 13.5f),
            ComponentClassStats.warpScanner(ComponentGrade.CAPITAL));
    public static final Block WARP_SCANNER_SUPERCAPITAL_BLOCK = new WarpScannerBlock(properties(4.5f, 13.5f),
            ComponentClassStats.warpScanner(ComponentGrade.SUPERCAPITAL));
    public static final Block WARP_SCANNER_STRATEGIC_BLOCK = new WarpScannerBlock(properties(4.5f, 13.5f),
            ComponentClassStats.warpScanner(ComponentGrade.STRATEGIC));

    private WarpRegistrations() {
    }

    /** Registers every coil and core block, its item and its creative-tab entry, once. */
    public static void registerAll() {
        register(WarpIds.WARP_COIL_LIGHT, WARP_COIL_LIGHT_BLOCK);
        register(WarpIds.WARP_COIL, WARP_COIL_BLOCK);
        register(WarpIds.WARP_COIL_CAPITAL, WARP_COIL_CAPITAL_BLOCK);
        register(WarpIds.WARP_COIL_SUPERCAPITAL, WARP_COIL_SUPERCAPITAL_BLOCK);
        register(WarpIds.WARP_COIL_STRATEGIC, WARP_COIL_STRATEGIC_BLOCK);
        register(WarpIds.TRANSWARP_CORE_LIGHT, TRANSWARP_CORE_LIGHT_BLOCK);
        register(WarpIds.TRANSWARP_CORE, TRANSWARP_CORE_BLOCK);
        register(WarpIds.TRANSWARP_CORE_CAPITAL, TRANSWARP_CORE_CAPITAL_BLOCK);
        register(WarpIds.TRANSWARP_CORE_SUPERCAPITAL, TRANSWARP_CORE_SUPERCAPITAL_BLOCK);
        register(WarpIds.TRANSWARP_CORE_STRATEGIC, TRANSWARP_CORE_STRATEGIC_BLOCK);
        register(WarpIds.RIPTIDE_CORE_LIGHT, RIPTIDE_CORE_LIGHT_BLOCK);
        register(WarpIds.RIPTIDE_CORE, RIPTIDE_CORE_BLOCK);
        register(WarpIds.RIPTIDE_CORE_CAPITAL, RIPTIDE_CORE_CAPITAL_BLOCK);
        register(WarpIds.RIPTIDE_CORE_SUPERCAPITAL, RIPTIDE_CORE_SUPERCAPITAL_BLOCK);
        register(WarpIds.RIPTIDE_CORE_STRATEGIC, RIPTIDE_CORE_STRATEGIC_BLOCK);
        register(WarpIds.WARP_SCANNER_LIGHT, WARP_SCANNER_LIGHT_BLOCK);
        register(WarpIds.WARP_SCANNER, WARP_SCANNER_BLOCK);
        register(WarpIds.WARP_SCANNER_CAPITAL, WARP_SCANNER_CAPITAL_BLOCK);
        register(WarpIds.WARP_SCANNER_SUPERCAPITAL, WARP_SCANNER_SUPERCAPITAL_BLOCK);
        register(WarpIds.WARP_SCANNER_STRATEGIC, WARP_SCANNER_STRATEGIC_BLOCK);
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS).register(entries -> {
            entries.accept(WARP_COIL_LIGHT_BLOCK);
            entries.accept(WARP_COIL_BLOCK);
            entries.accept(WARP_COIL_CAPITAL_BLOCK);
            entries.accept(WARP_COIL_SUPERCAPITAL_BLOCK);
            entries.accept(WARP_COIL_STRATEGIC_BLOCK);
            entries.accept(TRANSWARP_CORE_LIGHT_BLOCK);
            entries.accept(TRANSWARP_CORE_BLOCK);
            entries.accept(TRANSWARP_CORE_CAPITAL_BLOCK);
            entries.accept(TRANSWARP_CORE_SUPERCAPITAL_BLOCK);
            entries.accept(TRANSWARP_CORE_STRATEGIC_BLOCK);
            entries.accept(RIPTIDE_CORE_LIGHT_BLOCK);
            entries.accept(RIPTIDE_CORE_BLOCK);
            entries.accept(RIPTIDE_CORE_CAPITAL_BLOCK);
            entries.accept(RIPTIDE_CORE_SUPERCAPITAL_BLOCK);
            entries.accept(RIPTIDE_CORE_STRATEGIC_BLOCK);
            entries.accept(WARP_SCANNER_LIGHT_BLOCK);
            entries.accept(WARP_SCANNER_BLOCK);
            entries.accept(WARP_SCANNER_CAPITAL_BLOCK);
            entries.accept(WARP_SCANNER_SUPERCAPITAL_BLOCK);
            entries.accept(WARP_SCANNER_STRATEGIC_BLOCK);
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
