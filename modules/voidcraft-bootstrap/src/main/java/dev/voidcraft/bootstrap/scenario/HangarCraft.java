package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.hangar.HangarCraftKind;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * One design of hangar craft (ADR-0076): the full ship a bay launches, and the inert shell of it
 * the bay holds while it is docked.
 *
 * <p>The shell is derived from the hull, never drawn separately, so the two cannot drift: every
 * block of the hull that authors a component — a console, a thruster, a reactor, a conduit, a door
 * — becomes plain hull plating, and the hull's plating, windows and lights stay as they are. The
 * silhouette is identical; nothing in it is a system, so a docked shell cannot draw power, bind a
 * console, push the carrier or be flown.
 *
 * <p>Coordinates are the hull's own: origin at the assembler plate's centre, {@code +Z} the bow,
 * {@code +Y} up.
 *
 * @param kind what kind of craft it is
 * @param name what it is called, such as {@code Shuttle}
 * @param hull the full craft
 * @param cockpit where a boarding pilot's feet go, when it can be boarded
 * @param hatch the airlock a crew member is cycled through, when it has one
 * @param fitted what discovery must author before the craft counts as built
 * @param trimsPlate whether the assembler plate's cells the hull does not use are taken off after
 *     it is built, so a craft smaller than the plate flies as itself
 */
public record HangarCraft(
        HangarCraftKind kind,
        String name,
        Blueprint hull,
        Optional<BlockCell> cockpit,
        Optional<Hatch> hatch,
        ScenarioBuild.Fitted fitted,
        boolean trimsPlate) {

    /** The hull blocks a shell keeps as they are; every other block becomes {@link #SHELL_PLATING}. */
    static final Set<BlockTypeId> INERT = Set.of(
            ScenarioHulls.PLATING, AtmosphereTypes.VIEWPORT_PANEL, ScenarioHulls.LIGHT_STRIP,
            EscapePodHull.BEACON, new BlockTypeId("voidcraft", "hull_plate"));

    /** What a shell is made of where the hull has a system. */
    static final BlockTypeId SHELL_PLATING = ScenarioHulls.PLATING;

    /** The edge of the assembler plate every craft is built on, centred on the hull origin. */
    static final int PLATE_HALF = 3;

    /** The hangar shuttle. */
    public static final HangarCraft SHUTTLE = new HangarCraft(HangarCraftKind.SHUTTLE, "Shuttle",
            ShuttleHull.blueprint(), Optional.of(ShuttleHull.COCKPIT), Optional.of(ShuttleHull.HATCH),
            ShuttleHull.fitted(), true);

    /** The escape pod. */
    public static final HangarCraft ESCAPE_POD = new HangarCraft(HangarCraftKind.ESCAPE_POD, "Escape Pod",
            EscapePodHull.blueprint(), Optional.empty(), Optional.empty(), EscapePodHull.fitted(), true);

    public HangarCraft {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(hull, "hull");
        Objects.requireNonNull(cockpit, "cockpit");
        Objects.requireNonNull(hatch, "hatch");
        Objects.requireNonNull(fitted, "fitted");
        if (hull.size() == 0) {
            throw new IllegalArgumentException("a craft has blocks");
        }
        if (ScenarioShip.keyOf(name).isEmpty()) {
            throw new IllegalArgumentException("a craft needs a name a slug can be made from: '" + name + "'");
        }
    }

    /**
     * The docked shell: the hull's silhouette with every system replaced by plating.
     *
     * @return a new blueprint, in hull coordinates
     */
    public Blueprint shell() {
        Blueprint shell = new Blueprint();
        for (Map.Entry<BlockCell, Blueprint.Placement> block : hull.blocks().entrySet()) {
            Blueprint.Placement placement = block.getValue();
            if (INERT.contains(placement.type())) {
                placement.facing().ifPresentOrElse(facing -> shell.set(block.getKey(), placement.type(), facing),
                        () -> shell.set(block.getKey(), placement.type()));
            } else {
                shell.set(block.getKey(), SHELL_PLATING);
            }
        }
        return shell;
    }

    /**
     * The hull turned so that its bow points one horizontal way.
     *
     * @param bow where the bow should point
     * @return the turned hull
     */
    public Blueprint hullToward(BlockFacing bow) {
        return turnedBowToward(hull, bow);
    }

    /**
     * A cell of the hull where it lands once the hull is turned with its bow one way.
     *
     * @param cell a hull cell
     * @param bow where the bow points
     * @return the turned cell
     */
    public static BlockCell cellToward(BlockCell cell, BlockFacing bow) {
        return Blueprint.turn(cell, plusXFor(bow));
    }

    /**
     * A turned cell back in the hull's own coordinates.
     *
     * @param turned a cell of the hull turned with its bow one way
     * @param bow where the bow points
     * @return the hull cell
     */
    public static BlockCell cellFrom(BlockCell turned, BlockFacing bow) {
        return Blueprint.turn(turned, inverse(plusXFor(bow)));
    }

    /**
     * A blueprint turned so that what faced {@code +Z} faces {@code bow}.
     *
     * @param blueprint the blueprint, bow along {@code +Z}
     * @param bow where the bow should point; horizontal
     * @return the turned copy
     */
    static Blueprint turnedBowToward(Blueprint blueprint, BlockFacing bow) {
        return blueprint.turned(plusXFor(bow));
    }

    /**
     * {@link Blueprint#turned} turns {@code +X} to face its argument, and {@code +Z} then faces the
     * next direction clockwise: so for the bow ({@code +Z}) to face {@code bow}, {@code +X} must face
     * the direction before it.
     */
    private static BlockFacing plusXFor(BlockFacing bow) {
        return switch (bow) {
            case SOUTH -> BlockFacing.EAST;
            case WEST -> BlockFacing.SOUTH;
            case NORTH -> BlockFacing.WEST;
            case EAST -> BlockFacing.NORTH;
            default -> throw new IllegalArgumentException("a craft turns about the vertical only, not to " + bow);
        };
    }

    /** The quarter turn that undoes turning {@code +X} to {@code facing}. */
    private static BlockFacing inverse(BlockFacing facing) {
        return switch (facing) {
            case EAST -> BlockFacing.EAST;
            case SOUTH -> BlockFacing.NORTH;
            case WEST -> BlockFacing.WEST;
            case NORTH -> BlockFacing.SOUTH;
            default -> throw new IllegalArgumentException("not horizontal: " + facing);
        };
    }

    /**
     * The inclusive bounds of the hull turned with its bow one way, relative to the hull origin.
     *
     * @param bow where the bow points
     * @return the bounds
     */
    public BlockRegion boundsToward(BlockFacing bow) {
        return hullToward(bow).asSource().bounds();
    }

    /**
     * A craft's rear hatch: an airlock a crew member is cycled through as they walk up to it, in hull
     * coordinates.
     *
     * @param controller the airlock controller's cell
     * @param lock the lock's air, where a crew member stands to be cycled through
     * @param outside where a crew member stands outside the outer door, the doorway included
     * @param inside where a crew member stands inside by the inner door, the doorway included
     */
    public record Hatch(BlockCell controller, BlockRegion lock, BlockRegion outside, BlockRegion inside) {

        public Hatch {
            Objects.requireNonNull(controller, "controller");
            Objects.requireNonNull(lock, "lock");
            Objects.requireNonNull(outside, "outside");
            Objects.requireNonNull(inside, "inside");
        }
    }
}
