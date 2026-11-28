package dev.voidcraft.adapter.fabric.defense;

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
import net.minecraft.world.level.material.PushReaction;

/**
 * Registers the hull field emitter and cloaking device blocks in their three classes, and the emergency breach field
 * block (Issue #548, ADR-0148). The machines are plain blocks: what they do is the components discovery authors
 * from them. The breach field has no item.
 */
public final class DefenseRegistrations {

    /** The standard hull field emitter. */
    public static final Block HULL_FIELD_EMITTER_BLOCK = emitter(ComponentGrade.STANDARD, 3.0f);

    /** The light hull field emitter. */
    public static final Block HULL_FIELD_EMITTER_LIGHT_BLOCK = emitter(ComponentGrade.LIGHT, 2.0f);

    /** The capital hull field emitter. */
    public static final Block HULL_FIELD_EMITTER_CAPITAL_BLOCK = emitter(ComponentGrade.CAPITAL, 4.5f);
    public static final Block HULL_FIELD_EMITTER_SUPERCAPITAL_BLOCK = emitter(ComponentGrade.SUPERCAPITAL, 4.5f);
    public static final Block HULL_FIELD_EMITTER_STRATEGIC_BLOCK = emitter(ComponentGrade.STRATEGIC, 4.5f);

    /** The standard cloaking device. */
    public static final Block CLOAKING_DEVICE_BLOCK = device(ComponentGrade.STANDARD, 3.0f);

    /** The light cloaking device. */
    public static final Block CLOAKING_DEVICE_LIGHT_BLOCK = device(ComponentGrade.LIGHT, 2.0f);

    /** The capital cloaking device. */
    public static final Block CLOAKING_DEVICE_CAPITAL_BLOCK = device(ComponentGrade.CAPITAL, 4.5f);
    public static final Block CLOAKING_DEVICE_SUPERCAPITAL_BLOCK = device(ComponentGrade.SUPERCAPITAL, 4.5f);
    public static final Block CLOAKING_DEVICE_STRATEGIC_BLOCK = device(ComponentGrade.STRATEGIC, 4.5f);

    /** The emergency breach field. */
    public static final Block BREACH_FIELD_BLOCK = new BreachFieldBlock(BlockBehaviour.Properties.of()
            .mapColor(MapColor.COLOR_LIGHT_BLUE)
            .strength(-1.0f, 3_600_000.0f)
            .noLootTable()
            .noOcclusion()
            .pushReaction(PushReaction.BLOCK)
            .sound(SoundType.AMETHYST)
            .isValidSpawn((state, level, pos, type) -> false)
            .isRedstoneConductor((state, level, pos) -> false)
            .isSuffocating((state, level, pos) -> false)
            .isViewBlocking((state, level, pos) -> false)
            .lightLevel(state -> state.getValue(BreachFieldBlock.PHASE) == BreachFieldBlock.Phase.FORMING ? 6 : 11));

    private DefenseRegistrations() {
    }

    /** Registers every block, the machines' items, and their creative-tab entries, once. */
    public static void registerAll() {
        machine(DefenseIds.HULL_FIELD_EMITTER, HULL_FIELD_EMITTER_BLOCK);
        machine(DefenseIds.HULL_FIELD_EMITTER_LIGHT, HULL_FIELD_EMITTER_LIGHT_BLOCK);
        machine(DefenseIds.HULL_FIELD_EMITTER_CAPITAL, HULL_FIELD_EMITTER_CAPITAL_BLOCK);
        machine(DefenseIds.HULL_FIELD_EMITTER_SUPERCAPITAL, HULL_FIELD_EMITTER_SUPERCAPITAL_BLOCK);
        machine(DefenseIds.HULL_FIELD_EMITTER_STRATEGIC, HULL_FIELD_EMITTER_STRATEGIC_BLOCK);
        machine(DefenseIds.CLOAKING_DEVICE, CLOAKING_DEVICE_BLOCK);
        machine(DefenseIds.CLOAKING_DEVICE_LIGHT, CLOAKING_DEVICE_LIGHT_BLOCK);
        machine(DefenseIds.CLOAKING_DEVICE_CAPITAL, CLOAKING_DEVICE_CAPITAL_BLOCK);
        machine(DefenseIds.CLOAKING_DEVICE_SUPERCAPITAL, CLOAKING_DEVICE_SUPERCAPITAL_BLOCK);
        machine(DefenseIds.CLOAKING_DEVICE_STRATEGIC, CLOAKING_DEVICE_STRATEGIC_BLOCK);
        // No item: a breach field is only ever placed by the field system.
        Registry.register(BuiltInRegistries.BLOCK, DefenseIds.BREACH_FIELD, BREACH_FIELD_BLOCK);
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.FUNCTIONAL_BLOCKS).register(entries -> {
            entries.accept(HULL_FIELD_EMITTER_LIGHT_BLOCK);
            entries.accept(HULL_FIELD_EMITTER_BLOCK);
            entries.accept(HULL_FIELD_EMITTER_CAPITAL_BLOCK);
            entries.accept(HULL_FIELD_EMITTER_SUPERCAPITAL_BLOCK);
            entries.accept(HULL_FIELD_EMITTER_STRATEGIC_BLOCK);
            entries.accept(CLOAKING_DEVICE_LIGHT_BLOCK);
            entries.accept(CLOAKING_DEVICE_BLOCK);
            entries.accept(CLOAKING_DEVICE_CAPITAL_BLOCK);
            entries.accept(CLOAKING_DEVICE_SUPERCAPITAL_BLOCK);
            entries.accept(CLOAKING_DEVICE_STRATEGIC_BLOCK);
        });
    }

    private static void machine(ResourceLocation id, Block block) {
        Registry.register(BuiltInRegistries.BLOCK, id, block);
        Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, new FabricItemSettings()));
    }

    private static Block emitter(ComponentGrade grade, float strength) {
        return new ComponentClassBlock(properties(strength, MapColor.COLOR_LIGHT_BLUE, 7),
                ComponentClassStats.hullFieldEmitter(grade));
    }

    private static Block device(ComponentGrade grade, float strength) {
        return new ComponentClassBlock(properties(strength, MapColor.COLOR_BLUE, 3),
                ComponentClassStats.cloakingDevice(grade));
    }

    private static BlockBehaviour.Properties properties(float strength, MapColor colour, int light) {
        return BlockBehaviour.Properties.of()
                .mapColor(colour)
                .strength(strength, strength * 3.0f)
                .sound(SoundType.METAL)
                .lightLevel(state -> light)
                .requiresCorrectToolForDrops();
    }
}
