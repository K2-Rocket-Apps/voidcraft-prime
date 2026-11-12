package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.ship.ShipKey;

/**
 * What a ship's hull fields do to how easily she is found (ADR-0148 D7): a stealth field weakens every return from
 * her, polarization makes her louder, and a recent shot spikes her emission.
 */
public interface StealthSignature {

    /** A ship with no hull fields. */
    StealthSignature NONE = new StealthSignature() {
        @Override
        public int concealmentPermille(ShipKey ship) {
            return 0;
        }

        @Override
        public int polarizationPermille(ShipKey ship) {
            return 0;
        }

        @Override
        public int recentFirePermille(ShipKey ship) {
            return 0;
        }
    };

    /**
     * @param ship a candidate
     * @return how much of any return from her her stealth field takes away, {@code [0, 999]}
     */
    int concealmentPermille(ShipKey ship);

    /**
     * @param ship a candidate
     * @return how energised her polarized hull is, {@code [0, 1000]}
     */
    int polarizationPermille(ShipKey ship);

    /**
     * @param ship a candidate
     * @return how recently and loudly she fired, {@code [0, 1000]}
     */
    int recentFirePermille(ShipKey ship);
}
