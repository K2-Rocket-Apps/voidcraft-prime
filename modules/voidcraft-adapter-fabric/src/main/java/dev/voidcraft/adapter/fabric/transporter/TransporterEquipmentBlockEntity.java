package dev.voidcraft.adapter.fabric.transporter;

import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The block entity of a transporter core, pad or emitter (ADR-0152 Amendment 17): it holds nothing and saves nothing,
 * and exists so the client can draw the part's animation from its {@link TransporterMotion} block state with a
 * block-entity renderer, which Valkyrien Skies draws in the ship's own frame. A block placed before it existed gets
 * one the first time the server writes its look.
 */
public final class TransporterEquipmentBlockEntity extends BlockEntity {

    private static BlockEntityType<TransporterEquipmentBlockEntity> type;
    private static volatile java.util.function.Consumer<TransporterEquipmentBlockEntity> clientTick = entity -> {
    };

    /** The look the client last saw, client side only: what the failure cue compares against. */
    private TransporterCondition lastSeen;

    /**
     * @param pos its cell
     * @param state its block state
     */
    public TransporterEquipmentBlockEntity(BlockPos pos, BlockState state) {
        super(Objects.requireNonNull(type, "the transporter equipment block entity type is not registered"), pos,
                state);
    }

    /** @return the registered type */
    public static BlockEntityType<TransporterEquipmentBlockEntity> type() {
        return Objects.requireNonNull(type, "the transporter equipment block entity type is not registered");
    }

    static void use(BlockEntityType<TransporterEquipmentBlockEntity> registered) {
        type = registered;
    }

    /**
     * Sets what the client does with each part every client tick (ADR-0152 Amendment 17): its loops and its failure
     * cue. The server never ticks these block entities.
     *
     * @param tick the client's hook
     */
    public static void onClientTick(java.util.function.Consumer<TransporterEquipmentBlockEntity> tick) {
        clientTick = java.util.Objects.requireNonNull(tick, "tick");
    }

    /**
     * @param <T> the block entity type asked for
     * @param level the level
     * @param asked the type asked for
     * @return the client's ticker, or none on the server
     */
    static <T extends BlockEntity> net.minecraft.world.level.block.entity.BlockEntityTicker<T> tickerFor(
            net.minecraft.world.level.Level level, BlockEntityType<T> asked) {
        if (!level.isClientSide() || type == null || asked != type) {
            return null;
        }
        return (tickLevel, pos, state, entity) -> clientTick.accept((TransporterEquipmentBlockEntity) entity);
    }

    /**
     * @param now the part's look this tick
     * @return the look the client saw before, or empty the first time; and remembers {@code now}
     */
    public java.util.Optional<TransporterCondition> swapSeen(TransporterCondition now) {
        TransporterCondition before = lastSeen;
        lastSeen = now;
        return java.util.Optional.ofNullable(before);
    }
}
