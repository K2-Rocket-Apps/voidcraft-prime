package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Issue #107's rig worth firing at: {@link DevCascadeHull}, built as real blocks on a real ship.
 *
 * <p>{@code fixture install} authors components directly and builds one deck with no compartments,
 * which is right for the flight and power suites and useless for a combat run: a torpedo that lands
 * on it has no deck to breach, no conduit whose loss isolates anything, and no door to close. This
 * rig is Issue #31's canonical hull — six decks, a layered starboard flank, a centreline bulkhead with a
 * powered blast door, two trunks, and Deck 6 starboard fed through exactly one conduit — committed onto a
 * freshly spawned Valkyrien Skies plate through the Ship API's own {@code ShipBlockPort.commit},
 * the path damage and repair write blocks through. Nothing here registers a component: the placed
 * blocks raise the ordinary structure event, and production discovery authors every conduit,
 * reactor, thruster, life-support unit, door, emitter, and console from them, exactly as it would
 * for a hull a player built.
 *
 * <p><b>Where it goes.</b> On top of the 7x7 plate {@code ship spawnfixture} assembles, centred on
 * it: the hull's ship-local origin is the plate centre plus {@code (-6, 1, -4)}, so the plate sits
 * under the Deck 1 floor. The rig refuses any ship whose block extent is not exactly that plate,
 * because an origin derived from anything else would overwrite whatever a developer had built.
 *
 * <p><b>Three additions to the in-process hull, all on Deck 1 and all named.</b> A Helm, an
 * Engineering, and a Damage Control console, because a live ship binds its stations from placed
 * console blocks rather than from a registry call. They occupy three air cells of the Deck 1 room
 * and partition nothing.
 */
final class DevCascadeRig {

    /** Where on the plate the hull's origin sits, relative to the plate's centre cell. */
    static final BlockCell ORIGIN_FROM_PLATE_CENTRE = new BlockCell(-6, 1, -4);

    /** The Helm console the live rig adds on Deck 1. */
    static final BlockCell HELM_CONSOLE_CELL = new BlockCell(5, 1, 6);

    /** The Engineering console the live rig adds on Deck 1. */
    static final BlockCell ENGINEERING_CONSOLE_CELL = new BlockCell(7, 1, 6);

    /** The Damage Control console the live rig adds on Deck 1, so its doors can be commanded. */
    static final BlockCell DAMAGE_CONTROL_CONSOLE_CELL = new BlockCell(9, 1, 6);

    private static final BlockTypeId DAMAGE_CONTROL_CONSOLE =
            new BlockTypeId("voidcraft", "damage_control_console");
    private static final BlockTypeId HELM_CONSOLE = new BlockTypeId("voidcraft", "helm_console");
    private static final BlockTypeId ENGINEERING_CONSOLE = new BlockTypeId("voidcraft", "engineering_console");

    /**
     * The plan id every rig commit carries: far above the ranges damage, repair, and hazard mint
     * from, so a journal row naming it is never mistaken for one of theirs.
     */
    private static final long PLAN_ID = Long.MAX_VALUE - 107L;

    private DevCascadeRig() {
    }

    /**
     * Builds the hull on a fresh plate and reports where its named cells landed.
     *
     * @param ctx the dev command context
     * @param ship the freshly spawned plate
     * @return the summary line, naming the shipyard origin, the key cells, and the world aim point
     * @throws DevCommandException when the ship is not a fresh plate or its region is not loaded
     */
    static String build(DevCommandContext ctx, ShipHandle ship) {
        Objects.requireNonNull(ctx, "ctx");
        return build(ctx.shipBlocks(), ctx.shipState(), ship);
    }

    /**
     * {@link #build(DevCommandContext, ShipHandle)} against the two Ship API ports it uses.
     *
     * @param blocks the block port the hull is committed through
     * @param shipState the state port the aim point is converted with
     * @param ship the freshly spawned plate
     * @return the summary line
     * @throws DevCommandException when the ship is not a fresh plate or its region is not loaded
     */
    static String build(ShipBlockPort blocks, ShipStatePort shipState, ShipHandle ship) {
        Objects.requireNonNull(blocks, "blocks");
        Objects.requireNonNull(shipState, "shipState");
        Objects.requireNonNull(ship, "ship");
        ShipResult<BlockRegion> read = blocks.extentOf(ship);
        if (!read.isAvailable()) {
            throw new DevCommandException("refused, " + read.fault().orElseThrow().code()
                    + ": cannot read ship#" + ship.ship().value() + "'s block extent");
        }
        BlockRegion extent = read.orElseThrow();
        int sizeX = extent.max().x() - extent.min().x() + 1;
        int sizeY = extent.max().y() - extent.min().y() + 1;
        int sizeZ = extent.max().z() - extent.min().z() + 1;
        if (sizeX != 7 || sizeY != 1 || sizeZ != 7) {
            throw new DevCommandException("refused, NOT_A_FRESH_PLATE: ship#" + ship.ship().value()
                    + " spans " + sizeX + "x" + sizeY + "x" + sizeZ + " blocks; fixture cascade builds"
                    + " only on the untouched 7x1x7 plate `ship spawnfixture` assembles");
        }
        BlockCell origin = new BlockCell(
                extent.min().x() + 3 + ORIGIN_FROM_PLATE_CENTRE.x(),
                extent.min().y() + ORIGIN_FROM_PLATE_CENTRE.y(),
                extent.min().z() + 3 + ORIGIN_FROM_PLATE_CENTRE.z());

        List<BlockMutation> mutations = new ArrayList<>();
        for (Map.Entry<BlockCell, BlockTypeId> block : DevCascadeHull.blocks().entrySet()) {
            mutations.add(new BlockMutation.SetBlock(
                    offset(origin, block.getKey()), block.getValue(), facingOf(block.getValue())));
        }
        mutations.add(new BlockMutation.SetBlock(offset(origin, HELM_CONSOLE_CELL), HELM_CONSOLE, Optional.empty()));
        mutations.add(new BlockMutation.SetBlock(
                offset(origin, ENGINEERING_CONSOLE_CELL), ENGINEERING_CONSOLE, Optional.empty()));
        mutations.add(new BlockMutation.SetBlock(
                offset(origin, DAMAGE_CONTROL_CONSOLE_CELL), DAMAGE_CONTROL_CONSOLE, Optional.empty()));

        ShipResult<?> committed = blocks.commit(
                new BlockMutationPlan(ship, new PlanId(PLAN_ID), mutations));
        if (!committed.isAvailable()) {
            throw new DevCommandException("refused, " + committed.fault().orElseThrow().code()
                    + ": the hull's region is not writable yet; `forceload` the ship's shipyard"
                    + " chunks around " + origin + " and try again");
        }

        ShipResult<ShipFrame> framed = shipState.frameOf(ship);
        if (!framed.isAvailable()) {
            throw new DevCommandException("built, but ship#" + ship.ship().value()
                    + "'s frame is unreadable: " + framed.fault().orElseThrow().code());
        }
        ShipFrame frame = framed.orElseThrow();
        BlockCell aim = offset(origin, DevCascadeHull.IMPACT_ARMOUR_CELL);
        WorldPoint aimWorld = frame.toWorld(new ModelPoint(aim.x() + 0.5, aim.y() + 0.5, aim.z() + 0.5));
        return "built the Issue #31 cascade hull on ship#" + ship.ship().value()
                + " (" + mutations.size() + " blocks) origin=" + cell(origin)
                + " aim=" + cell(aim)
                + " criticalConduit=" + cell(offset(origin, DevCascadeHull.CRITICAL_CONDUIT_CELL))
                + " downstreamConduit=" + cell(offset(origin, DevCascadeHull.DOWNSTREAM_CONDUIT_CELL))
                + " starboardThruster=" + cell(offset(origin, DevCascadeHull.STARBOARD_THRUSTER_CELL))
                + " portThruster=" + cell(offset(origin, DevCascadeHull.PORT_THRUSTER_CELL))
                + " starboardLifeSupport=" + cell(offset(origin, DevCascadeHull.STARBOARD_LIFE_SUPPORT_CELL))
                + " bulkhead=" + cell(offset(origin, DevCascadeHull.BULKHEAD_CELL))
                + " deck6Starboard=" + cell(offset(origin, DevCascadeHull.DECK_6_STARBOARD_SAMPLE))
                + " deck6Port=" + cell(offset(origin, DevCascadeHull.DECK_6_PORT_SAMPLE))
                + " aimWorld=(" + aimWorld.x() + "," + aimWorld.y() + "," + aimWorld.z() + ")"
                + "; a torpedo reaches the aim cell running along world +X from abeam";
    }

    /**
     * The facing a hull block is committed with.
     *
     * <p>Thrusters exhaust along their facing and push the other way (ADR-0046), and the cascade's
     * forward stick is ship-local {@code +Z}, so every thruster faces north to push the hull
     * {@code +Z}. Everything else takes its type's default state.
     */
    private static Optional<BlockFacing> facingOf(BlockTypeId type) {
        return type.equals(DevCascadeHull.THRUSTER_BLOCK) ? Optional.of(BlockFacing.NORTH) : Optional.empty();
    }

    private static BlockCell offset(BlockCell origin, BlockCell local) {
        return new BlockCell(origin.x() + local.x(), origin.y() + local.y(), origin.z() + local.z());
    }

    private static String cell(BlockCell cell) {
        return "(" + cell.x() + "," + cell.y() + "," + cell.z() + ")";
    }
}
