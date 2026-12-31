package dev.voidcraft.model.lifesupport;

/**
 * One player's tick in or out of breathable air (ADR-0107 D3): a sealed suit's air tank, and what
 * vacuum costs someone without one.
 *
 * <p>Pure and stateless: the caller holds the tank level (on the suit's chest piece, so it travels
 * with the item) and the exposure count, and stores whatever {@link #step} returns. Server game
 * thread only, like every caller.
 *
 * <ul>
 *   <li><b>Breathable air:</b> no harm, exposure resets, and a worn tank refills — empty to full in
 *       {@link #REFILL_TICKS}, sealed or not, because refilling needs only the tank and the air.
 *   <li><b>Vacuum, sealed, air left:</b> one tick of air is breathed; no harm.
 *   <li><b>Vacuum otherwise</b> — no suit, a suit missing a piece, or an empty tank: {@link #DAMAGE}
 *       after {@link #GRACE_TICKS} of unbroken exposure and every {@link #DAMAGE_INTERVAL_TICKS}
 *       after that. Three hits kill a full-health player, so death takes two and a half seconds and
 *       is never a single tick: there is a moment to get back through the airlock, and an eye that
 *       crosses a door seam for a tick is not hurt. An unsealed tank is not breathed from.
 *   <li><b>Head under water</b> ({@link #underWater}): a sealed suit's tank is breathed as in vacuum. Water does
 *       vacuum's harm to nobody and fills no tank; who drowns, and when, stays Minecraft's own affair.
 * </ul>
 */
public final class VacuumExposure {

    /** The tank level of a player wearing no suit chest piece, which is where the tank is. */
    public static final int NO_TANK = -1;

    /** A full tank: five minutes of vacuum. */
    public static final int TANK_CAPACITY_TICKS = 5 * 60 * 20;

    /** How long an empty tank takes to refill in breathable air: fifteen seconds. */
    public static final int REFILL_TICKS = 15 * 20;

    /** How long unbroken exposure lasts before the first hit: half a second. */
    public static final int GRACE_TICKS = 10;

    /** How often vacuum hurts after that: once a second. */
    public static final int DAMAGE_INTERVAL_TICKS = 20;

    /** What vacuum takes each time: four hearts. */
    public static final float DAMAGE = 8.0f;

    private static final int REFILL_PER_TICK = TANK_CAPACITY_TICKS / REFILL_TICKS;

    private VacuumExposure() {
    }

    /**
     * The outcome of one tick.
     *
     * @param tankTicks the tank level after the tick, or {@link #NO_TANK}
     * @param exposedTicks how many consecutive ticks the player has now been unprotected in vacuum
     * @param damage whether to apply {@link #DAMAGE} this tick
     */
    public record Step(int tankTicks, int exposedTicks, boolean damage) {
    }

    /**
     * @param breathable whether the air where the player stands is breathable
     * @param sealed whether all four suit pieces are worn
     * @param tankTicks the worn tank's level, or {@link #NO_TANK}
     * @param exposedTicks the previous step's exposure count; zero for a player just seen
     * @return the next state
     */
    public static Step step(boolean breathable, boolean sealed, int tankTicks, int exposedTicks) {
        requireTank(tankTicks);
        if (exposedTicks < 0) {
            throw new IllegalArgumentException("exposedTicks must not be negative, got " + exposedTicks);
        }
        if (breathable) {
            int refilled = tankTicks == NO_TANK ? NO_TANK
                    : Math.min(TANK_CAPACITY_TICKS, tankTicks + REFILL_PER_TICK);
            return new Step(refilled, 0, false);
        }
        if (sealed && tankTicks > 0) {
            return new Step(tankTicks - 1, 0, false);
        }
        boolean hit = exposedTicks >= GRACE_TICKS && (exposedTicks - GRACE_TICKS) % DAMAGE_INTERVAL_TICKS == 0;
        return new Step(tankTicks, exposedTicks + 1, hit);
    }

    /**
     * One tick with the head under water, where there is air but none to breathe.
     *
     * @param sealed whether all four suit pieces are worn
     * @param tankTicks the worn tank's level, or {@link #NO_TANK}
     * @return the next state: a tick of air less in a sealed suit's tank, and never any harm
     */
    public static Step underWater(boolean sealed, int tankTicks) {
        requireTank(tankTicks);
        return new Step(sealed && tankTicks > 0 ? tankTicks - 1 : tankTicks, 0, false);
    }

    private static void requireTank(int tankTicks) {
        if (tankTicks != NO_TANK && (tankTicks < 0 || tankTicks > TANK_CAPACITY_TICKS)) {
            throw new IllegalArgumentException(
                    "tankTicks must be NO_TANK or in [0, " + TANK_CAPACITY_TICKS + "], got " + tankTicks);
        }
    }

    /**
     * What the vanilla air-bubble bar should show for a player living off their tank: its fraction of
     * full, or empty when there is no tank. It is how the tank reaches the HUD without a packet.
     *
     * @param tankTicks the worn tank's level, or {@link #NO_TANK}
     * @param maxAirSupply the player's maximum air supply
     * @return the air supply to display
     */
    public static int airSupply(int tankTicks, int maxAirSupply) {
        if (tankTicks <= 0) {
            return 0;
        }
        return (int) Math.round((double) tankTicks * maxAirSupply / TANK_CAPACITY_TICKS);
    }
}
