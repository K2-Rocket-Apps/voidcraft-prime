package dev.voidcraft.adapter.fabric.transporter;

import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.state.properties.EnumProperty;

/**
 * What a transporter block shows (ADR-0152): the {@code condition} block state the server writes from the committed
 * state of the installation it belongs to. It replicates with the chunk; no client decides it.
 */
public enum TransporterCondition implements StringRepresentable {
    /** Served and working: the idle glow. */
    ACTIVE("active", 7),
    /** Dark: unbound, unpowered, inoperative, or its installation is OFFLINE. The state a freshly placed block has. */
    OFFLINE("offline", 0),
    /** Working but damaged: the red fault glow. */
    DAMAGED("damaged", 4);

    /** The block-state property every transporter block carries. */
    public static final EnumProperty<TransporterCondition> PROPERTY =
            EnumProperty.create("condition", TransporterCondition.class);

    private final String serialized;
    private final int light;

    TransporterCondition(String serialized, int light) {
        this.serialized = serialized;
        this.light = light;
    }

    @Override
    public String getSerializedName() {
        return serialized;
    }

    /** @return the block light this look gives off */
    public int light() {
        return light;
    }
}
