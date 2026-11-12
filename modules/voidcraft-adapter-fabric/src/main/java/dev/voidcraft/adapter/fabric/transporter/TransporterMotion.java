package dev.voidcraft.adapter.fabric.transporter;

import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;

/**
 * How a transporter core, pad, emitter or pattern buffer moves (ADR-0152 Amendment 17, plan section 14.2): the
 * {@code motion} block state the server writes from its installation's committed stage, beside
 * {@link TransporterCondition}. Its block-entity renderer animates from it and the client's clock; no client decides
 * it. A runtime projection: a ship copy never carries it.
 */
public enum TransporterMotion implements StringRepresentable {
    /** Nothing in hand. */
    IDLE("idle"),
    /** Locked: the capacitor builds. */
    CHARGING("charging"),
    /** ENERGIZE to the commit. */
    BEAMING("beaming"),
    /** The materialize and the completion. */
    SETTLING("settling"),
    /** A pad chosen as the destination. */
    TARGETED("targeted"),
    /** A chosen pad refused as occupied or obstructed. */
    OBSTRUCTED("obstructed"),
    /** Locking: scanning for the target's pattern. */
    SCANNING("scanning");

    /** The block-state property the core, the pad and the emitter carry. */
    public static final EnumProperty<TransporterMotion> PROPERTY =
            EnumProperty.create("motion", TransporterMotion.class);

    /** The core's capacitor in quarters of what its operation needs, 0 to 4; 0 on every other machine. */
    public static final IntegerProperty CHARGE = IntegerProperty.create("charge", 0, 4);

    private final String serialized;

    TransporterMotion(String serialized) {
        this.serialized = serialized;
    }

    @Override
    public String getSerializedName() {
        return serialized;
    }
}
