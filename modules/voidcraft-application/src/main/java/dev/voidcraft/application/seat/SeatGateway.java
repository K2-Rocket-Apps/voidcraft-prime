package dev.voidcraft.application.seat;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Where a seated player is put when they stand up (ADR-0129 D5).
 *
 * <p>Standing up is never refused. This class only decides <i>where</i>: the first cell around the chair that
 * has room for a body, tried in a fixed order, carried through the ship's live frame to the world point the
 * platform moves the player to. A ship that has flown since the player sat down therefore puts them beside her
 * chair where it is now, not where it was. When no cell around the chair is clear, the top of it included, the
 * player is still put on top of the chair ({@link SeatStand#clear()} false), even into a low ceiling: standing is
 * never refused for want of room.
 *
 * <p>Power, gravity, air, leases, the ship's condition and her combat status play no part: a blacked-out,
 * airless, mission-killed hull lets its pilot stand up exactly as a healthy one does (ADR-0129 D6). The only
 * thing that can stop a placement is the ship being gone, and then the platform leaves the player where Valkyrien
 * Skies has already put them.
 *
 * <p>The chair is two cells tall: {@code placement} is its lower half, where its station is bound, and the
 * upper half is the cell above.
 */
@CalledOn(ThreadRole.GAME)
public final class SeatGateway {

    /** How high above a stand cell's floor the feet are put, to land rather than clip. */
    static final double ARRIVAL_CLEARANCE = 0.05;

    private final ShipLocatorPort locator;
    private final ShipStatePort state;
    private final ShipBlockPort blocks;

    /**
     * @param locator which ship owns a placed block
     * @param state the ship's live frame
     * @param blocks the ship's blocks, for a stand cell's headroom
     */
    public SeatGateway(ShipLocatorPort locator, ShipStatePort state, ShipBlockPort blocks) {
        this.locator = Objects.requireNonNull(locator, "locator");
        this.state = Objects.requireNonNull(state, "state");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
    }

    /**
     * Where a player sitting in a chair stands up.
     *
     * @param dimension the chair's level's dimension
     * @param placement where the level stores the chair's lower half
     * @param facingX the chair's facing, ship-local x: -1, 0 or 1
     * @param facingZ the chair's facing, ship-local z: -1, 0 or 1
     * @return where to put them, empty when the chair is no longer aboard a live ship
     */
    public Optional<SeatStand> standFrom(DimensionKey dimension, BlockCell placement, int facingX, int facingZ) {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(placement, "placement");
        if (Math.abs(facingX) + Math.abs(facingZ) != 1) {
            throw new IllegalArgumentException("a chair faces one horizontal axis");
        }
        Optional<ShipBlockSite> site = locator.shipOwningPlacedBlock(dimension, placement);
        if (site.isEmpty()) {
            return Optional.empty();
        }
        ShipHandle ship = site.orElseThrow().ship();
        ShipResult<ShipFrame> frame = state.frameOf(ship);
        if (!frame.isAvailable()) {
            return Optional.empty();
        }
        BlockCell chair = site.orElseThrow().cell();
        Optional<BlockCell> found = firstClear(ship, candidates(chair, facingX, facingZ));
        BlockCell cell = found.orElse(new BlockCell(chair.x(), chair.y() + 2, chair.z()));
        ModelPoint feet = new ModelPoint(cell.x() + 0.5, cell.y() + ARRIVAL_CLEARANCE, cell.z() + 0.5);
        ShipFrame live = frame.orElseThrow();
        return Optional.of(new SeatStand(live.dimension(), live.toWorld(feet), ship.ship(), feet, found.isPresent()));
    }

    /**
     * The cells tried, in order: in front of the chair, to its left, to its right, behind it, then on top of it.
     * Each names the cell the feet go in; it needs that cell and the one above it empty.
     *
     * @param chair the chair's lower cell
     * @param facingX the chair's facing, x
     * @param facingZ the chair's facing, z
     * @return the candidates
     */
    static List<BlockCell> candidates(BlockCell chair, int facingX, int facingZ) {
        List<BlockCell> cells = new ArrayList<>(5);
        // Left of a chair facing (fx, fz) is (fz, -fx) in a right-handed, y-up frame seen from above; which side
        // is tried first only orders two equally good exits, so the convention is fixed here and nowhere else.
        int leftX = facingZ;
        int leftZ = -facingX;
        cells.add(new BlockCell(chair.x() + facingX, chair.y(), chair.z() + facingZ));
        cells.add(new BlockCell(chair.x() + leftX, chair.y(), chair.z() + leftZ));
        cells.add(new BlockCell(chair.x() - leftX, chair.y(), chair.z() - leftZ));
        cells.add(new BlockCell(chair.x() - facingX, chair.y(), chair.z() - facingZ));
        cells.add(new BlockCell(chair.x(), chair.y() + 2, chair.z()));
        return cells;
    }

    private Optional<BlockCell> firstClear(ShipHandle ship, List<BlockCell> candidates) {
        for (BlockCell cell : candidates) {
            if (clear(ship, cell)) {
                return Optional.of(cell);
            }
        }
        return Optional.empty();
    }

    /** A body fits: the cell and the one above it hold nothing. An unreadable cell is not clear. */
    private boolean clear(ShipHandle ship, BlockCell feet) {
        for (int up = 0; up <= 1; up++) {
            ShipResult<BlockSample> sample = blocks.sample(ship, new BlockCell(feet.x(), feet.y() + up, feet.z()));
            if (!sample.isAvailable() || sample.orElseThrow().solid()) {
                return false;
            }
        }
        return true;
    }
}
