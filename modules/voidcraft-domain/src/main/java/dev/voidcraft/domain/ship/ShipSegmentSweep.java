package dev.voidcraft.domain.ship;

import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.LinkedHashMap;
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
 * <p><b>Which ships are tested.</b> The segment is sampled with {@link
 * ShipLocatorPort#shipManagingChunkAt} every {@link #CLAIM_SAMPLE_SPACING_METRES} along its length,
 * so a ship is a candidate exactly when some sampled point of the path lies in its claimed volume. A
 * claim is not occupancy (that port's own javadoc), so each candidate is then walked for real
 * occupancy with {@link SegmentCellWalk}. {@link ShipLocatorPort#shipsIntersecting} is not used: its
 * answer is only as fine as each engine's world bounding box, and the fake adapter answers it from
 * the ship's anchor alone, so a thin segment would miss a hull it passes straight through.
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
 * <p><b>Bounded.</b> At most {@code ceil(length / spacing) + 1} locator queries, and each candidate's
 * walk is capped by {@link SegmentCellWalk#cellCapFor} of the segment's length. Callers pass a
 * segment their own tuning bounds: one tick of a round's travel, or a weapon's maximum range.
 */
public final class ShipSegmentSweep {

    /**
     * How often, in metres, a segment is sampled for a ship that claims it.
     *
     * <p>Half a block, so every unit cell the path runs more than half a metre through is sampled
     * at least once. A path that only clips the corner of a claimed volume by less than that can go
     * unexamined: the walk inside a candidate ship is exact, the candidate search is not.
     */
    public static final double CLAIM_SAMPLE_SPACING_METRES = 0.5;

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
        int samples = Math.max(1, (int) Math.ceil(length / CLAIM_SAMPLE_SPACING_METRES));
        Map<ShipKey, ShipHandle> candidates = new LinkedHashMap<>();
        for (int index = 0; index <= samples; index++) {
            double fraction = (double) index / samples;
            WorldPoint point = new WorldPoint(
                    from.x() + pathX * fraction, from.y() + pathY * fraction, from.z() + pathZ * fraction);
            locator.shipManagingChunkAt(dimension, point)
                    .filter(ship -> consider.test(ship.ship()))
                    .ifPresent(ship -> candidates.putIfAbsent(ship.ship(), ship));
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
