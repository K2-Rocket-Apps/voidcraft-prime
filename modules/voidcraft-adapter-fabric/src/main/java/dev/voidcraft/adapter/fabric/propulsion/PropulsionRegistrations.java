package dev.voidcraft.adapter.fabric.propulsion;

import dev.voidcraft.adapter.fabric.content.ComponentClassStats;
import dev.voidcraft.adapter.fabric.content.ComponentClassTooltip;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.propulsion.ThrusterRatings;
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
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

/**
 * Registers the placeable propulsion blocks: Issue #130's thruster and main engine, and the lift
 * engine that carries a hull's weight.
 *
 * <p>Until this existed, every thruster in the repository came from the {@code /voidcraftdev}
 * fixture rig, which authors components directly — so no player could build a ship that moves.
 * ADR-0010 D1 anticipated exactly this — "a later gameplay issue registers its block rule
 * together with the real type it implements" — and the rule lives beside the type in
 * {@code ThrusterDiscoveryRules}.
 *
 * <p>Sturdier than a cable and softer than hull plating, matching the emitters. An engine is
 * delicate equipment bolted to a hull, and its being easier to shoot off than the armour around
 * it is the point: the asymmetric-thrust behaviour Issue #12 proves only matters if an attacker
 * can actually take one side's thrusters off.
 */
public final class PropulsionRegistrations {

    public static final Block THRUSTER_BLOCK = thruster(MapColor.COLOR_LIGHT_BLUE, 3.0f, 9.0f,
            actuator(ThrusterRatings.Family.MANEUVERING_THRUSTER, ComponentGrade.STANDARD));
    public static final Block MAIN_ENGINE_BLOCK = thruster(MapColor.COLOR_BLUE, 3.5f, 10.0f,
            actuator(ThrusterRatings.Family.MAIN_ENGINE, ComponentGrade.STANDARD));
    public static final Block LIFT_ENGINE_BLOCK = thruster(MapColor.COLOR_BLUE, 3.5f, 10.0f,
            actuator(ThrusterRatings.Family.LIFT_ENGINE, ComponentGrade.STANDARD));

    /**
     * Issue #271's classes of all three families. Each is the same six-way {@link ThrusterBlock};
     * its rating is authored by discovery from its id ({@code ThrusterRatings}).
     */
    public static final Block THRUSTER_LIGHT_BLOCK = thruster(MapColor.COLOR_LIGHT_BLUE, 2.25f, 7.0f,
            actuator(ThrusterRatings.Family.MANEUVERING_THRUSTER, ComponentGrade.LIGHT));
    public static final Block THRUSTER_CAPITAL_BLOCK = thruster(MapColor.COLOR_LIGHT_BLUE, 4.5f, 13.5f,
            actuator(ThrusterRatings.Family.MANEUVERING_THRUSTER, ComponentGrade.CAPITAL));
    public static final Block THRUSTER_SUPERCAPITAL_BLOCK = thruster(MapColor.COLOR_LIGHT_BLUE, 4.5f, 13.5f,
            actuator(ThrusterRatings.Family.MANEUVERING_THRUSTER, ComponentGrade.SUPERCAPITAL));
    public static final Block THRUSTER_STRATEGIC_BLOCK = thruster(MapColor.COLOR_LIGHT_BLUE, 4.5f, 13.5f,
            actuator(ThrusterRatings.Family.MANEUVERING_THRUSTER, ComponentGrade.STRATEGIC));
    public static final Block MAIN_ENGINE_LIGHT_BLOCK = thruster(MapColor.COLOR_BLUE, 2.5f, 8.0f,
            actuator(ThrusterRatings.Family.MAIN_ENGINE, ComponentGrade.LIGHT));
    public static final Block MAIN_ENGINE_CAPITAL_BLOCK = thruster(MapColor.COLOR_BLUE, 5.0f, 15.0f,
            actuator(ThrusterRatings.Family.MAIN_ENGINE, ComponentGrade.CAPITAL));
    public static final Block MAIN_ENGINE_SUPERCAPITAL_BLOCK = thruster(MapColor.COLOR_BLUE, 5.0f, 15.0f,
            actuator(ThrusterRatings.Family.MAIN_ENGINE, ComponentGrade.SUPERCAPITAL));
    public static final Block MAIN_ENGINE_STRATEGIC_BLOCK = thruster(MapColor.COLOR_BLUE, 5.0f, 15.0f,
            actuator(ThrusterRatings.Family.MAIN_ENGINE, ComponentGrade.STRATEGIC));
    public static final Block LIFT_ENGINE_LIGHT_BLOCK = thruster(MapColor.COLOR_BLUE, 2.5f, 8.0f,
            actuator(ThrusterRatings.Family.LIFT_ENGINE, ComponentGrade.LIGHT));
    public static final Block LIFT_ENGINE_CAPITAL_BLOCK = thruster(MapColor.COLOR_BLUE, 5.0f, 15.0f,
            actuator(ThrusterRatings.Family.LIFT_ENGINE, ComponentGrade.CAPITAL));
    public static final Block LIFT_ENGINE_SUPERCAPITAL_BLOCK = thruster(MapColor.COLOR_BLUE, 5.0f, 15.0f,
            actuator(ThrusterRatings.Family.LIFT_ENGINE, ComponentGrade.SUPERCAPITAL));
    public static final Block LIFT_ENGINE_STRATEGIC_BLOCK = thruster(MapColor.COLOR_BLUE, 5.0f, 15.0f,
            actuator(ThrusterRatings.Family.LIFT_ENGINE, ComponentGrade.STRATEGIC));

    /** ADR-0197's prototype: an engine whose nozzle turns to where the push is needed. */
    public static final Block SWIVEL_ENGINE_BLOCK = new SwivelEngineBlock(
            properties(MapColor.COLOR_LIGHT_GRAY, 3.5f, 10.0f),
            actuator(ThrusterRatings.Family.SWIVEL_ENGINE, ComponentGrade.STANDARD));

    private PropulsionRegistrations() {
    }

    /** Registers every actuator block exactly once at common initialization. */
    public static void registerAll() {
        registerBlock(PropulsionIds.THRUSTER, THRUSTER_BLOCK);
        registerBlock(PropulsionIds.MAIN_ENGINE, MAIN_ENGINE_BLOCK);
        registerBlock(PropulsionIds.LIFT_ENGINE, LIFT_ENGINE_BLOCK);
        registerBlock(PropulsionIds.THRUSTER_LIGHT, THRUSTER_LIGHT_BLOCK);
        registerBlock(PropulsionIds.THRUSTER_CAPITAL, THRUSTER_CAPITAL_BLOCK);
        registerBlock(PropulsionIds.THRUSTER_SUPERCAPITAL, THRUSTER_SUPERCAPITAL_BLOCK);
        registerBlock(PropulsionIds.THRUSTER_STRATEGIC, THRUSTER_STRATEGIC_BLOCK);
        registerBlock(PropulsionIds.MAIN_ENGINE_LIGHT, MAIN_ENGINE_LIGHT_BLOCK);
        registerBlock(PropulsionIds.MAIN_ENGINE_CAPITAL, MAIN_ENGINE_CAPITAL_BLOCK);
        registerBlock(PropulsionIds.MAIN_ENGINE_SUPERCAPITAL, MAIN_ENGINE_SUPERCAPITAL_BLOCK);
        registerBlock(PropulsionIds.MAIN_ENGINE_STRATEGIC, MAIN_ENGINE_STRATEGIC_BLOCK);
        registerBlock(PropulsionIds.LIFT_ENGINE_LIGHT, LIFT_ENGINE_LIGHT_BLOCK);
        registerBlock(PropulsionIds.LIFT_ENGINE_CAPITAL, LIFT_ENGINE_CAPITAL_BLOCK);
        registerBlock(PropulsionIds.LIFT_ENGINE_SUPERCAPITAL, LIFT_ENGINE_SUPERCAPITAL_BLOCK);
        registerBlock(PropulsionIds.LIFT_ENGINE_STRATEGIC, LIFT_ENGINE_STRATEGIC_BLOCK);
        registerBlock(PropulsionIds.SWIVEL_ENGINE, SWIVEL_ENGINE_BLOCK);
        SwivelEngineBlockEntity.use(Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE,
                PropulsionIds.SWIVEL_ENGINE, FabricBlockEntityTypeBuilder.create(SwivelEngineBlockEntity::new,
                        SWIVEL_ENGINE_BLOCK).build()));
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.REDSTONE_BLOCKS).register(entries -> {
            entries.accept(THRUSTER_BLOCK);
            entries.accept(MAIN_ENGINE_BLOCK);
            entries.accept(LIFT_ENGINE_BLOCK);
            entries.accept(THRUSTER_LIGHT_BLOCK);
            entries.accept(THRUSTER_CAPITAL_BLOCK);
            entries.accept(THRUSTER_SUPERCAPITAL_BLOCK);
            entries.accept(THRUSTER_STRATEGIC_BLOCK);
            entries.accept(MAIN_ENGINE_LIGHT_BLOCK);
            entries.accept(MAIN_ENGINE_CAPITAL_BLOCK);
            entries.accept(MAIN_ENGINE_SUPERCAPITAL_BLOCK);
            entries.accept(MAIN_ENGINE_STRATEGIC_BLOCK);
            entries.accept(LIFT_ENGINE_LIGHT_BLOCK);
            entries.accept(LIFT_ENGINE_CAPITAL_BLOCK);
            entries.accept(LIFT_ENGINE_SUPERCAPITAL_BLOCK);
            entries.accept(LIFT_ENGINE_STRATEGIC_BLOCK);
            entries.accept(SWIVEL_ENGINE_BLOCK);
        });
    }

    private static void registerBlock(ResourceLocation id, Block block) {
        Registry.register(BuiltInRegistries.BLOCK, id, block);
        Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, new FabricItemSettings()));
    }

    private static ThrusterBlock thruster(
            MapColor color, float strength, float resistance, ComponentClassTooltip tooltip) {
        return new ThrusterBlock(properties(color, strength, resistance), tooltip);
    }

    private static BlockBehaviour.Properties properties(MapColor color, float strength, float resistance) {
        return BlockBehaviour.Properties.of()
                .mapColor(color)
                .strength(strength, resistance)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops();
    }

    private static ComponentClassTooltip actuator(ThrusterRatings.Family family, ComponentGrade grade) {
        return ComponentClassStats.actuator(family, grade);
    }
}
