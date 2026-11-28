package dev.voidcraft.model.planet;

import dev.voidcraft.model.space.DimensionKey;
import java.util.Objects;

/**
 * Living-entity gravity on a planet surface (ADR-0176 D6). Minecraft pulls a living entity down by 0.08 blocks a
 * tick², then multiplies its vertical speed by 0.98, every tick; a planet scales the 0.08 by its profile's gravity
 * factor. The same numbers run on the server and on the player's own client, so prediction matches.
 *
 * <p>Low gravity would let a player jump far too high (on Luna an unscaled jump climbs over 7 blocks), so the jump
 * speed is scaled down until the apex meets the profile's cap. Fall damage scales by the gravity factor, which is
 * what an impact at the speed that fall reaches would cost on Earth.
 */
public final class PlanetGravity {

    /** Minecraft's living-entity gravity, blocks per tick². */
    public static final double EARTH_TICK_GRAVITY = 0.08;
    /** Minecraft's per-tick vertical drag multiplier. */
    public static final double DRAG = 0.98;
    /** Minecraft's base jump speed, blocks per tick. */
    public static final double BASE_JUMP = 0.42;

    private PlanetGravity() {
    }

    /** @return the gravity factor for entities in this dimension; 1 anywhere that is not a planet surface */
    public static double factor(DimensionKey dimension) {
        Objects.requireNonNull(dimension, "dimension");
        return PlanetProfiles.bySurface(dimension).map(PlanetProfile::gravityFactor).orElse(1.0);
    }

    /** @return the jump-speed multiplier in this dimension; 1 anywhere that is not a planet surface */
    public static double jumpScale(DimensionKey dimension) {
        return PlanetProfiles.bySurface(dimension).map(p -> jumpScale(p.gravityFactor(), p.jumpCapBlocks()))
                .orElse(1.0);
    }

    /**
     * @param gravityFactor gravity relative to Earth's
     * @param capBlocks the highest the jump may reach
     * @return the multiplier on jump speed that keeps the apex at or under the cap; 1 if it already is
     */
    public static double jumpScale(double gravityFactor, double capBlocks) {
        if (!(gravityFactor > 0) || !(capBlocks > 0)) {
            throw new IllegalArgumentException("gravity factor and cap must be positive");
        }
        double g = EARTH_TICK_GRAVITY * gravityFactor;
        if (apex(BASE_JUMP, g) <= capBlocks) {
            return 1.0;
        }
        double lo = 0;
        double hi = 1;
        for (int i = 0; i < 60; i++) {
            double mid = (lo + hi) / 2;
            if (apex(BASE_JUMP * mid, g) > capBlocks) {
                hi = mid;
            } else {
                lo = mid;
            }
        }
        return lo;
    }

    /**
     * The apex of a jump under Minecraft's integration: each tick the entity moves by its vertical speed, then the
     * speed loses gravity and is multiplied by the drag.
     *
     * @param jumpSpeed blocks per tick
     * @param tickGravity blocks per tick²
     * @return the highest point reached, in blocks above the start
     */
    public static double apex(double jumpSpeed, double tickGravity) {
        double y = 0;
        double best = 0;
        double v = jumpSpeed;
        for (int tick = 0; tick < 10_000 && v > 0; tick++) {
            y += v;
            best = Math.max(best, y);
            v = (v - tickGravity) * DRAG;
        }
        return best;
    }
}
