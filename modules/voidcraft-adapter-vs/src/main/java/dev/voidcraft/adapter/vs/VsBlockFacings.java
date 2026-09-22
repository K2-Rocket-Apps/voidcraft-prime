package dev.voidcraft.adapter.vs;

import dev.voidcraft.model.space.BlockFacing;
import java.util.Objects;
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
     * <p>Deliberately generic: it names no Voidcraft block. A sampler that special-cased the
     * thruster would have to be edited again for the next directional block, and the one after
     * that would be the one somebody forgot.
     *
     * <p><b>One lookup covers every vanilla facing property, and it is worth saying why.</b> An
     * earlier revision asked for {@code FACING} and then fell back to {@code HORIZONTAL_FACING},
     * on the theory that a state might declare both. Minecraft cannot express that distinction:
     * {@code Property.equals} compares only the property's value class and its name, and in 1.20.1
     * {@code BlockStateProperties.FACING}, {@code HORIZONTAL_FACING} and {@code FACING_HOPPER} are
     * all {@code DirectionProperty} instances created with the name {@code "facing"} — verified
     * from the shipped bytecode, where {@code HORIZONTAL_FACING} is built from the same
     * {@code "facing"} constant. So the three are equal with equal hash codes, a
     * {@code StateHolder} lookup is a map lookup by {@code equals}, and the fallback branch was
     * unreachable. One lookup answers for all of them and returns the {@code Direction} the state
     * actually stores.
     *
     * <p>The consequence is deliberate rather than tolerated: this method answers for <i>any</i>
     * block whose state carries a {@code Direction} property named {@code facing} — a stair, a
     * hopper, a console — and that is the right behaviour for a boundary whose job is to report
     * placement geometry without knowing what was placed.
     *
     * @param state the sampled block state
     * @return its facing, or empty when the block has none
     */
    public static Optional<BlockFacing> facingOf(BlockState state) {
        DirectionProperty facing = BlockStateProperties.FACING;
        return state.hasProperty(facing)
                ? Optional.of(of(state.getValue(facing)))
                : Optional.empty();
    }

    /**
     * The same state pointing the given way, or unchanged when there is nothing to point.
     *
     * <p>The write half of this boundary, and the inverse of {@link #facingOf}. A
     * {@code BlockMutation.SetBlock} that carries a facing is a restoration rather than a fresh
     * placement, and an adapter that dropped the facing on the way in would undo exactly what
     * {@code facingOf} read on the way out.
     *
     * <p>A facing for a block type that has no facing property is <b>ignored</b>, not refused. A
     * plan is authored against a block type in a module that names no Minecraft type and cannot
     * know which state properties that type declares; refusing here would turn a platform detail
     * into a domain fault. A facing outside the property's own allowed set — a vertical one on a
     * horizontal-only block — is ignored for the same reason, by
     * {@code Property#getPossibleValues} rather than by a cast that would throw.
     *
     * @param state the state to orient, normally a default state
     * @param facing the facing to apply, or empty to leave the state alone
     * @return the oriented state, or {@code state} when it carries no applicable facing
     */
    public static BlockState applyFacing(BlockState state, Optional<BlockFacing> facing) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(facing, "facing");
        if (facing.isEmpty()) {
            return state;
        }
        DirectionProperty property = BlockStateProperties.FACING;
        if (!state.hasProperty(property)) {
            return state;
        }
        Direction direction = toDirection(facing.orElseThrow());
        return property.getPossibleValues().contains(direction)
                ? state.setValue(property, direction)
                : state;
    }

    /**
     * The Minecraft direction for a Voidcraft facing.
     *
     * @param facing the facing
     * @return the matching direction
     */
    public static Direction toDirection(BlockFacing facing) {
        return switch (facing) {
            case DOWN -> Direction.DOWN;
            case UP -> Direction.UP;
            case NORTH -> Direction.NORTH;
            case SOUTH -> Direction.SOUTH;
            case WEST -> Direction.WEST;
            case EAST -> Direction.EAST;
        };
    }
}
