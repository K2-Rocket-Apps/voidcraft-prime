package dev.voidcraft.model.transporter;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;

/**
 * A transporter pad as a destination: the pad component on a ship, at the installation revision the server offered it
 * under. A revision that moved since (a pad broken, rebound or replaced) makes the target stale.
 *
 * @param ship the ship the pad is on
 * @param pad the pad component
 * @param installationRevision the installation revision the target was issued under, non-negative
 */
public record PadTarget(ShipKey ship, ComponentKey pad, long installationRevision) implements TransportTarget {

    public PadTarget {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(pad, "pad");
        if (installationRevision < 0) {
            throw new IllegalArgumentException("installation revision must be non-negative, got "
                    + installationRevision);
        }
    }
}
