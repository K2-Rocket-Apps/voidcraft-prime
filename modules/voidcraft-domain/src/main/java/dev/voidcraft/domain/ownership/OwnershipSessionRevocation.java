package dev.voidcraft.domain.ownership;

import dev.voidcraft.model.station.StationRole;
import java.util.Objects;
import java.util.Set;

/**
 * Which open station sessions to close when a member loses permissions (ADR-0160 D3).
 * Losing configure alone must not kick a still-authorised Captain off Helm.
 */
public final class OwnershipSessionRevocation {

    private OwnershipSessionRevocation() {
    }

    /**
     * The permission the station gate already demands for this console role.
     *
     * @param role the session's station role
     * @return the permission that keeps that session open
     */
    public static ShipPermission required(StationRole role) {
        Objects.requireNonNull(role, "role");
        if (!"voidcraft".equals(role.namespace())) {
            return ShipPermission.CAPTAIN;
        }
        return switch (role.path()) {
            case "helm", "conn" -> ShipPermission.HELM;
            case "tactical", "operations" -> ShipPermission.TACTICAL;
            case "engineering" -> ShipPermission.ENGINEERING;
            case "science" -> ShipPermission.SCIENCE;
            case "captain", "defense" -> ShipPermission.CAPTAIN;
            case "transporter" -> ShipPermission.OPERATE_TRANSPORTER;
            case "damage_control" -> ShipPermission.REPAIR;
            case "automation" -> ShipPermission.ADMINISTER_CREW;
            // Officers hold SCIENCE; Crew only holds PAIR/HELM/doors/repair/cargo, so this keeps the
            // viewscreen off Crew while still open to Officer and above (ADR-0160 D2).
            case "viewscreen" -> ShipPermission.SCIENCE;
            case "computer" -> ShipPermission.CAPTAIN;
            default -> ShipPermission.CAPTAIN;
        };
    }

    /**
     * @param lost permissions the member no longer holds on this ship
     * @param role the open session's station role
     * @return true when that session must be released in this mutation
     */
    public static boolean shouldRelease(Set<ShipPermission> lost, StationRole role) {
        Objects.requireNonNull(lost, "lost");
        return lost.contains(required(role));
    }
}
