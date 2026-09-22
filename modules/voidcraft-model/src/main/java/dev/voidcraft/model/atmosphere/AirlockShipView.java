package dev.voidcraft.model.atmosphere;

import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Objects;

/**
 * Every airlock on one ship for one tick.
 *
 * <p>Unlike {@link AtmosphereShipView} this is a whole-subsystem list rather than a changed set,
 * and deliberately so: airlocks are counted in single digits even on ADR-0003's {@code
 * ship-capital}, where thirty compartments per patrol hull and three hundred per capital hull are
 * the numbers that needed a changed-set. A list of at most {@code AirlockTuning}'s per-ship budget
 * is bounded by construction, and every consumer of it wants all of them.
 *
 * @param ship the ship
 * @param topologyVersion the published view the cycle read
 * @param airlocks one row per controller the cycle considered, in component-key order
 * @param pumpedMoles gas the ship's pumps moved this tick; a conserved internal transfer, so it
 *     never appears in {@link AtmosphereShipView}'s conservation identity
 * @param exhausted whether the per-ship budget cut the list short
 */
public record AirlockShipView(
        ShipKey ship,
        long topologyVersion,
        List<AirlockStatus> airlocks,
        double pumpedMoles,
        boolean exhausted) {

    public AirlockShipView {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(airlocks, "airlocks");
        if (topologyVersion < 0L) {
            throw new IllegalArgumentException(
                    "topology version must not be negative, got " + topologyVersion);
        }
        if (!Double.isFinite(pumpedMoles) || pumpedMoles < 0.0) {
            throw new IllegalArgumentException(
                    "pumped moles must be finite and not negative, got " + pumpedMoles);
        }
        airlocks = List.copyOf(airlocks);
    }

    /** An empty view for a ship with no airlock controllers at all. */
    public static AirlockShipView empty(ShipKey ship, long topologyVersion) {
        return new AirlockShipView(ship, topologyVersion, List.of(), 0.0, false);
    }

    /** Whether anything at all happened, so an observer needs a payload. */
    public boolean quiet() {
        return airlocks.isEmpty();
    }
}
