package dev.voidcraft.domain.tractor;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;

/**
 * How much of a tractor beam's force the target hull takes off (ADR-0148 D6): a polarized hull resists, never
 * completely, and pays for it in charge and heat.
 */
public interface TractorResistancePort {

    /** No hull resists. */
    TractorResistancePort NONE = new TractorResistancePort() {
        @Override
        public double resistance(ShipKey target, BlockCell attachment) {
            return 0.0;
        }

        @Override
        public void resisted(ShipKey target, BlockCell attachment, double newtons) {
        }
    };

    /**
     * @param target the hull the beam holds
     * @param attachment the cell it latched, target model space
     * @return the share of the force taken off, {@code [0, 0.9]}
     */
    double resistance(ShipKey target, BlockCell attachment);

    /**
     * The hull resisted this many newtons this tick: it spends charge and heats its emitters.
     *
     * @param target the hull
     * @param attachment the latched cell
     * @param newtons the force taken off
     */
    void resisted(ShipKey target, BlockCell attachment, double newtons);
}
