package dev.voidcraft.adapter.fabric.propulsion;

import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The swivel engine's block entity (ADR-0197). It exists so the client can draw the nozzle; it holds, saves and syncs
 * nothing, and the server never ticks it. Where the nozzle points arrives with the exhaust every engine sends.
 */
public final class SwivelEngineBlockEntity extends BlockEntity {

    private static BlockEntityType<SwivelEngineBlockEntity> type;

    /**
     * @param pos its cell
     * @param state its block state
     */
    public SwivelEngineBlockEntity(BlockPos pos, BlockState state) {
        super(type(), pos, state);
    }

    /** @return the registered type */
    public static BlockEntityType<SwivelEngineBlockEntity> type() {
        return Objects.requireNonNull(type, "the swivel engine block entity type is not registered");
    }

    static void use(BlockEntityType<SwivelEngineBlockEntity> registered) {
        type = registered;
    }
}
