package dev.voidcraft.domain.ownership;

import java.util.EnumSet;
import java.util.Set;

/**
 * Which permissions a rank has, and which ranks a member may grant. Switches cannot give a Guest the captain's chair.
 */
public final class ShipAccessPolicy {

    private static final Set<ShipPermission> OFFICER = EnumSet.of(
            ShipPermission.PAIR_COMMUNICATOR,
            ShipPermission.RECALL,
            ShipPermission.OPERATE_TRANSPORTER,
            ShipPermission.APPROVE_TRANSPORT_WINDOW,
            ShipPermission.HELM,
            ShipPermission.TACTICAL,
            ShipPermission.ENGINEERING,
            ShipPermission.SCIENCE,
            ShipPermission.MODIFY_HULL,
            ShipPermission.REPAIR,
            ShipPermission.CARGO,
            ShipPermission.USE_DOORS);

    private static final Set<ShipPermission> CREW_FIXED = EnumSet.of(
            ShipPermission.PAIR_COMMUNICATOR,
            ShipPermission.RECALL,
            ShipPermission.REPAIR,
            ShipPermission.CARGO,
            ShipPermission.USE_DOORS);

    private ShipAccessPolicy() {
    }

    /**
     * @param role the member's rank
     * @param permission the action
     * @param policy the owner's switches
     * @return whether that rank includes the action
     */
    public static boolean grants(CrewRole role, ShipPermission permission, CrewPolicy policy) {
        return switch (role) {
            case OWNER -> true;
            case CAPTAIN -> permission != ShipPermission.CONFIGURE_SHIP;
            case OFFICER -> OFFICER.contains(permission);
            case CREW -> CREW_FIXED.contains(permission)
                    || (permission == ShipPermission.HELM && policy.crewHelm())
                    || (permission == ShipPermission.MODIFY_HULL && policy.crewHull());
            case GUEST -> permission == ShipPermission.USE_DOORS;
        };
    }

    /**
     * @param actor who is changing the crew
     * @param target the rank they want to give
     * @param policy the owner's switches
     * @return whether that grant is inside their authority
     */
    public static boolean mayGrant(CrewRole actor, CrewRole target, CrewPolicy policy) {
        if (target == CrewRole.OWNER) {
            return false;
        }
        return switch (actor) {
            case OWNER -> true;
            case CAPTAIN -> switch (target) {
                case OFFICER -> policy.captainGrantsOfficer();
                case CREW, GUEST -> true;
                case CAPTAIN, OWNER -> false;
            };
            case OFFICER, CREW, GUEST -> false;
        };
    }

    /**
     * @param role a rank
     * @param policy the owner's switches
     * @return every permission that rank currently has
     */
    public static Set<ShipPermission> held(CrewRole role, CrewPolicy policy) {
        EnumSet<ShipPermission> held = EnumSet.noneOf(ShipPermission.class);
        for (ShipPermission permission : ShipPermission.values()) {
            if (grants(role, permission, policy)) {
                held.add(permission);
            }
        }
        return Set.copyOf(held);
    }
}
