package dev.voidcraft.domain.ship;

import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Where a straight world-space segment first meets a solid cell of any ship.
 *
 * <p>Issue #108 wrote this for the swept contact fuse; Issue #226 needs exactly the same answer for
 * an energy weapon's ray, which used to walk only the firing ship and so could never strike another
 * hull. Both now ask here, so a torpedo and a beam cannot disagree about which ship stood in the way.
 *
 * <p><b>Which ships are tested.</b> The segment is cut into pieces no longer than {@link
 * ShipLocatorPort#maxIntersectionEdgeMetres} allows, and every ship whose world bounding box meets a
 * piece's box ({@link ShipLocatorPort#shipsIntersecting}) is a candidate. A bounding box is not
 * occupancy, so each candidate is then walked for real occupancy with {@link SegmentCellWalk}.
 *
 * <p>This replaced sampling {@link ShipLocatorPort#shipManagingChunkAt} along the path, which Issue
 * #226's review showed was wrong in the ordinary case rather than an edge one: that lookup answers
 * only the <em>first</em> ship whose volume holds a point, so wherever the firing ship's own box
 * overlapped a target's — a rotated or irregular hull with an enemy alongside — the target was never
 * asked about, and the beam went straight through it. It also clipped hull corners the samples
 * stepped over, and cost a lookup every half metre. A box query has neither fault: every ship it
 * meets is returned, and a 256-cell beam is one or two queries.
 *
 * <p><b>Coordinate spaces.</b> The segment arrives in world space. Each candidate converts it into
 * its own ship-local space through its own live {@link ShipFrame}; that conversion is rigid, so a
 * straight world segment is a straight model segment and the walk is exact. The contact is returned
 * in world space again, anchored at the struck cell's centre, so no caller ever holds a point whose
 * frame it has to guess.
 *
 * <p><b>The multi-cell rule.</b> When the path crosses several solid cells — two layers of armour,
 * or two ships — the contact is the <em>first</em> one in path order across every candidate. It is
 * anchored at that cell's centre rather than at the face the path crossed: {@code DamageEngine}
 * converts the impact with the frame it bound in P3, and a ship can move between that and a P7 read,
 * so a point a hair inside the face could convert to the air cell in front of it. The centre is half
 * a block from every face.
 *
 * <p><b>Bounded.</b> At most {@code ceil(length / piece)} locator queries, and each candidate's
 * walk is capped by {@link SegmentCellWalk#cellCapFor} of the segment's length. Callers pass a
 * segment their own tuning bounds: one tick of a round's travel, or a weapon's maximum range.
 */
public final class ShipSegmentSweep {

    /**
     * How far, in metres, each piece's box is grown on every side.
     *
     * <p>A piece of an axis-aligned segment has a box of zero thickness, and whether an engine's
     * intersection test counts touching a degenerate box is not something this sweep should depend
     * on. Half a metre cannot add a ship the exact walk would then strike without the path meeting
     * its bounds anyway.
     */
    static final double PIECE_MARGIN_METRES = 0.5;

    /**
     * The first solid cell the segment met.
     *
     * @param ship the ship that owns the cell
     * @param cell the struck cell, in that ship's local space
     * @param point the struck cell's centre, in world space, through that ship's live frame
     * @param entry the segment parameter in {@code [0, 1]} at which the path entered the cell
     */
    public record Contact(ShipHandle ship, BlockCell cell, WorldPoint point, double entry) {
        public Contact {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(point, "point");
        }
    }

    private ShipSegmentSweep() {
    }

    /**
     * Walks a world-space segment against every ship whose claim it passes through.
     *
     * @param locator the world-to-ship lookup
     * @param state each candidate's live frame
     * @param blocks each candidate's cell reads
     * @param dimension the dimension both endpoints were measured in
     * @param from the segment start, world space
     * @param to the segment end, world space
     * @param consider which ships may be struck at all; a ship it refuses is neither a hit nor an
     *     occluder, which is how a beam leaves its own hull to the ship-local walk that knows to
     *     skip the firing mount
     * @return the first contact in path order, or empty when the path meets no solid cell
     */
    public static Optional<Contact> firstContact(
            ShipLocatorPort locator,
            ShipStatePort state,
            ShipBlockPort blocks,
            DimensionKey dimension,
            WorldPoint from,
            WorldPoint to,
            Predicate<ShipKey> consider) {
        Objects.requireNonNull(locator, "locator");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(blocks, "blocks");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(consider, "consider");
        double pathX = to.x() - from.x();
        double pathY = to.y() - from.y();
        double pathZ = to.z() - from.z();
        double length = Math.sqrt(pathX * pathX + pathY * pathY + pathZ * pathZ);
        double pieceLength = Math.max(1.0, locator.maxIntersectionEdgeMetres() - 2.0 * PIECE_MARGIN_METRES);
        int pieces = Math.max(1, (int) Math.ceil(length / pieceLength));
        Map<ShipKey, ShipHandle> candidates = new LinkedHashMap<>();
        for (int index = 0; index < pieces; index++) {
            double start = (double) index / pieces;
            double end = (double) (index + 1) / pieces;
            WorldAabb box = new WorldAabb(dimension,
                    new WorldPoint(
                            Math.min(from.x() + pathX * start, from.x() + pathX * end) - PIECE_MARGIN_METRES,
                            Math.min(from.y() + pathY * start, from.y() + pathY * end) - PIECE_MARGIN_METRES,
                            Math.min(from.z() + pathZ * start, from.z() + pathZ * end) - PIECE_MARGIN_METRES),
                    new WorldPoint(
                            Math.max(from.x() + pathX * start, from.x() + pathX * end) + PIECE_MARGIN_METRES,
                            Math.max(from.y() + pathY * start, from.y() + pathY * end) + PIECE_MARGIN_METRES,
                            Math.max(from.z() + pathZ * start, from.z() + pathZ * end) + PIECE_MARGIN_METRES));
            ShipResult<List<ShipHandle>> met = locator.shipsIntersecting(box);
            if (!met.isAvailable()) {
                continue;
            }
            for (ShipHandle ship : met.orElseThrow()) {
                if (consider.test(ship.ship())) {
                    candidates.putIfAbsent(ship.ship(), ship);
                }
            }
        }
        int cap = SegmentCellWalk.cellCapFor(length);
        Contact best = null;
        for (ShipHandle handle : candidates.values()) {
            ShipResult<ShipFrame> frame = state.frameOf(handle);
            if (!frame.isAvailable()) {
                continue;
            }
            ShipFrame liveFrame = frame.orElseThrow();
            Optional<SegmentCellWalk.Hit> hit;
            try {
                hit = SegmentCellWalk.firstSolid(
                        liveFrame.toModel(from),
                        liveFrame.toModel(to),
                        cell -> {
                            ShipResult<BlockSample> sample = blocks.sample(handle, cell);
                            return sample.isAvailable() && sample.orElseThrow().solid();
                        },
                        cap);
            } catch (IllegalArgumentException outOfBlockIndexRange) {
                continue;
            }
            if (hit.isEmpty()) {
                continue;
            }
            double entry = hit.orElseThrow().entry();
            if (best != null && best.entry() <= entry) {
                continue;
            }
            BlockCell cell = hit.orElseThrow().cell();
            best = new Contact(handle, cell, liveFrame.toWorld(cell.centreInModel()), entry);
        }
        return Optional.ofNullable(best);
    }
}
