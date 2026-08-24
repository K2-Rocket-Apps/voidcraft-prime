package dev.voidcraft.model.atmosphere;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Map;
import java.util.Objects;

/**
 * One ship's atmosphere solve for one tick.
 *
 * <p>{@link #changed()} carries only compartments whose state moved, which is what keeps per-tick
 * work proportional to change rather than to ship size: an equilibrated capital ship with twelve
 * hundred sealed rooms produces an empty map. Callers that need the whole ship — a diagnostic
 * inspector, a bounded projection — ask the system for it rather than being handed a copy of it
 * every tick by a solver that had nothing to say.
 *
 * <p>The three ledger figures are ADR-0034 D3's conservation identity, reported rather than
 * assumed: {@code before + lifeSupportAdded == after + lifeSupportRemoved + vacuumLoss}. They are
 * separate because the system deliberately is not closed — gas enters from a unit's reserves and
 * leaves through a scrubber or a hull breach — and netting them would hide exactly the leak an
 * engineer is looking for.
 *
 * @param ship the ship
 * @param topologyVersion the published view this solve read
 * @param degrade why the solve refused, or {@link AtmosphereDegradeReason#NONE}
 * @param changed compartments whose state moved this tick
 * @param vacuumLossMoles gas that left the ship this tick
 * @param lifeSupportAddedMoles gas life support introduced this tick
 * @param lifeSupportRemovedMoles gas life support scrubbed this tick
 * @param activeCompartments compartments the solver actually visited
 * @param activeConnections connections that were awake and moved gas
 * @param maxPressureChangePascals the largest single-compartment pressure change
 */
public record AtmosphereShipView(
        ShipKey ship,
        long topologyVersion,
        AtmosphereDegradeReason degrade,
        Map<CompartmentId, CompartmentAtmosphereStatus> changed,
        double vacuumLossMoles,
        double lifeSupportAddedMoles,
        double lifeSupportRemovedMoles,
        int activeCompartments,
        int activeConnections,
        double maxPressureChangePascals) {

    public AtmosphereShipView {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(degrade, "degrade");
        Objects.requireNonNull(changed, "changed");
        if (topologyVersion < 0L) {
            throw new IllegalArgumentException(
                    "topology version must not be negative, got " + topologyVersion);
        }
        requireLedger(vacuumLossMoles, "vacuum loss");
        requireLedger(lifeSupportAddedMoles, "life support added");
        requireLedger(lifeSupportRemovedMoles, "life support removed");
        requireLedger(maxPressureChangePascals, "pressure change");
        if (activeCompartments < 0 || activeConnections < 0) {
            throw new IllegalArgumentException("active counts must not be negative");
        }
        changed = Map.copyOf(changed);
        for (Map.Entry<CompartmentId, CompartmentAtmosphereStatus> entry : changed.entrySet()) {
            if (!entry.getKey().equals(entry.getValue().id())) {
                throw new IllegalArgumentException(
                        entry.getValue().id() + " filed under " + entry.getKey());
            }
        }
    }

    /**
     * A solve that refused to run.
     *
     * @param ship the ship
     * @param topologyVersion the version that was refused, or zero when there was none
     * @param reason why, never {@link AtmosphereDegradeReason#NONE}
     * @return the degraded view
     */
    public static AtmosphereShipView degraded(
            ShipKey ship, long topologyVersion, AtmosphereDegradeReason reason) {
        if (Objects.requireNonNull(reason, "reason") == AtmosphereDegradeReason.NONE) {
            throw new IllegalArgumentException("a degraded view must name a reason");
        }
        return new AtmosphereShipView(
                ship, topologyVersion, reason, Map.of(), 0.0, 0.0, 0.0, 0, 0, 0.0);
    }

    /** Whether the solver ran rather than degrading. */
    public boolean solvable() {
        return degrade == AtmosphereDegradeReason.NONE;
    }

    /** Whether anything at all moved, so an observer needs a payload. */
    public boolean quiet() {
        return changed.isEmpty()
                && vacuumLossMoles == 0.0
                && lifeSupportAddedMoles == 0.0
                && lifeSupportRemovedMoles == 0.0;
    }

    private static void requireLedger(double value, String what) {
        if (!Double.isFinite(value) || value < 0.0) {
            throw new IllegalArgumentException(
                    what + " must be finite and not negative, got " + value);
        }
    }
}
