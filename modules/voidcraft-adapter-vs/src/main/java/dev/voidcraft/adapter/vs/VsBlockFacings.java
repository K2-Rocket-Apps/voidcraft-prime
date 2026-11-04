package dev.voidcraft.adapter.vs;

import dev.voidcraft.model.space.BlockFacing;
import java.util.Collection;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.Property;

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

    /**
     * The name all three of Minecraft's facing properties share. A literal rather than
     * {@code BlockStateProperties.FACING.getName()}: initialising that class needs the game's
     * registries, and this one must stay loadable without them.
     */
    private static final String FACING_NAME = "facing";

    /**
     * The name of the boolean a block declares beside its facing when the facing may be left unchosen (ADR-0048
     * Amendment 1: a shield emitter). While it is {@code false} the facing is the block's default rather than a
     * choice, and the block is sampled with no facing at all, which is what every emitter of a world saved before
     * the emitter had a facing loads as.
     */
    static final String AIMED_NAME = "aimed";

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
     * <p><b>Found by name, not by one property constant, and it is worth saying why.</b> Minecraft
     * has three direction properties called {@code "facing"} — {@code BlockStateProperties.FACING}
     * (all six), {@code HORIZONTAL_FACING} (four) and {@code FACING_HOPPER} (five) — and they are
     * <em>not</em> interchangeable. {@code EnumProperty.equals} compares the allowed values as well
     * as the name, verified from the shipped 1.20.1 bytecode, so a state that declares
     * {@code HORIZONTAL_FACING} answers {@code false} to {@code hasProperty(FACING)}. An earlier
     * revision believed the opposite and looked up {@code FACING} alone: every horizontal-only block
     * — each console, the viewport, the viewscreen and the hull camera — was then sampled with no
     * facing and restored or placed by a plan at its default, north, which turned the Endeavour's
     * hull camera round to film the inside of her own bridge. So this asks the state for whichever
     * direction property it declares under that name and returns the {@code Direction} it stores.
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
        Objects.requireNonNull(state, "state");
        Optional<BooleanProperty> aimed = aimedProperty(state.getProperties());
        if (aimed.isPresent() && !state.getValue(aimed.orElseThrow())) {
            return Optional.empty();
        }
        return facingProperty(state.getProperties()).map(property -> of(state.getValue(property)));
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
        Optional<DirectionProperty> property = facingProperty(state.getProperties());
        if (property.isEmpty()) {
            return state;
        }
        Direction direction = toDirection(facing.orElseThrow());
        if (!property.orElseThrow().getPossibleValues().contains(direction)) {
            return state;
        }
        BlockState faced = state.setValue(property.orElseThrow(), direction);
        // A facing written back is a facing chosen: a block that can be left unaimed is aimed by it, or a restored
        // emitter would come back serving the face its position implies instead of the one it was put on.
        Optional<BooleanProperty> aimed = aimedProperty(faced.getProperties());
        return aimed.isPresent() ? faced.setValue(aimed.orElseThrow(), true) : faced;
    }

    /**
     * The boolean property named {@code aimed} among a state's properties.
     *
     * @param properties the properties a block state declares
     * @return its aim flag, or empty for a block whose facing is always a choice
     */
    static Optional<BooleanProperty> aimedProperty(Collection<Property<?>> properties) {
        for (Property<?> property : properties) {
            if (property instanceof BooleanProperty flag && AIMED_NAME.equals(flag.getName())) {
                return Optional.of(flag);
            }
        }
        return Optional.empty();
    }

    /**
     * The direction property named {@code facing} among a state's properties, whichever of
     * Minecraft's three it is.
     *
     * @param properties the properties a block state declares
     * @return its facing property, or empty when it declares none
     */
    static Optional<DirectionProperty> facingProperty(Collection<Property<?>> properties) {
        for (Property<?> property : properties) {
            if (property instanceof DirectionProperty direction && FACING_NAME.equals(direction.getName())) {
                return Optional.of(direction);
            }
        }
        return Optional.empty();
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
