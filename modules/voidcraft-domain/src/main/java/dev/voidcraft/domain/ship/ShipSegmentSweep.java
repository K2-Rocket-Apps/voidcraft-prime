package dev.voidcraft.domain.ship;

import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.OpenCells;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldClassification;
import dev.voidcraft.model.shield.ShieldClassifier;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Comparator;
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

    /**
     * Where a segment first enters a ship's shield bubble.
     *
     * @param ship the ship whose field it is
     * @param entry the segment parameter in {@code [0, 1]} at which the path crossed into the bubble
     * @param exit the segment parameter at which it would leave the bubble again
     * @param region the face the path entered through, as the shield classifies a strike there
     * @param holding whether that face is up and carries charge (always {@code true} for a contact
     *     returned by {@link #firstField})
     */
    public record FieldContact(ShipHandle ship, double entry, double exit, ShieldRegion region, boolean holding) {
        public FieldContact {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(region, "region");
        }

        /**
         * A point just inside the bubble on the path — half a metre in, or half-way across an edge
         * the path only clips — so a frame that moved a hair between two reads still puts it in the
         * field.
         *
         * @param from the segment start, world space
         * @param to the segment end, world space
         * @return the strike point, world space
         */
        public WorldPoint strikePoint(WorldPoint from, WorldPoint to) {
            double length = Math.sqrt(Math.pow(to.x() - from.x(), 2) + Math.pow(to.y() - from.y(), 2)
                    + Math.pow(to.z() - from.z(), 2));
            double inside = length <= 0.0 ? 0.0 : Math.min(STRIKE_DEPTH_METRES / length, (exit - entry) / 2.0);
            double t = entry + inside;
            return new WorldPoint(from.x() + (to.x() - from.x()) * t, from.y() + (to.y() - from.y()) * t,
                    from.z() + (to.z() - from.z()) * t);
        }
    }

    /** How far inside a bubble a strike on it lands. */
    static final double STRIKE_DEPTH_METRES = 0.5;

    private ShipSegmentSweep() {
    }

    /**
     * The first holding shield field a world-space segment enters, across every ship it passes near.
     *
     * <p>A path that starts inside a ship's field — point blank — does not meet that field on the
     * way out; it finds the ship by its blocks, as it always did.
     *
     * @param locator the world-to-ship lookup
     * @param state each candidate's live frame
     * @param fields each candidate's field
     * @param dimension the dimension both endpoints were measured in
     * @param from the segment start, world space
     * @param to the segment end, world space
     * @param consider which ships may be struck at all
     * @return the first holding field entry in path order, or empty when the path enters none
     */
    public static Optional<FieldContact> firstField(
            ShipLocatorPort locator,
            ShipStatePort state,
            ShieldFieldLookup fields,
            DimensionKey dimension,
            WorldPoint from,
            WorldPoint to,
            Predicate<ShipKey> consider) {
        Objects.requireNonNull(fields, "fields");
        Objects.requireNonNull(locator, "locator");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(consider, "consider");
        FieldContact best = null;
        // Hull bounds cannot discover a capital bubble tip. Production field lookups index the
        // actual transformed bubble bounds by dimension; only legacy fixture lookups without an
        // index enumerate active ships. Exact ellipsoid intersection still follows below.
        WorldAabb pathBounds = new WorldAabb(dimension,
                new WorldPoint(Math.min(from.x(), to.x()) - PIECE_MARGIN_METRES,
                        Math.min(from.y(), to.y()) - PIECE_MARGIN_METRES,
                        Math.min(from.z(), to.z()) - PIECE_MARGIN_METRES),
                new WorldPoint(Math.max(from.x(), to.x()) + PIECE_MARGIN_METRES,
                        Math.max(from.y(), to.y()) + PIECE_MARGIN_METRES,
                        Math.max(from.z(), to.z()) + PIECE_MARGIN_METRES));
        List<ShipHandle> active = fields.candidates(pathBounds)
                .map(ArrayList::new).orElseGet(() -> new ArrayList<>(locator.activeShips()));
        active.sort(Comparator.comparingLong(handle -> handle.ship().value()));
        for (ShipHandle handle : active) {
            if (!consider.test(handle.ship())) {
                continue;
            }
            Optional<ShieldFieldLookup.Field> field = fields.fieldOf(handle.ship());
            if (field.isEmpty()) {
                continue;
            }
            ShipResult<ShipFrame> frame = state.frameOf(handle);
            if (!frame.isAvailable() || !frame.orElseThrow().isUnitScale()
                    || !dimension.equals(frame.orElseThrow().dimension())) {
                continue;
            }
            ShipFrame live = frame.orElseThrow();
            ShieldFieldGeometry box = field.orElseThrow().geometry();
            ShieldBubbleShape bubble = ShieldBubbleShape.around(box);
            if (!bubbleBoundsMeetSegment(bubble, live, from, to)) {
                continue;
            }
            ModelPoint a = live.toModel(from);
            ModelPoint b = live.toModel(to);
            Optional<double[]> span = bubble.segmentSpan(a, b);
            if (span.isEmpty() || span.orElseThrow()[0] <= 0.0) {
                // Missed, or the path starts inside this field.
                continue;
            }
            double entry = span.orElseThrow()[0];
            if (best != null && best.entry() <= entry) {
                continue;
            }
            WorldVector incoming = new WorldVector(to.x() - from.x(), to.y() - from.y(), to.z() - from.z());
            WorldPoint at = new WorldPoint(from.x() + incoming.x() * entry, from.y() + incoming.y() * entry,
                    from.z() + incoming.z() * entry);
            ShieldResult<ShieldClassification> classified =
                    ShieldClassifier.classify(box, live, at, Optional.of(incoming), Optional.empty());
            if (!classified.isAvailable()) {
                continue;
            }
            ShieldRegion region = classified.orElseThrow().region();
            if (!field.orElseThrow().holding().contains(region)) {
                // A cratered, disabled, or depleted face is no collision surface. In particular,
                // it must not hide a later ship whose active field the same ray enters.
                continue;
            }
            best = new FieldContact(handle, entry, span.orElseThrow()[1], region, true);
        }
        return Optional.ofNullable(best);
    }

    /** Conservative world AABB of the live ellipsoid, allowing a half-metre degenerate-line margin. */
    private static boolean bubbleBoundsMeetSegment(
            ShieldBubbleShape bubble, ShipFrame frame, WorldPoint from, WorldPoint to) {
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        for (int corner = 0; corner < 8; corner++) {
            WorldPoint point = frame.toWorld(new ModelPoint(
                    bubble.centre().x() + (((corner & 1) == 0) ? -bubble.radii().x() : bubble.radii().x()),
                    bubble.centre().y() + (((corner & 2) == 0) ? -bubble.radii().y() : bubble.radii().y()),
                    bubble.centre().z() + (((corner & 4) == 0) ? -bubble.radii().z() : bubble.radii().z())));
            minX = Math.min(minX, point.x());
            minY = Math.min(minY, point.y());
            minZ = Math.min(minZ, point.z());
            maxX = Math.max(maxX, point.x());
            maxY = Math.max(maxY, point.y());
            maxZ = Math.max(maxZ, point.z());
        }
        return minX <= Math.max(from.x(), to.x()) + PIECE_MARGIN_METRES
                && maxX >= Math.min(from.x(), to.x()) - PIECE_MARGIN_METRES
                && minY <= Math.max(from.y(), to.y()) + PIECE_MARGIN_METRES
                && maxY >= Math.min(from.y(), to.y()) - PIECE_MARGIN_METRES
                && minZ <= Math.max(from.z(), to.z()) + PIECE_MARGIN_METRES
                && maxZ >= Math.min(from.z(), to.z()) - PIECE_MARGIN_METRES;
    }

    /**
     * Every ship whose bounding box meets a segment, grown by a margin.
     *
     * @param locator the world-to-ship lookup
     * @param dimension the dimension
     * @param from the segment start
     * @param to the segment end
     * @param margin metres each piece's box is grown by
     * @param consider which ships count
     * @return the candidates, in the order they were met
     */
    static Map<ShipKey, ShipHandle> candidates(ShipLocatorPort locator, DimensionKey dimension, WorldPoint from,
            WorldPoint to, double margin, Predicate<ShipKey> consider) {
        double pathX = to.x() - from.x();
        double pathY = to.y() - from.y();
        double pathZ = to.z() - from.z();
        double length = Math.sqrt(pathX * pathX + pathY * pathY + pathZ * pathZ);
        double pieceLength = Math.max(1.0, locator.maxIntersectionEdgeMetres() - 2.0 * margin);
        int pieces = Math.max(1, (int) Math.ceil(length / pieceLength));
        Map<ShipKey, ShipHandle> candidates = new LinkedHashMap<>();
        for (int index = 0; index < pieces; index++) {
            double start = (double) index / pieces;
            double end = (double) (index + 1) / pieces;
            WorldAabb box = new WorldAabb(dimension,
                    new WorldPoint(
                            Math.min(from.x() + pathX * start, from.x() + pathX * end) - margin,
                            Math.min(from.y() + pathY * start, from.y() + pathY * end) - margin,
                            Math.min(from.z() + pathZ * start, from.z() + pathZ * end) - margin),
                    new WorldPoint(
                            Math.max(from.x() + pathX * start, from.x() + pathX * end) + margin,
                            Math.max(from.y() + pathY * start, from.y() + pathY * end) + margin,
                            Math.max(from.z() + pathZ * start, from.z() + pathZ * end) + margin));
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
        return candidates;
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
        return firstContact(locator, state, blocks, dimension, from, to, consider, false);
    }

    /**
     * {@link #firstContact}, but each candidate's walk is clipped to her block extent first, so a long segment past a
     * ship reads only the cells of her box it crosses, never the empty space round her. A ship whose extent cannot be
     * read is not walked.
     *
     * @param locator the world-to-ship lookup
     * @param state each candidate's live frame
     * @param blocks each candidate's blocks and extent
     * @param dimension the dimension both endpoints were measured in
     * @param from the segment start, world space
     * @param to the segment end, world space
     * @param consider which ships may be met at all
     * @return the first solid cell in path order across every considered ship, or empty
     */
    public static Optional<Contact> firstContactWithinExtents(
            ShipLocatorPort locator,
            ShipStatePort state,
            ShipBlockPort blocks,
            DimensionKey dimension,
            WorldPoint from,
            WorldPoint to,
            Predicate<ShipKey> consider) {
        return firstContact(locator, state, blocks, dimension, from, to, consider, true);
    }

    private static Optional<Contact> firstContact(
            ShipLocatorPort locator,
            ShipStatePort state,
            ShipBlockPort blocks,
            DimensionKey dimension,
            WorldPoint from,
            WorldPoint to,
            Predicate<ShipKey> consider,
            boolean withinExtents) {
        Objects.requireNonNull(locator, "locator");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(blocks, "blocks");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(consider, "consider");
        double length = Math.sqrt(Math.pow(to.x() - from.x(), 2) + Math.pow(to.y() - from.y(), 2)
                + Math.pow(to.z() - from.z(), 2));
        Map<ShipKey, ShipHandle> candidates = candidates(locator, dimension, from, to, PIECE_MARGIN_METRES, consider);
        int cap = SegmentCellWalk.cellCapFor(length);
        Contact best = null;
        for (ShipHandle handle : candidates.values()) {
            ShipResult<ShipFrame> frame = state.frameOf(handle);
            if (!frame.isAvailable()) {
                continue;
            }
            ShipFrame liveFrame = frame.orElseThrow();
            ModelPoint a = liveFrame.toModel(from);
            ModelPoint b = liveFrame.toModel(to);
            double enter = 0.0;
            double leave = 1.0;
            int walkCap = cap;
            if (withinExtents) {
                ShipResult<BlockRegion> extent = blocks.extentOf(handle);
                if (!extent.isAvailable()) {
                    continue;
                }
                Optional<double[]> inside = SegmentCellWalk.spanWithin(a, b, extent.orElseThrow());
                if (inside.isEmpty()) {
                    continue;
                }
                enter = inside.orElseThrow()[0];
                leave = inside.orElseThrow()[1];
                double modelLength = Math.sqrt(Math.pow(b.x() - a.x(), 2) + Math.pow(b.y() - a.y(), 2)
                        + Math.pow(b.z() - a.z(), 2)) * (leave - enter);
                walkCap = SegmentCellWalk.cellCapFor(modelLength);
            }
            Optional<SegmentCellWalk.Hit> hit;
            try {
                // Unclipped, the walk is exactly the one it always was, endpoints and all.
                hit = SegmentCellWalk.firstSolid(
                        withinExtents ? SegmentCellWalk.along(a, b, enter) : a,
                        withinExtents ? SegmentCellWalk.along(a, b, leave) : b,
                        cell -> {
                            ShipResult<BlockSample> sample = blocks.sample(handle, cell);
                            return sample.isAvailable() && OpenCells.holdsBlock(sample.orElseThrow());
                        },
                        walkCap);
            } catch (IllegalArgumentException outOfBlockIndexRange) {
                continue;
            }
            if (hit.isEmpty()) {
                continue;
            }
            double entry = enter + hit.orElseThrow().entry() * (leave - enter);
            if (best != null && best.entry() <= entry) {
                continue;
            }
            BlockCell cell = hit.orElseThrow().cell();
            best = new Contact(handle, cell, liveFrame.toWorld(cell.centreInModel()), entry);
        }
        return Optional.ofNullable(best);
    }

    /** Only a crossed, conducting field or occupied cell owns an intervening blast share. */
    public static Optional<ShipKey> blastBarrier(ShipLocatorPort locator, ShipStatePort state, ShipBlockPort blocks,
            ShieldFieldLookup fields, DimensionKey dimension, WorldPoint from, WorldPoint to) {
        if (from.equals(to)) return Optional.empty();
        var field = firstField(locator, state, fields, dimension, from, to, ignored -> true);
        var hull = firstContact(locator, state, blocks, dimension, from, to, ignored -> true);
        if (field.isPresent() && (hull.isEmpty() || field.get().entry() <= hull.get().entry())) {
            return Optional.of(field.get().ship().ship());
        }
        return hull.map(contact -> contact.ship().ship());
    }
}
