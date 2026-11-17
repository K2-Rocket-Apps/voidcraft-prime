package dev.voidcraft.adapter.fabric.weapon;

import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The flak cannon's block entity (Issue #716). It exists so the client can draw the turret; it holds,
 * saves and syncs nothing, and the server never ticks it. Where the turret points, how charged it is
 * and when it fired arrive as {@link FlakTurretPackets} keyed by this cell.
 */
public final class FlakCannonBlockEntity extends BlockEntity {

    private static BlockEntityType<FlakCannonBlockEntity> type;

    /**
     * @param pos its cell
     * @param state its block state
     */
    public FlakCannonBlockEntity(BlockPos pos, BlockState state) {
        super(type(), pos, state);
    }

    /** @return the registered type */
    public static BlockEntityType<FlakCannonBlockEntity> type() {
        return Objects.requireNonNull(type, "the flak cannon block entity type is not registered");
    }

    static void use(BlockEntityType<FlakCannonBlockEntity> registered) {
        type = registered;
    }
}
