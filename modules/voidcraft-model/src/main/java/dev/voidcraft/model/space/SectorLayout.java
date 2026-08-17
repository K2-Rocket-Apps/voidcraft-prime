package dev.voidcraft.model.space;

import java.util.ArrayList;
import java.util.List;

/**
 * The fixed partition of the space dimension into sectors (ADR-0025 D2).
 *
 * <p>A sector is a cube of world metres with an integer-valued centre. Sector {@code i} on one
 * axis covers {@code [i*span - span/2, i*span + span/2)}, so the lattice is symmetric about the
 * dimension origin and every sector centre is an exact integer. Nothing here is a floating
 * origin: the mapping never changes at runtime, so a saved world and a reconnecting client agree
 * without exchanging a rebasing epoch.
 *
 * <p><b>The envelope is deliberately far inside Minecraft's.</b> Minecraft stores world
 * coordinates to about &plusmn;29,999,984&nbsp;m. The default layout stops at
 * &plusmn;6,500,000&nbsp;m, under a quarter of that, for two reasons ADR-0025 D2 records: Valkyrien
 * Skies allocates each ship a shipyard chunk claim elsewhere in the same level, so Voidcraft must
 * not spend the whole coordinate range on the physical space it flies through; and the
 * round-trip precision measured at the envelope is the number the record publishes, which is only
 * meaningful if the envelope is a bound rather than an aspiration.
 *
 * @param spanMetres the edge length of one sector in world metres; positive and even
 * @param maxIndexMagnitude the largest index magnitude on any axis; the lattice is
 *     {@code (2*maxIndexMagnitude+1)} sectors on a side
 * @param maxNeighbourhoodRadius the largest radius {@link #neighbourhood} will expand
 */
public record SectorLayout(long spanMetres, int maxIndexMagnitude, int maxNeighbourhoodRadius) {

    /**
     * The furthest a sector boundary may sit from the dimension origin, in world metres.
     *
     * <p>Minecraft's own limit is about 29,999,984&nbsp;m. Four of these fit inside it with room
     * to spare, which is the claim {@code SectorLayoutTest} asserts — an earlier value of
     * 7,500,000 missed it by sixteen metres and the assertion, not a reviewer, is what found that.
     */
    public static final long MAX_ENVELOPE_METRES = 7_000_000L;

    /** The largest neighbourhood radius any layout may configure. */
    public static final int MAX_RADIUS = 4;

    public SectorLayout {
        if (spanMetres <= 0) {
            throw new IllegalArgumentException("spanMetres must be positive, got " + spanMetres);
        }
        if ((spanMetres & 1L) != 0L) {
            throw new IllegalArgumentException("spanMetres must be even, got " + spanMetres);
        }
        if (maxIndexMagnitude < 0) {
            throw new IllegalArgumentException(
                    "maxIndexMagnitude must not be negative, got " + maxIndexMagnitude);
        }
        if (maxNeighbourhoodRadius < 0 || maxNeighbourhoodRadius > MAX_RADIUS) {
            throw new IllegalArgumentException(
                    "maxNeighbourhoodRadius must be in [0, " + MAX_RADIUS + "], got "
                            + maxNeighbourhoodRadius);
        }
        // multiplyExact, not *: a span near Long.MAX_VALUE/2 wraps to a negative envelope and
        // sails past the bound this check exists to enforce, handing out garbage sector centres.
        // A review found that; the guard below is what stops it.
        long envelope;
        try {
            envelope = Math.addExact(
                    Math.multiplyExact(spanMetres, (long) maxIndexMagnitude), spanMetres / 2);
        } catch (ArithmeticException overflow) {
            throw new IllegalArgumentException(
                    "span " + spanMetres + " over " + maxIndexMagnitude
                            + " sectors overflows a long envelope", overflow);
        }
        if (envelope > MAX_ENVELOPE_METRES) {
            throw new IllegalArgumentException(
                    "envelope " + envelope + " m exceeds the " + MAX_ENVELOPE_METRES
                            + " m limit");
        }
    }

    /**
     * The production layout: 1000 km sectors, 13 on a side, interest expanded at most two sectors.
     *
     * @return the standard layout
     */
    public static SectorLayout standard() {
        return new SectorLayout(1_000_000L, 6, 2);
    }

    /**
     * The furthest world coordinate this layout covers on any axis, in metres.
     *
     * <p>The covered range per axis is {@code [-envelope, +envelope)}: the upper bound is
     * exclusive so that exactly one sector claims every point.
     *
     * @return the envelope in metres
     */
    public long envelopeMetres() {
        return spanMetres * maxIndexMagnitude + spanMetres / 2;
    }

    /** @return half a sector's edge length, in world metres */
    public long halfSpanMetres() {
        return spanMetres / 2;
    }

    /**
     * Whether an index names a sector this layout has.
     *
     * @param index the index
     * @return true when every axis is within the configured magnitude
     */
    public boolean containsIndex(SectorIndex index) {
        return Math.abs((long) index.x()) <= maxIndexMagnitude
                && Math.abs((long) index.y()) <= maxIndexMagnitude
                && Math.abs((long) index.z()) <= maxIndexMagnitude;
    }

    /**
     * Whether a world point lies inside the envelope.
     *
     * @param point the point
     * @return true when every axis is within {@code [-envelope, +envelope)}
     */
    public boolean containsPoint(WorldPoint point) {
        return withinEnvelope(point.x()) && withinEnvelope(point.y()) && withinEnvelope(point.z());
    }

    /**
     * The sector containing a world point.
     *
     * @param point the point
     * @return the sector, or {@link SpaceFaultCode#OUTSIDE_ENVELOPE}
     */
    public SpaceResult<SectorIndex> sectorOf(WorldPoint point) {
        if (!containsPoint(point)) {
            return SpaceResult.unavailable(SpaceFaultCode.OUTSIDE_ENVELOPE, point.toString());
        }
        return SpaceResult.of(new SectorIndex(
                axisIndex(point.x()), axisIndex(point.y()), axisIndex(point.z())));
    }

    /**
     * The exact world centre of a sector.
     *
     * @param index the sector
     * @return the centre, or {@link SpaceFaultCode#OUTSIDE_ENVELOPE} for an index this layout does
     *     not have
     */
    public SpaceResult<WorldPoint> centreOf(SectorIndex index) {
        if (!containsIndex(index)) {
            return SpaceResult.unavailable(SpaceFaultCode.OUTSIDE_ENVELOPE, index.toString());
        }
        return SpaceResult.of(new WorldPoint(
                (double) (index.x() * spanMetres),
                (double) (index.y() * spanMetres),
                (double) (index.z() * spanMetres)));
    }

    /**
     * The sectors within a Chebyshev radius, clamped to the lattice.
     *
     * <p>The result is ordered by x, then y, then z, so two servers and a replay produce the same
     * list. Sizes are bounded by {@link #MAX_RADIUS}: the largest neighbourhood any layout can ask
     * for is 729 sectors, and the standard layout's is 125.
     *
     * @param centre the sector at the middle
     * @param radius how many sectors out to expand
     * @return the neighbourhood, or a fault for an unknown centre or an oversized radius
     */
    public SpaceResult<List<SectorIndex>> neighbourhood(SectorIndex centre, int radius) {
        if (!containsIndex(centre)) {
            return SpaceResult.unavailable(SpaceFaultCode.OUTSIDE_ENVELOPE, centre.toString());
        }
        if (radius < 0 || radius > maxNeighbourhoodRadius) {
            return SpaceResult.unavailable(
                    SpaceFaultCode.RADIUS_TOO_LARGE, "radius " + radius);
        }
        List<SectorIndex> sectors = new ArrayList<>();
        for (int x = centre.x() - radius; x <= centre.x() + radius; x++) {
            if (Math.abs((long) x) > maxIndexMagnitude) {
                continue;
            }
            for (int y = centre.y() - radius; y <= centre.y() + radius; y++) {
                if (Math.abs((long) y) > maxIndexMagnitude) {
                    continue;
                }
                for (int z = centre.z() - radius; z <= centre.z() + radius; z++) {
                    if (Math.abs((long) z) > maxIndexMagnitude) {
                        continue;
                    }
                    sectors.add(new SectorIndex(x, y, z));
                }
            }
        }
        return SpaceResult.of(List.copyOf(sectors));
    }

    private boolean withinEnvelope(double axis) {
        long envelope = envelopeMetres();
        return axis >= -(double) envelope && axis < (double) envelope;
    }

    private int axisIndex(double axis) {
        // Floor first, then shift by the half span, so the division is exact integer arithmetic
        // rather than a double division that could land on the wrong side of a boundary. Every
        // operand here is bounded by the envelope, far inside long range.
        long floored = (long) Math.floor(axis);
        return (int) Math.floorDiv(floored + halfSpanMetres(), spanMetres);
    }
}
