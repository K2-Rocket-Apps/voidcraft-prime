package dev.voidcraft.domain.warp;

import dev.voidcraft.model.celestial.CelestialKey;
import java.util.Objects;

/**
 * One warp leg as the drive flies it (ADR-0171 D3): a charted lane between two systems (or an in-system jump from a
 * system to one of its bodies, {@link #IN_SYSTEM_LANE}), which end she starts from,
 * the route digest the crew confirmed, the lane's length in celestial registry metres, and the permille of the lane
 * she starts at. A fresh leg starts at 0; a RESUME after a drop-out starts where she dropped; a RETURN is the same lane
 * reversed, starting at what is left of it. Names are for the crew; keys are what the drive checks.
 *
 * @param lane the lane's key
 * @param from the system she leaves
 * @param to the system she goes to
 * @param routeDigest the confirmed route's digest, zero for a RESUME or RETURN (no route is needed mid-lane)
 * @param distanceMetres the whole lane's length, celestial metres, positive
 * @param startPermille where along the lane (from {@code from}) she starts, 0 to 999
 * @param fromName the starting system's name
 * @param toName the destination system's name
 */
public record WarpLeg(CelestialKey lane, CelestialKey from, CelestialKey to, long routeDigest, double distanceMetres,
        int startPermille, String fromName, String toName) {

    /**
     * The lane key an in-system jump carries (the owner's 2026-11-23 request): no charted lane, from a system to one
     * of its own bodies. It names no catalog lane, so no lane hazard is ever met on it.
     */
    public static final CelestialKey IN_SYSTEM_LANE = new CelestialKey("voidcraft", "lane/in-system");

    public WarpLeg {
        Objects.requireNonNull(lane, "lane");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(fromName, "fromName");
        Objects.requireNonNull(toName, "toName");
        if (from.equals(to)) {
            throw new IllegalArgumentException("a warp leg joins two different systems");
        }
        if (!Double.isFinite(distanceMetres) || distanceMetres <= 0) {
            throw new IllegalArgumentException("a warp leg has a positive length, got " + distanceMetres);
        }
        if (startPermille < 0 || startPermille >= 1000) {
            throw new IllegalArgumentException("a leg starts at 0 to 999 permille, got " + startPermille);
        }
    }

    /** @return whether this is an in-system jump to a body rather than a lane between two systems */
    public boolean inSystem() {
        return lane.equals(IN_SYSTEM_LANE);
    }

    /** @return the part of the lane still to fly, celestial metres */
    public double remainingMetres() {
        return distanceMetres * (1000 - startPermille) / 1000.0;
    }

    /**
     * @param permille how far along this leg's own direction the drive got
     * @return the same lane flown from where she now is to this leg's end
     */
    public WarpLeg resumedAt(int permille) {
        return new WarpLeg(lane, from, to, 0L, distanceMetres, Math.min(999, permille), fromName, toName);
    }

    /**
     * @param permille how far along this leg's own direction the drive got
     * @return the same lane flown back from where she now is to this leg's start
     */
    public WarpLeg returnedFrom(int permille) {
        return new WarpLeg(lane, to, from, 0L, distanceMetres, Math.min(999, 1000 - permille), toName, fromName);
    }
}
