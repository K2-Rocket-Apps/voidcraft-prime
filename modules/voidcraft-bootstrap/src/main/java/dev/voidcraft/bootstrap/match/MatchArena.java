package dev.voidcraft.bootstrap.match;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Locale;
import java.util.Objects;

/**
 * The fixed arena every match is fought in (Issue #315, ADR-0124): a box of play volume in one dimension, the gap the
 * two sides' bows spawn apart, how near its edge a crew is warned, and how long a ship may stay outside before she
 * counts as out of the fight. It is configured, checked once when the server starts ({@code MatchRuntime}), and never
 * surveyed beside a player.
 *
 * <p>By default it is in {@code voidcraft:space}, where there is no ground and no gravity, so ships are built where
 * they spawn with no pad under them: a 512 x 256 x 512 m box centred at x = z = 40,000, y = 128, clear of the default
 * content pack's Cradle (x = 150,000) and its belts (3.6 million metres out). The bows spawn 160 m apart.
 *
 * <p>Properties, until the operator config (#324) owns them:
 * <ul>
 *   <li>{@code -Dvoidcraft.match.arena=<namespace:path>,<x>,<y>,<z>}: the dimension and the volume's centre;
 *   <li>{@code -Dvoidcraft.match.arena.halfExtents=<x>,<y>,<z>}: half the volume's size on each axis, in blocks;
 *   <li>{@code -Dvoidcraft.match.arena.spawnGap=<metres>}: the gap between opposing bows.
 * </ul>
 *
 * @param dimension the dimension
 * @param centre the play volume's centre
 * @param halfX half the volume's width along x, blocks
 * @param halfY half its height, blocks
 * @param halfZ half its length along z, blocks
 * @param spawnGap metres between the two sides' bows at spawn
 * @param edgeWarning metres from the edge at which a ship's crew are warned
 * @param outOfBoundsTicks how long a ship may be outside the volume before she counts as out of the fight
 */
public record MatchArena(DimensionKey dimension, WorldPoint centre, int halfX, int halfY, int halfZ, int spawnGap,
        int edgeWarning, int outOfBoundsTicks) {

    /** The system property that moves the arena. */
    public static final String PROPERTY = "voidcraft.match.arena";
    /** The system property that sizes the play volume. */
    public static final String HALF_EXTENTS_PROPERTY = "voidcraft.match.arena.halfExtents";
    /** The system property that sets the bow-to-bow gap. */
    public static final String SPAWN_GAP_PROPERTY = "voidcraft.match.arena.spawnGap";

    /** The space dimension, where the default arena is. */
    public static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    /** The owner's ruling (Issue #315): bows 160 m apart. */
    public static final int SPAWN_GAP = 160;
    /** Half the default volume: 512 x 256 x 512 m. */
    public static final int HALF_X = 256;
    public static final int HALF_Y = 128;
    public static final int HALF_Z = 256;
    /** Crews are warned this far from an edge. */
    public static final int EDGE_WARNING = 32;
    /** The owner's ruling (Issue #315): 10 s outside, and she is out of the fight until she is back. */
    public static final int OUT_OF_BOUNDS_TICKS = 200;
    /** The smallest half-extent accepted: room for one hull and a margin. */
    static final int MIN_HALF = 48;
    /** The largest: a volume no wider than an ADR-0058 arena may span. */
    static final int MAX_HALF = 768;

    /** The default: {@code voidcraft:space} at x = z = 40,000, y = 128. */
    public static final MatchArena DEFAULT = new MatchArena(SPACE, new WorldPoint(40_000.5, 128.0, 40_000.5),
            HALF_X, HALF_Y, HALF_Z, SPAWN_GAP, EDGE_WARNING, OUT_OF_BOUNDS_TICKS);

    public MatchArena {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(centre, "centre");
        half("x", halfX);
        half("y", halfY);
        half("z", halfZ);
        if (spawnGap < 1 || spawnGap > 2 * MAX_HALF) {
            throw new IllegalArgumentException("the spawn gap is 1 to " + 2 * MAX_HALF + " m, not " + spawnGap);
        }
        if (edgeWarning < 0 || edgeWarning >= Math.min(halfX, Math.min(halfY, halfZ))) {
            throw new IllegalArgumentException("the edge warning must be under every half-extent, not " + edgeWarning);
        }
        if (outOfBoundsTicks < 1) {
            throw new IllegalArgumentException("the out-of-bounds grace is at least one tick, not " + outOfBoundsTicks);
        }
    }

    private static void half(String axis, int half) {
        if (half < MIN_HALF || half > MAX_HALF) {
            throw new IllegalArgumentException("the arena's half-extent along " + axis + " is " + MIN_HALF + " to "
                    + MAX_HALF + " blocks, not " + half);
        }
    }

    /**
     * An arena at a point in a dimension, of the default size, gap, warning and grace.
     *
     * @param dimension the dimension
     * @param centre its centre
     * @return the arena
     */
    public static MatchArena at(DimensionKey dimension, WorldPoint centre) {
        return new MatchArena(dimension, centre, HALF_X, HALF_Y, HALF_Z, SPAWN_GAP, EDGE_WARNING, OUT_OF_BOUNDS_TICKS);
    }

    /**
     * Reads the arena from its three properties; any that is blank keeps its default.
     *
     * @param where {@code namespace:path,x,y,z}, or blank
     * @param halfExtents {@code x,y,z}, or blank
     * @param gap metres, or blank
     * @return the arena
     * @throws IllegalArgumentException when one is malformed or out of range
     */
    public static MatchArena parse(String where, String halfExtents, String gap) {
        MatchArena arena = DEFAULT;
        if (where != null && !where.isBlank()) {
            String[] parts = where.trim().split(",");
            if (parts.length != 4 || !parts[0].contains(":")) {
                throw new IllegalArgumentException(PROPERTY + " is namespace:path,x,y,z, not '" + where + "'");
            }
            String[] id = parts[0].trim().toLowerCase(Locale.ROOT).split(":", 2);
            arena = new MatchArena(new DimensionKey(id[0], id[1]), new WorldPoint(number(PROPERTY, where, parts[1]),
                    number(PROPERTY, where, parts[2]), number(PROPERTY, where, parts[3])), arena.halfX, arena.halfY,
                    arena.halfZ, arena.spawnGap, arena.edgeWarning, arena.outOfBoundsTicks);
        }
        if (halfExtents != null && !halfExtents.isBlank()) {
            String[] parts = halfExtents.trim().split(",");
            if (parts.length != 3) {
                throw new IllegalArgumentException(HALF_EXTENTS_PROPERTY + " is x,y,z, not '" + halfExtents + "'");
            }
            arena = new MatchArena(arena.dimension, arena.centre,
                    (int) number(HALF_EXTENTS_PROPERTY, halfExtents, parts[0]),
                    (int) number(HALF_EXTENTS_PROPERTY, halfExtents, parts[1]),
                    (int) number(HALF_EXTENTS_PROPERTY, halfExtents, parts[2]), arena.spawnGap,
                    Math.min(arena.edgeWarning, minHalf(halfExtents, parts) / 2), arena.outOfBoundsTicks);
        }
        if (gap != null && !gap.isBlank()) {
            arena = new MatchArena(arena.dimension, arena.centre, arena.halfX, arena.halfY, arena.halfZ,
                    (int) number(SPAWN_GAP_PROPERTY, gap, gap), arena.edgeWarning, arena.outOfBoundsTicks);
        }
        return arena;
    }

    /** Reads the arena from the system properties. */
    public static MatchArena fromSystemProperties() {
        return parse(System.getProperty(PROPERTY), System.getProperty(HALF_EXTENTS_PROPERTY),
                System.getProperty(SPAWN_GAP_PROPERTY));
    }

    private static int minHalf(String text, String[] parts) {
        int least = Integer.MAX_VALUE;
        for (String part : parts) {
            least = Math.min(least, (int) number(HALF_EXTENTS_PROPERTY, text, part));
        }
        return least;
    }

    private static double number(String property, String text, String part) {
        try {
            double value = Double.parseDouble(part.trim());
            if (!Double.isFinite(value)) {
                throw new NumberFormatException(part);
            }
            return value;
        } catch (NumberFormatException notANumber) {
            throw new IllegalArgumentException(property + ": '" + part.trim() + "' in '" + text + "' is not a number",
                    notANumber);
        }
    }

    /** @return the block the volume is centred on */
    public BlockCell centreCell() {
        return new BlockCell((int) Math.floor(centre.x()), (int) Math.floor(centre.y()), (int) Math.floor(centre.z()));
    }

    /** @return the play volume, inclusive on every face */
    public BlockRegion volume() {
        BlockCell c = centreCell();
        return BlockRegion.between(c.offset(-halfX, -halfY, -halfZ), c.offset(halfX, halfY, halfZ));
    }

    /**
     * How far inside the play volume a point is: the least distance to any face, negative outside it.
     *
     * @param at a world point
     * @return metres to the nearest face; negative by how far outside
     */
    public double depthInside(WorldPoint at) {
        BlockRegion box = volume();
        double toMinX = at.x() - box.min().x();
        double toMaxX = box.max().x() + 1.0 - at.x();
        double toMinY = at.y() - box.min().y();
        double toMaxY = box.max().y() + 1.0 - at.y();
        double toMinZ = at.z() - box.min().z();
        double toMaxZ = box.max().z() + 1.0 - at.z();
        return Math.min(Math.min(Math.min(toMinX, toMaxX), Math.min(toMinY, toMaxY)), Math.min(toMinZ, toMaxZ));
    }

    @Override
    public String toString() {
        BlockCell c = centreCell();
        return String.format(Locale.ROOT, "%s at x=%d y=%d z=%d, %d x %d x %d m, bows %d m apart", dimension, c.x(),
                c.y(), c.z(), 2 * halfX + 1, 2 * halfY + 1, 2 * halfZ + 1, spawnGap);
    }
}
