package dev.voidcraft.bootstrap.shipmove;

import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.Optional;

/**
 * Where Issue #745's {@code ship space} and {@code ship overworld} put a ship, and whether she may go there: pure, so
 * every refusal is testable without a server. A ship keeps her rotation. Sent to space, her world anchor is the named
 * point, or by default one in front of the Cradle where {@code space go} arrives, each later default send this run
 * moved along +x past the last one; brought back, it is the point the caller names.
 */
public final class SpaceRelocationPlanner {

    /** {@code space go}'s arrival, in front of the default pack's Cradle. */
    public static final WorldPoint DEFAULT_ARRIVAL = new WorldPoint(150_000.5, 128.5, 3_000.5);
    /** The gap left along +x between ships sent to the default arrival. */
    public static final double SPACING = 64.0;
    /** The planet transfer's passenger bound, kept for the same reason: each is placed by hand. */
    public static final int MAX_PLAYERS = 16;

    /** The destination dimension's vertical band, as its level reports it. */
    public record Band(int minY, int maxYExclusive) {
        public Band {
            if (maxYExclusive <= minY) { throw new IllegalArgumentException("empty band"); }
        }
    }

    /** Whether a world column is inside the destination's world border. */
    @FunctionalInterface
    public interface Border {
        boolean contains(double x, double z);
    }

    /** A hull's axis-aligned world box. */
    public record Box(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) { }

    /** The answer: a destination frame and her box there, or why she may not go. */
    public sealed interface Result permits Accepted, Refused { }

    /** She may go: to {@code target}, where her hull occupies {@code box}. */
    public record Accepted(ShipFrame target, Box box, boolean defaulted) implements Result { }

    /** She may not, for {@code reason}. */
    public record Refused(String reason) implements Result { }

    private double nextOffset;

    /**
     * Plans one send to space. Nothing changes until {@link #accept} is called with the answer.
     *
     * @param current her frame now
     * @param extent her hull's block extent, in her own frame
     * @param space the destination dimension
     * @param requested the world anchor asked for, or empty for the default arrival
     * @param band the destination's vertical band
     * @param border the destination's world border
     * @param playersAboard how many players stand aboard her
     */
    public Result plan(ShipFrame current, BlockRegion extent, DimensionKey space, Optional<WorldPoint> requested,
            Band band, Border border, int playersAboard) {
        Objects.requireNonNull(current, "current");
        Objects.requireNonNull(extent, "extent");
        Objects.requireNonNull(requested, "requested");
        WorldPoint anchor;
        if (requested.isPresent()) {
            anchor = requested.orElseThrow(); // A WorldPoint is finite by construction.
        } else {
            // Her hull's box starts at the default arrival plus everything sent there before her.
            Box here = box(current, extent);
            double fromAnchorToMinX = here.minX() - current.worldAnchor().x();
            anchor = new WorldPoint(DEFAULT_ARRIVAL.x() + nextOffset - fromAnchorToMinX, DEFAULT_ARRIVAL.y(),
                    DEFAULT_ARRIVAL.z());
        }
        return planAt(current, extent, space, anchor, requested.isEmpty(), band, border, playersAboard);
    }

    /**
     * Plans one move to a named world anchor in any dimension ({@code ship overworld}). The default-arrival spacing
     * is neither read nor advanced.
     */
    public Result planTo(ShipFrame current, BlockRegion extent, DimensionKey destination, WorldPoint anchor, Band band,
            Border border, int playersAboard) {
        Objects.requireNonNull(anchor, "anchor");
        return planAt(current, extent, destination, anchor, false, band, border, playersAboard);
    }

    /**
     * Plans one move to a named world anchor in her own dimension ({@code ship jump}, Issue #43).
     */
    public Result planWithin(ShipFrame current, BlockRegion extent, WorldPoint anchor, Band band, Border border,
            int playersAboard) {
        Objects.requireNonNull(anchor, "anchor");
        return planAt(current, extent, current.dimension(), anchor, false, band, border, playersAboard, true);
    }

    private static Result planAt(ShipFrame current, BlockRegion extent, DimensionKey destination, WorldPoint anchor,
            boolean defaulted, Band band, Border border, int playersAboard) {
        return planAt(current, extent, destination, anchor, defaulted, band, border, playersAboard, false);
    }

    private static Result planAt(ShipFrame current, BlockRegion extent, DimensionKey destination, WorldPoint anchor,
            boolean defaulted, Band band, Border border, int playersAboard, boolean within) {
        Objects.requireNonNull(current, "current");
        Objects.requireNonNull(extent, "extent");
        Objects.requireNonNull(destination, "destination");
        Objects.requireNonNull(band, "band");
        Objects.requireNonNull(border, "border");
        if (!within && current.dimension().equals(destination)) {
            return new Refused("she is already in " + destination + "; fly her, or /vs teleport her, within it");
        }
        if (playersAboard > MAX_PLAYERS) {
            return new Refused(playersAboard + " players are aboard; at most " + MAX_PLAYERS + " are carried");
        }
        ShipFrame target = new ShipFrame(destination, current.modelAnchor(), anchor, current.rotation(),
                current.scale());
        Box there = box(target, extent);
        if (there.minY() < band.minY() || there.maxY() > band.maxYExclusive()) {
            return new Refused(String.format(java.util.Locale.ROOT,
                    "her hull would span y %.1f to %.1f; %s holds y %d to %d", there.minY(), there.maxY(),
                    destination, band.minY(), band.maxYExclusive() - 1));
        }
        if (!border.contains(there.minX(), there.minZ()) || !border.contains(there.maxX(), there.maxZ())
                || !border.contains(there.minX(), there.maxZ()) || !border.contains(there.maxX(), there.minZ())) {
            return new Refused("her hull would cross " + destination + "'s world border");
        }
        return new Accepted(target, there, defaulted);
    }

    /** Records a send that went ahead, so the next default send lands past her. */
    public void accept(Accepted accepted) {
        if (accepted.defaulted()) {
            nextOffset += accepted.box().maxX() - accepted.box().minX() + SPACING;
        }
    }

    /** The world box of a hull's block extent in a frame: every cell's far corners included. */
    public static Box box(ShipFrame frame, BlockRegion extent) {
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        for (int corner = 0; corner < 8; corner++) {
            WorldPoint p = frame.toWorld(new ModelPoint(
                    (corner & 1) == 0 ? extent.min().x() : extent.max().x() + 1,
                    (corner & 2) == 0 ? extent.min().y() : extent.max().y() + 1,
                    (corner & 4) == 0 ? extent.min().z() : extent.max().z() + 1));
            minX = Math.min(minX, p.x()); minY = Math.min(minY, p.y()); minZ = Math.min(minZ, p.z());
            maxX = Math.max(maxX, p.x()); maxY = Math.max(maxY, p.y()); maxZ = Math.max(maxZ, p.z());
        }
        return new Box(minX, minY, minZ, maxX, maxY, maxZ);
    }
}
