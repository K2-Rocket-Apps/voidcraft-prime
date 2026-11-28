package dev.voidcraft.adapter.fabric.power;

import dev.voidcraft.adapter.fabric.content.ComponentClassBlock;
import dev.voidcraft.adapter.fabric.content.ComponentClassStats;
import dev.voidcraft.adapter.fabric.content.ComponentClassTooltip;
import dev.voidcraft.model.component.ComponentGrade;
import net.fabricmc.fabric.api.item.v1.FabricItemSettings;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

/**
 * Registers Issue #127's five placeable power blocks.
 *
 * <p>{@code power_conduit} predates this class (Issue #33's {@code RepairRegistrations}) and is
 * not re-registered here. {@code power_breaker}, {@code power_generator}, {@code power_storage},
 * and {@code power_consumer} already had a {@code BlockTypeId}, a discovery rule (already wired
 * into {@code PowerDiscoveryRules}), a component type, an extension codec, and a place in the
 * allocator since Issue #15 — and no way for a player to place one. This is that registration,
 * following the same pattern {@code RepairRegistrations} and {@code PropulsionRegistrations} use.
 *
 * <p>{@code reactor_core} is new on every side of that list: this same change adds its {@code
 * BlockTypeId} ({@code PowerTypes.REACTOR_CORE_BLOCK}) and its discovery-rule registration. It is
 * not a sixth power node role, though — it authors the same {@code PowerTypes.GENERATOR} component
 * {@code power_generator} does, reusing that type's existing codec and allocator wiring, at a
 * higher default capacity. See {@code PowerDiscoveryRules.DEFAULT_REACTOR_CAPACITY}.
 */
public final class PowerRegistrations {

    /** A switch whose incident links open and close together; the one dynamic power block. */
    public static final Block BREAKER_BLOCK = new PowerBreakerBlock(powerProperties(MapColor.COLOR_RED, 2.0f, 6.0f));

    /** Declared generation capacity; a small auxiliary-profile reactor. */
    public static final Block GENERATOR_BLOCK = new dev.voidcraft.adapter.fabric.audio.AmbientBlock(
            powerProperties(MapColor.COLOR_YELLOW, 3.5f, 10.0f));

    /** Declared storage capacity, charged and discharged by the allocator. */
    public static final Block STORAGE_BLOCK =
            classed(MapColor.COLOR_GREEN, 3.0f, 8.0f, ComponentClassStats.powerStorage(ComponentGrade.STANDARD));

    /** Declared consumer demand; the allocator may shed this load under priority. */
    public static final Block CONSUMER_BLOCK = block(MapColor.COLOR_LIGHT_GRAY, 2.0f, 6.0f);

    /** A large, warp-core-profile generator. See {@link PowerIds#REACTOR_CORE}. */
    public static final Block REACTOR_CORE_BLOCK = new ReactorCoreBlock(
            powerProperties(MapColor.COLOR_CYAN, 6.0f, 14.0f),
            ComponentClassStats.reactorCore(ComponentGrade.STANDARD));

    /**
     * Issue #271's classes of the two graded power blocks. A light or capital reactor core runs its
     * own class's reactor profile, sized so its whole declared output is coolable.
     */
    public static final Block STORAGE_LIGHT_BLOCK =
            classed(MapColor.COLOR_GREEN, 2.25f, 6.0f, ComponentClassStats.powerStorage(ComponentGrade.LIGHT));
    public static final Block STORAGE_CAPITAL_BLOCK =
            classed(MapColor.COLOR_GREEN, 4.5f, 12.0f, ComponentClassStats.powerStorage(ComponentGrade.CAPITAL));
    public static final Block STORAGE_SUPERCAPITAL_BLOCK =
            classed(MapColor.COLOR_GREEN, 4.5f, 12.0f, ComponentClassStats.powerStorage(ComponentGrade.SUPERCAPITAL));
    public static final Block STORAGE_STRATEGIC_BLOCK =
            classed(MapColor.COLOR_GREEN, 4.5f, 12.0f, ComponentClassStats.powerStorage(ComponentGrade.STRATEGIC));
    public static final Block REACTOR_CORE_LIGHT_BLOCK = new ReactorCoreBlock(
            powerProperties(MapColor.COLOR_CYAN, 4.5f, 10.5f),
            ComponentClassStats.reactorCore(ComponentGrade.LIGHT));
    public static final Block REACTOR_CORE_CAPITAL_BLOCK = new ReactorCoreBlock(
            powerProperties(MapColor.COLOR_CYAN, 9.0f, 21.0f),
            ComponentClassStats.reactorCore(ComponentGrade.CAPITAL));
    public static final Block REACTOR_CORE_SUPERCAPITAL_BLOCK = new ReactorCoreBlock(
            powerProperties(MapColor.COLOR_CYAN, 9.0f, 21.0f),
            ComponentClassStats.reactorCore(ComponentGrade.SUPERCAPITAL));
    public static final Block REACTOR_CORE_STRATEGIC_BLOCK = new ReactorCoreBlock(
            powerProperties(MapColor.COLOR_CYAN, 9.0f, 21.0f),
            ComponentClassStats.reactorCore(ComponentGrade.STRATEGIC));

    private static BlockEntityType<PowerBreakerBlockEntity> breakerBlockEntityType;

    private PowerRegistrations() {
    }

    /** Registers every power block and item this issue adds, exactly once at common initialization. */
    public static void registerAll() {
        registerBlock(PowerIds.BREAKER, BREAKER_BLOCK);
        registerBlock(PowerIds.GENERATOR, GENERATOR_BLOCK);
        registerBlock(PowerIds.STORAGE, STORAGE_BLOCK);
        registerBlock(PowerIds.CONSUMER, CONSUMER_BLOCK);
        registerBlock(PowerIds.REACTOR_CORE, REACTOR_CORE_BLOCK);
        registerBlock(PowerIds.STORAGE_LIGHT, STORAGE_LIGHT_BLOCK);
        registerBlock(PowerIds.STORAGE_CAPITAL, STORAGE_CAPITAL_BLOCK);
        registerBlock(PowerIds.STORAGE_SUPERCAPITAL, STORAGE_SUPERCAPITAL_BLOCK);
        registerBlock(PowerIds.STORAGE_STRATEGIC, STORAGE_STRATEGIC_BLOCK);
        registerBlock(PowerIds.REACTOR_CORE_LIGHT, REACTOR_CORE_LIGHT_BLOCK);
        registerBlock(PowerIds.REACTOR_CORE_CAPITAL, REACTOR_CORE_CAPITAL_BLOCK);
        registerBlock(PowerIds.REACTOR_CORE_SUPERCAPITAL, REACTOR_CORE_SUPERCAPITAL_BLOCK);
        registerBlock(PowerIds.REACTOR_CORE_STRATEGIC, REACTOR_CORE_STRATEGIC_BLOCK);

        breakerBlockEntityType = Registry.register(
                BuiltInRegistries.BLOCK_ENTITY_TYPE,
                PowerIds.BREAKER,
                FabricBlockEntityTypeBuilder.create(
                                (pos, state) -> new PowerBreakerBlockEntity(breakerBlockEntityType, pos, state),
                                BREAKER_BLOCK)
                        .build());

        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.REDSTONE_BLOCKS).register(entries -> {
            entries.accept(BREAKER_BLOCK);
            entries.accept(GENERATOR_BLOCK);
            entries.accept(STORAGE_BLOCK);
            entries.accept(CONSUMER_BLOCK);
            entries.accept(REACTOR_CORE_BLOCK);
            entries.accept(STORAGE_LIGHT_BLOCK);
            entries.accept(STORAGE_CAPITAL_BLOCK);
            entries.accept(STORAGE_SUPERCAPITAL_BLOCK);
            entries.accept(STORAGE_STRATEGIC_BLOCK);
            entries.accept(REACTOR_CORE_LIGHT_BLOCK);
            entries.accept(REACTOR_CORE_CAPITAL_BLOCK);
            entries.accept(REACTOR_CORE_SUPERCAPITAL_BLOCK);
            entries.accept(REACTOR_CORE_STRATEGIC_BLOCK);
        });
    }

    /**
     * The breaker's block entity type, for {@link PowerBreakerBlock#newBlockEntity}.
     *
     * @return the type, valid after {@link #registerAll()} has run
     */
    public static BlockEntityType<PowerBreakerBlockEntity> breakerBlockEntityType() {
        return breakerBlockEntityType;
    }

    private static void registerBlock(ResourceLocation id, Block block) {
        Registry.register(BuiltInRegistries.BLOCK, id, block);
        Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, new FabricItemSettings()));
    }

    private static Block block(MapColor color, float strength, float resistance) {
        return new Block(powerProperties(color, strength, resistance));
    }

    private static Block classed(MapColor color, float strength, float resistance, ComponentClassTooltip tooltip) {
        return new ComponentClassBlock(powerProperties(color, strength, resistance), tooltip);
    }

    private static BlockBehaviour.Properties powerProperties(MapColor color, float strength, float resistance) {
        return BlockBehaviour.Properties.of()
                .mapColor(color)
                .strength(strength, resistance)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops();
    }
}
