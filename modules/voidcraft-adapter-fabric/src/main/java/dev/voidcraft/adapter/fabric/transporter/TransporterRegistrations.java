package dev.voidcraft.adapter.fabric.transporter;

import dev.voidcraft.adapter.fabric.content.ComponentClassStats;
import dev.voidcraft.adapter.fabric.content.ComponentClassTooltip;
import dev.voidcraft.model.component.ComponentGrade;
import java.util.List;
import net.fabricmc.fabric.api.item.v1.FabricItemSettings;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

/**
 * Registers the transporter's machinery (ADR-0152): the core in three classes, the pad, the emitter, and the pattern
 * buffer in two. They are plain blocks: what they do is the components discovery authors from their ids and facings,
 * and how they look is the {@code condition} state the server writes. Every {@code voidcraft:} item is in the
 * Voidcraft creative tab.
 */
public final class TransporterRegistrations {

    /** The standard core. */
    public static final Block CORE_BLOCK = new TransporterMachineBlock(
            conditioned(3.0f, MapColor.COLOR_LIGHT_BLUE),
            ComponentClassStats.transporterCore(ComponentGrade.STANDARD), true);

    /** The light core. */
    public static final Block CORE_LIGHT_BLOCK = new TransporterMachineBlock(
            conditioned(2.0f, MapColor.COLOR_LIGHT_BLUE),
            ComponentClassStats.transporterCore(ComponentGrade.LIGHT), true);

    /** The capital core. */
    public static final Block CORE_CAPITAL_BLOCK = new TransporterMachineBlock(
            conditioned(4.5f, MapColor.COLOR_LIGHT_BLUE),
            ComponentClassStats.transporterCore(ComponentGrade.CAPITAL), true);
    public static final Block CORE_SUPERCAPITAL_BLOCK = new TransporterMachineBlock(
            conditioned(4.5f, MapColor.COLOR_LIGHT_BLUE),
            ComponentClassStats.transporterCore(ComponentGrade.SUPERCAPITAL), true);
    public static final Block CORE_STRATEGIC_BLOCK = new TransporterMachineBlock(
            conditioned(4.5f, MapColor.COLOR_LIGHT_BLUE),
            ComponentClassStats.transporterCore(ComponentGrade.STRATEGIC), true);

    /** The standard transport inhibitor (plan section 5.8): wall-mounted, lit while it is on and served. */
    public static final Block INHIBITOR_BLOCK = inhibitor(ComponentGrade.STANDARD, 3.0f);

    /** The light transport inhibitor: its own room only. */
    public static final Block INHIBITOR_LIGHT_BLOCK = inhibitor(ComponentGrade.LIGHT, 2.0f);

    /** The capital transport inhibitor: its room and two rooms beyond. */
    public static final Block INHIBITOR_CAPITAL_BLOCK = inhibitor(ComponentGrade.CAPITAL, 4.5f);
    public static final Block INHIBITOR_SUPERCAPITAL_BLOCK = inhibitor(ComponentGrade.SUPERCAPITAL, 4.5f);
    public static final Block INHIBITOR_STRATEGIC_BLOCK = inhibitor(ComponentGrade.STRATEGIC, 4.5f);

    /** The standard projector table (plan section 5.7): the bound console's hologram, larger, over the table. */
    public static final Block PROJECTOR_BLOCK = projector(ComponentGrade.STANDARD, 3.0f);

    /** The capital projector table: a taller volume at a finer level of detail. */
    public static final Block PROJECTOR_CAPITAL_BLOCK = projector(ComponentGrade.CAPITAL, 4.5f);
    public static final Block PROJECTOR_SUPERCAPITAL_BLOCK = projector(ComponentGrade.SUPERCAPITAL, 4.5f);
    public static final Block PROJECTOR_STRATEGIC_BLOCK = projector(ComponentGrade.STRATEGIC, 4.5f);

    /** The communicator (ADR-0152 Amendment 8): one a stack, as it is paired to one holder and one ship. */
    public static final CommunicatorItem COMMUNICATOR = new CommunicatorItem(new FabricItemSettings().stacksTo(1));

    /** The brig receiver (plan section 5.12): a pad with the condition look, lit by its own watts. */
    public static final Block BRIG_RECEIVER_BLOCK = new TransporterPadBlock(
            conditioned(3.0f, MapColor.COLOR_ORANGE), optic("tooltip.voidcraft.brig_receiver.role"));

    /**
     * The brig field (plan section 5.12): a cage panel a brig receiver raises round its prisoner and owns. It cannot be
     * broken or blown up, drops nothing, and removes itself when no cage owns it.
     */
    public static final Block BRIG_FIELD_BLOCK = new BrigFieldBlock(BlockBehaviour.Properties.of()
            .mapColor(MapColor.COLOR_ORANGE)
            .strength(-1.0f, 3_600_000.0f)
            .noLootTable()
            .noOcclusion()
            .pushReaction(net.minecraft.world.level.material.PushReaction.BLOCK)
            .sound(SoundType.AMETHYST)
            .lightLevel(state -> 6)
            .isValidSpawn((state, level, pos, type) -> false)
            .isRedstoneConductor((state, level, pos) -> false)
            .isSuffocating((state, level, pos) -> false)
            .isViewBlocking((state, level, pos) -> false));

    /**
     * The transport beacon (plan section 5.9): its light is its {@code signal}, which the server writes from its cell
     * and damage. The block declares the property, so the light can be read from every state as it is built.
     */
    public static final Block BEACON_BLOCK = new TransportBeaconBlock(properties(2.0f, MapColor.COLOR_GREEN)
            .noOcclusion().noLootTable().lightLevel(state -> state.getValue(BeaconSignal.PROPERTY).light()),
            optic("tooltip.voidcraft.transport_beacon.role"));

    /** The personal scrambler (plan section 5.11): its cell is its durability. */
    public static final ScramblerItem SCRAMBLER = new ScramblerItem(new FabricItemSettings());

    /** The pad. */
    public static final Block PAD_BLOCK = new TransporterPadBlock(conditioned(3.0f, MapColor.METAL),
            optic("tooltip.voidcraft.transporter_pad.role"));

    /** The emitter. */
    public static final Block EMITTER_BLOCK = new TransporterEmitterBlock(
            conditioned(2.0f, MapColor.METAL).noOcclusion(), optic("tooltip.voidcraft.transporter_emitter.role"));

    /** The standard pattern buffer. */
    public static final Block BUFFER_BLOCK = new TransporterMachineBlock(
            conditioned(3.0f, MapColor.COLOR_CYAN),
            ComponentClassStats.patternBuffer(ComponentGrade.STANDARD), true);

    /** The capital pattern buffer. */
    public static final Block BUFFER_CAPITAL_BLOCK = new TransporterMachineBlock(
            conditioned(4.5f, MapColor.COLOR_CYAN),
            ComponentClassStats.patternBuffer(ComponentGrade.CAPITAL), true);
    public static final Block BUFFER_SUPERCAPITAL_BLOCK = new TransporterMachineBlock(
            conditioned(4.5f, MapColor.COLOR_CYAN),
            ComponentClassStats.patternBuffer(ComponentGrade.SUPERCAPITAL), true);
    public static final Block BUFFER_STRATEGIC_BLOCK = new TransporterMachineBlock(
            conditioned(4.5f, MapColor.COLOR_CYAN),
            ComponentClassStats.patternBuffer(ComponentGrade.STRATEGIC), true);

    /** The beam's motes (plan section 14.3): drawn by the client's own particle, never sent by the server. */
    public static final net.minecraft.core.particles.SimpleParticleType MOTE =
            net.fabricmc.fabric.api.particle.v1.FabricParticleTypes.simple(true);

    /** The beam's sparks. */
    public static final net.minecraft.core.particles.SimpleParticleType SPARK =
            net.fabricmc.fabric.api.particle.v1.FabricParticleTypes.simple(true);

    private TransporterRegistrations() {
    }

    /** Registers every block and its item, once. */
    public static void registerAll() {
        machine(TransporterIds.CORE, CORE_BLOCK);
        machine(TransporterIds.CORE_LIGHT, CORE_LIGHT_BLOCK);
        machine(TransporterIds.CORE_CAPITAL, CORE_CAPITAL_BLOCK);
        machine(TransporterIds.CORE_SUPERCAPITAL, CORE_SUPERCAPITAL_BLOCK);
        machine(TransporterIds.CORE_STRATEGIC, CORE_STRATEGIC_BLOCK);
        machine(TransporterIds.PAD, PAD_BLOCK);
        machine(TransporterIds.EMITTER, EMITTER_BLOCK);
        machine(TransporterIds.BUFFER, BUFFER_BLOCK);
        machine(TransporterIds.BUFFER_CAPITAL, BUFFER_CAPITAL_BLOCK);
        machine(TransporterIds.BUFFER_SUPERCAPITAL, BUFFER_SUPERCAPITAL_BLOCK);
        machine(TransporterIds.BUFFER_STRATEGIC, BUFFER_STRATEGIC_BLOCK);
        machine(TransporterIds.INHIBITOR, INHIBITOR_BLOCK);
        machine(TransporterIds.INHIBITOR_LIGHT, INHIBITOR_LIGHT_BLOCK);
        machine(TransporterIds.INHIBITOR_CAPITAL, INHIBITOR_CAPITAL_BLOCK);
        machine(TransporterIds.INHIBITOR_SUPERCAPITAL, INHIBITOR_SUPERCAPITAL_BLOCK);
        machine(TransporterIds.INHIBITOR_STRATEGIC, INHIBITOR_STRATEGIC_BLOCK);
        machine(TransporterIds.PROJECTOR, PROJECTOR_BLOCK);
        machine(TransporterIds.PROJECTOR_CAPITAL, PROJECTOR_CAPITAL_BLOCK);
        machine(TransporterIds.PROJECTOR_SUPERCAPITAL, PROJECTOR_SUPERCAPITAL_BLOCK);
        machine(TransporterIds.PROJECTOR_STRATEGIC, PROJECTOR_STRATEGIC_BLOCK);
        machine(TransporterIds.BRIG_RECEIVER, BRIG_RECEIVER_BLOCK);
        // Its item carries its cell (the owner's decision: a world beacon is not recharged by picking it up).
        Registry.register(BuiltInRegistries.BLOCK, TransporterIds.BEACON, BEACON_BLOCK);
        Registry.register(BuiltInRegistries.ITEM, TransporterIds.BEACON,
                new TransportBeaconItem(BEACON_BLOCK, new FabricItemSettings()));
        // The field is never placed by hand: a block with no item.
        Registry.register(BuiltInRegistries.BLOCK, TransporterIds.BRIG_FIELD, BRIG_FIELD_BLOCK);
        // ADR-0152 Amendment 17: the core, pad and emitter animations' block entity; it holds and saves nothing.
        TransporterEquipmentBlockEntity.use(Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE,
                new ResourceLocation("voidcraft", "transporter_equipment"),
                net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder.create(
                        TransporterEquipmentBlockEntity::new, CORE_BLOCK, CORE_LIGHT_BLOCK, CORE_CAPITAL_BLOCK,
                        CORE_SUPERCAPITAL_BLOCK, CORE_STRATEGIC_BLOCK,
                        PAD_BLOCK, BRIG_RECEIVER_BLOCK, EMITTER_BLOCK, BUFFER_BLOCK, BUFFER_CAPITAL_BLOCK,
                        BUFFER_SUPERCAPITAL_BLOCK, BUFFER_STRATEGIC_BLOCK,
                        BEACON_BLOCK).build()));
        Registry.register(BuiltInRegistries.PARTICLE_TYPE, TransporterParticleIds.MOTE, MOTE);
        Registry.register(BuiltInRegistries.PARTICLE_TYPE, TransporterParticleIds.SPARK, SPARK);
        TransporterNetworking.registerAll();
        Registry.register(BuiltInRegistries.ITEM, TransporterIds.COMMUNICATOR, COMMUNICATOR);
        Registry.register(BuiltInRegistries.ITEM, TransporterIds.SCRAMBLER, SCRAMBLER);
        TransporterCommunicators.registerCommands();
    }

    private static void machine(ResourceLocation id, Block block) {
        Registry.register(BuiltInRegistries.BLOCK, id, block);
        Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, new FabricItemSettings()));
    }


    private static Block inhibitor(ComponentGrade grade, float strength) {
        return new TransporterMachineBlock(conditioned(strength, MapColor.COLOR_PURPLE).noOcclusion(),
                ComponentClassStats.transportInhibitor(grade));
    }

    private static Block projector(ComponentGrade grade, float strength) {
        return new TransporterMachineBlock(conditioned(strength, MapColor.COLOR_LIGHT_BLUE).noOcclusion(),
                ComponentClassStats.holoProjector(grade));
    }


    /** Pads and emitters have one class and draw no power of their own: the core's demand includes them. */
    private static ComponentClassTooltip optic(String role) {
        return new ComponentClassTooltip(ComponentGrade.STANDARD, List.of(Component.translatable(role),
                Component.translatable("tooltip.voidcraft.stat.hit_points", ComponentGrade.STANDARD.maxHealth())));
    }

    /** A transporter machine block's properties, with no light of its own. */
    private static BlockBehaviour.Properties properties(float strength, MapColor colour) {
        return BlockBehaviour.Properties.of()
                .mapColor(colour)
                .strength(strength, strength * 3.0f)
                .sound(SoundType.METAL)
                .requiresCorrectToolForDrops();
    }

    /**
     * The properties of a block that declares {@link TransporterCondition#PROPERTY}: its light follows its look.
     * Minecraft evaluates the light of every state while the block's states are built, in the block's constructor, so
     * a block given these properties must add the property in {@code createBlockStateDefinition}.
     */
    private static BlockBehaviour.Properties conditioned(float strength, MapColor colour) {
        return properties(strength, colour).lightLevel(TransporterRegistrations::lightOf);
    }

    /**
     * @param state a transporter block's state
     * @return the light its look gives off
     * @throws IllegalArgumentException when the state has no {@code condition}: a block was given
     *     {@link #conditioned} without declaring it
     */
    static int lightOf(net.minecraft.world.level.block.state.BlockState state) {
        if (!state.hasProperty(TransporterCondition.PROPERTY)) {
            throw new IllegalArgumentException("a transporter block given condition light declares no condition: "
                    + state.getBlock().getClass().getName());
        }
        return state.getValue(TransporterCondition.PROPERTY).light();
    }
}
