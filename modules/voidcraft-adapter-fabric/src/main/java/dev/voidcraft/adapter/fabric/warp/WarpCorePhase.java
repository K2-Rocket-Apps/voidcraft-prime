package dev.voidcraft.adapter.fabric.warp;

import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.state.properties.EnumProperty;

/**
 * How a Transwarp or Riptide core looks (ADR-0185): the {@code phase} block state the server writes from the ship's
 * committed warp state, so it replicates with the chunk an observer already has and no client decides it. A runtime
 * projection: a ship copy never carries it (a copied core starts dormant).
 */
public enum WarpCorePhase implements StringRepresentable {
    /** Her crew have not chosen this core's drive. */
    DORMANT("dormant", 2),
    /** Her crew have chosen this core's drive, and no warp is in hand. */
    SELECTED("selected", 6),
    /** A warp by this core's drive is being prepared. */
    CHARGING("charging", 10),
    /** A warp by this core's drive is engaging or in transit. */
    ENGAGED("engaged", 15),
    /** The core is damaged or destroyed in part. */
    DAMAGED("damaged", 4);

    /** The block-state property every drive core carries. */
    public static final EnumProperty<WarpCorePhase> PROPERTY = EnumProperty.create("phase", WarpCorePhase.class);

    private final String serialized;
    private final int light;

    WarpCorePhase(String serialized, int light) {
        this.serialized = serialized;
        this.light = light;
    }

    /** @return the block light the core emits in this phase */
    public int light() {
        return light;
    }

    @Override
    public String getSerializedName() {
        return serialized;
    }
}
