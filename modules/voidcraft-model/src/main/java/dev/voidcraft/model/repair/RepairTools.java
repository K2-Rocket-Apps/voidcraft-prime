package dev.voidcraft.model.repair;

/** Canonical server-validated identities of the physical repair tools. */
public final class RepairTools {

    public static final RepairToolId HULL_SEALER = new RepairToolId("voidcraft", "hull_sealer");
    public static final RepairToolId CONDUIT_SPLICER = new RepairToolId("voidcraft", "conduit_splicer");
    public static final RepairToolId COMPONENT_KIT = new RepairToolId("voidcraft", "component_kit");
    public static final RepairToolId CONSOLE_KIT = new RepairToolId("voidcraft", "console_kit");
    public static final RepairToolId COOLANT_PATCH = new RepairToolId("voidcraft", "coolant_patch");
    public static final RepairToolId FIRE_SUPPRESSION = new RepairToolId("voidcraft", "fire_suppression");
    public static final RepairToolId CABLE_SPOOL = new RepairToolId("voidcraft", "cable_spool");

    private RepairTools() {
    }
}
