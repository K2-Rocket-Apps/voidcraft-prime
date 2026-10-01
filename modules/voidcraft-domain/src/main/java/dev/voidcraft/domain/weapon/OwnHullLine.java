package dev.voidcraft.domain.weapon;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import java.util.Objects;

/**
 * The own-hull interlock's one question: does a line from a mount meet its own ship's blocks
 * (Issue #272, ADR-0071)?
 *
 * <p>It is {@link WeaponRaycast#trace} — the walk {@code WeaponSystem.resolveFire} already makes to
 * find its own hull — asked before the shot is queued rather than after. The walk starts in the
 * mount's own cell and steps out of it, so the mount is never its own obstruction, and it is bounded
 * by the shot's reach. It reads the firing ship's committed ship-local cells only: the question is
 * about this ship's geometry, never another's, and it mixes no frames.
 */
public final class OwnHullLine {

    /** What one trace found. */
    public enum Verdict {
        /** The line leaves the ship without meeting any of its blocks within the reach. */
        CLEAR,
        /** The line meets one of the firing ship's own blocks first. */
        OWN_HULL,
        /**
         * A cell on the line inside the ship's own extent could not be read. The interlock treats
         * that as not clear: it refuses what it cannot prove safe, exactly as {@link WeaponRaycast}
         * says a caller must.
         */
        UNREADABLE;

        /** @return whether a guarded shot may be fired along the line */
        public boolean clear() {
            return this == CLEAR;
        }
    }

    private OwnHullLine() {
    }

    /**
     * Traces one line against the firing ship's own blocks.
     *
     * @param blocks the ship's block reads
     * @param ship the firing ship's incarnation
     * @param frame its current frame, used only for the trace's world points
     * @param muzzle the mount's cell centre, ship-local
     * @param direction the aim, ship-local, not zero
     * @param rangeMetres how far the shot reaches
     * @return the verdict
     */
    public static Verdict trace(
            ShipBlockPort blocks, ShipHandle ship, ShipFrame frame, ModelPoint muzzle, ModelVector direction,
            double rangeMetres) {
        Objects.requireNonNull(blocks, "blocks");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(muzzle, "muzzle");
        Objects.requireNonNull(direction, "direction");
        WeaponRaycast.Trace trace = WeaponRaycast.trace(blocks, ship, frame, muzzle, direction, rangeMetres);
        if (!trace.readable()) {
            return Verdict.UNREADABLE;
        }
        return trace.hit().isPresent() ? Verdict.OWN_HULL : Verdict.CLEAR;
    }
}
