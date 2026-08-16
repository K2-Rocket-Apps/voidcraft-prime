package dev.voidcraft.contract.shield;

import java.util.List;
import java.util.Objects;

/**
 * The Tactical/Engineering shield power display: per-quadrant power, heat, overcharge, and
 * failure detail no ordinary ship observer receives.
 *
 * <p>Gated by role, not merely by ship relation (ADR-0018 D8's role-information half): only an
 * observer seated at a station whose permission table grants {@code SHIELDS} or {@code POWER}
 * receives these rows. Everyone else — an opponent, an ally, a Helm-seated crew member —
 * receives {@link #omitted()} or the Issue #20 relation-gated
 * {@link ShieldShipProjection} aggregate. The {@code revision} lets a dispatcher coalesce: a
 * projection whose revision matches the observer's acknowledged one carries no new rows.
 *
 * @param present whether this observer is entitled
 * @param revision the bank revision the rows were computed against
 * @param regions bounded per-quadrant detail, one row per region at most
 */
public record ShieldPowerProjection(
        boolean present,
        long revision,
        List<ShieldQuadrantPowerProjection> regions) {

    /** The most quadrant rows one projection carries: the six faces. */
    public static final int MAX_ROWS = 6;

    public ShieldPowerProjection {
        Objects.requireNonNull(regions, "regions");
        regions = List.copyOf(regions);
        if (regions.size() > MAX_ROWS) {
            throw new IllegalArgumentException("projection rows must not exceed " + MAX_ROWS);
        }
        if (!present && (!regions.isEmpty() || revision != 0L)) {
            throw new IllegalArgumentException("an omitted projection cannot carry any field");
        }
        if (revision < 0L) {
            throw new IllegalArgumentException("revision must not be negative");
        }
    }

    /**
     * An omitted projection: an unentitled observer receives this, not redacted rows.
     *
     * @return no rows
     */
    public static ShieldPowerProjection omitted() {
        return new ShieldPowerProjection(false, 0L, List.of());
    }
}
