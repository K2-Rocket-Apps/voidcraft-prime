package dev.voidcraft.adapter.fabric.orientation;

import dev.voidcraft.adapter.fabric.launcher.LauncherMountBlock;
import dev.voidcraft.adapter.fabric.pointdefense.PointDefenseMountBlock;
import dev.voidcraft.adapter.fabric.propulsion.ThrusterBlock;
import dev.voidcraft.adapter.fabric.sensor.SensorArrayBlock;
import dev.voidcraft.adapter.fabric.shield.ShieldEmitterBlock;
import dev.voidcraft.adapter.fabric.tractor.TractorEmitterBlock;
import dev.voidcraft.adapter.fabric.weapon.WeaponMountBlock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * What the orientation dialog may do to a block, and what each choice means.
 *
 * <p>A Voidcraft block whose facing decides something — which way a mount fires, where a thruster's
 * exhaust goes and so which way it pushes, where an array or a camera looks — carries a
 * {@code facing} property, and every system reads the placed block's facing through discovery
 * (ADR-0046). So turning the block is the whole operation: the dialog sets the block state, and the
 * same discovery that authored the component re-authors its axis. Nothing here writes a component.
 *
 * <p>On a ship the block is stored in the ship's own frame, where {@code +Z} is her bow and {@code +X}
 * her port side (ADR-0062), so the choices are named by the ship's sides rather than the compass,
 * which means nothing aboard a ship that can turn.
 */
public final class OrientationChoices {

    /**
     * How far a player may be from the block, measured to where the block is <em>now</em>, before the
     * dialog closes: vanilla's container distance. Aboard a ship the block's current world position
     * moves with her, so a player standing beside it while she flies stays in reach.
     */
    public static final double MAXIMUM_REACH_METRES = 8.0;

    private OrientationChoices() {
    }

    /**
     * The facing property of a Voidcraft block, if it has one the dialog may turn.
     *
     * @param state the block state
     * @return the property, or empty for a block that has no facing or is not Voidcraft's
     */
    public static Optional<DirectionProperty> facingOf(BlockState state) {
        if (!"voidcraft".equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getNamespace())) {
            return Optional.empty();
        }
        for (Property<?> property : state.getProperties()) {
            if (property instanceof DirectionProperty direction && "facing".equals(property.getName())) {
                return Optional.of(direction);
            }
        }
        return Optional.empty();
    }

    /**
     * The facings a block's property allows, in the order the dialog offers them.
     *
     * @param property the facing property
     * @return bow, stern, port, starboard, then dorsal and ventral where allowed
     */
    public static List<Direction> choices(DirectionProperty property) {
        List<Direction> ordered = new ArrayList<>();
        for (Direction direction : new Direction[] {Direction.SOUTH, Direction.NORTH, Direction.EAST, Direction.WEST,
                Direction.UP, Direction.DOWN}) {
            if (property.getPossibleValues().contains(direction)) {
                ordered.add(direction);
            }
        }
        return List.copyOf(ordered);
    }

    /** Returns a requested choice only when it belongs to the property's allowed directions. */
    public static Optional<Direction> select(DirectionProperty property, Direction wanted) {
        return choices(property).contains(wanted) ? Optional.of(wanted) : Optional.empty();
    }

    /** Applies a requested facing when it is allowed by the state's orientation property. */
    public static Optional<BlockState> withFacing(BlockState state, Direction wanted) {
        Optional<DirectionProperty> property = facingOf(state);
        return property.filter(value -> value.getPossibleValues().contains(wanted))
            .map(value -> state.setValue(value, wanted))
            // Turning a shield emitter aims it (ADR-0048 Amendment 1): from then on it shields the side chosen, not
            // the one its position implied.
            .map(turned -> turned.hasProperty(ShieldEmitterBlock.AIMED)
                    ? turned.setValue(ShieldEmitterBlock.AIMED, true) : turned);
    }

    /** What a block's facing does, which the dialog says in words. */
    public enum Meaning {
        /** A nozzle: the exhaust leaves this way and the hull is pushed the other. */
        EXHAUST,
        /** A beam or spinal mount: it fires this way. */
        FIRES,
        /** A launcher: rounds leave this way. */
        LAUNCHES,
        /** A sensor array or hull camera: it looks this way. */
        LOOKS,
        /** A point-defense mount: it covers this side. */
        COVERS,
        /** A tractor emitter: its beam reaches out this way (ADR-0072). */
        PROJECTS,
        /** A shield emitter: it shields this side of the hull (ADR-0048 Amendment 1). */
        SHIELDS,
        /** A console, screen or viewport: its face turns this way. */
        FACES;

        /** @return the lang key suffix for this meaning */
        public String key() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /**
     * What turning this block means.
     *
     * @param block the block
     * @return its meaning
     */
    public static Meaning meaningOf(Block block) {
        if (block instanceof ThrusterBlock) {
            return Meaning.EXHAUST;
        }
        if (block instanceof WeaponMountBlock) {
            return Meaning.FIRES;
        }
        if (block instanceof LauncherMountBlock) {
            return Meaning.LAUNCHES;
        }
        if (block instanceof PointDefenseMountBlock) {
            return Meaning.COVERS;
        }
        if (block instanceof TractorEmitterBlock) {
            return Meaning.PROJECTS;
        }
        if (block instanceof ShieldEmitterBlock) {
            return Meaning.SHIELDS;
        }
        if (block instanceof SensorArrayBlock
                || block instanceof dev.voidcraft.adapter.fabric.bridge.HullCameraBlock) {
            return Meaning.LOOKS;
        }
        return Meaning.FACES;
    }

    /**
     * The name of one side, aboard a ship or on the ground.
     *
     * @param direction the block-space direction
     * @param onShip whether the block is part of a ship, whose frame names bow +Z and port +X
     * @return the lang key suffix: {@code bow}, {@code stern}, {@code port}, {@code starboard},
     *     {@code dorsal}, {@code ventral}; or a compass point on the ground
     */
    public static String sideKey(Direction direction, boolean onShip) {
        if (!onShip) {
            return direction.getSerializedName();
        }
        return switch (direction) {
            case SOUTH -> "bow";
            case NORTH -> "stern";
            case EAST -> "port";
            case WEST -> "starboard";
            case UP -> "dorsal";
            case DOWN -> "ventral";
        };
    }
}
