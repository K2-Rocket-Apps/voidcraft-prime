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
    public static final Block CORE_BLOCK = core(ComponentGrade.STANDARD, 3.0f);

    /** The light core. */
    public static final Block CORE_LIGHT_BLOCK = core(ComponentGrade.LIGHT, 2.0f);

    /** The capital core. */
    public static final Block CORE_CAPITAL_BLOCK = core(ComponentGrade.CAPITAL, 4.5f);

    /** The transporter inhibitor (ADR-0152 Amendment 9): a powered block that turns hostile beams away around it. */
    public static final Block INHIBITOR_BLOCK = new Block(properties(3.0f, MapColor.COLOR_PURPLE));

    /** The communicator (ADR-0152 Amendment 8): one a stack, as it is paired to one holder and one ship. */
    public static final CommunicatorItem COMMUNICATOR = new CommunicatorItem(new FabricItemSettings().stacksTo(1));

    /** The pad. */
    public static final Block PAD_BLOCK = new TransporterPadBlock(properties(3.0f, MapColor.METAL),
            optic("tooltip.voidcraft.transporter_pad.role"));

    /** The emitter. */
    public static final Block EMITTER_BLOCK = new TransporterEmitterBlock(
            properties(2.0f, MapColor.METAL).noOcclusion(), optic("tooltip.voidcraft.transporter_emitter.role"));

    /** The standard pattern buffer. */
    public static final Block BUFFER_BLOCK = buffer(ComponentGrade.STANDARD, 3.0f);

    /** The capital pattern buffer. */
    public static final Block BUFFER_CAPITAL_BLOCK = buffer(ComponentGrade.CAPITAL, 4.5f);

    private TransporterRegistrations() {
    }

    /** Registers every block and its item, once. */
    public static void registerAll() {
        machine(TransporterIds.CORE, CORE_BLOCK);
        machine(TransporterIds.CORE_LIGHT, CORE_LIGHT_BLOCK);
        machine(TransporterIds.CORE_CAPITAL, CORE_CAPITAL_BLOCK);
        machine(TransporterIds.PAD, PAD_BLOCK);
        machine(TransporterIds.EMITTER, EMITTER_BLOCK);
        machine(TransporterIds.BUFFER, BUFFER_BLOCK);
        machine(TransporterIds.BUFFER_CAPITAL, BUFFER_CAPITAL_BLOCK);
        machine(TransporterIds.INHIBITOR, INHIBITOR_BLOCK);
        TransporterNetworking.registerAll();
        Registry.register(BuiltInRegistries.ITEM, TransporterIds.COMMUNICATOR, COMMUNICATOR);
        TransporterCommunicators.registerCommands();
    }

    private static void machine(ResourceLocation id, Block block) {
        Registry.register(BuiltInRegistries.BLOCK, id, block);
        Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, new FabricItemSettings()));
    }

    private static Block core(ComponentGrade grade, float strength) {
        return new TransporterMachineBlock(properties(strength, MapColor.COLOR_LIGHT_BLUE),
                ComponentClassStats.transporterCore(grade));
    }

    private static Block buffer(ComponentGrade grade, float strength) {
        return new TransporterMachineBlock(properties(strength, MapColor.COLOR_CYAN),
                ComponentClassStats.patternBuffer(grade));
    }

    /** Pads and emitters have one class and draw no power of their own: the core's demand includes them. */
    private static ComponentClassTooltip optic(String role) {
        return new ComponentClassTooltip(ComponentGrade.STANDARD, List.of(Component.translatable(role),
                Component.translatable("tooltip.voidcraft.stat.hit_points", ComponentGrade.STANDARD.maxHealth())));
    }

    private static BlockBehaviour.Properties properties(float strength, MapColor colour) {
        return BlockBehaviour.Properties.of()
                .mapColor(colour)
                .strength(strength, strength * 3.0f)
                .sound(SoundType.METAL)
                .lightLevel(state -> state.getValue(TransporterCondition.PROPERTY).light())
                .requiresCorrectToolForDrops();
    }
}
