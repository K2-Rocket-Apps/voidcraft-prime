package dev.voidcraft.domain.shield;

import dev.voidcraft.model.ship.ShipKey;

/**
 * Whether a request to raise a ship's shields is taken over by her stealth field (ADR-0148 D6).
 *
 * <p>Shields cannot be up while a camouflage or cloak field is coming up, up, or settling after it drops. Raising
 * them then is not refused: it is the crew saying they are done hiding, so the stealth field starts a controlled
 * decloak and raises the shields itself when its recovery ends.
 */
@FunctionalInterface
public interface ShieldRaiseGate {

    /** A gate that never takes a raise over. */
    ShieldRaiseGate NONE = ship -> false;

    /**
     * @param ship the ship whose crew asked for shields
     * @return true when the stealth field took the request over (shields stay down for now); false when the
     *     shields may be raised now
     */
    boolean deferRaise(ShipKey ship);
}
