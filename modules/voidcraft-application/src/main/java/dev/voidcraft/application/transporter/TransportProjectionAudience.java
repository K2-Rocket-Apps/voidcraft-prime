package dev.voidcraft.application.transporter;

import dev.voidcraft.domain.transporter.TransportAffiliation;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.transporter.TransporterProjectionView;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Who may see what a Transporter Operations console's projection shows (ADR-0152 Amendment 6, plan section 6.7,
 * decision D-06). The operator and anyone aboard the console's ship or a ship friendly to her see the operator's
 * picture; anyone else (an enemy boarder in the room) sees only the console's own ship as a still schematic.
 */
public final class TransportProjectionAudience {

    /** How an observer stands to a console. */
    public enum Role {
        /** Holds the console. */
        OPERATOR,
        /** Aboard her ship, or aboard a ship friendly to her. */
        CREW,
        /** Anyone else. */
        OUTSIDER
    }

    private final TransportAffiliation affiliation;

    /** @param affiliation who is friendly to whom */
    public TransportProjectionAudience(TransportAffiliation affiliation) {
        this.affiliation = Objects.requireNonNull(affiliation, "affiliation");
    }

    /**
     * @param observer the observer
     * @param operator who holds the console, if anyone
     * @param consoleShip the console's ship
     * @param aboard the ship the observer is aboard, if any
     * @return the observer's role
     */
    public Role roleOf(UUID observer, Optional<UUID> operator, ShipKey consoleShip, Optional<ShipKey> aboard) {
        Objects.requireNonNull(observer, "observer");
        if (operator.isPresent() && operator.get().equals(observer)) {
            return Role.OPERATOR;
        }
        if (aboard.isPresent()
                && (aboard.get().equals(consoleShip) || affiliation.friendly(consoleShip, aboard.get()))) {
            return Role.CREW;
        }
        return Role.OUTSIDER;
    }

    /**
     * @param role the observer's role
     * @param full the operator's picture
     * @param ownShip the console's own ship's client-facing id
     * @return what that observer is sent
     */
    public static TransporterProjectionView viewFor(Role role, TransporterProjectionView full, long ownShip) {
        return role == Role.OUTSIDER ? full.outsider(ownShip) : full;
    }
}
