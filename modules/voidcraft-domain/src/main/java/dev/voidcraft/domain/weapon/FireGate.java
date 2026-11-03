package dev.voidcraft.domain.weapon;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/**
 * Whether a ship may fire at all right now, asked before anything is spent (ADR-0148 D6): a full cloak forbids it,
 * and so does the short recovery after any stealth field drops. Weapons, launchers and point defense all ask the
 * same gate, and tell it when they fire, so camouflage can be given away by a shot.
 */
public interface FireGate {

    /** A gate that never refuses and ignores every shot. */
    FireGate OPEN = new FireGate() {
        @Override
        public Optional<Refusal> refusal(ShipKey ship) {
            return Optional.empty();
        }

        @Override
        public void fired(ShipKey ship, ComponentKey mount) {
        }
    };

    /** Why a ship may not fire. */
    enum Refusal {
        /** A full cloak is up or coming up. */
        CLOAKED,
        /** A stealth field has just dropped and the hull is settling. */
        STEALTH_RECOVERY
    }

    /**
     * @param ship the firing ship
     * @return why it may not fire, empty when it may
     */
    Optional<Refusal> refusal(ShipKey ship);

    /**
     * A mount fired: a camouflaged ship's concealment suffers and its muzzle shimmers.
     *
     * @param ship the firing ship
     * @param mount the mount
     */
    void fired(ShipKey ship, ComponentKey mount);

    /**
     * @param gate a gate, or null
     * @return the gate, or {@link #OPEN}
     */
    static FireGate orOpen(FireGate gate) {
        return Objects.requireNonNullElse(gate, OPEN);
    }
}
