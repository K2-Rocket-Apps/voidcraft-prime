package dev.voidcraft.adapter.vs;

import dev.voidcraft.model.space.BlockFacing;
import java.util.Optional;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;

/**
 * The one place a Minecraft {@link Direction} becomes a Voidcraft {@link BlockFacing}.
 *
 * <p>ADR-0002 keeps Minecraft types out of every inward module, so {@code BlockFacing} cannot be
 * Minecraft's enum and this mapping has to exist somewhere. Here, beside {@code VsConversions},
 * for the same reason that class gives: the adapter is the boundary, and a gameplay module that
 * reached for {@code Direction} to save six lines would have moved the boundary rather than
 * crossed it.
 *
 * <p><b>Mapped by name, proved by steps.</b> The switch is exhaustive over Minecraft's enum, so a
 * direction added or renamed upstream is a compile error rather than a silently wrong axis; and
 * {@code VsBlockFacingParityTest} then checks every constant's {@code getStepX/Y/Z} against the
 * Voidcraft constant this returns, which is the same oracle discipline
 * {@code VsTestShipPlanDirectionParityTest} applies to the yaw snap. Asserting a hand-written
 * table against the belief it was copied from would pass while every thruster on the ship pushed
 * the wrong way.
 *
 * <p><b>Why a shipyard block's facing is already ship-local.</b> Valkyrien Skies keeps a ship's
 * blocks in an axis-aligned shipyard region whose block grid is the ship's own model grid; the
 * ship's world rotation lives in its transform, not in its blocks. So a block's {@code Direction}
 * read out of that region names a ship-local axis, and {@code BlockFacingAxes} converts it
 * without a rotation. Reading the same property out of the <i>world</i> would not be ship-local
 * and this class must not be used for that.
 */
public final class VsBlockFacings {

    private VsBlockFacings() {
    }

    /**
     * The Voidcraft facing for a Minecraft direction.
     *
     * @param direction the Minecraft direction
     * @return the matching facing
     */
    public static BlockFacing of(Direction direction) {
        return switch (direction) {
            case DOWN -> BlockFacing.DOWN;
            case UP -> BlockFacing.UP;
            case NORTH -> BlockFacing.NORTH;
            case SOUTH -> BlockFacing.SOUTH;
            case WEST -> BlockFacing.WEST;
            case EAST -> BlockFacing.EAST;
        };
    }

    /**
     * The facing a block state carries, if it carries one.
     *
     * <p>Deliberately generic: it asks for the two vanilla facing properties in order and names no
     * Voidcraft block. A sampler that special-cased the thruster would have to be edited again for
     * the next directional block, and the one after that would be the one somebody forgot.
     *
     * <p>The six-way {@code FACING} is preferred over {@code HORIZONTAL_FACING} because a state
     * that declares both — nothing vanilla does, but nothing forbids it — means the six-way one.
     *
     * @param state the sampled block state
     * @return its facing, or empty when the block has none
     */
    public static Optional<BlockFacing> facingOf(BlockState state) {
        Optional<BlockFacing> sixWay = valueOf(state, BlockStateProperties.FACING);
        return sixWay.isPresent()
                ? sixWay
                : valueOf(state, BlockStateProperties.HORIZONTAL_FACING);
    }

    private static Optional<BlockFacing> valueOf(BlockState state, DirectionProperty property) {
        return state.hasProperty(property)
                ? Optional.of(of(state.getValue(property)))
                : Optional.empty();
    }
}
