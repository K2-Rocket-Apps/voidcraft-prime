package dev.voidcraft.model.transporter;

/** How the transporter hologram draws a ship (ADR-0152 Amendment 6, plan section 6.2). Append only: on the wire. */
public enum TransporterHoloMode {
    /** As she looks: her blocks' own textures. */
    PHYSICAL,
    /** The cyan schematic: edges, shields, systems. */
    TECHNICAL,
    /** One deck cut open, with its rooms and landing markers. */
    CUTAWAY
}
