package dev.voidcraft.domain.ownership;

/**
 * One thing a crew member may do on an owned ship. Station proximity and the lease are still required on top of these.
 */
public enum ShipPermission {
    PAIR_COMMUNICATOR,
    RECALL,
    OPERATE_TRANSPORTER,
    APPROVE_TRANSPORT_WINDOW,
    HELM,
    TACTICAL,
    ENGINEERING,
    SCIENCE,
    CAPTAIN,
    ADMINISTER_CREW,
    CONFIGURE_SHIP,
    MODIFY_HULL,
    REPAIR,
    CARGO,
    USE_DOORS
}
